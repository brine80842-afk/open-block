package org.openblock

import android.app.Activity
import android.app.AppOpsManager
import android.app.TimePickerDialog
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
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

class MainActivity : Activity() {
    private lateinit var st: Store
    private lateinit var content: LinearLayout
    private lateinit var nav: LinearLayout
    private lateinit var scroll: ScrollView
    private var tab = 0
    private var sub = 0
    private var selMin = 25
    private var dial: DialView? = null
    private var allApps: List<AppRow>? = null
    private val h = Handler(Looper.getMainLooper())

    private data class AppRow(val pkg: String, val label: String, val icon: Drawable)

    private val ticker = object : Runnable {
        override fun run() {
            st.settle()
            if (!st.sessionActive()) { render(); return }
            updateDial(); h.postDelayed(this, 1000)
        }
    }

    // ---------- helpers ----------
    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()
    private fun rr(c: Int, r: Int = 14) = GradientDrawable().apply { setColor(c); cornerRadius = r.dp().toFloat() }
    private fun tv(t: String, size: Float = 15f, color: Int = C.ink, font: String = "sans-serif") =
        TextView(this).apply { text = t; textSize = size; setTextColor(color); typeface = Typeface.create(font, Typeface.NORMAL) }

    private fun <T : View> add(v: T, top: Int = 0, parent: LinearLayout = content): T {
        parent.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = top.dp() }); return v
    }

    private fun pill(t: String, filled: Boolean = true, onClick: () -> Unit) =
        tv(t, 15f, if (filled) Color.WHITE else C.teal, "sans-serif-medium").apply {
            gravity = Gravity.CENTER; setPadding(22.dp(), 14.dp(), 22.dp(), 14.dp())
            background = rr(if (filled) C.teal else C.tealSoft, 28); setOnClickListener { onClick() }
        }

    private fun divider() = add(View(this).apply { setBackgroundColor(C.line) }, 24).also { it.layoutParams.height = 1.dp() }
    private fun heading(t: String, top: Int = 28) = add(tv(t, 18f, font = "sans-serif-medium"), top)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun fmtMin(m: Long) = if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
    private fun fmtT(m: Int) = "%02d:%02d".format(m / 60, m % 60)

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
        row.addView(tv("−", 20f, C.teal, "sans-serif-medium").apply {
            gravity = Gravity.CENTER; background = rr(C.tealSoft, 20); setOnClickListener { minus() }
        }, LinearLayout.LayoutParams(40.dp(), 40.dp()))
        row.addView(tv(value, 15f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(84.dp(), -2))
        row.addView(tv("+", 20f, C.teal, "sans-serif-medium").apply {
            gravity = Gravity.CENTER; background = rr(C.tealSoft, 20); setOnClickListener { plus() }
        }, LinearLayout.LayoutParams(40.dp(), 40.dp()))
        add(row, 14)
    }

    // ---------- permissions ----------
    private fun accOn() = (Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "")
        .contains("$packageName/${BlockService::class.java.name}")
    private fun notifOn() = (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "")
        .contains(packageName)
    private fun usageOn(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    }

    // ---------- lifecycle ----------
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        st = Store(this)
        window.statusBarColor = C.bg; window.navigationBarColor = C.surface
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg); fitsSystemWindows = true }
        scroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp(), 20.dp(), 24.dp(), 28.dp()) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        nav = LinearLayout(this).apply { setBackgroundColor(C.surface) }
        root.addView(nav, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); st.settle(); render() }
    override fun onPause() { h.removeCallbacks(ticker); super.onPause() }

    private fun render(keepScroll: Boolean = false) {
        h.removeCallbacks(ticker)
        val y = scroll.scrollY
        content.removeAllViews(); dial = null
        when (tab) { 0 -> focusTab(); 1 -> blockTab(); 2 -> rulesTab(); else -> statsTab() }
        buildNav()
        scroll.post { scroll.scrollTo(0, if (keepScroll) y else 0) }
        if (tab == 0 && st.sessionActive()) h.postDelayed(ticker, 1000)
    }

    private fun buildNav() {
        nav.removeAllViews()
        listOf("Focus", "Blocklist", "Rules", "Stats").forEachIndexed { i, name ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(View(this).apply { setBackgroundColor(if (i == tab) C.teal else Color.TRANSPARENT) },
                LinearLayout.LayoutParams(28.dp(), 3.dp()))
            col.addView(tv(name, 14f, if (i == tab) C.teal else C.mute, if (i == tab) "sans-serif-medium" else "sans-serif")
                .apply { setPadding(0, 14.dp(), 0, 16.dp()) })
            col.setOnClickListener { if (tab != i) { tab = i; render() } }
            nav.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    // ---------- Focus ----------
    private fun updateDial() {
        val d = dial ?: return
        if (st.sessionActive()) {
            val left = st.sessionEnd - System.currentTimeMillis()
            val s = left / 1000
            d.frac = 1f - left.toFloat() / (st.sessionEnd - st.sessionStart)
            d.big = "%02d:%02d".format(s / 60, s % 60); d.small = "remaining"
        } else { d.frac = 0f; d.big = selMin.toString(); d.small = "minutes" }
        d.invalidate()
    }

    private fun focusTab() {
        val active = st.sessionActive()
        add(tv(if (active) "Deep focus" else "Ready to focus?", 28f, font = "sans-serif-medium"))
        add(tv(if (active) "Blocked apps stay closed until the timer ends."
        else "Pick a length and start. Your blocklist takes over.", 14f, C.mute), 4)

        if (!accOn()) {
            val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rr(C.warn, 16); setPadding(18.dp(), 16.dp(), 18.dp(), 16.dp()) }
            b.addView(tv("Blocking is off", 16f, font = "sans-serif-medium"))
            b.addView(tv("Turn on OpenBlock in Accessibility so it can close blocked apps.", 13f, C.mute))
            add(pill("Turn on") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, 12, b)
            add(b, 20)
        }

        val d = DialView(this).also { dial = it }
        content.addView(d, LinearLayout.LayoutParams(270.dp(), 270.dp()).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = 24.dp() })
        updateDial()

        if (!active) {
            val row = LinearLayout(this)
            listOf(15, 25, 45, 60, 90).forEach { m ->
                val sel = m == selMin
                row.addView(tv("$m", 16f, if (sel) Color.WHITE else C.ink, "sans-serif-medium").apply {
                    gravity = Gravity.CENTER; setPadding(0, 12.dp(), 0, 12.dp())
                    background = rr(if (sel) C.ink else C.surface, 22); setOnClickListener { selMin = m; render() }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 8.dp() })
            }
            add(row, 24)
            add(pill("Start $selMin-minute focus") {
                if (!accOn()) toast("Turn on Accessibility first") else { st.startSession(selMin); render() }
            }, 20)
        } else {
            add(pill("End session", false) {
                if (st.strict) toast("Strict mode is on. Stay with it until the timer ends.")
                else { st.endSession(); render() }
            }, 28)
        }

        val n = st.apps.size; val s = st.sites.size + st.keywords.size
        val t = tv("$n apps and $s sites or keywords on your blocklist. Edit blocklist", 13f, C.teal)
        t.setOnClickListener { tab = 1; render() }
        add(t, 20)
    }

    // ---------- Blocklist ----------
    private fun loadApps(): List<AppRow> {
        allApps?.let { return it }
        val pm = packageManager
        val r = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .map { AppRow(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
            .filter { it.pkg != packageName }.distinctBy { it.pkg }
        allApps = r; return r
    }

    private fun blockTab() {
        add(tv("Blocklist", 28f, font = "sans-serif-medium"))
        add(tv("Everything here closes during a session or schedule.", 14f, C.mute), 4)
        val seg = LinearLayout(this).apply { background = rr(C.line, 22); setPadding(4.dp(), 4.dp(), 4.dp(), 4.dp()) }
        listOf("Apps", "Websites", "Keywords").forEachIndexed { i, n ->
            seg.addView(tv(n, 14f, C.ink, if (i == sub) "sans-serif-medium" else "sans-serif").apply {
                gravity = Gravity.CENTER; setPadding(0, 10.dp(), 0, 10.dp())
                if (i == sub) background = rr(C.surface, 18)
                setOnClickListener { sub = i; render() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        add(seg, 20)
        when (sub) {
            0 -> appsSection()
            1 -> listSection("example.com", "Add websites like youtube.com. Subdomains match too.", st.sites,
                { it.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/') }) { st.sites = it }
            else -> listSection("a word or phrase", "Blocks browser pages whose address contains the word.", st.keywords, { it }) { st.keywords = it }
        }
    }

    private fun appsSection() {
        val search = EditText(this).apply {
            hint = "Search apps"; setSingleLine(); textSize = 15f; background = rr(C.surface, 16)
            setPadding(18.dp(), 14.dp(), 18.dp(), 14.dp())
        }
        add(search, 16)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        add(list, 8)
        fun fill(q: String) {
            list.removeAllViews()
            loadApps().filter { it.label.contains(q, true) }
                .sortedWith(compareBy({ it.pkg !in st.apps }, { it.label.lowercase() }))
                .forEach { a ->
                    val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 8.dp(), 0, 8.dp()) }
                    row.addView(ImageView(this).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(40.dp(), 40.dp()))
                    row.addView(tv(a.label, 16f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(16.dp(), 0, 8.dp(), 0) },
                        LinearLayout.LayoutParams(0, -2, 1f))
                    val sw = Switch(this).apply {
                        isChecked = a.pkg in st.apps
                        setOnCheckedChangeListener { _, c -> st.apps = if (c) st.apps + a.pkg else st.apps - a.pkg }
                    }
                    row.addView(sw); row.setOnClickListener { sw.toggle() }
                    list.addView(row)
                }
        }
        fill("")
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { fill(s.toString().trim()) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }

    private fun listSection(hint: String, help: String, cur: Set<String>, norm: (String) -> String, save: (Set<String>) -> Unit) {
        add(tv(help, 13f, C.mute), 16)
        val et = EditText(this).apply {
            this.hint = hint; setSingleLine(); inputType = InputType.TYPE_TEXT_VARIATION_URI
            textSize = 15f; background = rr(C.surface, 16); setPadding(18.dp(), 14.dp(), 18.dp(), 14.dp())
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(et, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(pill("Add") {
            val v = norm(et.text.toString().trim().lowercase())
            if (v.isNotEmpty()) { save(cur + v); render(true) }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = 10.dp() })
        add(row, 12)
        if (cur.isEmpty()) add(tv("Nothing here yet.", 14f, C.mute), 24)
        cur.sorted().forEach { s ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12.dp(), 0, 12.dp()) }
            r.addView(tv(s, 16f), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv("Remove", 14f, C.teal).apply { setOnClickListener { save(cur - s); render(true) } })
            add(r, 4)
        }
    }

    // ---------- Rules ----------
    private fun rulesTab() {
        add(tv("Rules", 28f, font = "sans-serif-medium"))
        add(tv("When and how blocking applies.", 14f, C.mute), 4)

        heading("Schedule")
        switchRow("Block on a schedule", "Repeats every week", st.schedOn) { st.schedOn = it }
        val times = LinearLayout(this)
        times.addView(pill("From ${fmtT(st.schedStart)}", false) {
            TimePickerDialog(this, { _, hh, mm -> st.schedStart = hh * 60 + mm; render(true) }, st.schedStart / 60, st.schedStart % 60, true).show()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 8.dp() })
        times.addView(pill("Until ${fmtT(st.schedEnd)}", false) {
            TimePickerDialog(this, { _, hh, mm -> st.schedEnd = hh * 60 + mm; render(true) }, st.schedEnd / 60, st.schedEnd % 60, true).show()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        add(times, 14)
        val days = LinearLayout(this)
        listOf("S" to 1, "M" to 2, "T" to 3, "W" to 4, "T" to 5, "F" to 6, "S" to 7).forEach { (l, d) ->
            val on = d.toString() in st.schedDays
            val wrap = LinearLayout(this).apply { gravity = Gravity.CENTER }
            wrap.addView(tv(l, 14f, if (on) Color.WHITE else C.ink, "sans-serif-medium").apply {
                gravity = Gravity.CENTER; background = rr(if (on) C.teal else C.surface, 20)
                setOnClickListener { st.schedDays = if (on) st.schedDays - d.toString() else st.schedDays + d.toString(); render(true) }
            }, LinearLayout.LayoutParams(40.dp(), 40.dp()))
            days.addView(wrap, LinearLayout.LayoutParams(0, -2, 1f))
        }
        add(days, 14)

        divider()
        heading("Limits", 20)
        add(tv("Applies to every app on your blocklist, even outside sessions.", 13f, C.mute), 2)
        stepper("Time per day", if (st.limitMin == 0) "Off" else fmtMin(st.limitMin.toLong()),
            { st.limitMin = maxOf(0, st.limitMin - 15); render(true) }, { st.limitMin += 15; render(true) })
        stepper("Opens per day", if (st.launchLimit == 0) "Off" else "${st.launchLimit} opens",
            { st.launchLimit = maxOf(0, st.launchLimit - 1); render(true) }, { st.launchLimit += 1; render(true) })

        divider()
        heading("Discipline", 20)
        switchRow("Strict mode", "No ending sessions early. Settings stays closed during a session.", st.strict) { st.strict = it }
        switchRow("Mute notifications", "Hides notifications from blocked apps while blocking.", st.muteNotifs) { st.muteNotifs = it }

        divider()
        heading("Permissions", 20)
        perm("Accessibility", "Closes blocked apps and sites", accOn()) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        perm("Usage access", "Needed for time limits and stats", usageOn()) { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        perm("Notification access", "Needed to mute notifications", notifOn()) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }

    private fun perm(name: String, why: String, on: Boolean, go: () -> Unit) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(name, 16f, font = "sans-serif-medium")); col.addView(tv(why, 13f, C.mute))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (on) row.addView(tv("On", 14f, C.teal, "sans-serif-medium")) else row.addView(pill("Turn on", false, go))
        add(row, 14)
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
        stat(fmtMin(st.focusToday().toLong()), "focused")
        stat(st.blocksToday().toString(), "blocks")
        stat("${st.streak()} d", "streak")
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
        add(tv("Teal bars are apps on your blocklist.", 13f, C.mute), 2)
        val max = data.first().second.toFloat()
        data.forEach { (pkg, ms) ->
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            r.addView(tv(label(pkg), 14f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(104.dp(), -2))
            val bar = LinearLayout(this)
            val p = maxOf(ms / max, 0.04f)
            bar.addView(View(this).apply { background = rr(if (pkg in st.apps) C.teal else 0xFFB8C2CE.toInt(), 4) }, LinearLayout.LayoutParams(0, 10.dp(), p))
            bar.addView(View(this), LinearLayout.LayoutParams(0, 10.dp(), 1f - p + 0.0001f))
            r.addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv(fmtMin(ms / 60_000), 13f, C.mute).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(60.dp(), -2))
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
}
