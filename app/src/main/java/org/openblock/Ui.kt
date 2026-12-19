package org.openblock

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

object C {
    var dark = true
    var bg = 0; var surface = 0; var raised = 0; var ink = 0; var mute = 0; var line = 0
    var accent = 0; var accentSoft = 0; var onAccent = 0
    val chute = 0xFFFF8A3D.toInt()
    fun apply(d: Boolean) {
        dark = d
        if (d) {
            bg = 0xFF000000.toInt(); surface = 0xFF0B0D0F.toInt(); raised = 0xFF14181B.toInt()
            ink = 0xFFEAF0F4.toInt(); mute = 0xFF7B8791.toInt(); line = 0xFF1F252A.toInt()
            accent = 0xFF5CC8FF.toInt(); accentSoft = 0xFF0E2733.toInt(); onAccent = 0xFF03121A.toInt()
        } else {
            bg = 0xFFF3F5F6.toInt(); surface = 0xFFFFFFFF.toInt(); raised = 0xFFE7EBEE.toInt()
            ink = 0xFF0C1116.toInt(); mute = 0xFF5E6A75.toInt(); line = 0xFFDCE2E7.toInt()
            accent = 0xFF0A6FBF.toInt(); accentSoft = 0xFFD8EAF7.toInt(); onAccent = 0xFFFFFFFF.toInt()
        }
    }
    init { apply(true) }
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
fun Context.rr(color: Int, r: Int = 14) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
fun Context.tv(t: String, size: Float = 15f, color: Int = C.ink, font: String = "sans-serif") =
    TextView(this).apply { text = t; textSize = size; setTextColor(color); typeface = Typeface.create(font, Typeface.NORMAL) }
fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
fun fmtMin(m: Long): String {
    val parts = ArrayList<String>()
    if (m / 1440 > 0) parts.add("${m / 1440}d")
    if ((m % 1440) / 60 > 0) parts.add("${(m % 1440) / 60}h")
    if (m % 60 > 0 || parts.isEmpty()) parts.add("${m % 60}m")
    return parts.joinToString(" ")
}
fun fmtClock(sec: Long): String = when {
    sec >= 86400 -> "${sec / 86400}d ${(sec % 86400) / 3600}h"
    sec >= 3600 -> "%d:%02d:%02d".format(sec / 3600, (sec % 3600) / 60, sec % 60)
    else -> "%02d:%02d".format(sec / 60, sec % 60)
}
fun fmtT(m: Int) = "%02d:%02d".format(m / 60, m % 60)

@SuppressLint("ClickableViewAccessibility")
fun View.pressable() {
    setOnTouchListener { v, e ->
        when (e.action) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(.96f).scaleY(.96f).setDuration(70).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }
        false
    }
}

fun Context.pill(t: String, filled: Boolean = true, onClick: () -> Unit) =
    tv(t, 15f, if (filled) C.onAccent else C.accent, "sans-serif-medium").apply {
        gravity = Gravity.CENTER; setPadding(dp(22), dp(14), dp(22), dp(14))
        background = rr(if (filled) C.accent else C.accentSoft, 28); pressable(); setOnClickListener { onClick() }
    }

fun Activity.dlg() = AlertDialog.Builder(this,
    if (C.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

@Suppress("DEPRECATION")
fun Activity.setupBars() {
    window.statusBarColor = C.bg; window.navigationBarColor = C.surface
    window.setBackgroundDrawable(ColorDrawable(C.bg))
    window.decorView.systemUiVisibility =
        if (C.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
}

/** Asks before pulling the daily parachute, which ends the session. */
fun Activity.confirmChute(st: Store, after: () -> Unit) {
    if (!st.chuteReady()) { toast("Today's parachute is used. A new one arrives tomorrow."); return }
    dlg().setTitle("Pull the parachute?")
        .setMessage("This ends your session now. You get one parachute per day, and unused ones don't stack.")
        .setPositiveButton("Pull it") { _, _ -> st.useChute(); after() }
        .setNegativeButton("Stay in", null).show()
}

fun Activity.chuteRow(st: Store, after: () -> Unit): View {
    val ready = st.chuteReady()
    val row = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; background = rr(C.raised, 18); setPadding(dp(16), dp(14), dp(16), dp(14))
    }
    row.addView(ParachuteView(this).apply { on = ready }, LinearLayout.LayoutParams(dp(44), dp(44)))
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
    col.addView(tv("Parachute", 16f, font = "sans-serif-medium"))
    col.addView(tv(if (ready) "1 ready. Ends your session early." else "Used today. A new one arrives tomorrow.", 13f, C.mute))
    row.addView(col)
    row.pressable(); row.setOnClickListener { confirmChute(st, after) }
    return row
}

class ParachuteView(c: Context) : View(c) {
    var on = true
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val col = if (on) C.chute else C.mute
        fill.color = col; stroke.color = col; stroke.strokeWidth = w * 0.035f
        val canopy = RectF(w * 0.05f, h * 0.06f, w * 0.95f, h * 0.76f)
        cv.drawArc(canopy, 180f, 180f, true, fill)
        stroke.color = C.raised
        cv.drawLine(w * 0.5f, h * 0.06f, w * 0.5f, h * 0.41f, stroke)
        cv.drawLine(w * 0.28f, h * 0.13f, w * 0.3f, h * 0.41f, stroke)
        cv.drawLine(w * 0.72f, h * 0.13f, w * 0.7f, h * 0.41f, stroke)
        stroke.color = col
        val p = Path()
        p.moveTo(w * 0.05f, h * 0.41f); p.lineTo(w * 0.5f, h * 0.9f); p.moveTo(w * 0.95f, h * 0.41f); p.lineTo(w * 0.5f, h * 0.9f)
        cv.drawPath(p, stroke)
        cv.drawCircle(w * 0.5f, h * 0.93f, w * 0.06f, fill)
    }
}

/** 60-tick dial: ticks fill as the session progresses. */
class DialView(c: Context) : View(c) {
    var frac = 0f
    var big = ""
    var small = ""
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val bigP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create("monospace", Typeface.NORMAL)
    }
    private val smallP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val cx = w / 2; val cy = height / 2f
        val outer = w / 2 - w * 0.03f
        val on = (frac * 60).toInt()
        tick.strokeWidth = w * 0.011f
        for (i in 0 until 60) {
            val len = if (i % 5 == 0) w * 0.08f else w * 0.05f
            val a = Math.toRadians(i * 6.0 - 90)
            val cs = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
            tick.color = if (i < on) C.accent else C.line
            cv.drawLine(cx + outer * cs, cy + outer * sn, cx + (outer - len) * cs, cy + (outer - len) * sn, tick)
        }
        bigP.color = C.ink
        bigP.textSize = w * (if (big.length > 5) 0.135f else 0.19f)
        cv.drawText(big, cx, cy + w * 0.04f, bigP)
        smallP.color = C.mute
        smallP.textSize = w * 0.056f
        cv.drawText(small, cx, cy + w * 0.16f, smallP)
    }
}
