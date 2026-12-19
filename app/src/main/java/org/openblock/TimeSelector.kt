package org.openblock

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Hours on the outer ring, minutes on the inner ring. Drag either ring. */
class ConcentricDial(c: Context) : View(c) {
    var hours = 0
    var minutes = 25
    var days = 0
    var locked = false
    var onChange: (() -> Unit)? = null
    private var grab = 0
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tickP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val mono = Typeface.create("monospace", Typeface.NORMAL)

    private val tH get() = width * 0.095f
    private val tM get() = width * 0.08f
    private val rH get() = width / 2f - width * 0.02f - tH / 2
    private val rM get() = rH - tH / 2 - width * 0.045f - tM / 2

    override fun onMeasure(w: Int, h: Int) { val s = MeasureSpec.getSize(w); setMeasuredDimension(s, s) }

    private fun ring(cv: Canvas, r: Float, t: Float, count: Int, major: Int, value: Int) {
        val cx = width / 2f
        track.strokeWidth = t; track.color = C.raised
        cv.drawCircle(cx, cx, r, track)
        tickP.strokeWidth = width * 0.006f
        val dim = (C.mute and 0x00FFFFFF) or 0x66000000
        for (i in 0 until count) {
            val a = Math.toRadians(i * 360.0 / count - 90)
            val cs = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
            val len = if (i % major == 0) t * 0.42f else t * 0.24f
            val r1 = r + t / 2 - t * 0.12f; val r2 = r1 - len
            tickP.color = if (i in 1..value) C.accent else dim
            cv.drawLine(cx + r1 * cs, cx + r1 * sn, cx + r2 * cs, cx + r2 * sn, tickP)
        }
        val a = Math.toRadians(value * 360.0 / count - 90)
        val kx = cx + r * Math.cos(a).toFloat(); val ky = cx + r * Math.sin(a).toFloat()
        fill.color = C.accent; fill.alpha = 50
        cv.drawCircle(kx, ky, t * 0.95f, fill)
        fill.alpha = 255
        cv.drawCircle(kx, ky, t * 0.5f, fill)
        fill.color = C.onAccent
        cv.drawCircle(kx, ky, t * 0.16f, fill)
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val cx = w / 2f
        cv.save()
        if (locked) cv.saveLayerAlpha(0f, 0f, w, w, 90)
        ring(cv, rH, tH, 24, 6, hours)
        ring(cv, rM, tM, 60, 5, minutes)
        if (locked) cv.restore()
        cv.restore()
        txt.typeface = mono; txt.color = C.ink
        if (locked) {
            txt.textSize = w * 0.12f; cv.drawText("15 days", cx, cx + w * 0.03f, txt)
            txt.typeface = Typeface.DEFAULT; txt.color = C.mute; txt.textSize = w * 0.05f
            cv.drawText("longest lock", cx, cx + w * 0.11f, txt)
        } else {
            txt.textSize = w * 0.15f; cv.drawText("%02d:%02d".format(hours, minutes), cx, cx + w * 0.03f, txt)
            txt.typeface = Typeface.DEFAULT; txt.color = C.mute; txt.textSize = w * 0.05f
            cv.drawText(if (days > 0) "+ $days ${if (days == 1) "day" else "days"}" else "hours : minutes", cx, cx + w * 0.11f, txt)
        }
    }

    private fun apply(dx: Float, dy: Float) {
        val a = (Math.toDegrees(atan2(dx, -dy).toDouble()) + 360.0) % 360.0
        if (grab == 1) { val v = (a / 15.0).roundToInt() % 24; if (v != hours) { hours = v; tick() } }
        else if (grab == 2) { val v = (a / 6.0).roundToInt() % 60; if (v != minutes) { minutes = v; tick() } }
    }

    private fun tick() { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); invalidate(); onChange?.invoke() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (locked) return false
        val cx = width / 2f
        val dx = e.x - cx; val dy = e.y - cx; val d = hypot(dx, dy)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val mid = ((rH - tH / 2) + (rM + tM / 2)) / 2
                grab = if (d < rM - tM / 2 - width * 0.05f) 0 else if (d > mid) 1 else 2
                apply(dx, dy)
            }
            MotionEvent.ACTION_MOVE -> apply(dx, dy)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> grab = 0
        }
        return true
    }
}

/** A huge day wheel. Only its top arc fits on screen. Drag sideways to turn it, 0 to 15 days. */
class DayWheelView(c: Context) : View(c) {
    companion object { const val STEP = 22f; const val MAX = 15 }
    private var sel = 0
    var days: Int
        get() = sel
        set(v) { sel = v.coerceIn(0, MAX); rot = -sel * STEP; invalidate() }
    var onChange: (() -> Unit)? = null
    private var rot = 0f
    private var lastX = 0f
    private var anim: ValueAnimator? = null
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tickP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("monospace", Typeface.NORMAL) }
    private val lbl = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(150))

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val r = w * 0.95f
        val top = context.dp(40).toFloat(); val cx = w / 2f; val cy = top + r
        face.color = C.raised; cv.drawCircle(cx, cy, r, face)
        edge.color = C.line; edge.strokeWidth = context.dp(2).toFloat(); cv.drawCircle(cx, cy, r, edge)
        val dim = (C.mute and 0x00FFFFFF) or 0x66000000
        tickP.strokeWidth = context.dp(2).toFloat()
        for (d in 0..MAX) {
            val a = d * STEP + rot
            if (abs(a) > 80f) continue
            val on = abs(a) < STEP / 2
            cv.save(); cv.rotate(a, cx, cy)
            tickP.color = if (d in 1..sel) C.accent else dim
            cv.drawLine(cx, top + context.dp(9), cx, top + context.dp(22), tickP)
            num.color = if (on) C.accent else C.ink
            num.alpha = if (on) 255 else (255 * (1f - abs(a) / 95f)).toInt().coerceIn(50, 255)
            num.textSize = context.dp(if (on) 36 else 22).toFloat()
            cv.drawText(d.toString(), cx, top + context.dp(66), num)
            cv.restore()
            cv.save(); cv.rotate(a + STEP / 2, cx, cy)
            tickP.color = dim
            cv.drawLine(cx, top + context.dp(9), cx, top + context.dp(15), tickP)
            cv.restore()
        }
        face.color = C.accent
        val p = Path()
        p.moveTo(cx - context.dp(9), top - context.dp(14)); p.lineTo(cx + context.dp(9), top - context.dp(14)); p.lineTo(cx, top - context.dp(2)); p.close()
        cv.drawPath(p, face)
        lbl.color = C.mute; lbl.textSize = context.dp(13).toFloat()
        cv.drawText(if (sel == 1) "day" else "days", cx, context.dp(14).toFloat(), lbl)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { anim?.cancel(); lastX = e.x; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {
                rot = (rot + (e.x - lastX) / (width * 0.95f) * 57.3f * 1.2f).coerceIn(-MAX * STEP, 0f)
                lastX = e.x
                val s = (-rot / STEP).roundToInt().coerceIn(0, MAX)
                if (s != sel) { sel = s; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onChange?.invoke() }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                anim = ValueAnimator.ofFloat(rot, -sel * STEP).apply {
                    duration = 200; interpolator = DecelerateInterpolator()
                    addUpdateListener { rot = it.animatedValue as Float; invalidate() }; start()
                }
            }
        }
        return true
    }
}
