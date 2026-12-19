package org.openblock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

class BlockService : AccessibilityService() {
    private lateinit var store: Store
    private var lastBlock = 0L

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
        if (pkg == packageName) return

        // Strict mode: keep Settings closed during a session so the service can't be switched off.
        if (store.strict && store.sessionActive() && pkg == "com.android.settings") { block(); return }

        if (pkg in store.apps &&
            (store.blockingNow() || store.limitExceeded(this, pkg))) { block(); return }

        if (store.sites.isNotEmpty() && store.blockingNow() && urlBars.any { it.substringBefore(':') == pkg }) {
            val root = rootInActiveWindow ?: return
            for (id in urlBars) {
                val url = root.findAccessibilityNodeInfosByViewId(id)
                    ?.firstOrNull()?.text?.toString()?.lowercase() ?: continue
                if (store.sites.any { url.contains(it) }) { block(); return }
            }
        }
    }

    private fun block() {
        val now = System.currentTimeMillis()
        if (now - lastBlock < 1000) return
        lastBlock = now
        performGlobalAction(GLOBAL_ACTION_HOME)
        startActivity(Intent(this, BlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onInterrupt() {}
}
