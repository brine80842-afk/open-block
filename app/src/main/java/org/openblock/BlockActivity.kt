package org.openblock

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

class BlockActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = C.ink; window.navigationBarColor = C.ink
        val st = Store(this); st.settle()
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.ink); setPadding((32 * d).toInt(), 0, (32 * d).toInt(), 0)
        }
        if (st.sessionActive()) {
            val left = (st.sessionEnd - System.currentTimeMillis()) / 60_000 + 1
            root.addView(DialView(this).apply {
                dark = true; big = left.toString(); small = "min left"
                frac = 1f - (st.sessionEnd - System.currentTimeMillis()).toFloat() / (st.sessionEnd - st.sessionStart)
            }, LinearLayout.LayoutParams((180 * d).toInt(), (180 * d).toInt()).apply { bottomMargin = (28 * d).toInt() })
        }
        root.addView(TextView(this).apply {
            text = intent.getStringExtra("reason") ?: "Blocked right now"
            textSize = 30f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        })
        root.addView(TextView(this).apply {
            text = "This is on your blocklist. Come back when the block ends."
            textSize = 15f; setTextColor(0xAAFFFFFF.toInt()); setPadding(0, (10 * d).toInt(), 0, (32 * d).toInt())
        })
        root.addView(TextView(this).apply {
            text = "Back to home"; textSize = 16f; setTextColor(C.ink); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, (16 * d).toInt(), 0, (16 * d).toInt())
            background = GradientDrawable().apply { setColor(0xFF5FD4C8.toInt()); cornerRadius = 28 * d }
            setOnClickListener { goHome() }
        })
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
