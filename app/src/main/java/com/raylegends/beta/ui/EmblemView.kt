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
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * Emblème original du projet : médaillon « Clairière des Songes ».
 *
 * Mission G : le monogramme « R » est remplacé par une figure originale inspirée de
 * l'univers de Rayman — tête ronde, cheveux blonds en pointes, foulard rouge, gants
 * blancs détachés, chaussures dorées et Lum. L'anneau extérieur mêle vert, or et
 * turquoise ; trois points lumineux y orbitent lentement.
 *
 * Le dessin reste lisible à 48–64 dp et sert de base à l'icône adaptative de
 * l'application. Tous les shaders, chemins et rectangles sont préparés une seule fois
 * par taille : aucune allocation pendant l'animation.
 */
class EmblemView(context: Context) : View(context) {

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val skinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val skinShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val hairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hairLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val scarfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val scarfShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shoePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val lumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val oval = RectF()
    private val hairPath = Path()
    private val hairLightPath = Path()
    private val scarfPath = Path()
    private val scarfTailPath = Path()
    private val bodyPath = Path()
    private val mouthPath = Path()

    private var glowShader: Shader? = null
    private var ringShader: Shader? = null
    private var discShader: Shader? = null
    private var hairShader: Shader? = null
    private var scarfShader: Shader? = null
    private var bodyShader: Shader? = null
    private var lumShader: Shader? = null

    private var centerX = 0f
    private var centerY = 0f
    private var size = 0f
    private var headY = 0f
    private var rotation = 0f
    private var animator: ValueAnimator? = null

