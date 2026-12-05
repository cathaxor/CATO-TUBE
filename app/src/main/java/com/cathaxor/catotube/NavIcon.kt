package com.cathaxor.catotube

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

internal class NavIcon(context: Context, tab: String, color: Int) : View(context) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.7f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val glyph = Path().apply {
        when (tab) {
            "Home" -> {
                moveTo(3f, 11f); lineTo(12f, 3.5f); lineTo(21f, 11f)
                moveTo(5.5f, 9.5f); lineTo(5.5f, 20f); lineTo(10f, 20f); lineTo(10f, 15f)
                lineTo(14f, 15f); lineTo(14f, 20f); lineTo(18.5f, 20f); lineTo(18.5f, 9.5f)
            }
            "Downloads" -> {
                moveTo(12f, 3f); lineTo(12f, 15f)
                moveTo(8f, 11.5f); lineTo(12f, 15.5f); lineTo(16f, 11.5f)
                moveTo(4f, 15f); lineTo(4f, 20f); lineTo(20f, 20f); lineTo(20f, 15f)
            }
            "Settings" -> {
                moveTo(4f, 6f); lineTo(20f, 6f)
                moveTo(4f, 12f); lineTo(20f, 12f)
                moveTo(4f, 18f); lineTo(20f, 18f)
                moveTo(8f, 4f); lineTo(8f, 8f)
                moveTo(15f, 10f); lineTo(15f, 14f)
                moveTo(9f, 16f); lineTo(9f, 20f)
            }
            "Browse" -> {
                addCircle(12f, 12f, 8.5f, Path.Direction.CW)
                moveTo(15.5f, 8.5f)
                lineTo(13.8f, 13.8f)
                lineTo(8.5f, 15.5f)
                lineTo(10.2f, 10.2f)
                close()
            }
            "Torrents" -> {
                moveTo(6.3f, 17.7f)
                lineTo(12f, 6.4f)
                lineTo(17.7f, 17.7f)
                lineTo(6.3f, 17.7f)
                addCircle(12f, 5.2f, 2.3f, Path.Direction.CW)
                addCircle(5.5f, 18.3f, 2.3f, Path.Direction.CW)
                addCircle(18.5f, 18.3f, 2.3f, Path.Direction.CW)
            }
            "Video" -> {
                addRoundRect(3f, 5f, 21f, 19f, 3f, 3f, Path.Direction.CW)
                moveTo(10f, 9f)
                lineTo(15.5f, 12f)
                lineTo(10f, 15f)
                close()
            }
            "Audio" -> {
                moveTo(9f, 16.5f)
                lineTo(9f, 6f)
                lineTo(19f, 4f)
                lineTo(19f, 14.5f)
                addOval(3.5f, 14.5f, 9f, 19.2f, Path.Direction.CW)
                addOval(13.5f, 12.5f, 19f, 17.2f, Path.Direction.CW)
            }
            "GitHub" -> {
                moveTo(8f, 6f)
                lineTo(3f, 12f)
                lineTo(8f, 18f)
                moveTo(16f, 6f)
                lineTo(21f, 12f)
                lineTo(16f, 18f)
                moveTo(14f, 5f)
                lineTo(10f, 19f)
            }
            "Instagram" -> {
                addRoundRect(3.5f, 3.5f, 20.5f, 20.5f, 4.5f, 4.5f, Path.Direction.CW)
                addCircle(12f, 12f, 3.8f, Path.Direction.CW)
                addCircle(16.7f, 7.4f, 0.6f, Path.Direction.CW)
            }
            else -> {
                addCircle(12f, 7.5f, 3.5f, Path.Direction.CW)
                moveTo(4.5f, 20f); cubicTo(4.5f, 12f, 19.5f, 12f, 19.5f, 20f)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = 20f * resources.displayMetrics.density
        val saved = canvas.save()
        canvas.translate((width - size) / 2, (height - size) / 2)
        canvas.scale(size / 24, size / 24)
        canvas.drawPath(glyph, stroke)
        canvas.restoreToCount(saved)
    }
}
