package org.openblock

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout

class BlockActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val st = Store(this); C.apply(st.dark); setupBars(); st.settle()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(32), 0, dp(32), 0)
        }
        if (st.sessionActive()) {
            val ph = st.phase(); val s = ph.leftMs / 1000
            root.addView(DialView(this).apply {
                frac = ph.frac; big = "%02d:%02d".format(s / 60, s % 60); small = if (ph.focus) "focus" else "break"
            }, LinearLayout.LayoutParams(dp(190), dp(190)).apply { bottomMargin = dp(28) })
        }
        root.addView(tv(intent.getStringExtra("reason") ?: "Blocked right now", 30f, C.ink, "sans-serif-light"))
        root.addView(tv("This is blocked for now. Come back when the block ends.", 15f, C.mute).apply { setPadding(0, dp(10), 0, dp(32)) })
        root.addView(pill("Back to home") { goHome() })
        if (st.sessionActive()) root.addView(chuteRow(st) { goHome() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        setContentView(root)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); recreate() }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goHome()
}
