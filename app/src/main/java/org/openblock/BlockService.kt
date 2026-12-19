package org.openblock

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.view.accessibility.AccessibilityEvent

class BlockService : AccessibilityService() {
    private val store by lazy { Store(this) }
    private var lastBlock = 0L
    private var lastFocus = 0L
    private var lastPkg = ""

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

    /** After unlocking, show the focus screen while a session is running. */
    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { store.settle(); if (store.lockedNow()) showFocus(null) }
    }

    override fun onServiceConnected() {
        val f = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlock, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(unlock, f)
    }

    override fun onDestroy() {
        try { unregisterReceiver(unlock) } catch (e: Exception) { }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName || pkg.startsWith("com.android.systemui") || pkg.contains("inputmethod")) return
        val isBrowser = pkg in browserPkgs
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && !isBrowser) return
        store.settle()
        val entered = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != lastPkg
        if (entered) lastPkg = pkg

        // Home screen while a focus stretch runs: bring the focus screen forward.
        if (entered && store.isHomePkg(pkg) && store.lockedNow()) { showFocus(null); return }

        store.blockReason(pkg, entered)?.let { block(it); return }

        if (isBrowser && store.activeProfiles().isNotEmpty()) {
            val root = rootInActiveWindow ?: return
            for (id in urlBars) {
                val url = root.findAccessibilityNodeInfosByViewId(id)
                    ?.firstOrNull()?.text?.toString()?.lowercase() ?: continue
                if (store.webBlocked(url)) { block("Blocked website"); return }
            }
        }
    }

    private fun showFocus(reason: String?) {
        val now = System.currentTimeMillis()
        if (now - lastFocus < 700) return
        lastFocus = now
        startActivity(Intent(this, HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (reason != null) putExtra("reason", reason) })
    }

    private fun block(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastBlock < 1000) return
        lastBlock = now
        store.addBlock()
        if (store.lockedNow()) { showFocus(reason); return }
        performGlobalAction(GLOBAL_ACTION_HOME)
        startActivity(Intent(this, BlockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("reason", reason))
    }

    override fun onInterrupt() {}
}
