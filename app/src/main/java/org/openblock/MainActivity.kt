package org.openblock

import android.app.Activity
import android.app.AppOpsManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var root: LinearLayout

    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16.dp(), 16.dp(), 16.dp(), 32.dp()) }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() { super.onResume(); build() }

    private fun title(t: String) = TextView(this).apply {
        text = t; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, 24.dp(), 0, 8.dp())
    }
    private fun note(t: String) = TextView(this).apply { text = t; textSize = 13f }
    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }

    private fun accessibilityOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains("$packageName/${BlockService::class.java.name}")
    }
    private fun usageOn(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    }

    private fun build() {
        root.removeAllViews()
        root.addView(TextView(this).apply { text = "OpenBlock"; textSize = 28f; typeface = Typeface.DEFAULT_BOLD })
        root.addView(note("Free & open source focus blocker"))

        // Permissions
        root.addView(title("1. Permissions"))
        root.addView(note(if (accessibilityOn()) "Accessibility: ON ✓" else "Accessibility: OFF (required)"))
        root.addView(btn("Open Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        root.addView(note(if (usageOn()) "Usage access: ON ✓" else "Usage access: OFF (needed for daily limits)"))
        root.addView(btn("Open Usage access settings") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })

        // Focus session
        root.addView(title("2. Focus session"))
        val left = (store.sessionEnd - System.currentTimeMillis()) / 60000
        root.addView(note(if (store.sessionActive()) "Session running: ${left + 1} min left" else "No session running"))
        val row = LinearLayout(this)
        listOf(15, 25, 45, 60, 120).forEach { m ->
            row.addView(Button(this).apply {
                text = "$m"; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                setOnClickListener { store.sessionEnd = System.currentTimeMillis() + m * 60_000L; build() }
            })
        }
        root.addView(row); root.addView(note("Tap minutes to start"))
        root.addView(Switch(this).apply {
            text = "Strict mode (can't stop early, Settings locked)"; isChecked = store.strict
            setOnCheckedChangeListener { _, c -> store.strict = c }
        })
        root.addView(btn("Stop session") {
            if (store.strict && store.sessionActive()) toast("Strict mode is on. Stay strong!")
            else { store.sessionEnd = 0; build() }
        })

        // Schedule
        root.addView(title("3. Schedule"))
        root.addView(Switch(this).apply {
            text = "Block on a schedule"; isChecked = store.schedOn
            setOnCheckedChangeListener { _, c -> store.schedOn = c }
        })
        fun fmt(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        root.addView(btn("Start: ${fmt(store.schedStart)}") {
            TimePickerDialog(this, { _, h, m -> store.schedStart = h * 60 + m; build() }, store.schedStart / 60, store.schedStart % 60, true).show()
        })
        root.addView(btn("End: ${fmt(store.schedEnd)}") {
            TimePickerDialog(this, { _, h, m -> store.schedEnd = h * 60 + m; build() }, store.schedEnd / 60, store.schedEnd % 60, true).show()
        })
        val days = LinearLayout(this)
        listOf("S" to 1, "M" to 2, "T" to 3, "W" to 4, "T" to 5, "F" to 6, "S" to 7).forEach { (l, d) ->
            days.addView(CheckBox(this).apply {
                text = l; isChecked = d.toString() in store.schedDays
                setOnCheckedChangeListener { _, c ->
                    store.schedDays = if (c) store.schedDays + d.toString() else store.schedDays - d.toString()
                }
            })
        }
        root.addView(days)

        // Daily limit
        root.addView(title("4. Daily limit per blocked app"))
        root.addView(note("Minutes per day (0 = off). Blocks the app once you hit it."))
        root.addView(EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText(store.limitMin.toString())
            setOnFocusChangeListener { _, f -> if (!f) store.limitMin = text.toString().toIntOrNull() ?: 0 }
        })

        // Websites
        root.addView(title("5. Blocked websites"))
        val et = EditText(this).apply { hint = "example.com"; inputType = InputType.TYPE_TEXT_VARIATION_URI; setSingleLine() }
        root.addView(et)
        root.addView(btn("Add website") {
            val s = et.text.toString().trim().lowercase()
            if (s.isNotEmpty()) { store.sites = store.sites + s; build() }
        })
        store.sites.sorted().forEach { s ->
            root.addView(TextView(this).apply {
                text = "✕  $s"; textSize = 16f; setPadding(0, 8.dp(), 0, 8.dp())
                setOnClickListener { store.sites = store.sites - s; build() }
            })
        }
        root.addView(note("Works in Chrome, Brave, Edge, Firefox, Samsung Internet, Opera, DuckDuckGo. Tap a site to remove."))

        // Apps
        root.addView(title("6. Blocked apps"))
        val pm = packageManager
        val launch = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        launch.forEach { (pkg, label) ->
            root.addView(CheckBox(this).apply {
                text = label; isChecked = pkg in store.apps
                setOnCheckedChangeListener { _, c -> store.apps = if (c) store.apps + pkg else store.apps - pkg }
            })
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
