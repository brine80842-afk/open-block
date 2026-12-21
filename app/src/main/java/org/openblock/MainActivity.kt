package org.openblock

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.app.TimePickerDialog
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.Calendar
import java.util.UUID

class MainActivity : Activity() {
    private lateinit var st: Store
    private lateinit var content: LinearLayout
    private lateinit var nav: LinearLayout
    private lateinit var scroll: ScrollView
    private var tab = 0 // 0 = Focus, 1 = Stats, 2 = Settings
    private var editId: String? = null
    private var dial: DialView? = null
    private var wasLocked = false
    private var selD = 0
    private var selH = 0
    private var selM = 25
    private var creating = false
    private var lastMinToast = 0L
    private val h = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            st.settle()
            if (!st.sessionActive() || st.lockedNow() != wasLocked) { render(false); return }
            updateDial(); h.postDelayed(this, 1000)
        }
    }

    // ---------- helpers ----------
    private fun <T : View> add(v: T, top: Int = 0, parent: LinearLayout = content): T {
        parent.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }); return v
    }
    private fun divider() = add(View(this).apply { setBackgroundColor(C.line) }, 22).also { it.layoutParams.height = dp(1) }
    private fun heading(t: String, top: Int = 24) = add(tv(t, 15f, C.mute, "sans-serif-medium"), top)

    private fun card(top: Int = 12, build: LinearLayout.() -> Unit): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rr(C.raised, 18)
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        c.build()
        return add(c, top)
    }

    private fun cardDivider(parent: LinearLayout) {
        parent.addView(
            View(this).apply { setBackgroundColor(C.line) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(12) }
        )
    }

    private fun switchRow(title: String, desc: String, on: Boolean, top: Int = 14, parent: LinearLayout = content, cb: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 15f, font = "sans-serif-medium"))
        if (desc.isNotEmpty()) col.addView(tv(desc, 13f, C.mute))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Switch(this).apply { isChecked = on; setOnCheckedChangeListener { _, c -> cb(c) } })
        add(row, top, parent)
    }

    private fun stepper(title: String, value: String, minus: () -> Unit, plus: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(tv(title, 15f, font = "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
        fun btn(s: String, f: () -> Unit) = tv(s, 20f, C.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER; background = rr(C.accentSoft, 20); pressable(); setOnClickListener { f() }
        }
        row.addView(btn("−", minus), LinearLayout.LayoutParams(dp(38), dp(38)))
        row.addView(tv(value, 14f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(80), -2))
        row.addView(btn("+", plus), LinearLayout.LayoutParams(dp(38), dp(38)))
        add(row, 14)
    }

    private fun segmented(items: List<String>, sel: Int, top: Int = 12, onSel: (Int) -> Unit) {
        val seg = LinearLayout(this).apply { background = rr(C.raised, 22); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        items.forEachIndexed { i, n ->
            seg.addView(tv(n, 14f, if (i == sel) C.onAccent else C.ink, if (i == sel) "sans-serif-medium" else "sans-serif").apply {
                gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10))
                if (i == sel) background = rr(C.accent, 18)
                setOnClickListener { onSel(i) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        add(seg, top)
    }

    // ---------- permissions ----------
    private fun accOn() = (Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "")
        .contains("$packageName/${BlockService::class.java.name}")
    private fun notifOn() = (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)
    private fun usageOn(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    }
    private fun adminOn(): Boolean {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
        return dpm.isAdminActive(ComponentName(this, OpenBlockAdminReceiver::class.java))
    }
    private fun requestAdmin() {
        val cn = ComponentName(this, OpenBlockAdminReceiver::class.java)
        val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, cn)
            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Prevents OpenBlock from being uninstalled while active.")
        }
        try { startActivity(i) } catch (_: Exception) { toast("Could not open Device Admin settings") }
    }

    // ---------- lifecycle ----------
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        st = Store(this); C.apply(st.dark); setupBars()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        scroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = true }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(20), dp(24), dp(28)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        nav = LinearLayout(this).apply { setBackgroundColor(C.surface) }
        root.addView(nav, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        st = Store(this)
        if (Accounts.unlockedId != null && SystemClock.elapsedRealtime() - Accounts.lastStop > 90_000L) Accounts.unlockedId = null
        C.apply(st.dark); setupBars()
        st.settle(); render(false, true)
    }
    override fun onStop() { Accounts.lastStop = SystemClock.elapsedRealtime(); super.onStop() }
    override fun onPause() { h.removeCallbacks(ticker); super.onPause() }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (tab == 2 && editId != null) { editId = null; render() } else super.onBackPressed() }

    private fun render(anim: Boolean = true, keep: Boolean = false) {
        h.removeCallbacks(ticker)
        if (!authed()) { showAuth(anim); return }
        val y = scroll.scrollY
        content.removeAllViews(); dial = null
        wasLocked = st.lockedNow()
        content.setPadding(dp(24), dp(20), dp(24), if (tab == 0 && !st.sessionActive()) 0 else dp(28))
        when (tab) {
            0 -> focusTab()
            1 -> statsTab()
            else -> if (wasLocked) lockedTab("Settings") else if (editId == null) settingsTab() else editorTab()
        }
        buildNav()
        scroll.post { scroll.scrollTo(0, if (keep) y else 0) }
        if (anim) {
            content.alpha = 0f; content.translationY = dp(10).toFloat()
            content.animate().alpha(1f).translationY(0f).setDuration(150).start()
        }
        if (st.sessionActive()) h.postDelayed(ticker, 1000)
    }

    private fun buildNav() {
        nav.removeAllViews()
        listOf("Focus", "Stats", "Settings").forEachIndexed { i, name ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(View(this).apply { setBackgroundColor(if (i == tab) C.accent else 0) }, LinearLayout.LayoutParams(dp(28), dp(3)))
            col.addView(tv(name, 14f, if (i == tab) C.accent else C.mute, if (i == tab) "sans-serif-medium" else "sans-serif")
                .apply { setPadding(0, dp(14), 0, dp(16)) })
            col.setOnClickListener { if (tab != i) { tab = i; editId = null; render() } }
            nav.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    // ---------- Login / profiles ----------
    private fun authed() = Accounts.hasAny(this) && !creating && Accounts.unlockedId == Accounts.currentId(this)

    private fun field(hint: String, secret: Boolean) = EditText(this).apply {
        this.hint = hint; setHintTextColor(C.mute); setTextColor(C.ink); setSingleLine(); textSize = 16f
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        background = rr(C.raised, 16); setPadding(dp(18), dp(14), dp(18), dp(14))
    }

    private fun showAuth(anim: Boolean) {
        h.removeCallbacks(ticker); content.removeAllViews(); nav.removeAllViews(); dial = null
        content.setPadding(dp(24), dp(56), dp(24), dp(28))
        val accs = Accounts.list(this)
        if (accs.isEmpty() || creating) createScreen(accs.isEmpty()) else loginScreen(accs)
        if (anim) {
            content.alpha = 0f; content.translationY = dp(10).toFloat()
            content.animate().alpha(1f).translationY(0f).setDuration(150).start()
        }
    }

    private fun createScreen(first: Boolean) {
        add(tv(if (first) "Create your profile" else "New profile", 28f, font = "sans-serif-medium"))
        add(tv("Your settings, safe apps and stats live in this profile, on this phone only. Pick a name and a PIN you will remember (4+ characters).", 14f, C.mute), 6)
        val name = field("Name", false); val pin = field("PIN", true); val pin2 = field("Repeat PIN", true)
        add(name, 24); add(pin, 12); add(pin2, 12)
        val err = add(tv("", 13f, C.chute), 10)
        add(pill(if (first) "Create profile" else "Create and switch") {
            if (pin.text.toString() != pin2.text.toString()) { err.text = "The PINs don't match"; return@pill }
            val e = Accounts.create(this, name.text.toString(), pin.text.toString())
            if (e != null) { err.text = e; return@pill }
            creating = false
            Accounts.unlockedId = Accounts.currentId(this)
            st = Store(this); C.apply(st.dark); setupBars(); render()
        }, 16)
        if (!first) add(tv("Cancel", 14f, C.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(12)); setOnClickListener { creating = false; render(false) }
        }, 8)
    }

    private fun loginScreen(accs: List<Accounts.Acc>) {
        val cur = Accounts.currentId(this)
        add(tv("Welcome back", 28f, font = "sans-serif-medium"))
        add(tv("Enter your PIN to open OpenBlock.", 14f, C.mute), 6)
        if (accs.size > 1) {
            val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(this)
            accs.forEach { a ->
                val sel = a.id == cur
                row.addView(tv(a.name, 14f, if (sel) C.onAccent else C.ink, "sans-serif-medium").apply {
                    setPadding(dp(16), dp(9), dp(16), dp(9)); background = rr(if (sel) C.accent else C.raised, 20)
                    pressable()
                    setOnClickListener {
                        if (st.sessionActive()) toast("Can't switch profiles during a session")
                        else { Accounts.setCurrent(this@MainActivity, a.id); st = Store(this@MainActivity); C.apply(st.dark); setupBars(); render(false) }
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
            hs.addView(row); add(hs, 20)
        } else {
            add(tv(accs.first().name, 18f, C.accent, "sans-serif-medium"), 20)
        }
        val pin = field("PIN", true)
        add(pin, 14)
        val msg = add(tv("", 13f, C.chute), 10)
        fun tryUnlock() {
            val left = Accounts.lockoutLeft(this, cur)
            if (left > 0) { msg.text = "Too many tries. Wait ${left / 1000 + 1}s."; return }
            if (Accounts.verify(this, cur, pin.text.toString())) { Accounts.unlockedId = cur; render() }
            else {
                val l2 = Accounts.lockoutLeft(this, cur)
                msg.text = if (l2 > 0) "Too many tries. Wait ${l2 / 1000 + 1}s." else "Wrong PIN"
                pin.setText("")
            }
        }
        pin.setOnEditorActionListener { _, _, _ -> tryUnlock(); true }
        add(pill("Unlock") { tryUnlock() }, 12)
        if (!st.sessionActive()) add(tv("New profile", 14f, C.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(12)); setOnClickListener { creating = true; render(false) }
        }, 8)
    }

    private fun askPin(title: String, msg: String, two: Boolean, done: (String, String) -> Unit) {
        val a = field(if (two) "Current PIN" else "PIN", true)
        val b = field("New PIN", true)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        box.addView(a); if (two) box.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        dlg().setTitle(title).setMessage(msg).setView(box)
            .setPositiveButton("OK") { _, _ -> done(a.text.toString(), b.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun accountRow(parent: LinearLayout, title: String, go: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; pressable(); setOnClickListener { go() } }
        row.addView(tv(title, 15f, font = "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(tv("›", 18f, C.accent, "sans-serif-medium"))
        parent.addView(row)
    }

    private fun changePin() {
        askPin("Change PIN", "Enter your current PIN and a new one (4+ characters).", true) { old, new ->
            val e = Accounts.changePin(this, Accounts.currentId(this), old, new)
            toast(e ?: "PIN changed")
        }
    }

    private fun deleteAccount() {
        if (st.sessionActive()) { toast("Not during a session"); return }
        askPin("Delete this profile?", "This erases its settings, safe apps and stats. Enter your PIN to confirm.", false) { pin, _ ->
            val e = Accounts.delete(this, Accounts.currentId(this), pin)
            if (e != null) toast(e) else { Accounts.unlockedId = null; creating = false; st = Store(this); render() }
        }
    }

    private fun batteryOk() = (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    private fun requestBattery() {
        try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
        catch (_: Exception) { try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {} }
    }
    private fun askNotifPerm() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
    }

    private fun setupBanner() {
        when {
            !accOn() -> banner("Blocking is off", "Turn on Accessibility so OpenBlock can lock your phone.", "Turn on") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            !adminOn() -> banner("Uninstall protection is off", "Turn it on so OpenBlock can't be removed during a session.", "Turn on") { requestAdmin() }
            !batteryOk() -> banner("Keep it running", "Allow unrestricted battery use so long locks aren't stopped by your phone.", "Allow") { requestBattery() }
        }
    }

    private fun beginSession(p: Profile) {
        askNotifPerm()
        st.startSession(p)
        startActivity(Intent(this, HomeActivity::class.java))
        render(false)
    }

    // ---------- Focus ----------
    private fun updateDial() {
        val d = dial ?: return
        if (st.sessionActive()) {
            val ph = st.phase(); val s = ph.leftMs / 1000
            d.frac = ph.frac
            d.big = fmtClock(s)
            d.small = if (ph.focus) "focus" else "break"
        } else { d.frac = 0f; d.big = st.cur().minutes.toString(); d.small = "minutes" }
        d.invalidate()
    }

    private fun banner(title: String, body: String, btn: String, go: () -> Unit) {
        val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rr(C.raised, 16); setPadding(dp(18), dp(16), dp(18), dp(16)) }
        b.addView(tv(title, 15f, font = "sans-serif-medium")); b.addView(tv(body, 13f, C.mute))
        add(pill(btn, true, go), 12, b)
        add(b, 14)
    }

    private fun lockedTab(title: String) {
        add(tv(title, 28f, font = "sans-serif-medium"))
        add(tv("Locked until your session ends. Only the parachute can unlock early.", 14f, C.mute), 6)
        add(chuteRow(st) { render(false) }, 20)
    }

    private fun safeAppsCard(top: Int) {
        val safeList = st.safe().toList()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rr(C.raised, 18)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            pressable()
            setOnClickListener {
                startActivity(Intent(this@MainActivity, AppPickerActivity::class.java).putExtra("mode", "safe_multi"))
            }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv("Safe apps", 15f, C.ink, "sans-serif-medium"))
        col.addView(tv(
            if (safeList.isEmpty()) "None selected · all apps blocked"
            else "${safeList.size} allowed · all other apps blocked",
            13f, C.mute
        ))
        card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(tv("Choose ›", 14f, C.accent, "sans-serif-medium"))
        add(card, top)
    }

    private fun focusTab() {
        val p = st.cur()
        if (st.sessionActive()) {
            add(tv("Locked in", 28f, font = "sans-serif-medium"))
            add(tv("Only your safe apps are allowed until the timer finishes.", 14f, C.mute), 4)
            val d = DialView(this).also { dial = it }
            content.addView(d, LinearLayout.LayoutParams(dp(260), dp(260)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(20) })
            updateDial()
            add(pill("Open focus screen") { startActivity(Intent(this, HomeActivity::class.java)) }, 20)
            add(chuteRow(st) { render(false) }, 14)
            return
        }
        add(tv("Focus", 28f, font = "sans-serif-medium"))
        setupBanner()
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this)
        st.profiles().forEach { pr ->
            val sel = pr.id == p.id
            row.addView(tv(pr.name, 14f, if (sel) C.onAccent else C.ink, "sans-serif-medium").apply {
                setPadding(dp(16), dp(9), dp(16), dp(9)); background = rr(if (sel) C.accent else C.raised, 20)
                pressable(); setOnClickListener { st.active = pr.id; render(false) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        hs.addView(row); add(hs, 12)

        val minL = p.minLock
        if (minL > 0) add(tv("Minimum lock: ${fmtMin(minL.toLong())}", 13f, C.mute), 8)
        val m = maxOf(p.minutes, minL).coerceIn(1, 21600)
        selD = m / 1440; selH = (m % 1440) / 60; selM = m % 60
        val size = minOf(resources.displayMetrics.widthPixels - dp(72), dp(260))
        val cd = ConcentricDial(this).also { it.hours = selH; it.minutes = selM; it.days = selD; it.locked = selD >= 15 }
        content.addView(cd, LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(12) })

        // Dedicated Safe Apps option right in the Focus column
        safeAppsCard(14)

        val start = pill("") { }
        val wheel = DayWheelView(this)
        fun sync() {
            if (selD >= 15) { selH = 0; selM = 0 }
            var t = selD * 1440 + selH * 60 + selM
            if (minL in 1..21600 && t < minL) {
                selD = minL / 1440; selH = (minL % 1440) / 60; selM = minL % 60; t = minL
                wheel.days = selD
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastMinToast > 1500) { lastMinToast = nowMs; toast("${p.name} locks for at least ${fmtMin(minL.toLong())}") }
            }
            cd.hours = selH; cd.minutes = selM; cd.days = selD; cd.locked = selD >= 15; cd.invalidate()
            p.minutes = maxOf(1, t); st.save(p)
            start.text = if (t == 0) "Pick a time" else "Lock for ${fmtMin(t.toLong())}"
            start.alpha = if (t == 0) 0.4f else 1f
        }
        cd.onChange = { selH = cd.hours; selM = cd.minutes; sync() }
        wheel.days = selD
        wheel.onChange = { selD = wheel.days; sync() }
        start.setOnClickListener {
            val t = selD * 1440 + selH * 60 + selM
            when {
                t == 0 -> toast("Pick at least 1 minute")
                !accOn() -> toast("Turn on Accessibility first")
                t >= 240 -> dlg().setTitle("Lock for ${fmtMin(t.toLong())}?")
                    .setMessage("Only safe apps and calls will work. You can end it early with your one parachute per day, or when the timer runs out.")
                    .setPositiveButton("Lock it") { _, _ -> beginSession(p) }
                    .setNegativeButton("Not now", null).show()
                else -> beginSession(p)
            }
        }
        sync()
        add(start, 12)
        if (p.cycleFocus > 0) add(tv("Cycles: ${p.cycleFocus}m focus · ${p.cycleBreak}m break", 13f, C.mute).apply { gravity = Gravity.CENTER }, 8)

        content.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        content.addView(wheel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); marginStart = -dp(24); marginEnd = -dp(24) })
    }

    // ---------- Stats ----------
    private fun statsTab() {
        add(tv("Stats", 28f, font = "sans-serif-medium"))
        add(tv("${Accounts.current(this)?.name ?: "You"} · today, on this phone. Nothing leaves it.", 14f, C.mute), 4)
        card(18) {
            val row = LinearLayout(this@MainActivity)
            fun stat(v: String, l: String) {
                val c = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                c.addView(tv(v, 26f, font = "sans-serif-light")); c.addView(tv(l, 12f, C.mute))
                row.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
            }
            stat(fmtMin(st.focusToday().toLong()), "focused")
            stat(st.blocksToday().toString(), "blocks")
            stat("${st.streak()} d", "streak")
            addView(row)
        }
        heading("SCREEN TIME TODAY", 24)
        if (!usageOn()) {
            add(tv("Allow usage access to see which apps take your time.", 14f, C.mute), 8)
            add(pill("Allow usage access", false) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, 12)
            return
        }
        val data = usageToday()
        if (data.isEmpty()) { add(tv("No app usage recorded yet today.", 14f, C.mute), 8); return }
        val max = data.first().second.toFloat()
        val safeApps = st.safe()
        card(10) {
            data.forEachIndexed { idx, (pkg, ms) ->
                val r = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
                r.addView(tv(label(pkg), 14f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(dp(100), -2))
                val bar = LinearLayout(this@MainActivity)
                val pf = maxOf(ms / max, 0.04f)
                bar.addView(View(this@MainActivity).apply { background = rr(if (pkg in safeApps) C.accent else C.line, 4) }, LinearLayout.LayoutParams(0, dp(8), pf))
                bar.addView(View(this@MainActivity), LinearLayout.LayoutParams(0, dp(8), 1f - pf + 0.0001f))
                r.addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(tv(fmtMin(ms / 60_000), 13f, C.mute).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(56), -2))
                addView(r, LinearLayout.LayoutParams(-1, -2).apply { if (idx > 0) topMargin = dp(12) })
            }
        }
    }

    private fun label(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    private fun usageToday(): List<Pair<String, Long>> {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
        val m = HashMap<String, Long>()
        usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, System.currentTimeMillis())
            ?.forEach { m[it.packageName] = (m[it.packageName] ?: 0L) + it.totalTimeInForeground }
        return m.entries
            .filter { it.value >= 60_000 && it.key != packageName && packageManager.getLaunchIntentForPackage(it.key) != null }
            .sortedByDescending { it.value }.take(8).map { it.key to it.value }
    }

    // ---------- Settings (with merged Profiles) ----------
    private fun settingsTab() {
        add(tv("Settings", 28f, font = "sans-serif-medium"))

        heading("ACCOUNT", 20)
        card(8) {
            addView(tv("Signed in as ${Accounts.current(this@MainActivity)?.name ?: "you"}", 16f, C.ink, "sans-serif-medium"))
            addView(tv("Settings, safe apps and stats are saved to this profile, on this phone.", 12f, C.mute))
            cardDivider(this)
            accountRow(this, "Switch profile or log out") { Accounts.unlockedId = null; render(false) }
            cardDivider(this)
            accountRow(this, "Change PIN") { changePin() }
            cardDivider(this)
            accountRow(this, "Add another profile") { Accounts.unlockedId = null; creating = true; render(false) }
            cardDivider(this)
            accountRow(this, "Delete this profile") { deleteAccount() }
        }

        heading("SAFE APPS", 24)
        safeAppsCard(8)

        heading("PROFILES", 24)
        card(8) {
            val list = st.profiles()
            list.forEachIndexed { idx, pr ->
                if (idx > 0) cardDivider(this)
                val row = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    pressable()
                    setOnClickListener { editId = pr.id; render() }
                }
                val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                col.addView(tv(pr.name, 16f, C.ink, "sans-serif-medium"))
                val bits = mutableListOf(fmtMin(pr.minutes.toLong()))
                if (pr.cycleFocus > 0) bits.add("${pr.cycleFocus}/${pr.cycleBreak}m cycles")
                if (pr.schedOn) bits.add("${fmtT(pr.schedStart)}–${fmtT(pr.schedEnd)}")
                if (pr.sites.isNotEmpty()) bits.add("${pr.sites.size} sites")
                col.addView(tv(bits.joinToString(" · "), 13f, C.mute))
                row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(tv("Edit ›", 14f, C.accent, "sans-serif-medium"))
                addView(row)
            }
        }
        add(pill("+ New profile", false) {
            val opts = arrayOf("Focus", "Study (25 / 5 cycles)", "Sleep schedule")
            dlg().setTitle("New profile").setItems(opts) { _, w ->
                val id = UUID.randomUUID().toString().take(8)
                val np = when (w) {
                    0 -> Profile(id, "Focus", "focus", minutes = 60)
                    1 -> Profile(id, "Study", "study", minutes = 120, cycleFocus = 25, cycleBreak = 5)
                    else -> Profile(id, "Sleep", "sleep", schedOn = true, schedStart = 22 * 60, schedEnd = 7 * 60, schedDays = Profile.ALL_DAYS, minutes = 480)
                }
                st.saveAll(st.profiles() + np); editId = id; render()
            }.show()
        }, 10)

        heading("PROTECTION", 24)
        add(chuteRow(st) { render(false, true) }, 8)
        card(10) {
            switchRow("Lock Settings & uninstaller", "Prevents changing permissions or removing apps during a session.", st.strict, 0, this) { st.strict = it }
            cardDivider(this)
            switchRow("Keep screen on", "The focus screen stays awake for the whole session.", st.keepAwake, 0, this) { st.keepAwake = it }
            cardDivider(this)
            switchRow("Dim when idle", "Drops to near-black after 20 seconds to save battery.", st.dimIdle, 0, this) { st.dimIdle = it }
        }

        heading("PERMISSIONS", 24)
        card(8) {
            perm("Accessibility", "Enforces instant focus lock", accOn(), this) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            cardDivider(this)
            perm("Uninstall protection", "Blocks uninstalling OpenBlock", adminOn(), this) { requestAdmin() }
            cardDivider(this)
            perm("Usage access", "Needed for screen time stats", usageOn(), this) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            cardDivider(this)
            perm("Notification access", "Mutes non-safe app notifications", notifOn(), this) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            cardDivider(this)
            perm("Background running", "Keeps long locks alive", batteryOk(), this) { requestBattery() }
        }

        heading("APPEARANCE", 24)
        segmented(listOf("Black", "Light"), if (st.dark) 0 else 1, 8) { st.dark = it == 0; recreate() }

        add(tv("OpenBlock · free & open source (MIT) · offline", 12f, C.mute).apply { gravity = Gravity.CENTER }, 28)
    }

    private fun perm(name: String, why: String, on: Boolean, parent: LinearLayout, go: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(name, 15f, font = "sans-serif-medium")); col.addView(tv(why, 12f, C.mute))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (on) row.addView(tv("On", 14f, C.accent, "sans-serif-medium"))
        else row.addView(tv("Turn on", 14f, C.accent, "sans-serif-medium").apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = rr(C.accentSoft, 14)
            pressable()
            setOnClickListener { go() }
        })
        parent.addView(row)
    }

    // ---------- Profile Editor (inside Settings) ----------
    private fun editorTab() {
        val p = st.profiles().find { it.id == editId } ?: run { editId = null; settingsTab(); return }
        add(tv("‹ Settings", 14f, C.accent, "sans-serif-medium").apply {
            setPadding(0, 0, dp(16), dp(12)); setOnClickListener { editId = null; render() }
        })
        val name = EditText(this).apply {
            setText(p.name); setSingleLine(); textSize = 26f; setTextColor(C.ink); background = null
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(0, 0, 0, 0)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { p.name = s.toString().ifBlank { "Profile" }; st.save(p) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        add(name)
        add(tv("All apps stay blocked except your Safe apps.", 13f, C.mute), 4)

        heading("MINIMUM LOCK", 22)
        add(tv("The shortest this profile can lock your phone. Use 24 hours for a full-day lockdown.", 13f, C.mute), 4)
        val steps = listOf(0, 60, 180, 360, 720, 1440, 2880, 4320)
        val mi = steps.indexOfLast { it <= p.minLock }.coerceAtLeast(0)
        stepper("Minimum", if (p.minLock == 0) "Off" else fmtMin(p.minLock.toLong()),
            { p.minLock = steps[maxOf(0, mi - 1)]; st.save(p); render(false, true) },
            { p.minLock = steps[minOf(steps.size - 1, mi + 1)]; if (p.minutes < p.minLock) p.minutes = p.minLock; st.save(p); render(false, true) })

        divider()
        heading("STUDY CYCLES", 18)
        add(tv("Alternate focus and break stretches. Set to Off for a continuous lock.", 13f, C.mute), 4)
        stepper("Focus stretch", if (p.cycleFocus == 0) "Off" else "${p.cycleFocus} min",
            { p.cycleFocus = maxOf(0, p.cycleFocus - 5); if (p.cycleFocus == 0) p.cycleBreak = 0; st.save(p); render(false, true) },
            { p.cycleFocus += 5; if (p.cycleBreak == 0) p.cycleBreak = 5; st.save(p); render(false, true) })
        if (p.cycleFocus > 0) stepper("Break", "${p.cycleBreak} min",
            { p.cycleBreak = maxOf(5, p.cycleBreak - 5); st.save(p); render(false, true) },
            { p.cycleBreak += 5; st.save(p); render(false, true) })

        divider()
        heading("SCHEDULE", 18)
        switchRow("Auto-lock on schedule", "Repeats weekly without starting a timer", p.schedOn, 8) { p.schedOn = it; st.save(p) }
        val times = LinearLayout(this)
        times.addView(pill("From ${fmtT(p.schedStart)}", false) {
            TimePickerDialog(this, { _, hh, mm -> p.schedStart = hh * 60 + mm; st.save(p); render(false, true) }, p.schedStart / 60, p.schedStart % 60, true).show()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        times.addView(pill("Until ${fmtT(p.schedEnd)}", false) {
            TimePickerDialog(this, { _, hh, mm -> p.schedEnd = hh * 60 + mm; st.save(p); render(false, true) }, p.schedEnd / 60, p.schedEnd % 60, true).show()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        add(times, 12)
        val days = LinearLayout(this)
        listOf("S" to 1, "M" to 2, "T" to 3, "W" to 4, "T" to 5, "F" to 6, "S" to 7).forEach { (l, d) ->
            val on = d.toString() in p.schedDays
            val wrap = LinearLayout(this).apply { gravity = Gravity.CENTER }
            wrap.addView(tv(l, 14f, if (on) C.onAccent else C.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER; background = rr(if (on) C.accent else C.raised, 20)
                pressable(); setOnClickListener { p.schedDays = if (on) p.schedDays - d.toString() else p.schedDays + d.toString(); st.save(p); render(false, true) }
            }, LinearLayout.LayoutParams(dp(38), dp(38)))
            days.addView(wrap, LinearLayout.LayoutParams(0, -2, 1f))
        }
        add(days, 12)

        divider()
        heading("BROWSER FILTERS", 18)
        listSection("Blocked websites", "example.com", "Applies if a browser is in your Safe apps.", p.sites,
            { it.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/') }) { p.sites = it; st.save(p) }
        listSection("Blocked keywords", "word or phrase", "Blocks pages whose URL contains this text.", p.keywords, { it }) { p.keywords = it; st.save(p) }

        divider()
        switchRow("Mute notifications", "Hides notifications from non-safe apps while locked.", p.mute, 8) { p.mute = it; st.save(p) }

        if (st.profiles().size > 1) add(pill("Delete profile", false) {
            dlg().setTitle("Delete ${p.name}?").setPositiveButton("Delete") { _, _ ->
                st.saveAll(st.profiles().filter { it.id != p.id }); if (st.active == p.id) st.active = st.profiles().first().id
                editId = null; render()
            }.setNegativeButton("Keep", null).show()
        }, 26)
    }

    private fun listSection(title: String, hint: String, help: String, cur: Set<String>, norm: (String) -> String, save: (Set<String>) -> Unit) {
        add(tv(title, 15f, font = "sans-serif-medium"), 14)
        add(tv(help, 13f, C.mute), 2)
        val et = EditText(this).apply {
            this.hint = hint; setHintTextColor(C.mute); setTextColor(C.ink); setSingleLine(); inputType = InputType.TYPE_TEXT_VARIATION_URI
            textSize = 15f; background = rr(C.raised, 16); setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(et, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(pill("Add") {
            val v = norm(et.text.toString().trim().lowercase())
            if (v.isNotEmpty()) { save(cur + v); render(false, true) }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        add(row, 10)
        cur.sorted().forEach { s ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
            r.addView(tv(s, 15f), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv("Remove", 14f, C.accent).apply { setOnClickListener { save(cur - s); render(false, true) } })
            add(r, 2)
        }
    }
}
