package org.openblock

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*

/**
 * The focus screen. It stays up while a session runs: BlockService enforces it instantly
 * with an overlay and smoothly hands off to this screen whenever you leave, press Home, or open Recents.
 * When the timer ends or the parachute is pulled, it closes and your phone returns to normal.
 */
class HomeActivity : Activity() {
    companion object {
        private val iconCache = HashMap<String, Drawable?>()
        private val labelCache = HashMap<String, String>()
    }

    private lateinit var st: Store
    private lateinit var root: LinearLayout
    private var dial: DialView? = null
    private var wasLocked: Boolean? = null
    private var renderedSlots: List<String>? = null
    private var renderedDark: Boolean? = null
    private var renderedChuteReady: Boolean? = null
    private var leavingIntentionally = false
    private var lastToastMs = 0L
    private var dimmed = false
    private val dimRunnable = Runnable { dim() }
    private val h = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            st.settle()
            if (!st.sessionActive()) {
                BlockService.onSessionChanged()
                finish()
                return
            }
            if (st.lockedNow() != wasLocked) { render(); return }
            updateDial()
            h.postDelayed(this, 1000)
        }
    }

    private fun disableTransitions() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        disableTransitions()
        st = Store(this); C.apply(st.dark); setupBars()
        if (st.keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(28)) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; overScrollMode = View.OVER_SCROLL_NEVER; addView(root) })
    }

    override fun onResume() {
        super.onResume()
        disableTransitions()
        leavingIntentionally = false
        st.settle()
        if (!st.sessionActive()) {
            BlockService.onHomePaused()
            BlockService.onSessionChanged()
            finish()
            return
        }
        renderIfNeeded()
        BlockService.onHomeResumed()
        armDim()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i); setIntent(i)
        disableTransitions()
        leavingIntentionally = false
        i.getStringExtra("reason")?.let { reason ->
            val now = System.currentTimeMillis()
            if (now - lastToastMs > 1500L) {
                lastToastMs = now
                toast("Blocked: $reason")
            }
        }
        if (st.sessionActive()) renderIfNeeded()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (st.lockedNow() && !leavingIntentionally) {
            BlockService.onHomePaused()
            BlockService.enforceNow()
        }
    }

    override fun onPause() {
        BlockService.onHomePaused()
        h.removeCallbacks(ticker)
        h.removeCallbacks(dimRunnable); undim()
        super.onPause()
    }

    override fun onDestroy() {
        h.removeCallbacks(ticker); h.removeCallbacks(dimRunnable)
        if (st.lockedNow()) BlockService.enforceNow()
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean { undim(); armDim(); return super.dispatchTouchEvent(ev) }

    private fun dim() {
        if (!st.dimIdle || !st.lockedNow()) return
        dimmed = true
        window.attributes = window.attributes.apply { screenBrightness = 0.02f }
    }
    private fun undim() {
        if (!dimmed) return
        dimmed = false
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }
    private fun armDim() { h.removeCallbacks(dimRunnable); if (st.dimIdle) h.postDelayed(dimRunnable, 20_000L) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!st.lockedNow()) finish()
    }

    private fun updateDial() {
        val d = dial ?: return
        val ph = st.phase()
        d.frac = ph.frac; d.big = fmtClock(ph.leftMs / 1000); d.small = if (ph.focus) "focus" else "break"
        d.invalidate()
    }

    private fun renderIfNeeded() {
        val locked = st.lockedNow()
        val slots = st.slots()
        val dark = st.dark
        val chuteReady = st.chuteReady()
        if (dial != null && locked == wasLocked && slots == renderedSlots && dark == renderedDark && chuteReady == renderedChuteReady) {
            h.removeCallbacks(ticker)
            updateDial()
            h.postDelayed(ticker, 1000)
            return
        }
        if (dark != renderedDark) {
            C.apply(dark)
            setupBars()
        }
        render()
    }

    private fun render() {
        h.removeCallbacks(ticker); root.removeAllViews(); dial = null
        val locked = st.lockedNow()
        val slots = st.slots()
        wasLocked = locked
        renderedSlots = slots
        renderedDark = st.dark
        renderedChuteReady = st.chuteReady()

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextClock(this).apply {
            format12Hour = "EEE, d MMM"; format24Hour = "EEE, d MMM"; textSize = 14f; setTextColor(C.mute)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(tv("Control", 14f, C.accent, "sans-serif-medium").apply {
            setPadding(dp(12), dp(8), 0, dp(8))
            setOnClickListener {
                leavingIntentionally = true
                startActivity(Intent(this@HomeActivity, MainActivity::class.java))
            }
        })
        root.addView(top)
        root.addView(TextClock(this).apply {
            format12Hour = "h:mm"; format24Hour = "HH:mm"; textSize = 56f; setTextColor(C.ink)
            typeface = Typeface.create("monospace", Typeface.NORMAL)
        })

        val d = DialView(this).also { dial = it }
        root.addView(d, LinearLayout.LayoutParams(dp(230), dp(230)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(14) })
        updateDial()
        val name = st.profiles().find { it.id == st.sessionProfile }?.name ?: "Focus"
        root.addView(tv(
            if (locked) "$name. Only safe apps are allowed."
            else "Break time. Apps are free until the next focus stretch.",
            14f, C.mute
        ).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(chuteRow(st) {
            BlockService.onSessionChanged()
            finish()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        val safeList = slots.filter { it.isNotEmpty() && !st.isStrictPkg(it) }
        root.addView(tv(
            if (locked) "Safe apps (${safeList.size})" else "Safe apps. Tap and hold to edit.",
            13f, C.mute
        ).apply { setPadding(0, dp(26), 0, dp(8)) })

        val cols = 5
        val cell = (resources.displayMetrics.widthPixels - dp(40)) / cols
        val grid = GridLayout(this).apply { columnCount = cols }
        if (locked) {
            if (safeList.isEmpty()) {
                root.addView(tv("No safe apps selected for this session.", 13f, C.mute).apply {
                    setPadding(0, dp(6), 0, dp(10))
                })
            } else {
                safeList.forEach { pkg ->
                    grid.addView(slotView(-1, pkg, cell, true), GridLayout.LayoutParams().apply { width = cell; height = cell + dp(20) })
                }
                root.addView(grid)
            }
        } else {
            slots.forEachIndexed { i, pkg ->
                grid.addView(slotView(i, pkg, cell, false), GridLayout.LayoutParams().apply { width = cell; height = cell + dp(20) })
            }
            if (st.slotCount < 30) {
                grid.addView(plusView(cell), GridLayout.LayoutParams().apply { width = cell; height = cell + dp(20) })
            }
            root.addView(grid)
            root.addView(pill("Manage safe apps", false) {
                leavingIntentionally = true
                startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "safe_multi"))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            root.addView(pill("All apps", false) {
                leavingIntentionally = true
                startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "drawer"))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        h.postDelayed(ticker, 1000)
    }

    private fun appIcon(pkg: String): Drawable? =
        iconCache.getOrPut(pkg) { try { packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null } }

    private fun appLabel(pkg: String): String =
        labelCache.getOrPut(pkg) {
            try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            catch (_: Exception) { pkg }
        }

    private fun slotView(i: Int, pkg: String, cell: Int, locked: Boolean): View {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; pressable() }
        val size = (cell * 0.66f).toInt()
        if (pkg.isEmpty()) {
            v.addView(tv(if (locked) "" else "+", 22f, C.mute).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { setStroke(dp(1), C.line); cornerRadius = dp(16).toFloat() }
            }, LinearLayout.LayoutParams(size, size))
            v.setOnClickListener {
                if (locked) toast("Locked during your session")
                else {
                    leavingIntentionally = true
                    startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "safe").putExtra("slot", i))
                }
            }
        } else {
            v.addView(ImageView(this).apply { setImageDrawable(appIcon(pkg)) }, LinearLayout.LayoutParams(size, size))
            v.addView(tv(appLabel(pkg), 11f, C.mute).apply { maxLines = 1; gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(cell, -2))
            v.setOnClickListener {
                val reason = st.blockReason(pkg, false)
                if (reason != null) toast("Blocked: $reason")
                else packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                    leavingIntentionally = true
                    BlockService.onSafeAppLaunched(pkg)
                    startActivity(launch)
                }
            }
            if (!locked && i >= 0) {
                v.setOnLongClickListener { slotMenu(i); true }
            }
        }
        return v
    }

    private fun plusView(cell: Int): View = LinearLayout(this).apply {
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
                "Replace app" -> {
                    leavingIntentionally = true
                    startActivity(Intent(this, AppPickerActivity::class.java).putExtra("mode", "safe").putExtra("slot", i))
                }
                "Clear slot" -> { st.setSlot(i, ""); render() }
                else -> { st.removeSlot(i); render() }
            }
        }.show()
    }
}
