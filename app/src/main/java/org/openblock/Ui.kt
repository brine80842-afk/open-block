package org.openblock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View

object C {
    val bg = 0xFFF4F6F8.toInt()
    val surface = 0xFFFFFFFF.toInt()
    val ink = 0xFF0F1B2D.toInt()
    val mute = 0xFF66758A.toInt()
    val line = 0xFFDDE3EA.toInt()
    val teal = 0xFF0E7C7B.toInt()
    val tealSoft = 0xFFD7EFEC.toInt()
    val warn = 0xFFFFF1CC.toInt()
}

/** 60-tick dial: ticks fill as the session progresses. */
class DialView(c: Context) : View(c) {
    var frac = 0f
    var big = ""
    var small = ""
    var dark = false
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val bigP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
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
            val x1 = cx + (outer * Math.cos(a)).toFloat(); val y1 = cy + (outer * Math.sin(a)).toFloat()
            val x2 = cx + ((outer - len) * Math.cos(a)).toFloat(); val y2 = cy + ((outer - len) * Math.sin(a)).toFloat()
            tick.color = if (i < on) (if (dark) 0xFF5FD4C8.toInt() else C.teal) else (if (dark) 0x33FFFFFF else C.line)
            cv.drawLine(x1, y1, x2, y2, tick)
        }
        bigP.color = if (dark) 0xFFFFFFFF.toInt() else C.ink
        bigP.textSize = w * 0.2f
        cv.drawText(big, cx, cy + w * 0.05f, bigP)
        smallP.color = if (dark) 0xAAFFFFFF.toInt() else C.mute
        smallP.textSize = w * 0.058f
        cv.drawText(small, cx, cy + w * 0.17f, smallP)
    }
}
