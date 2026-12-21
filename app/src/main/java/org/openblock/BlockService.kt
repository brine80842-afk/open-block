package org.openblock

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

class BlockService : AccessibilityService() {
    companion object {
        @Volatile private var instance: BlockService? = null
        @Volatile private var safeLaunchPkg: String? = null
        @Volatile private var safeLaunchUntil: Long = 0L
        @Volatile var homeResumed: Boolean = false
        fun isRunning() = instance != null
        private const val POLL_MS = 120L
        private const val HOME_LAUNCH_COOLDOWN_MS = 250L
        private const val BLOCK_COUNT_DEBOUNCE_MS = 800L
        private const val FADE_IN_MS = 80L
        private const val FADE_OUT_MS = 130L
        private const val SETTLE_BEFORE_FADE_MS = 90L

        fun onSessionChanged() {
            instance?.let { svc ->
                svc.mainHandler.post { svc.syncState() }
            }
        }

        fun onSafeAppLaunched(pkg: String) {
            safeLaunchPkg = pkg
            safeLaunchUntil = System.currentTimeMillis() + 2500L
            instance?.let { svc ->
                svc.mainHandler.post { svc.hideOverlay(immediate = true) }
            }
        }

        fun onHomeResumed() {
            homeResumed = true
            instance?.let { svc ->
                svc.mainHandler.post { svc.scheduleOverlayFadeOut() }
            }
        }

        fun onHomePaused() {
            homeResumed = false
        }

        fun enforceNow() {
            instance?.let { svc ->
                svc.mainHandler.post { svc.enforceCurrentState(null, false) }
            }
        }
    }

    private var storeInst: Store? = null
    private val store: Store get() {
        val s = storeInst
        if (s != null && s.accountId == Accounts.currentId(this)) return s
        return Store(this).also { storeInst = it }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val interp = DecelerateInterpolator()
    private var wm: WindowManager? = null
    private var overlayView: View? = null
    private var overlayDark: Boolean? = null
    private var overlayDial: DialView? = null
    private var overlayReason: TextView? = null
    private var overlayChuteBtn: TextView? = null
    private var overlayChuteSub: TextView? = null
    private var chuteArmedUntil = 0L
    private var overlayAttached = false
    private var overlayAnimGen = 0
    private var lastRenderedSec = -1L
    private var watchdogRunning = false
    private var screenOn = true
    private var lastBlockCount = 0L
    private var lastHomeLaunch = 0L
    private var lastPkg = ""

    private val fadeOutRunnable = Runnable {
        if (homeResumed || !store.lockedNow()) {
            hideOverlay(immediate = false)
        }
    }

    private val urlBars = listOf(
        "com.android.chrome:id/url_bar",
        "com.brave.browser:id/url_bar",
        "com.microsoft.emmx:id/url_bar",
        "org.mozilla.firefox:id/url_bar_title",
        "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
        "com.sec.android.app.sbrowser:id/location_bar_edit_text",
        "com.opera.browser:id/url_field",
        "com.duckduckgo.mobile.android:id/omnibarTextInput"
    )
    private val browserPkgs = urlBars.map { it.substringBefore(':') }.toSet()

    private val watchdog = object : Runnable {
        override fun run() {
            store.settle()
            if (!store.lockedNow() || !screenOn) {
                watchdogRunning = false
                if (!store.lockedNow()) hideOverlay(immediate = false)
                return
            }
            if (overlayAttached) updateOverlayClock(force = false)
            if (!homeResumed) checkActiveWindow()
            mainHandler.postDelayed(this, POLL_MS)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    stopWatchdog()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenOn = true
                    store.settle()
                    if (store.lockedNow()) {
                        startWatchdog()
                        if (i.action == Intent.ACTION_USER_PRESENT && !homeResumed) {
                            enforceCurrentState(null, false)
                        }
                    } else {
                        hideOverlay(immediate = true)
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, f)
        }
        if (store.sessionActive()) GuardService.start(this)
        syncState()
    }

    override fun onDestroy() {
        instance = null
        stopWatchdog()
        mainHandler.removeCallbacks(fadeOutRunnable)
        hideOverlay(immediate = true)
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private fun syncState() {
        store.settle()
        if (store.lockedNow()) {
            startWatchdog()
            if (!homeResumed) enforceCurrentState(null, false)
        } else {
            stopWatchdog()
            hideOverlay(immediate = false)
        }
    }

    private fun startWatchdog() {
        if (watchdogRunning || !screenOn) return
        watchdogRunning = true
        mainHandler.removeCallbacks(watchdog)
        mainHandler.postDelayed(watchdog, POLL_MS)
    }

    private fun stopWatchdog() {
        watchdogRunning = false
        mainHandler.removeCallbacks(watchdog)
    }

    private fun inSafeGrace(pkg: String): Boolean {
        val sp = safeLaunchPkg ?: return false
        return System.currentTimeMillis() < safeLaunchUntil && (pkg == sp || store.isHomePkg(pkg))
    }

    private fun isRecentsClass(cls: String): Boolean {
        val l = cls.lowercase()
        return l.contains("recents") || l.contains("overview") || l.contains("quickstep")
    }

    private fun scheduleOverlayFadeOut() {
        if (!overlayAttached) return
        mainHandler.removeCallbacks(fadeOutRunnable)
        mainHandler.postDelayed(fadeOutRunnable, SETTLE_BEFORE_FADE_MS)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        store.settle()
        val locked = store.lockedNow()
        if (locked) startWatchdog()

        val pkg = e.packageName?.toString()
        val cls = e.className?.toString() ?: ""

        // If Recents/Overview opens while locked, bring the shield up immediately.
        if (locked && pkg != null && (pkg.startsWith("com.android.systemui") || store.isHomePkg(pkg)) && isRecentsClass(cls)) {
            homeResumed = false
            enforceCurrentState("Locked during your session", false)
            return
        }

        if (pkg == null) {
            if (locked && !homeResumed && e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
                checkActiveWindow()
            }
            return
        }

        if (pkg == packageName) {
            lastPkg = pkg
            if (homeResumed) scheduleOverlayFadeOut()
            else hideOverlay(immediate = false)
            return
        }

        // Ignore IME/keyboards and non-Recents SystemUI (status bar, volume slider, power menu, lockscreen).
        if (pkg.contains("inputmethod") || pkg.startsWith("com.android.systemui")) return

        val isBrowser = pkg in browserPkgs
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && !isBrowser) return

        val entered = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != lastPkg
        if (entered) lastPkg = pkg

        // Strict lock mode: Settings / installers / Home launcher / any non-safe app
        if (locked) {
            if (store.isStrictPkg(pkg)) {
                safeLaunchUntil = 0L
                enforceCurrentState("Locked during your session", true)
                return
            }
            if (store.isHomePkg(pkg)) {
                if (!inSafeGrace(pkg)) {
                    enforceCurrentState(null, false)
                }
                return
            }
            if (store.allowedWhileLocked(pkg)) {
                hideOverlay(immediate = false)
                if (isBrowser) checkBrowserUrls()
                return
            }
            safeLaunchUntil = 0L
            val reason = store.blockReason(pkg, entered) ?: "Focus lock"
            enforceCurrentState(reason, true)
            return
        }

        // Unlocked / break / scheduled profiles
        if (e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        store.blockReason(pkg, entered)?.let { blockNormal(it); return }
        if (isBrowser && store.activeProfiles().isNotEmpty()) {
            checkBrowserUrls()
        }
    }

    private fun checkActiveWindow() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg == packageName) {
            if (homeResumed) scheduleOverlayFadeOut()
            return
        }
        if (pkg.contains("inputmethod") || pkg.startsWith("com.android.systemui")) return
        if (store.isStrictPkg(pkg)) {
            safeLaunchUntil = 0L
            enforceCurrentState("Locked during your session", false)
            return
        }
        if (store.isHomePkg(pkg)) {
            if (!inSafeGrace(pkg)) enforceCurrentState(null, false)
            return
        }
        if (store.allowedWhileLocked(pkg)) {
            hideOverlay(immediate = false)
            if (pkg in browserPkgs) checkBrowserUrls()
            return
        }
        safeLaunchUntil = 0L
        enforceCurrentState(store.blockReason(pkg, false) ?: "Focus lock", false)
    }