    var animationsEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) start() else stop()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val side = minOf(width, height).coerceAtLeast(1)
        setMeasuredDimension(side, side)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        size = minOf(width, height).toFloat()
        if (size <= 0f) return
        centerX = width / 2f
        centerY = height / 2f
        headY = centerY - size * 0.055f
        buildShaders()
        buildPaths()
    }

    private fun buildShaders() {
        glowShader = RadialGradient(
            centerX, centerY, size * 0.62f,
            intArrayOf(0x66FFC53D, 0x332DD4BF, 0x00000000),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP,
        )
        ringShader = SweepGradient(
            centerX, centerY,
            intArrayOf(
                Palette.LeafGreen, Palette.Gold, Palette.Turquoise,
                Palette.VioletSoft, Palette.LeafGreen,
            ),
            floatArrayOf(0f, 0.26f, 0.54f, 0.78f, 1f),
        )
        discShader = RadialGradient(
            centerX - size * 0.09f, centerY - size * 0.12f, size * 0.48f,
            intArrayOf(0xFF155E56.toInt(), 0xFF0A322D.toInt(), 0xFF041B18.toInt()),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        hairShader = LinearGradient(
            centerX, headY - size * 0.28f, centerX, headY - size * 0.05f,
            intArrayOf(Palette.GoldLight, Palette.Gold, Palette.GoldDeep),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        scarfShader = LinearGradient(
            centerX - size * 0.18f, 0f, centerX + size * 0.24f, 0f,
            intArrayOf(0xFFFF8A80.toInt(), 0xFFE53935.toInt(), 0xFFB71C1C.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        bodyShader = LinearGradient(
            centerX - size * 0.16f, 0f, centerX + size * 0.18f, 0f,
            intArrayOf(0xFF9B6BFF.toInt(), Palette.Violet, Palette.VioletDeep),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        lumShader = RadialGradient(
            centerX, centerY, size * 0.10f,
            intArrayOf(0xFFFFF7D6.toInt(), 0xCCFFD75E.toInt(), 0x00FFC53D),
            floatArrayOf(0f, 0.40f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun buildPaths() {
        val s = size
        val cx = centerX
        val hy = headY

        // Couronne de cheveux blonds en pointes, dessinée derrière la tête.
        hairPath.reset()
        hairPath.moveTo(cx - 0.175f * s, hy - 0.090f * s)
        hairPath.quadTo(cx - 0.225f * s, hy - 0.205f * s, cx - 0.120f * s, hy - 0.185f * s)
        hairPath.quadTo(cx - 0.150f * s, hy - 0.300f * s, cx - 0.035f * s, hy - 0.225f * s)
        hairPath.quadTo(cx - 0.020f * s, hy - 0.345f * s, cx + 0.060f * s, hy - 0.230f * s)
        hairPath.quadTo(cx + 0.120f * s, hy - 0.310f * s, cx + 0.115f * s, hy - 0.190f * s)
        hairPath.quadTo(cx + 0.210f * s, hy - 0.205f * s, cx + 0.160f * s, hy - 0.075f * s)
        hairPath.close()

        hairLightPath.reset()
        hairLightPath.moveTo(cx - 0.100f * s, hy - 0.205f * s)
        hairLightPath.quadTo(cx - 0.060f * s, hy - 0.295f * s, cx - 0.020f * s, hy - 0.240f * s)
        hairLightPath.quadTo(cx + 0.012f * s, hy - 0.315f * s, cx + 0.055f * s, hy - 0.240f * s)
        hairLightPath.quadTo(cx - 0.005f * s, hy - 0.245f * s, cx - 0.020f * s, hy - 0.220f * s)
        hairLightPath.close()

        // Foulard rouge : bande autour du cou et pan flottant vers la droite.
        scarfPath.reset()
        scarfPath.moveTo(cx - 0.150f * s, hy + 0.090f * s)
        scarfPath.quadTo(cx, hy + 0.140f * s, cx + 0.150f * s, hy + 0.090f * s)
        scarfPath.lineTo(cx + 0.150f * s, hy + 0.145f * s)
        scarfPath.quadTo(cx, hy + 0.195f * s, cx - 0.150f * s, hy + 0.145f * s)
        scarfPath.close()

        scarfTailPath.reset()
        scarfTailPath.moveTo(cx + 0.115f * s, hy + 0.120f * s)
        scarfTailPath.quadTo(cx + 0.230f * s, hy + 0.100f * s, cx + 0.320f * s, hy + 0.165f * s)
        scarfTailPath.quadTo(cx + 0.245f * s, hy + 0.190f * s, cx + 0.190f * s, hy + 0.160f * s)
        scarfTailPath.quadTo(cx + 0.170f * s, hy + 0.130f * s, cx + 0.115f * s, hy + 0.150f * s)
        scarfTailPath.close()

        // Buste violet.
        bodyPath.reset()
        bodyPath.moveTo(cx - 0.115f * s, hy + 0.125f * s)
        bodyPath.lineTo(cx + 0.115f * s, hy + 0.125f * s)
        bodyPath.quadTo(cx + 0.165f * s, hy + 0.245f * s, cx + 0.140f * s, hy + 0.335f * s)
        bodyPath.lineTo(cx - 0.140f * s, hy + 0.335f * s)
        bodyPath.quadTo(cx - 0.165f * s, hy + 0.245f * s, cx - 0.115f * s, hy + 0.125f * s)
        bodyPath.close()

        // Petit sourire.
        mouthPath.reset()
        mouthPath.moveTo(cx - 0.045f * s, hy + 0.075f * s)
        mouthPath.quadTo(cx, hy + 0.105f * s, cx + 0.045f * s, hy + 0.075f * s)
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
        if (size <= 0f) return
        val s = size
        val cx = centerX
        val cy = centerY
        val pulse = 0.5f + 0.5f * sin((rotation * PI / 180.0) * 0.9).toFloat()

        // Halo turquoise / doré, animé très lentement.
        glowPaint.shader = glowShader
        glowPaint.alpha = (110 + 50f * pulse).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, s * 0.60f, glowPaint)

        // Anneau extérieur fin + anneau principal tricolore.
        ringPaint.shader = ringShader
        ringPaint.alpha = 70
        ringPaint.strokeWidth = s * 0.011f
        canvas.drawCircle(cx, cy, s * 0.466f, ringPaint)
        ringPaint.alpha = 255
        ringPaint.strokeWidth = s * 0.055f
        canvas.drawCircle(cx, cy, s * 0.406f, ringPaint)

        // Disque de clairière.
        discPaint.shader = discShader
        canvas.drawCircle(cx, cy, s * 0.345f, discPaint)
        rimPaint.color = 0x66B9F6E4.toInt()
        rimPaint.strokeWidth = s * 0.010f
        canvas.drawCircle(cx, cy, s * 0.345f, rimPaint)

        drawHair(canvas)
        drawHead(canvas)
        drawBody(canvas)
        drawScarf(canvas, pulse)

        // Gants blancs détachés.
        drawGlove(canvas, cx - 0.258f * s, hy() + 0.170f * s, s * 0.050f)
        drawGlove(canvas, cx + 0.258f * s, hy() + 0.145f * s, s * 0.046f)

        // Chaussures dorées détachées, au bas du médaillon.
        drawShoe(canvas, cx - 0.080f * s, hy() + 0.352f * s, s * 0.070f)
        drawShoe(canvas, cx + 0.075f * s, hy() + 0.362f * s, s * 0.062f)

        drawLum(canvas, cx + 0.235f * s, hy() - 0.205f * s + sin(rotation * PI / 180.0).toFloat() * s * 0.012f, pulse)

        // Trois points lumineux en orbite, rappel des Lums.
        canvas.save()
        canvas.rotate(rotation, cx, cy)
        drawOrbitDot(canvas, cx + s * 0.406f, cy, s * 0.030f, Palette.GoldLight)
        drawOrbitDot(
            canvas, cx - s * 0.287f, cy - s * 0.287f, s * 0.024f, Palette.LeafLight,
        )
        drawOrbitDot(
            canvas, cx - s * 0.287f, cy + s * 0.287f, s * 0.021f, Palette.Turquoise,
        )
        canvas.restore()
    }

    private fun hy(): Float = headY

    private fun drawHair(canvas: Canvas) {
        canvas.save()
        canvas.rotate(sin(rotation * PI / 90.0).toFloat() * 1.6f, centerX, headY)
        hairPaint.shader = hairShader
        canvas.drawPath(hairPath, hairPaint)
        hairLightPaint.color = 0x99FFF3C4.toInt()
        canvas.drawPath(hairLightPath, hairLightPaint)
        canvas.restore()
    }

    private fun drawHead(canvas: Canvas) {
        skinPaint.color = 0xFFFFE8CD.toInt()
        oval.set(
            centerX - size * 0.168f, headY - size * 0.175f,
            centerX + size * 0.168f, headY + size * 0.175f,
        )
        canvas.drawOval(oval, skinPaint)

        skinShadePaint.color = 0x33D08B57
        oval.set(
            centerX - size * 0.168f, headY + size * 0.030f,
            centerX + size * 0.168f, headY + size * 0.175f,
        )
        canvas.drawOval(oval, skinShadePaint)

        outlinePaint.color = 0x55301506
        outlinePaint.strokeWidth = size * 0.010f
        oval.set(
            centerX - size * 0.168f, headY - size * 0.175f,
            centerX + size * 0.168f, headY + size * 0.175f,
        )
        canvas.drawOval(oval, outlinePaint)

        // Grands yeux blancs, pupilles sombres et reflets.
        val eyeW = size * 0.076f
        val eyeH = size * 0.100f
        eyePaint.color = 0xFFF9FDFB.toInt()
        pupilPaint.color = 0xFF16231F.toInt()

        drawEye(canvas, centerX - size * 0.052f, headY - size * 0.020f, eyeW, eyeH)
        drawEye(canvas, centerX + size * 0.052f, headY - size * 0.020f, eyeW, eyeH)

        // Petit nez rond.
        skinShadePaint.color = 0xFFE8A87C.toInt()
        canvas.drawCircle(centerX, headY + size * 0.050f, size * 0.024f, skinShadePaint)
        highlightPaint.color = 0x66FFFFFF
        canvas.drawCircle(
            centerX - size * 0.007f, headY + size * 0.043f, size * 0.009f, highlightPaint,
        )

        outlinePaint.color = 0xAA5A2A12.toInt()
        outlinePaint.strokeWidth = size * 0.012f
        canvas.drawPath(mouthPath, outlinePaint)
    }

    private fun drawEye(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        oval.set(x - w / 2f, y - h / 2f, x + w / 2f, y + h / 2f)
        canvas.drawOval(oval, eyePaint)
        oval.set(
            x - w * 0.21f, y - h * 0.15f,
            x + w * 0.21f, y + h * 0.33f,
        )
        canvas.drawOval(oval, pupilPaint)
        highlightPaint.color = 0xCCFFFFFF.toInt()
        canvas.drawCircle(x - w * 0.10f, y - h * 0.18f, w * 0.10f, highlightPaint)
    }

    private fun drawScarf(canvas: Canvas, pulse: Float) {
        scarfPaint.shader = scarfShader
        canvas.drawPath(scarfPath, scarfPaint)

        canvas.save()
        canvas.rotate(
            (sin((rotation + 40f) * PI / 90.0).toFloat() * 3f) - pulse * 1.5f,
            centerX + size * 0.115f, headY + size * 0.135f,
        )
        canvas.drawPath(scarfTailPath, scarfPaint)
        canvas.restore()

        scarfShadePaint.color = 0x33000000
        oval.set(
            centerX - size * 0.150f, headY + size * 0.145f,
            centerX + size * 0.150f, headY + size * 0.180f,
        )
        canvas.drawOval(oval, scarfShadePaint)
    }

    private fun drawBody(canvas: Canvas) {
        bodyPaint.shader = bodyShader
        canvas.drawPath(bodyPath, bodyPaint)
        outlinePaint.color = 0x660F0524
        outlinePaint.strokeWidth = size * 0.010f
        canvas.drawPath(bodyPath, outlinePaint)

        // Petit Lum doré en guise de badge de poitrine.
        lumPaint.color = Palette.Gold
        canvas.drawCircle(centerX, headY + size * 0.230f, size * 0.030f, lumPaint)
        lumPaint.color = Palette.GoldLight
        canvas.drawCircle(
            centerX - size * 0.007f, headY + size * 0.223f, size * 0.013f, lumPaint,
        )
        bodyShadePaint.color = 0x33000000
        oval.set(
            centerX - size * 0.140f, headY + size * 0.305f,
            centerX + size * 0.140f, headY + size * 0.335f,
        )
        canvas.drawOval(oval, bodyShadePaint)
    }

    private fun drawGlove(canvas: Canvas, x: Float, y: Float, radius: Float) {
        outlinePaint.color = 0x55221A14
        outlinePaint.strokeWidth = radius * 0.22f
        glovePaint.color = 0xFFF7FBFA.toInt()
        canvas.drawCircle(x, y, radius, glovePaint)
        canvas.drawCircle(x, y, radius, outlinePaint)
        highlightPaint.color = 0x99FFFFFF.toInt()
        canvas.drawCircle(x - radius * 0.28f, y - radius * 0.30f, radius * 0.36f, highlightPaint)
    }

    private fun drawShoe(canvas: Canvas, x: Float, y: Float, width: Float) {
        shoePaint.color = Palette.Gold
        oval.set(x - width / 2f, y - width * 0.34f, x + width / 2f, y + width * 0.34f)
        canvas.drawOval(oval, shoePaint)
        shoePaint.color = Palette.GoldLight
        oval.set(
            x - width * 0.34f, y - width * 0.30f,
            x + width * 0.10f, y + width * 0.04f,
        )
        canvas.drawOval(oval, shoePaint)
        shoePaint.color = 0xFFF7FBFA.toInt()
        oval.set(
            x - width * 0.42f, y - width * 0.62f,
            x + width * 0.10f, y - width * 0.26f,
        )
        canvas.drawOval(oval, shoePaint)
    }

    private fun drawLum(canvas: Canvas, x: Float, y: Float, pulse: Float) {
        lumPaint.shader = lumShader
        lumPaint.alpha = (190 + 60f * pulse).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(0.95f + 0.10f * pulse, 0.95f + 0.10f * pulse)
        canvas.translate(-centerX, -centerY)
        // Le shader est centré sur le médaillon : on dessine le halo autour du Lum.
        glowPaint.shader = lumShader
        glowPaint.alpha = lumPaint.alpha
        canvas.drawCircle(centerX, centerY, size * 0.10f, glowPaint)
        canvas.restore()

        lumPaint.shader = null
        lumPaint.alpha = 255
        lumPaint.color = Palette.GoldLight
        canvas.drawCircle(x, y, size * 0.032f, lumPaint)
        highlightPaint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(x - size * 0.009f, y - size * 0.009f, size * 0.011f, highlightPaint)

        // Petite étincelle à quatre branches.
        outlinePaint.color = 0xCCFFE29A.toInt()
        outlinePaint.strokeWidth = size * 0.011f
        val r = size * 0.055f
        canvas.drawLine(x - r, y, x + r, y, outlinePaint)
        canvas.drawLine(x, y - r, x, y + r, outlinePaint)
    }

    private fun drawOrbitDot(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        dotPaint.color = color
        dotPaint.alpha = 55
        canvas.drawCircle(x, y, radius * 2.1f, dotPaint)
        dotPaint.alpha = 255
        canvas.drawCircle(x, y, radius, dotPaint)
        dotPaint.color = 0xFFFFFFFF.toInt()
        dotPaint.alpha = 170
        canvas.drawCircle(x - radius * 0.26f, y - radius * 0.26f, radius * 0.34f, dotPaint)
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !animationsEnabled) return
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 26_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                rotation = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
        rotation = 0f
        invalidate()
    }
}
