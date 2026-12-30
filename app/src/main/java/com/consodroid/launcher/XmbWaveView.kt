package com.consodroid.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

class XmbWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var phase = 0f
    private var primaryColor = Color.parseColor("#E60012")
    private var bgTopColor = Color.parseColor("#0A0507")
    private var bgBottomColor = Color.parseColor("#1C080E")

    private val bgPaint = Paint()
    private val wavePaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wavePaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }

    private val path1 = Path()
    private val path2 = Path()
    private val linePath = Path()

    fun setThemePalette(accentHex: String, darkTopHex: String, darkBottomHex: String) {
        primaryColor = Color.parseColor(accentHex)
        bgTopColor = Color.parseColor(darkTopHex)
        bgBottomColor = Color.parseColor(darkBottomHex)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        bgPaint.shader = LinearGradient(0f, 0f, 0f, h, bgTopColor, bgBottomColor, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        path1.reset()
        path1.moveTo(0f, h)
        var x = 0f
        while (x <= w + 20f) {
            val y = h * 0.56f + sin((x / w * 3.8f) + phase).toFloat() * (h * 0.08f)
            path1.lineTo(x, y)
            x += 20f
        }
        path1.lineTo(w, h)
        path1.close()
        wavePaint1.color = Color.argb(45, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        canvas.drawPath(path1, wavePaint1)

        path2.reset()
        linePath.reset()
        path2.moveTo(0f, h)
        x = 0f
        while (x <= w + 20f) {
            val y = h * 0.62f + sin((x / w * 4.5f) - phase * 1.3f).toFloat() * (h * 0.065f)
            if (x == 0f) linePath.moveTo(x, y) else linePath.lineTo(x, y)
            path2.lineTo(x, y)
            x += 20f
        }
        path2.lineTo(w, h)
        path2.close()

        wavePaint2.color = Color.argb(75, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        canvas.drawPath(path2, wavePaint2)

        glowLinePaint.color = Color.argb(180, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        canvas.drawPath(linePath, glowLinePaint)

        phase += 0.022f
        postInvalidateOnAnimation()
    }
}
