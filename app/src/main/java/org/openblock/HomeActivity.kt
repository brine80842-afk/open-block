package org.openblock

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*

/** OpenBlock's home screen: clock, focus timer and safe-app slots. */
class HomeActivity : Activity() {
    private lateinit var st: Store
    private lateinit var root: LinearLayout
    private var dial: DialView? = null
    private val h = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            st.settle()
            if (!st.sessionActive()) { render(); return }
            updateDial(); h.postDelayed(this, 1000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        st = Store(this); C.apply(st.dark); setupBars()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(28)) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; overScrollMode = View.OVER_SCROLL_NEVER; addView(root) })
    }

    override fun onResume() { super.onResume(); st.settle(); render() }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); render() }
    override fun onPause() { h.removeCallbacks(ticker); super.onPause() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() {}

    private fun updateDial() {
        val d = dial ?: return
        if (st.sessionActive()) {
            val ph = st.phase(); val s = ph.leftMs / 1000
            d.frac = ph.frac
            d.big = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
            d.small = if (ph.focus) "focus" else "break"
        } else { d.frac = 0f; d.big = st.cur().minutes.toString(); d.small = "minutes" }
        d.invalidate()
    }

    private fun accOn() = (android.provider.Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "")
        .contains("$packageName/${BlockService::class.java.name}")

    private fun render() {
        h.removeCallbacks(ticker); root.removeAllViews(); dial = null
        val p = st.cur(); val active = st.sessionActive()

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextClock(this).apply {
            format12Hour = "EEE, d MMM"; format24Hour = "EEE, d MMM"; textSize = 14f; setTextColor(C.mute)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(tv("Control", 14f, C.accent, "sans-serif-medium").apply {
            setPadding(dp(12), dp(8), 0, dp(8)); setOnClickListener { startActivity(Intent(this@HomeActivity, MainActivity::class.java)) }
        })
        root.addView(top)
        root.addView(TextClock(this).apply {
            format12Hour = "h:mm"; format24Hour = "HH:mm"; textSize = 60f; setTextColor(C.ink)
            typeface = Typeface.create("monospace", Typeface.NORMAL)
        })

        if (active) {
            val d = DialView(this).also { dial = it }
            root.addView(d, LinearLayout.LayoutParams(dp(230), dp(230)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(18) })
            updateDial()
            root.addView(tv((st.profiles().find { it.id == st.sessionProfile }?.name ?: "Focus") + " is running", 14f, C.mute)
                .apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            root.addView(chuteRow(st) { render() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            h.postDelayed(ticker, 1000)
        } else {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = rr(C.raised, 20); setPadding(dp(18), dp(14), dp(18), dp(14)) }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setOnClickListener { pickProfile() } }
            col.addView(tv("Profile", 12f, C.mute)); col.addView(tv(p.name, 17f, C.ink, "sans-serif-medium"))
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            val dur = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setOnClickListener { askMinutes(p) } }
            dur.addView(tv("Time", 12f, C.mute).apply { gravity = Gravity.END })
            dur.addView(tv(fmtMin(p.minutes.toLong()), 17f, C.accent, "sans-serif-medium"))
            row.addView(dur)
            root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
            root.addView(pill("Start focus") {
                if (!accOn()) { toast("Turn on Accessibility first"); startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                else { st.startSession(p); render() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        root.addView(tv("Safe apps", 13f, C.mute).apply { setPadding(0, dp(28), 0, dp(8)) })
        val cols = 5
        val cell = (resources.displayMetrics.widthPixels - dp(40)) / cols
        val grid = GridLayout(this).apply { columnCount = cols }
        st.slots().forEachIndexed { i, pkg -> grid.addView(slotView(i, pkg, cell), GridLayout.LayoutParams().apply { width = cell; height = cell + dp(20) }) }
        if (st.slotCount < 20) grid.addView(addView(cell), GridLayout.LayoutParams().apply { width = cell; height = cell + dp(20) })
        root.addView(grid)

        root.addView(pill("All apps", false) {
            startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "drawer"))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
    }

    private fun slotView(i: Int, pkg: String, cell: Int): View {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; pressable() }
        val size = (cell * 0.66f).toInt()
        if (pkg.isEmpty()) {
            v.addView(tv("+", 22f, C.mute).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { setStroke(dp(1), C.line); cornerRadius = dp(16).toFloat() }
            }, LinearLayout.LayoutParams(size, size))
            v.setOnClickListener { startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "safe").putExtra("slot", i)) }
        } else {
            val icon = try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
            v.addView(ImageView(this).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(size, size))
            val label = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
            v.addView(tv(label, 11f, C.mute).apply { maxLines = 1; gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(cell, -2))
            v.setOnClickListener {
                val reason = st.blockReason(pkg, false)
                if (reason != null) toast("Blocked: $reason")
                else packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
            }
            v.setOnLongClickListener { slotMenu(i); true }
        }
        return v
    }

    private fun addView(cell: Int): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; pressable()
        addView(tv("+ slot", 12f, C.accent, "sans-serif-medium").apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams((cell * 0.66f).toInt(), (cell * 0.66f).toInt()))
        setOnClickListener { st.addSlot(); render() }
    }

    private fun slotMenu(i: Int) {
        val items = mutableListOf("Replace app", "Clear slot")
        if (st.slotCount > 5) items.add("Remove slot")
        dlg().setItems(items.toTypedArray()) { _, w ->
            when (items[w]) {
                "Replace app" -> startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "safe").putExtra("slot", i))
                "Clear slot" -> { st.setSlot(i, ""); render() }
                else -> { st.removeSlot(i); render() }
            }
        }.show()
    }

    private fun pickProfile() {
        val ps = st.profiles()
        dlg().setTitle("Profile").setItems(ps.map { it.name }.toTypedArray()) { _, w -> st.active = ps[w].id; render() }.show()
    }

    private fun askMinutes(p: Profile) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText(p.minutes.toString()); setSelectAllOnFocus(true)
            setTextColor(C.ink); textSize = 24f; typeface = Typeface.create("monospace", Typeface.NORMAL)
        }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(et) }
        dlg().setTitle("Focus time").setMessage("Any amount, in minutes. 90 is 1h 30m.").setView(box)
            .setPositiveButton("Set") { _, _ ->
                p.minutes = (et.text.toString().toIntOrNull() ?: p.minutes).coerceIn(1, 1440); st.save(p); render()
            }.setNegativeButton("Cancel", null).show()
    }
}
