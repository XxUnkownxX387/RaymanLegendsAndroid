package com.raylegends.beta.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.max

enum class ButtonStyle { PRIMARY, SECONDARY, GHOST, DANGER }

/**
 * Bouton dessiné à la main : coins arrondis, dégradé, icône vectorielle et retour visuel
 * à l'appui. Aucune dépendance AndroidX, aucun drawable XML.
 *
 * Mission K.2 ajoute un halo périphérique, un reflet supérieur, une pastille derrière
 * l'icône et une ondulation de pression. Toutes les animations restent locales au
 * bouton et respectent le réglage système « animations ».
 */
@SuppressLint("ViewConstructor")
class GlowButton(
    context: Context,
    private val label: String,
    private val glyph: Glyph?,
    private val style: ButtonStyle,
    onClick: () -> Unit,
) : View(context) {

    private val ui = Ui(context)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val bounds = RectF()
    private val clipPath = Path()
    private var fillShader: Shader? = null
    private var glossShader: Shader? = null

    private var pressed = false
    private var pressProgress = 0f
    private var rippleX = 0f
    private var rippleY = 0f
    private var pressAnimator: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = label
        minimumHeight = ui.rawDp(48f)
        setOnClickListener { onClick() }
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        fillShader = when (style) {
            ButtonStyle.PRIMARY -> LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Palette.GoldLight, Palette.Gold, Palette.GoldDeep),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP,
            )
            ButtonStyle.SECONDARY -> LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xE61E7A69.toInt(), 0xE60B4A40.toInt(), 0xD9062B26.toInt()),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
            ButtonStyle.GHOST, ButtonStyle.DANGER -> null
        }
        glossShader = LinearGradient(
            0f, 0f, 0f, h * 0.62f,
            intArrayOf(0x4DFFFFFF, 0x12FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val radius = h * 0.32f
        bounds.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)

        // Halo périphérique : deux traits fins plutôt qu'une ombre coûteuse.
        glowPaint.shader = null
        glowPaint.strokeWidth = ui.rawDp(2.4f).toFloat()
        glowPaint.color = when (style) {
            ButtonStyle.PRIMARY -> 0x55FFD36B
            ButtonStyle.SECONDARY -> 0x442DD4BF
            ButtonStyle.GHOST -> 0x1FFFFFFF
            ButtonStyle.DANGER -> 0x33FF7A88
        }
        canvas.drawRoundRect(bounds, radius, radius, glowPaint)
        glowPaint.strokeWidth = ui.rawDp(0.8f).coerceAtLeast(1).toFloat()
        glowPaint.color = when (style) {
            ButtonStyle.PRIMARY -> 0x33FFE29A
            ButtonStyle.SECONDARY -> 0x33A7F3D0
            ButtonStyle.GHOST -> 0x14FFFFFF
            ButtonStyle.DANGER -> 0x22FF7A88
        }
        canvas.drawRoundRect(bounds, radius, radius, glowPaint)

        when (style) {
            ButtonStyle.PRIMARY, ButtonStyle.SECONDARY -> {
                fillPaint.shader = fillShader
                fillPaint.style = Paint.Style.FILL
                canvas.drawRoundRect(bounds, radius, radius, fillPaint)
            }

            ButtonStyle.GHOST -> {
                fillPaint.shader = null
                fillPaint.color = 0x18FFFFFF
                fillPaint.style = Paint.Style.FILL
                canvas.drawRoundRect(bounds, radius, radius, fillPaint)
            }

            ButtonStyle.DANGER -> {
                fillPaint.shader = null
                fillPaint.color = 0x1EFF7A88
                fillPaint.style = Paint.Style.FILL
                canvas.drawRoundRect(bounds, radius, radius, fillPaint)
            }
        }

        // Reflet supérieur et ondulation, découpés aux coins arrondis.
        canvas.save()
        canvas.clipPath(clipPath)
        glossPaint.shader = glossShader
        canvas.drawRect(0f, 0f, w, h * 0.62f, glossPaint)
        glossPaint.shader = null
        if (pressProgress > 0f) {
            val maxRadius = max(w, h) * 0.95f
            ripplePaint.color = if (style == ButtonStyle.PRIMARY) 0x30FFFFFF else 0x24FFFFFF
            ripplePaint.alpha = ((1f - pressProgress * 0.55f) * 0xFF).toInt().coerceIn(0, 255)
            canvas.drawCircle(rippleX, rippleY, maxRadius * pressProgress, ripplePaint)
        }
        if (pressed) {
            overlayPaint.color = if (style == ButtonStyle.PRIMARY) 0x22000000 else 0x1CFFFFFF
            canvas.drawRoundRect(bounds, radius, radius, overlayPaint)
        }
        canvas.restore()

        // Liseré net et trait de lumière supérieur.
        strokePaint.shader = null
        strokePaint.color = when (style) {
            ButtonStyle.PRIMARY -> 0x99FFE29A.toInt()
            ButtonStyle.SECONDARY -> 0x99A7F3D0.toInt()
            ButtonStyle.GHOST -> 0x33FFFFFF
            ButtonStyle.DANGER -> 0x99FF7A88.toInt()
        }
        strokePaint.strokeWidth = ui.rawDp(1.1f).coerceAtLeast(1).toFloat()
        canvas.drawRoundRect(bounds, radius, radius, strokePaint)

        highlightPaint.color = if (style == ButtonStyle.PRIMARY) 0x66FFF6D8 else 0x33E6FFF8
        highlightPaint.strokeWidth = ui.rawDp(0.9f).coerceAtLeast(1).toFloat()
        highlightPaint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(radius, ui.rawDp(1f).toFloat(), w - radius, ui.rawDp(1f).toFloat(), highlightPaint)

        if (isFocused) {
            strokePaint.color = Palette.Gold
            strokePaint.strokeWidth = ui.rawDp(2f).toFloat()
            canvas.drawRoundRect(bounds, radius, radius, strokePaint)
        }

        val textColor = when (style) {
            ButtonStyle.PRIMARY -> Palette.TextOnGold
            ButtonStyle.SECONDARY -> Palette.TextPrimary
            ButtonStyle.GHOST -> Palette.TextSecondary
            ButtonStyle.DANGER -> Palette.Danger
        }
        val iconColor = when (style) {
            ButtonStyle.PRIMARY -> Palette.TextOnGold
            ButtonStyle.SECONDARY -> Palette.LeafLight
            ButtonStyle.GHOST -> Palette.TextSecondary
            ButtonStyle.DANGER -> Palette.Danger
        }

        textPaint.color = textColor
        textPaint.textSize = ui.sp(if (style == ButtonStyle.PRIMARY) 17f else 14f) * ui.density
        textPaint.letterSpacing = if (style == ButtonStyle.PRIMARY) 0.045f else 0.015f

        val iconSize = h * 0.38f
        val gap = if (glyph != null) ui.dp(10f).toFloat() else 0f
        val textWidth = textPaint.measureText(label)
        val contentWidth = (if (glyph != null) iconSize + gap else 0f) + textWidth
        val startX = (w - contentWidth) / 2f
        val centerY = h / 2f

        if (glyph != null) {
            val iconCx = startX + iconSize / 2f
            badgePaint.color = when (style) {
                ButtonStyle.PRIMARY -> 0x33FFFFFF
                ButtonStyle.SECONDARY -> 0x332DD4BF
                ButtonStyle.GHOST -> 0x14FFFFFF
                ButtonStyle.DANGER -> 0x26FF7A88
            }
            canvas.drawCircle(iconCx, centerY, iconSize * 0.66f, badgePaint)
            Glyphs.draw(canvas, glyph, iconCx, centerY, iconSize, iconColor)
        }
        val baseline = centerY - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(label, startX + (if (glyph != null) iconSize + gap else 0f), baseline, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = true
                rippleX = event.x
                rippleY = event.y
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                animatePress(1f, 420L)
                animate().scaleX(0.975f).scaleY(0.975f).setDuration(80L).start()
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                val inside = event.x >= 0f && event.x <= width && event.y >= 0f && event.y <= height
                release()
                if (inside) performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                release()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        pressAnimator = null
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun release() {
        pressed = false
        animatePress(0f, 240L)
        animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
        invalidate()
    }

    private fun animatePress(target: Float, duration: Long) {
        pressAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            pressProgress = target
            invalidate()
            return
        }
        pressAnimator = ValueAnimator.ofFloat(pressProgress, target).apply {
            this.duration = duration
            addUpdateListener {
                pressProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
}
