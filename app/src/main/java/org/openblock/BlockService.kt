package org.openblock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

class BlockService : AccessibilityService() {
    private lateinit var store: Store
    private var lastBlock = 0L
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

    override fun onServiceConnected() { store = Store(this) }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (!::store.isInitialized) store = Store(this)
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName || pkg.startsWith("com.android.systemui") || pkg.contains("inputmethod")) return
        store.settle()
        val entered = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != lastPkg
        if (entered) lastPkg = pkg

        if (store.strict && store.sessionActive() && pkg == "com.android.settings") {
            block("Strict mode is on"); return
        }

        if (pkg in store.apps) {
            var reason: String? = when {
                store.sessionActive() -> "Focus session"
                store.scheduleActive() -> "Scheduled block"
                store.limitExceeded(pkg) -> "Daily time limit reached"
                else -> null
            }
            if (reason == null && entered && store.launchLimit > 0 && store.bumpLaunch(pkg) > store.launchLimit)
                reason = "Daily open limit reached"
            if (reason != null) { block(reason); return }
        }

        val bad = store.sites + store.keywords
        if (bad.isNotEmpty() && store.blockingNow() && urlBars.any { it.substringBefore(':') == pkg }) {
            val root = rootInActiveWindow ?: return
            for (id in urlBars) {
                val url = root.findAccessibilityNodeInfosByViewId(id)
                    ?.firstOrNull()?.text?.toString()?.lowercase() ?: continue
                if (bad.any { url.contains(it) }) { block("Blocked website"); return }
            }
        }
    }

    private fun block(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastBlock < 1000) return
        lastBlock = now
        store.addBlock()
        performGlobalAction(GLOBAL_ACTION_HOME)
        startActivity(Intent(this, BlockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("reason", reason))
    }

    override fun onInterrupt() {}
}
