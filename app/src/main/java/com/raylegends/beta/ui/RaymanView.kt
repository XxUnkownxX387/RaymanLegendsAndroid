package com.raylegends.beta.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Petite figure originale de Rayman en vol, dessinée au Canvas.
 *
 * Mission G : cheveux blonds en pointes, tête ronde, grands yeux, foulard rouge,
 * corps violet, gants et chaussures détachés, Lum doré sur la poitrine. La pose est
 * dynamique et le personnage flotte légèrement en marge du menu, sans jamais masquer
 * les boutons.
 *
 * L'animation (flottement, oscillation, foulard, cheveux) se fige complètement quand
 * le réglage « Animations de l'interface » est désactivé. Les chemins et shaders sont
 * construits une seule fois par taille.
 */
class RaymanView(context: Context) : View(context) {

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val skinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val skinShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hairLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val scarfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shoePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val oval = RectF()
    private val hairPath = Path()
    private val hairLightPath = Path()
    private val scarfTailPath = Path()
    private val scarfBandPath = Path()
    private val bodyPath = Path()
    private val smilePath = Path()
    private val shoePath = Path()

    private var hairShader: Shader? = null
    private var scarfShader: Shader? = null
    private var bodyShader: Shader? = null
    private var glowShader: Shader? = null

    private var unit = 0f
    private var cx = 0f
    private var cy = 0f
    private var headY = 0f
    private var phase = STATIC_PHASE
    private var animator: ValueAnimator? = null

