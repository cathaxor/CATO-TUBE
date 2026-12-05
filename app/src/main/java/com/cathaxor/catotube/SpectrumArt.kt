package com.cathaxor.catotube

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

internal class SpectrumArt(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbit = RectF(12f, 18f, 140f, 146f)
    private val center = RectF(44f, 46f, 125f, 126f)
    private val play = Path().apply {
        moveTo(76f, 67f)
        lineTo(105f, 86f)
        lineTo(76f, 105f)
        close()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width, height) / 154f
        val saved = canvas.save()
        canvas.translate((width - 154f * scale) / 2f, (height - 154f * scale) / 2f)
        canvas.scale(scale, scale)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 9f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFFFB85C2.toInt()
        canvas.drawArc(orbit, 310f, 160f, false, paint)
        paint.color = 0xFF91CBFF.toInt()
        canvas.drawArc(orbit, 137f, 125f, false, paint)

        paint.style = Paint.Style.FILL
        paint.color = 0xFF291B61.toInt()
        canvas.save()
        canvas.rotate(-12f, 84f, 86f)
        canvas.drawRoundRect(center, 24f, 24f, paint)
        paint.color = 0xFFFFD87E.toInt()
        canvas.drawPath(play, paint)
        canvas.restore()

        paint.color = 0xFFB1F6DE.toInt()
        canvas.drawCircle(113f, 23f, 10f, paint)
        paint.color = 0xFFFFD87E.toInt()
        canvas.drawCircle(24f, 117f, 8f, paint)
        paint.color = 0xFFFFDAEC.toInt()
        canvas.drawCircle(132f, 112f, 4f, paint)
        canvas.restoreToCount(saved)
    }
}
