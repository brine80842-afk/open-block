package org.openblock

import android.app.Activity
import android.app.AppOpsManager
import android.app.TimePickerDialog
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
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
    private var tab = 0
    private var editId: String? = null
    private var dial: DialView? = null
    private var wasLocked = false
    private var selD = 0
    private var selH = 0
    private var selM = 25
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
    private fun divider() = add(View(this).apply { setBackgroundColor(C.line) }, 24).also { it.layoutParams.height = dp(1) }
    private fun heading(t: String, top: Int = 28) = add(tv(t, 18f, font = "sans-serif-medium"), top)

    private fun switchRow(title: String, desc: String, on: Boolean, top: Int = 16, cb: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 16f, font = "sans-serif-medium"))
        if (desc.isNotEmpty()) col.addView(tv(desc, 13f, C.mute))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Switch(this).apply { isChecked = on; setOnCheckedChangeListener { _, c -> cb(c) } })
        add(row, top)
    }

    private fun stepper(title: String, value: String, minus: () -> Unit, plus: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(tv(title, 16f, font = "sans-serif-medium"), LinearLayout.LayoutParams(0, -2, 1f))
        fun btn(s: String, f: () -> Unit) = tv(s, 20f, C.accent, "sans-serif-medium").apply {
            gravity = Gravity.CENTER; background = rr(C.accentSoft, 20); pressable(); setOnClickListener { f() }
        }
        row.addView(btn("−", minus), LinearLayout.LayoutParams(dp(40), dp(40)))
        row.addView(tv(value, 15f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(84), -2))
        row.addView(btn("+", plus), LinearLayout.LayoutParams(dp(40), dp(40)))
        add(row, 14)
    }

    private fun segmented(items: List<String>, sel: Int, top: Int = 16, onSel: (Int) -> Unit) {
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

    override fun onResume() { super.onResume(); st.settle(); render(false, true) }
    override fun onPause() { h.removeCallbacks(ticker); super.onPause() }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (tab == 1 && editId != null) { editId = null; render() } else super.onBackPressed() }

    private fun render(anim: Boolean = true, keep: Boolean = false) {
        h.removeCallbacks(ticker)
        val y = scroll.scrollY
        content.removeAllViews(); dial = null
        wasLocked = st.lockedNow()
        content.setPadding(dp(24), dp(20), dp(24), if (tab == 0 && !st.sessionActive()) 0 else dp(28))
        when (tab) {
            0 -> focusTab()
            1 -> if (wasLocked) lockedTab("Profiles") else if (editId == null) profilesTab() else editorTab()
            2 -> statsTab()
            else -> if (wasLocked) lockedTab("Settings") else settingsTab()
        }
        buildNav()
        scroll.post { scroll.scrollTo(0, if (keep) y else 0) }
        if (anim) {
            content.alpha = 0f; content.translationY = dp(12).toFloat()
            content.animate().alpha(1f).translationY(0f).setDuration(170).start()
        }
        if (st.sessionActive()) h.postDelayed(ticker, 1000)
    }

    private fun buildNav() {
        nav.removeAllViews()
        listOf("Focus", "Profiles", "Stats", "Settings").forEachIndexed { i, name ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(View(this).apply { setBackgroundColor(if (i == tab) C.accent else 0) }, LinearLayout.LayoutParams(dp(28), dp(3)))
            col.addView(tv(name, 14f, if (i == tab) C.accent else C.mute, if (i == tab) "sans-serif-medium" else "sans-serif")
                .apply { setPadding(0, dp(14), 0, dp(16)) })
            col.setOnClickListener { if (tab != i) { tab = i; editId = null; render() } }
            nav.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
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
        b.addView(tv(title, 16f, font = "sans-serif-medium")); b.addView(tv(body, 13f, C.mute))
        add(pill(btn, true, go), 12, b)
        add(b, 16)
    }

    private fun lockedTab(title: String) {
        add(tv(title, 28f, font = "sans-serif-medium"))
        add(tv("Locked until your focus stretch ends. Only the parachute can end it early.", 14f, C.mute), 4)
        add(chuteRow(st) { render(false) }, 20)
    }

    private fun focusTab() {
        val p = st.cur()
        if (st.sessionActive()) {
            add(tv("Locked in", 28f, font = "sans-serif-medium"))
            add(tv("All other apps are blocked. Your focus screen stays locked until the timer ends.", 14f, C.mute), 4)
            val d = DialView(this).also { dial = it }
            content.addView(d, LinearLayout.LayoutParams(dp(270), dp(270)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(20) })
            updateDial()
            add(pill("Open focus screen") { startActivity(Intent(this, HomeActivity::class.java)) }, 20)
            add(chuteRow(st) { render(false) }, 14)
            return
        }
        add(tv("Lock your phone", 28f, font = "sans-serif-medium"))
        if (!accOn()) banner("Blocking is off", "Turn on OpenBlock in Accessibility so it can instantly lock apps.", "Turn on") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this)
        st.profiles().forEach { pr ->
            val sel = pr.id == p.id
            row.addView(tv(pr.name, 14f, if (sel) C.onAccent else C.ink, "sans-serif-medium").apply {
                setPadding(dp(16), dp(10), dp(16), dp(10)); background = rr(if (sel) C.accent else C.raised, 20)
                pressable(); setOnClickListener { st.active = pr.id; render(false) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        hs.addView(row); add(hs, 14)

        val m = p.minutes.coerceIn(1, 21600)
        selD = m / 1440; selH = (m % 1440) / 60; selM = m % 60
        val size = minOf(resources.displayMetrics.widthPixels - dp(64), dp(280))
        val cd = ConcentricDial(this).also { it.hours = selH; it.minutes = selM; it.days = selD; it.locked = selD >= 15 }
        content.addView(cd, LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(14) })

        val safeCount = st.safe().size
        add(pill("Safe apps ($safeCount allowed)", false) {
            startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "safe_multi"))
        }, 14)

        val start = pill("") { }
        val wheel = DayWheelView(this)
        fun sync() {
            if (selD >= 15) { selH = 0; selM = 0 }
            cd.hours = selH; cd.minutes = selM; cd.days = selD; cd.locked = selD >= 15; cd.invalidate()
            val t = selD * 1440 + selH * 60 + selM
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
                else -> { st.startSession(p); startActivity(Intent(this, HomeActivity::class.java)); render(false) }
            }
        }
        sync()
        add(start, 10)
        if (p.cycleFocus > 0) add(tv("Study cycles: ${p.cycleFocus} min focus, ${p.cycleBreak} min break", 13f, C.mute).apply { gravity = Gravity.CENTER }, 8)

        content.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        content.addView(wheel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); marginStart = -dp(24); marginEnd = -dp(24) })
    }

    // ---------- Profiles ----------
    private fun profilesTab() {
        add(tv("Profiles", 28f, font = "sans-serif-medium"))
        add(tv("Each profile has its own blocklist, schedule and limits.", 14f, C.mute), 4)
        st.profiles().forEach { pr ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rr(C.raised, 18); setPadding(dp(18), dp(16), dp(18), dp(16)); pressable() }
            row.addView(tv(pr.name, 17f, font = "sans-serif-medium"))
            val bits = mutableListOf(if (pr.lockAll) "all apps blocked except safe (${st.safe().size})" else "${pr.apps.size} apps")
            if (pr.sites.isNotEmpty()) bits.add("${pr.sites.size} sites")
            if (pr.cycleFocus > 0) bits.add("${pr.cycleFocus}/${pr.cycleBreak} cycles")
            if (pr.schedOn) bits.add("${fmtT(pr.schedStart)} to ${fmtT(pr.schedEnd)}")
            row.addView(tv(bits.joinToString(", "), 13f, C.mute))
            row.setOnClickListener { editId = pr.id; render() }
            add(row, 12)
        }
        add(pill("New profile") {
            val opts = arrayOf("Focus (safe apps only)", "Study (25 / 5 cycles)", "Sleep schedule", "Blank (safe apps only)")
            dlg().setTitle("Start from").setItems(opts) { _, w ->
                val id = UUID.randomUUID().toString().take(8)
                val np = when (w) {
                    0 -> Profile(id, "Focus", "focus", lockAll = true)
                    1 -> Profile(id, "Study", "study", lockAll = true, apps = Profile.SOCIAL, minutes = 120, cycleFocus = 25, cycleBreak = 5)
                    2 -> Profile(id, "Sleep", "sleep", lockAll = true, schedOn = true, schedStart = 22 * 60, schedEnd = 7 * 60, schedDays = Profile.ALL_DAYS)
                    else -> Profile(id, "Profile", "custom", lockAll = true)
                }
                st.saveAll(st.profiles() + np); editId = id; render()
            }.show()
        }, 20)
    }

    private fun editorTab() {
        val p = st.profiles().find { it.id == editId } ?: run { editId = null; profilesTab(); return }
        add(tv("‹ Profiles", 14f, C.accent, "sans-serif-medium").apply {
            setPadding(0, 0, dp(16), dp(12)); setOnClickListener { editId = null; render() }
        })
        val name = EditText(this).apply {
            setText(p.name); setSingleLine(); textSize = 24f; setTextColor(C.ink); background = null
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(0, 0, 0, 0)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { p.name = s.toString().ifBlank { "Profile" }; st.save(p) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        add(name)

        heading("What gets blocked", 20)
        switchRow("Only safe apps work", "All other apps are blocked during a lock. Tap Safe apps below to choose which ones stay open.", p.lockAll, 8) {
            p.lockAll = it; st.save(p)
        }
        add(pill("Safe apps (${st.safe().size} allowed)", false) {
            startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "safe_multi"))
        }, 12)
        add(pill("Choose blocked apps (${p.apps.size})", false) {
            startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "apps").putExtra("profile", p.id))
        }, 10)
        add(tv("These also use this profile's time and open limits.", 13f, C.mute), 6)
        listSection("Websites", "example.com", "Subdomains match too.", p.sites, { it.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/') }) { p.sites = it; st.save(p) }
        listSection("Keywords", "a word or phrase", "Blocks browser pages whose address contains it.", p.keywords, { it }) { p.keywords = it; st.save(p) }

        divider()
        heading("Study cycles", 20)
        add(tv("Focus and break in turns during a session. Blocks apply only in focus stretches. 0 turns this off.", 13f, C.mute), 2)
        stepper("Focus stretch", if (p.cycleFocus == 0) "Off" else "${p.cycleFocus} min",
            { p.cycleFocus = maxOf(0, p.cycleFocus - 5); if (p.cycleFocus == 0) p.cycleBreak = 0; st.save(p); render(false, true) },
            { p.cycleFocus += 5; if (p.cycleBreak == 0) p.cycleBreak = 5; st.save(p); render(false, true) })
        if (p.cycleFocus > 0) stepper("Break", "${p.cycleBreak} min",
            { p.cycleBreak = maxOf(5, p.cycleBreak - 5); st.save(p); render(false, true) },
            { p.cycleBreak += 5; st.save(p); render(false, true) })

        divider()
        heading("Schedule", 20)
        switchRow("Block on a schedule", "Repeats every week, no timer needed", p.schedOn, 8) { p.schedOn = it; st.save(p) }
        val times = LinearLayout(this)
        times.addView(pill("From ${fmtT(p.schedStart)}", false) {
            TimePickerDialog(this, { _, hh, mm -> p.schedStart = hh * 60 + mm; st.save(p); render(false, true) }, p.schedStart / 60, p.schedStart % 60, true).show()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        times.addView(pill("Until ${fmtT(p.schedEnd)}", false) {
            TimePickerDialog(this, { _, hh, mm -> p.schedEnd = hh * 60 + mm; st.save(p); render(false, true) }, p.schedEnd / 60, p.schedEnd % 60, true).show()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        add(times, 14)
        val days = LinearLayout(this)
        listOf("S" to 1, "M" to 2, "T" to 3, "W" to 4, "T" to 5, "F" to 6, "S" to 7).forEach { (l, d) ->
            val on = d.toString() in p.schedDays
            val wrap = LinearLayout(this).apply { gravity = Gravity.CENTER }
            wrap.addView(tv(l, 14f, if (on) C.onAccent else C.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER; background = rr(if (on) C.accent else C.raised, 20)
                pressable(); setOnClickListener { p.schedDays = if (on) p.schedDays - d.toString() else p.schedDays + d.toString(); st.save(p); render(false, true) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            days.addView(wrap, LinearLayout.LayoutParams(0, -2, 1f))
        }
        add(days, 14)

        divider()
        heading("Limits", 20)
        add(tv("Apply to this profile's blocked apps, even outside sessions.", 13f, C.mute), 2)
        stepper("Time per day", if (p.limitMin == 0) "Off" else fmtMin(p.limitMin.toLong()),
            { p.limitMin = maxOf(0, p.limitMin - 15); st.save(p); render(false, true) }, { p.limitMin += 15; st.save(p); render(false, true) })
        stepper("Opens per day", if (p.launchLimit == 0) "Off" else "${p.launchLimit} opens",
            { p.launchLimit = maxOf(0, p.launchLimit - 1); st.save(p); render(false, true) }, { p.launchLimit += 1; st.save(p); render(false, true) })

        divider()
        switchRow("Mute notifications", "Hides notifications from blocked apps while blocking.", p.mute, 8) { p.mute = it; st.save(p) }

        if (st.profiles().size > 1) add(pill("Delete profile", false) {
            dlg().setTitle("Delete ${p.name}?").setPositiveButton("Delete") { _, _ ->
                st.saveAll(st.profiles().filter { it.id != p.id }); if (st.active == p.id) st.active = st.profiles().first().id
                editId = null; render()
            }.setNegativeButton("Keep", null).show()
        }, 28)
    }

    private fun listSection(title: String, hint: String, help: String, cur: Set<String>, norm: (String) -> String, save: (Set<String>) -> Unit) {
        heading(title, 24)
        add(tv(help, 13f, C.mute), 2)
        val et = EditText(this).apply {
            this.hint = hint; setHintTextColor(C.mute); setTextColor(C.ink); setSingleLine(); inputType = InputType.TYPE_TEXT_VARIATION_URI
            textSize = 15f; background = rr(C.raised, 16); setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(et, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(pill("Add") {
            val v = norm(et.text.toString().trim().lowercase())
            if (v.isNotEmpty()) { save(cur + v); render(false, true) }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        add(row, 10)
        cur.sorted().forEach { s ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)) }
            r.addView(tv(s, 16f), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv("Remove", 14f, C.accent).apply { setOnClickListener { save(cur - s); render(false, true) } })
            add(r, 2)
        }
    }

    // ---------- Stats ----------
    private fun statsTab() {
        add(tv("Your progress", 28f, font = "sans-serif-medium"))
        add(tv("Today, on this phone. Nothing leaves it.", 14f, C.mute), 4)
        val row = LinearLayout(this)
        fun stat(v: String, l: String) {
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            c.addView(tv(v, 30f, font = "sans-serif-light")); c.addView(tv(l, 13f, C.mute))
            row.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        }
        stat(fmtMin(st.focusToday().toLong()), "focused"); stat(st.blocksToday().toString(), "blocks"); stat("${st.streak()} d", "streak")
        add(row, 24)
        divider()
        heading("Screen time today", 20)
        if (!usageOn()) {
            add(tv("Allow usage access to see which apps take your time.", 14f, C.mute), 8)
            add(pill("Allow usage access") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, 14)
            return
        }
        val data = usageToday()
        if (data.isEmpty()) { add(tv("No app usage recorded yet today.", 14f, C.mute), 8); return }
        add(tv("Accent bars are apps on a blocklist.", 13f, C.mute), 2)
        val max = data.first().second.toFloat()
        val blocked = st.profiles().flatMap { it.apps }.toSet()
        data.forEach { (pkg, ms) ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            r.addView(tv(label(pkg), 14f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(dp(104), -2))
            val bar = LinearLayout(this)
            val pf = maxOf(ms / max, 0.04f)
            bar.addView(View(this).apply { background = rr(if (pkg in blocked) C.accent else C.line, 4) }, LinearLayout.LayoutParams(0, dp(10), pf))
            bar.addView(View(this), LinearLayout.LayoutParams(0, dp(10), 1f - pf + 0.0001f))
            r.addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv(fmtMin(ms / 60_000), 13f, C.mute).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(60), -2))
            add(r, 14)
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

    // ---------- Settings ----------
    private fun settingsTab() {
        add(tv("Settings", 28f, font = "sans-serif-medium"))
        heading("Appearance", 24)
        segmented(listOf("Black", "Light"), if (st.dark) 0 else 1, 12) { st.dark = it == 0; recreate() }

        divider()
        heading("Focus screen", 20)
        add(tv("While a session runs, OpenBlock locks the screen over Home, Recents, and all non-safe apps immediately. When the timer ends or you pull the parachute, your phone returns to normal.", 13f, C.mute), 4)

        divider()
        heading("Parachute", 20)
        add(tv("Sessions can't be ended early any other way. You get one parachute per day. Unused ones don't stack, so tomorrow you still only get one.", 13f, C.mute), 4)
        add(chuteRow(st) { render(false, true) }, 12)
        switchRow("Lock Settings during sessions", "Keeps Settings and uninstallers closed while a session runs.", st.strict, 18) { st.strict = it }

        divider()
        heading("Permissions", 20)
        perm("Accessibility", "Enforces instant focus lock over apps", accOn()) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        perm("Uninstall protection", "Blocks uninstalling OpenBlock (Device Admin)", adminOn()) { requestAdmin() }
        perm("Usage access", "Needed for time limits and stats", usageOn()) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        perm("Notification access", "Needed to mute notifications", notifOn()) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

        add(tv("OpenBlock is free and open source (MIT). No ads, no tracking, no internet permission.", 12f, C.mute), 32)
    }

    private fun perm(name: String, why: String, on: Boolean, go: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(name, 16f, font = "sans-serif-medium")); col.addView(tv(why, 13f, C.mute))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (on) row.addView(tv("On", 14f, C.accent, "sans-serif-medium")) else row.addView(pill("Turn on", false, go))
        add(row, 14)
    }
}