    var animationsEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) start() else stop()
        }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        unit = minOf(width, height).toFloat()
        if (unit <= 0f) return
        cx = width / 2f
        cy = height / 2f + unit * 0.02f
        headY = cy - unit * 0.13f
        buildShaders()
        buildPaths()
    }

    private fun buildShaders() {
        hairShader = LinearGradient(
            cx, headY - unit * 0.30f, cx, headY - unit * 0.02f,
            intArrayOf(Palette.GoldLight, Palette.Gold, Palette.GoldDeep),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        scarfShader = LinearGradient(
            cx - unit * 0.36f, 0f, cx + unit * 0.16f, 0f,
            intArrayOf(0xFFFF8A80.toInt(), 0xFFE53935.toInt(), 0xFFB71C1C.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        bodyShader = LinearGradient(
            cx - unit * 0.16f, 0f, cx + unit * 0.18f, 0f,
            intArrayOf(0xFFA77BFF.toInt(), Palette.Violet, Palette.VioletDeep),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        glowShader = RadialGradient(
            cx, cy - unit * 0.02f, unit * 0.55f,
            intArrayOf(0x44A7F3D0, 0x22FFC53D, 0x00000000),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun buildPaths() {
        val s = unit

        hairPath.reset()
        hairPath.moveTo(cx - 0.160f * s, headY - 0.060f * s)
        hairPath.quadTo(cx - 0.205f * s, headY - 0.185f * s, cx - 0.100f * s, headY - 0.175f * s)
        hairPath.quadTo(cx - 0.130f * s, headY - 0.300f * s, cx - 0.020f * s, headY - 0.205f * s)
        hairPath.quadTo(cx + 0.000f * s, headY - 0.330f * s, cx + 0.070f * s, headY - 0.195f * s)
        hairPath.quadTo(cx + 0.135f * s, headY - 0.285f * s, cx + 0.112f * s, headY - 0.165f * s)
        hairPath.quadTo(cx + 0.205f * s, headY - 0.175f * s, cx + 0.155f * s, headY - 0.045f * s)
        hairPath.close()

        hairLightPath.reset()
        hairLightPath.moveTo(cx - 0.085f * s, headY - 0.195f * s)
        hairLightPath.quadTo(cx - 0.050f * s, headY - 0.278f * s, cx - 0.015f * s, headY - 0.220f * s)
        hairLightPath.quadTo(cx + 0.010f * s, headY - 0.292f * s, cx + 0.052f * s, headY - 0.222f * s)
        hairLightPath.quadTo(cx - 0.005f * s, headY - 0.230f * s, cx - 0.020f * s, headY - 0.205f * s)
        hairLightPath.close()

        // Pan de foulard flottant vers la gauche.
        scarfTailPath.reset()
        scarfTailPath.moveTo(cx - 0.095f * s, headY + 0.170f * s)
        scarfTailPath.quadTo(cx - 0.250f * s, headY + 0.120f * s, cx - 0.390f * s, headY + 0.205f * s)
        scarfTailPath.quadTo(cx - 0.300f * s, headY + 0.235f * s, cx - 0.235f * s, headY + 0.195f * s)
        scarfTailPath.quadTo(cx - 0.185f * s, headY + 0.245f * s, cx - 0.140f * s, headY + 0.215f * s)
        scarfTailPath.close()

        scarfBandPath.reset()
        scarfBandPath.moveTo(cx - 0.118f * s, headY + 0.140f * s)
        scarfBandPath.quadTo(cx, headY + 0.195f * s, cx + 0.118f * s, headY + 0.140f * s)
        scarfBandPath.lineTo(cx + 0.128f * s, headY + 0.205f * s)
        scarfBandPath.quadTo(cx, headY + 0.258f * s, cx - 0.128f * s, headY + 0.205f * s)
        scarfBandPath.close()

        bodyPath.reset()
        bodyPath.moveTo(cx - 0.100f * s, headY + 0.150f * s)
        bodyPath.lineTo(cx + 0.100f * s, headY + 0.150f * s)
        bodyPath.quadTo(cx + 0.145f * s, headY + 0.285f * s, cx + 0.105f * s, headY + 0.425f * s)
        bodyPath.quadTo(cx, headY + 0.470f * s, cx - 0.105f * s, headY + 0.425f * s)
        bodyPath.quadTo(cx - 0.145f * s, headY + 0.285f * s, cx - 0.100f * s, headY + 0.150f * s)
        bodyPath.close()

        smilePath.reset()
        smilePath.moveTo(cx - 0.040f * s, headY + 0.098f * s)
        smilePath.quadTo(cx, headY + 0.128f * s, cx + 0.040f * s, headY + 0.098f * s)

        shoePath.reset()
        shoePath.moveTo(-0.075f * s, -0.020f * s)
        shoePath.quadTo(-0.080f * s, 0.045f * s, -0.030f * s, 0.050f * s)
        shoePath.lineTo(0.070f * s, 0.050f * s)
        shoePath.quadTo(0.095f * s, 0.048f * s, 0.085f * s, 0.010f * s)
        shoePath.quadTo(0.070f * s, -0.025f * s, 0.020f * s, -0.020f * s)
        shoePath.close()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (unit <= 0f) return
        val s = unit
        val tau = (2.0 * PI).toFloat()
        val bob = sin(phase * tau) * s * 0.020f
        val tilt = -0.045f + sin(phase * tau + 0.6f) * 0.028f
        val pulse = 0.5f + 0.5f * sin(phase * tau * 1.3f)

        // Halo doux pour détacher la figure du décor.
        glowPaint.shader = glowShader
        glowPaint.alpha = (80 + 30f * pulse).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, s * 0.55f, glowPaint)

        canvas.save()
        canvas.translate(0f, bob)
        canvas.rotate(tilt, cx, cy)

        // Pan de foulard derrière le corps.
        scarfPaint.shader = scarfShader
        canvas.save()
        canvas.rotate(
            sin(phase * tau + 0.9f) * 4.5f,
            cx - unit * 0.10f, headY + unit * 0.18f,
        )
        canvas.drawPath(scarfTailPath, scarfPaint)
        canvas.restore()

        // Cheveux.
        canvas.save()
        canvas.rotate(sin(phase * tau + 0.3f) * 2.5f, cx, headY)
        hairPaint.shader = hairShader
        canvas.drawPath(hairPath, hairPaint)
        hairLightPaint.color = 0x99FFF3C4.toInt()
        canvas.drawPath(hairLightPath, hairLightPaint)
        canvas.restore()

        drawHead(canvas)
        drawBody(canvas)

        // Gants détachés, avec un léger décalage propre.
        drawGlove(
            canvas,
            cx - 0.315f * s + sin(phase * tau + 1.4f) * s * 0.010f,
            headY + 0.300f * s + cos(phase * tau + 1.4f) * s * 0.008f,
            0.058f * s,
        )
        drawGlove(
            canvas,
            cx + 0.330f * s + sin(phase * tau + 2.1f) * s * 0.010f,
            headY + 0.170f * s + cos(phase * tau + 2.1f) * s * 0.009f,
            0.052f * s,
        )

        // Chaussures détachées.
        drawShoe(canvas, cx - 0.115f * s, headY + 0.505f * s, s, 0.95f)
        drawShoe(canvas, cx + 0.135f * s, headY + 0.545f * s, s, 1.05f)

        canvas.restore()
    }

    private fun drawHead(canvas: Canvas) {
        val s = unit
        skinPaint.color = 0xFFFFE8CD.toInt()
        oval.set(
            cx - 0.155f * s, headY - 0.165f * s,
            cx + 0.155f * s, headY + 0.165f * s,
        )
        canvas.drawOval(oval, skinPaint)

        skinShadePaint.color = 0x2ED08B57
        oval.set(
            cx - 0.155f * s, headY + 0.020f * s,
            cx + 0.155f * s, headY + 0.165f * s,
        )
        canvas.drawOval(oval, skinShadePaint)

        linePaint.color = 0x66301506
        linePaint.strokeWidth = s * 0.010f
        oval.set(
            cx - 0.155f * s, headY - 0.165f * s,
            cx + 0.155f * s, headY + 0.165f * s,
        )
        canvas.drawOval(oval, linePaint)

        val eyeW = s * 0.074f
        val eyeH = s * 0.098f
        eyePaint.color = 0xFFF9FDFB.toInt()
        pupilPaint.color = 0xFF16231F.toInt()
        drawEye(canvas, cx - 0.050f * s, headY - 0.012f * s, eyeW, eyeH)
        drawEye(canvas, cx + 0.050f * s, headY - 0.012f * s, eyeW, eyeH)

        skinShadePaint.color = 0xFFE8A87C.toInt()
        canvas.drawCircle(cx, headY + 0.062f * s, s * 0.024f, skinShadePaint)
        highlightPaint.color = 0x66FFFFFF
        canvas.drawCircle(cx - s * 0.007f, headY + 0.055f * s, s * 0.009f, highlightPaint)

        linePaint.color = 0xAA5A2A12.toInt()
        linePaint.strokeWidth = s * 0.011f
        canvas.drawPath(smilePath, linePaint)
    }

    private fun drawEye(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        oval.set(x - w / 2f, y - h / 2f, x + w / 2f, y + h / 2f)
        canvas.drawOval(oval, eyePaint)
        oval.set(x - w * 0.20f, y - h * 0.12f, x + w * 0.20f, y + h * 0.34f)
        canvas.drawOval(oval, pupilPaint)
        highlightPaint.color = 0xCCFFFFFF.toInt()
        canvas.drawCircle(x - w * 0.09f, y - h * 0.16f, w * 0.10f, highlightPaint)
    }

    private fun drawBody(canvas: Canvas) {
        val s = unit
        bodyPaint.shader = bodyShader
        canvas.drawPath(bodyPath, bodyPaint)
        linePaint.color = 0x660F0524
        linePaint.strokeWidth = s * 0.010f
        canvas.drawPath(bodyPath, linePaint)

        // Foulard noué.
        scarfPaint.shader = scarfShader
        canvas.drawPath(scarfBandPath, scarfPaint)
        linePaint.color = 0x5570120D
        linePaint.strokeWidth = s * 0.008f
        canvas.drawPath(scarfBandPath, linePaint)

        // Lum doré de poitrine.
        highlightPaint.color = 0x44FFC53D
        canvas.drawCircle(cx, headY + 0.335f * s, s * 0.048f, highlightPaint)
        highlightPaint.color = Palette.Gold
        canvas.drawCircle(cx, headY + 0.335f * s, s * 0.028f, highlightPaint)
        highlightPaint.color = Palette.GoldLight
        canvas.drawCircle(
            cx - s * 0.007f, headY + 0.328f * s, s * 0.012f, highlightPaint,
        )
    }

    private fun drawGlove(canvas: Canvas, x: Float, y: Float, radius: Float) {
        linePaint.color = 0x55221914
        linePaint.strokeWidth = radius * 0.22f
        glovePaint.color = 0xFFF7FBFA.toInt()
        canvas.drawCircle(x, y, radius, glovePaint)
        canvas.drawCircle(x, y, radius, linePaint)
        highlightPaint.color = 0x99FFFFFF.toInt()
        canvas.drawCircle(x - radius * 0.30f, y - radius * 0.32f, radius * 0.36f, highlightPaint)

        // Manchette violette côté corps.
        val cuffX = if (x < cx) x + radius * 0.95f else x - radius * 0.95f
        bodyPaint.shader = null
        bodyPaint.color = Palette.VioletDeep
        oval.set(
            cuffX - radius * 0.26f, y - radius * 0.52f,
            cuffX + radius * 0.26f, y + radius * 0.52f,
        )
        canvas.drawOval(oval, bodyPaint)
    }

    private fun drawShoe(canvas: Canvas, x: Float, y: Float, s: Float, scale: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        shoePaint.color = Palette.Gold
        canvas.drawPath(shoePath, shoePaint)
        linePaint.color = 0x66261908
        linePaint.strokeWidth = s * 0.008f
        canvas.drawPath(shoePath, linePaint)

        highlightPaint.color = Palette.GoldLight
        oval.set(-0.060f * s, -0.016f * s, 0.010f * s, 0.024f * s)
        canvas.drawOval(oval, highlightPaint)

        // Chaussette blanche détachée au-dessus.
        glovePaint.color = 0xFFF7FBFA.toInt()
        oval.set(-0.045f * s, -0.090f * s, 0.040f * s, -0.030f * s)
        canvas.drawOval(oval, glovePaint)
        canvas.restore()
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !animationsEnabled) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 9_000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
        phase = STATIC_PHASE
        invalidate()
    }

    private companion object {
        const val STATIC_PHASE = 0.28f
    }
}
