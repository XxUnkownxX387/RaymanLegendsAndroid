package com.raylegends.beta.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Affiche le fond panoramique fourni, sans jamais le redessiner ni le déformer.
 *
 * Le cadrage est un `centerCrop` calculé avec une **échelle uniforme** : le ratio
 * du bitmap est toujours conservé. En portrait, le même fichier est recadré
 * autour d'un point focal légèrement décalé à gauche plutôt que comprimé.
 *
 * Mission K.2 ajoute une respiration très lente du cadrage et des particules
 * préallouées (poussières dorées et turquoise) qui dérivent et scintillent.
 * Aucune allocation, aucun `Random` et aucune création de bitmap dans [onDraw] :
 * les tableaux sont remplis lors du changement de taille. Le tout respecte le
 * réglage « animations » et le mode « animations réduites » du système.
 */
class ArtworkBackdropView(context: Context) : View(context) {

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val particleGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()

    private var bitmap: Bitmap? = null
    private var scrim: LinearGradient? = null
    private var loadToken = 0

    private var portrait = false
    private var animator: ValueAnimator? = null
    private var phase = 0f
    private var driftX = 0f
    private var driftY = 0f

    private var particlesReady = false
    private val particleX = FloatArray(PARTICLE_COUNT)
    private val particleY = FloatArray(PARTICLE_COUNT)
    private val particleRadius = FloatArray(PARTICLE_COUNT)
    private val particleDrift = FloatArray(PARTICLE_COUNT)
    private val particleSpeed = FloatArray(PARTICLE_COUNT)
    private val particlePhase = FloatArray(PARTICLE_COUNT)
    private val particleAlpha = FloatArray(PARTICLE_COUNT)
    private val particleWarm = BooleanArray(PARTICLE_COUNT)

