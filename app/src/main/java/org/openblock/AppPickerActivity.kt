package org.openblock

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.util.concurrent.Executors

object AppCache {
    class App(val pkg: String, val label: String, val icon: Drawable)
    @Volatile var apps: List<App> = emptyList()
    private val ex = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Shows the cached list at once, then refreshes it off the main thread. */
    fun load(ctx: Activity, done: (List<App>) -> Unit) {
        if (apps.isNotEmpty()) done(apps)
        val app = ctx.applicationContext
        ex.execute {
            val pm = app.packageManager
            val r = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { App(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
                .filter { it.pkg != app.packageName }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
            apps = r
            main.post { if (!ctx.isDestroyed) done(r) }
        }
    }
}

/**
 * modes:
 * - "safe_multi": multi-select safe apps allowed while locked
 * - "safe": fill a single home slot
 * - "drawer": launch an app
 */
class AppPickerActivity : Activity() {
    private class Row(val root: View, val icon: ImageView, val label: TextView, val sw: Switch)

    private lateinit var st: Store
    private var mode = "safe_multi"
    private var slot = 0
    private var all: List<AppCache.App> = emptyList()
    private var shown: List<AppCache.App> = emptyList()
    private var initial: Set<String> = emptySet()
    private var query = ""
    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, cv: View?, parent: ViewGroup): View {
            val row = (cv?.tag as? Row) ?: makeRow().also { it.root.tag = it }
            val a = shown[i]
            row.icon.setImageDrawable(a.icon); row.label.text = a.label
            if (mode == "safe_multi") {
                row.sw.visibility = View.VISIBLE
                row.sw.setOnCheckedChangeListener(null)
                row.sw.isChecked = a.pkg in st.safe()
                row.sw.setOnCheckedChangeListener { _, c ->
                    st.toggleSafeApp(a.pkg, c)
                }
            } else {
                row.sw.visibility = View.GONE
            }
            row.root.setOnClickListener { onTap(a, row) }
            return row.root
        }
    }

    private fun makeRow(): Row {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(10)) }
        val icon = ImageView(this)
        r.addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)))
        val label = tv("", 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(16), 0, dp(8), 0) }
        r.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        val sw = Switch(this).apply { isClickable = false; isFocusable = false }
        r.addView(sw)
        return Row(r, icon, label, sw)
    }

    private fun onTap(a: AppCache.App, row: Row) {
        when (mode) {
            "safe_multi" -> row.sw.toggle()
            "safe" -> { st.setSlot(slot, a.pkg); finish() }
            else -> {
                val reason = st.blockReason(a.pkg, false)
                if (reason != null) toast("Blocked: $reason")
                else packageManager.getLaunchIntentForPackage(a.pkg)?.let { startActivity(it); finish() }
            }
        }
    }

    private fun refilter() {
        val base = if (mode == "safe" || mode == "safe_multi") {
            all.filter { !st.isStrictPkg(it.pkg) }
        } else {
            all
        }
        val f = base.filter { it.label.contains(query, true) }
        shown = if (mode == "safe_multi") {
            f.sortedWith(compareBy({ it.pkg !in initial }, { it.label.lowercase() }))
        } else {
            f
        }
        adapter.notifyDataSetChanged()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        st = Store(this); C.apply(st.dark); setupBars()
        mode = intent.getStringExtra("mode") ?: "safe_multi"
        slot = intent.getIntExtra("slot", 0)
        if (mode != "drawer" && st.lockedNow()) { toast("Locked during your session"); finish(); return }
        initial = st.safe()

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24), dp(16), dp(24), dp(8)) }
        head.addView(tv(when (mode) {
            "safe" -> "Choose a safe app"
            "drawer" -> "All apps"
            else -> "Safe apps"
        }, 26f, C.ink, "sans-serif-medium"),
            LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(tv(if (mode == "safe_multi") "Done" else "Close", 15f, C.accent, "sans-serif-medium").apply {
            setPadding(dp(8), dp(8), 0, dp(8)); setOnClickListener { finish() }
        })
        root.addView(head)
        if (mode == "safe_multi") {
            root.addView(tv("Everything else stays blocked during a session. Settings and uninstallers stay locked.", 13f, C.mute).apply {
                setPadding(dp(24), 0, dp(24), dp(6))
            })
        }
        val search = android.widget.EditText(this).apply {
            hint = "Search apps"; setHintTextColor(C.mute); setTextColor(C.ink); setSingleLine(); textSize = 15f
            background = rr(C.raised, 16); setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(24), dp(8), dp(24), dp(8)) })
        val list = ListView(this).apply {
            divider = null; setSelector(android.R.color.transparent); isFastScrollEnabled = true; adapter = this@AppPickerActivity.adapter
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { query = s.toString().trim(); refilter() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        AppCache.load(this) { all = it; refilter() }
    }
}