    private fun checkBrowserUrls() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        for (id in urlBars) {
            val url = root.findAccessibilityNodeInfosByViewId(id)
                ?.firstOrNull()?.text?.toString()?.lowercase() ?: continue
            if (store.webBlocked(url)) {
                if (store.lockedNow()) enforceCurrentState("Blocked website", true)
                else blockNormal("Blocked website")
                return
            }
        }
    }

    private fun enforceCurrentState(reason: String?, countBlock: Boolean) {
        if (!store.lockedNow()) {
            hideOverlay(immediate = false)
            return
        }
        if (countBlock) {
            val now = System.currentTimeMillis()
            if (now - lastBlockCount >= BLOCK_COUNT_DEBOUNCE_MS) {
                lastBlockCount = now
                store.addBlock()
            }
        }
        mainHandler.removeCallbacks(fadeOutRunnable)
        showOverlay(reason)
        bringHomeForward(reason)
    }

    private fun bringHomeForward(reason: String?) {
        val now = System.currentTimeMillis()
        if (now - lastHomeLaunch < HOME_LAUNCH_COOLDOWN_MS) return
        lastHomeLaunch = now
        val i = Intent(this, HomeActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            if (reason != null) putExtra("reason", reason)
        }
        try { startActivity(i) } catch (_: Exception) {}
    }

    private fun blockNormal(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastBlockCount < BLOCK_COUNT_DEBOUNCE_MS) return
        lastBlockCount = now
        store.addBlock()
        if (store.lockedNow()) {
            enforceCurrentState(reason, false)
            return
        }
        performGlobalAction(GLOBAL_ACTION_HOME)
        try {
            startActivity(
                Intent(this, BlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra("reason", reason)
            )
        } catch (_: Exception) {}
    }

    private fun buildOverlay(): View {
        C.apply(store.dark)
        overlayDark = store.dark
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            setBackgroundColor(C.bg)
            setPadding(dp(28), dp(40), dp(28), dp(40))
            isClickable = true
            isFocusable = true
        }
        val d = DialView(this).also { overlayDial = it }
        root.addView(d, LinearLayout.LayoutParams(dp(230), dp(230)).apply { bottomMargin = dp(20) })

        val rtv = tv("Focus lock active", 22f, C.ink, "sans-serif-medium").apply {
            gravity = Gravity.CENTER
        }.also { overlayReason = it }
        root.addView(rtv)

        root.addView(
            tv("Only your safe apps are allowed until the timer finishes.", 14f, C.mute).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(28))
            }
        )

        root.addView(
            pill("Back to focus screen") {
                bringHomeForward(null)
            },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        )

        val chuteWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rr(C.raised, 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            pressable()
        }
        chuteWrap.addView(ParachuteView(this).apply { on = store.chuteReady() }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val chuteCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        val ct = tv("Parachute", 16f, C.ink, "sans-serif-medium").also { overlayChuteBtn = it }
        val cs = tv("", 13f, C.mute).also { overlayChuteSub = it }
        chuteCol.addView(ct)
        chuteCol.addView(cs)
        chuteWrap.addView(chuteCol)
        chuteWrap.setOnClickListener {
            if (!store.chuteReady()) {
                toast("Today's parachute is used.")
                return@setOnClickListener
            }
            val now = System.currentTimeMillis()
            if (now < chuteArmedUntil) {
                chuteArmedUntil = 0L
                store.useChute()
                hideOverlay(immediate = false)
                stopWatchdog()
                toast("Parachute pulled. Session ended.")
            } else {
                chuteArmedUntil = now + 4000L
                updateOverlayChute()
            }
        }
        root.addView(chuteWrap, LinearLayout.LayoutParams(-1, -2))
        return root
    }

    private fun updateOverlayChute() {
        val ready = store.chuteReady()
        val armed = System.currentTimeMillis() < chuteArmedUntil
        overlayChuteBtn?.text = when {
            !ready -> "Parachute used"
            armed -> "Tap again to end session"
            else -> "Parachute"
        }
        overlayChuteBtn?.setTextColor(if (armed) C.chute else C.ink)
        overlayChuteSub?.text = when {
            !ready -> "A new one arrives tomorrow."
            armed -> "Uses today's parachute and unlocks your phone."
            else -> "1 ready. Ends your session early."
        }
    }

    private fun updateOverlayClock(force: Boolean) {
        val d = overlayDial ?: return
        val ph = store.phase()
        val sec = ph.leftMs / 1000
        if (!force && sec == lastRenderedSec) return
        lastRenderedSec = sec
        d.frac = ph.frac
        d.big = fmtClock(sec)
        d.small = if (ph.focus) "focus" else "break"
        d.invalidate()
        updateOverlayChute()
    }

    private fun showOverlay(reason: String?) {
        val manager = wm ?: return
        if (overlayView == null || overlayDark != store.dark) {
            if (overlayAttached) {
                try { manager.removeViewImmediate(overlayView) } catch (_: Exception) {}
                overlayAttached = false
            }
            overlayView = buildOverlay()
        }
        val v = overlayView ?: return
        val name = store.profiles().find { it.id == store.sessionProfile }?.name ?: "Focus"
        overlayReason?.text = reason ?: "$name is active"
        updateOverlayClock(force = true)

        overlayAnimGen++
        v.animate().cancel()

        if (!overlayAttached) {
            val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                (if (store.keepAwake) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            v.alpha = 0f
            try {
                manager.addView(v, params)
                overlayAttached = true
            } catch (_: Exception) {
                overlayAttached = false
                return
            }
        }

        if (v.alpha < 1f) {
            v.animate()
                .alpha(1f)
                .setDuration(FADE_IN_MS)
                .setInterpolator(interp)
                .start()
        }
    }

    private fun hideOverlay(immediate: Boolean) {
        mainHandler.removeCallbacks(fadeOutRunnable)
        val v = overlayView ?: return
        chuteArmedUntil = 0L
        if (!overlayAttached) return

        val gen = ++overlayAnimGen
        v.animate().cancel()

        if (immediate) {
            try { wm?.removeViewImmediate(v) } catch (_: Exception) {
                try { wm?.removeView(v) } catch (_: Exception) {}
            }
            overlayAttached = false
            v.alpha = 1f
            return
        }

        v.animate()
            .alpha(0f)
            .setDuration(FADE_OUT_MS)
            .setInterpolator(interp)
            .withEndAction {
                if (gen == overlayAnimGen && overlayAttached) {
                    try { wm?.removeView(v) } catch (_: Exception) {}
                    overlayAttached = false
                    v.alpha = 1f
                }
            }
            .start()
    }
}