    /** Voile sombre supplémentaire, utilisé par l'écran Paramètres. */
    var dimAmount: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 0.75f)
            if (field == clamped) return
            field = clamped
            invalidate()
        }

    var animationsEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) startMotion() else stopMotion()
        }

    init {
        setBackgroundColor(Palette.BackgroundBottom)
        isClickable = false
        isFocusable = false
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        portrait = height > width
        seedParticles(width, height)
        buildScrim(width, height)
        loadBackdrop(width)
        updateMatrix()
        startMotion()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startMotion()
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) startMotion() else stopMotion()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) startMotion() else stopMotion()
    }

    private fun loadBackdrop(width: Int) {
        val token = ++loadToken
        Thread {
            val decoded = Artwork.decodeBackdrop(context, width)
            post {
                if (token != loadToken) {
                    decoded?.recycle()
                    return@post
                }
                val previous = bitmap
                bitmap = decoded
                if (previous != null && previous !== decoded && !previous.isRecycled) {
                    previous.recycle()
                }
                updateMatrix()
                invalidate()
            }
        }.apply {
            name = "artwork-backdrop"
            isDaemon = true
        }.start()
    }

    /**
     * `centerCrop` avec une seule échelle pour X et Y : le ratio source est
     * strictement préservé. `OVERSCAN` laisse une marge pour la parallaxe.
     */
    private fun updateMatrix() {
        val bmp = bitmap ?: return
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()
        if (viewWidth <= 0f || viewHeight <= 0f || bmp.width <= 0 || bmp.height <= 0) return

        val scale = max(viewWidth / bmp.width, viewHeight / bmp.height) * OVERSCAN
        val drawnWidth = bmp.width * scale
        val drawnHeight = bmp.height * scale

        val focusX = if (portrait) 0.42f else 0.50f
        val focusY = if (portrait) 0.50f else 0.46f
        val dx = (viewWidth - drawnWidth) * focusX
        val dy = (viewHeight - drawnHeight) * focusY

        matrix.setScale(scale, scale)
        matrix.postTranslate(dx, dy)
    }

    private fun buildScrim(width: Int, height: Int) {
        if (width <= 0 || height <= 0) {
            scrim = null
            return
        }
        val dark = 0xE604100E.toInt()
        val clear = 0x0004100E
        scrim = if (portrait) {
            // Portrait : assombrit le haut (logo) et le bas (boutons), cœur préservé.
            LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf(0xB304100E.toInt(), clear, clear, dark),
                floatArrayOf(0f, 0.22f, 0.44f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            // Paysage : dégradé horizontal gauche → droite pour le menu.
            LinearGradient(
                0f, 0f, width * 0.64f, 0f,
                intArrayOf(dark, 0xA604100E.toInt(), clear),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    /**
     * Remplit les tableaux de particules une seule fois par taille d'écran.
     * Le bruit déterministe évite `Random` et garantit un rendu reproductible.
     */
    private fun seedParticles(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val density = resources.displayMetrics.density
        for (index in 0 until PARTICLE_COUNT) {
            particleX[index] = noise(index, 1.7f) * width
            particleY[index] = noise(index, 7.3f) * height
            particleRadius[index] = (0.55f + noise(index, 3.9f) * 1.65f) * density
            particleDrift[index] = (0.012f + noise(index, 5.1f) * 0.032f) * width
            particleSpeed[index] = (0.22f + noise(index, 9.2f) * 0.78f) * height
            particlePhase[index] = noise(index, 11.4f) * TWO_PI
            particleAlpha[index] = 0.18f + noise(index, 13.8f) * 0.42f
            particleWarm[index] = noise(index, 17.2f) > 0.46f
        }
        particlesReady = true
    }

    private fun noise(index: Int, salt: Float): Float {
        val value = sin((index + 1) * 12.9898f + salt) * 43758.5453f
        return value - floor(value)
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()

        if (bmp != null && !bmp.isRecycled) {
            // Respiration très lente : ±0,18 % d'échelle, couverte par l'overscan.
            val breathe = 1f + BREATHE * sin(phase * 0.5f)
            canvas.save()
            canvas.translate(viewWidth / 2f + driftX, viewHeight / 2f + driftY)
            canvas.scale(breathe, breathe)
            canvas.translate(-viewWidth / 2f, -viewHeight / 2f)
            canvas.drawBitmap(bmp, matrix, bitmapPaint)
            canvas.restore()
        }

        if (dimAmount > 0f) {
            canvas.drawColor(
                Color.argb(
                    (dimAmount * 255f).toInt().coerceIn(0, 255),
                    4, 16, 14,
                ),
            )
        }

        scrim?.let {
            scrimPaint.shader = it
            canvas.drawRect(0f, 0f, viewWidth, viewHeight, scrimPaint)
        }

        drawParticles(canvas, viewWidth, viewHeight)
    }

    private fun drawParticles(canvas: Canvas, viewWidth: Float, viewHeight: Float) {
        if (!particlesReady || viewWidth <= 0f || viewHeight <= 0f) return
        val time = phase / TWO_PI
        val dim = 1f - dimAmount * 0.45f

        for (index in 0 until PARTICLE_COUNT) {
            val y = ((particleY[index] - time * particleSpeed[index]) % viewHeight + viewHeight) % viewHeight
            val edgeFade = (minOf(y, viewHeight - y) / (viewHeight * 0.14f)).coerceIn(0f, 1f)
            val twinkle = 0.45f + 0.55f * (0.5f + 0.5f * sin(phase * 1.6f + particlePhase[index]))
            val alpha = (particleAlpha[index] * twinkle * edgeFade * dim * 255f)
                .toInt()
                .coerceIn(0, 255)
            if (alpha <= 2) continue

            val x = particleX[index] + sin(phase * 0.42f + particlePhase[index]) * particleDrift[index]
            val radius = particleRadius[index] * (0.85f + 0.15f * twinkle)

            particleGlowPaint.color = if (particleWarm[index]) Palette.Gold else Palette.Turquoise
            particleGlowPaint.alpha = (alpha * 0.20f).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, radius * 3.1f, particleGlowPaint)

            particlePaint.color = if (particleWarm[index]) Palette.GoldLight else Palette.LeafLight
            particlePaint.alpha = alpha
            canvas.drawCircle(x, y, radius, particlePaint)
        }
    }

    private fun startMotion() {
        if (!animationsEnabled || !isAttachedToWindow || animator != null) return
        if (width <= 0 || height <= 0) return
        if (!ValueAnimator.areAnimatorsEnabled()) return

        animator = ValueAnimator.ofFloat(0f, TWO_PI).apply {
            duration = 24_000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                driftX = sin(phase) * width * DRIFT_X
                driftY = sin(phase * 0.7f) * height * DRIFT_Y
                invalidate()
            }
            start()
        }
    }

    private fun stopMotion() {
        animator?.cancel()
        animator = null
        phase = 0f
        driftX = 0f
        driftY = 0f
        invalidate()
    }

    private companion object {
        /** Marge de sécurité pour déplacer le bitmap sans révéler ses bords. */
        const val OVERSCAN = 1.02f

        /** Parallaxe bornée : ±0,9 % de largeur et ±0,4 % de hauteur. */
        const val DRIFT_X = 0.009f
        const val DRIFT_Y = 0.004f

        /** Respiration du cadrage : ±0,18 %. */
        const val BREATHE = 0.0018f

        /** Poussières lumineuses préallouées. */
        const val PARTICLE_COUNT = 28

        val TWO_PI = (Math.PI * 2.0).toFloat()
    }
}
