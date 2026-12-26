package com.raylegends.beta.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** Icônes vectorielles originales, dessinées au Canvas (aucune image embarquée). */
enum class Glyph { PLAY, GEAR, EXIT, BACK, INFO, CHECK, SPARK, NEXT }

object Glyphs {
    fun draw(canvas: Canvas, glyph: Glyph, cx: Float, cy: Float, size: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = size * 0.11f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when (glyph) {
            Glyph.PLAY -> {
                val path = Path().apply {
                    moveTo(cx - size * 0.26f, cy - size * 0.38f)
                    lineTo(cx + size * 0.40f, cy)
                    lineTo(cx - size * 0.26f, cy + size * 0.38f)
                    close()
                }
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }

            Glyph.GEAR -> {
                canvas.drawCircle(cx, cy, size * 0.24f, paint)
                canvas.drawCircle(cx, cy, size * 0.08f, paint)
                for (index in 0 until 8) {
                    canvas.save()
                    canvas.rotate(index * 45f, cx, cy)
                    canvas.drawLine(cx, cy - size * 0.30f, cx, cy - size * 0.43f, paint)
                    canvas.restore()
                }
            }

            Glyph.EXIT -> {
                val door = RectF(
                    cx - size * 0.42f,
                    cy - size * 0.42f,
                    cx + size * 0.10f,
                    cy + size * 0.42f,
                )
                canvas.drawRoundRect(door, size * 0.12f, size * 0.12f, paint)
                canvas.drawLine(cx + size * 0.08f, cy, cx + size * 0.46f, cy, paint)
                canvas.drawLine(cx + size * 0.28f, cy - size * 0.17f, cx + size * 0.46f, cy, paint)
                canvas.drawLine(cx + size * 0.28f, cy + size * 0.17f, cx + size * 0.46f, cy, paint)
            }

            Glyph.BACK -> {
                canvas.drawLine(cx + size * 0.40f, cy, cx - size * 0.34f, cy, paint)
                canvas.drawLine(cx - size * 0.34f, cy, cx - size * 0.04f, cy - size * 0.30f, paint)
                canvas.drawLine(cx - size * 0.34f, cy, cx - size * 0.04f, cy + size * 0.30f, paint)
            }

            Glyph.INFO -> {
                canvas.drawCircle(cx, cy, size * 0.42f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy - size * 0.20f, size * 0.055f, paint)
                val bar = RectF(
                    cx - size * 0.05f,
                    cy - size * 0.06f,
                    cx + size * 0.05f,
                    cy + size * 0.26f,
                )
                canvas.drawRoundRect(bar, size * 0.05f, size * 0.05f, paint)
            }

            Glyph.CHECK -> {
                val path = Path().apply {
                    moveTo(cx - size * 0.34f, cy + size * 0.02f)
                    lineTo(cx - size * 0.08f, cy + size * 0.28f)
                    lineTo(cx + size * 0.38f, cy - size * 0.28f)
                }
                canvas.drawPath(path, paint)
            }

            Glyph.SPARK -> {
                val path = Path().apply {
                    moveTo(cx, cy - size * 0.46f)
                    quadTo(cx + size * 0.10f, cy - size * 0.10f, cx + size * 0.46f, cy)
                    quadTo(cx + size * 0.10f, cy + size * 0.10f, cx, cy + size * 0.46f)
                    quadTo(cx - size * 0.10f, cy + size * 0.10f, cx - size * 0.46f, cy)
                    quadTo(cx - size * 0.10f, cy - size * 0.10f, cx, cy - size * 0.46f)
                    close()
                }
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }

            Glyph.NEXT -> {
                canvas.drawLine(cx - size * 0.26f, cy - size * 0.30f, cx + size * 0.10f, cy, paint)
                canvas.drawLine(cx + size * 0.10f, cy, cx - size * 0.26f, cy + size * 0.30f, paint)
            }
        }
    }
}
