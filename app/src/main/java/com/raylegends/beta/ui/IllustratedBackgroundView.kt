package com.raylegends.beta.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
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
 * Illustration originale de la Clairière des Songes.
 *
 * Mission G : le fond abstrait est remplacé par une véritable composition peinte au
 * Canvas — ciel dégradé, montagnes lointaines, îles flottantes, arbres géants, plateformes
 * moussues, cascade, bassin lumineux, champignons, fleurs, portées musicales et Lums.
 *
 * Le décor statique est peint une seule fois dans un bitmap lors du changement de taille.
 * À chaque image, seuls le décalage de parallaxe, les Lums, le pollen et deux frondes
 * d'avant-plan sont redessinés. Aucune allocation, aucun aléatoire et aucun nouveau
 * shader ne sont créés dans la boucle de dessin.
 *
 * Le réglage « Animations de l'interface » fige la scène sur une image statique lisible.
 * Aucune ressource provenant du jeu n'est utilisée : tout est dessiné par le code.
 */
class IllustratedBackgroundView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val lumGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fernPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val rect = RectF()
    private val fernLeft = Path()
    private val fernRight = Path()

    private var sceneBitmap: Bitmap? = null
    private var lumGlowShader: Shader? = null
    private var leftScrim: Shader? = null
    private var bottomScrim: Shader? = null
    private var topScrim: Shader? = null
    private var vignette: Shader? = null

    private var fernLeftX = 0f
    private var fernLeftY = 0f
    private var fernRightX = 0f
    private var fernRightY = 0f

    private var phase = STATIC_PHASE
    private var animator: ValueAnimator? = null

    var animationsEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) start() else stop()
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width <= 0 || height <= 0) return

        sceneBitmap?.recycle()
        sceneBitmap = renderScene(width, height)
        buildScrims(width.toFloat(), height.toFloat())
        buildForeground(width.toFloat(), height.toFloat())

        lumGlowShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(0x99FFF6D2.toInt(), 0x55FFD75E.toInt(), 0x00FFC53D),
            floatArrayOf(0f, 0.28f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(Palette.BackgroundBottom)
        val bmp = sceneBitmap ?: return

        val tau = (2.0 * PI).toFloat()
        val driftX = sin(phase * tau) * w * 0.009f
        val driftY = cos(phase * tau * 0.5f) * h * 0.004f
        canvas.save()
        canvas.translate(driftX, driftY)
        canvas.drawBitmap(bmp, 0f, 0f, null)
        canvas.restore()

        drawAnimatedLums(canvas, w, h)
        drawPollen(canvas, w, h)
        drawSwayingFerns(canvas)

        scrimPaint.shader = leftScrim
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
        scrimPaint.shader = topScrim
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
        scrimPaint.shader = bottomScrim
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
        scrimPaint.shader = vignette
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
    }

    // ---------------------------------------------------------------- Scène fixe

    private fun renderScene(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()

        drawSky(canvas, w, h)
        drawClouds(canvas, w, h)
        drawMountains(canvas, w, h)
        drawSunRays(canvas, w, h)
        drawDistantIslands(canvas, w, h)
        drawGiantTrees(canvas, w, h)
        drawPlatforms(canvas, w, h)
        drawWaterfall(canvas, w, h)
        drawPool(canvas, w, h)
        drawMusic(canvas, w, h)
        drawSceneryDetails(canvas, w, h)
        return bitmap
    }

    private fun drawSky(canvas: Canvas, w: Float, h: Float) {
        fill.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                0xFF04131D.toInt(), 0xFF072B31.toInt(),
                0xFF0D4A46.toInt(), 0xFF1B6E5F.toInt(), 0xFF092724.toInt(),
            ),
            floatArrayOf(0f, 0.28f, 0.52f, 0.70f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, fill)

        val sunX = w * 0.60f
        val sunY = h * 0.30f
        fill.shader = RadialGradient(
            sunX, sunY, w * 0.55f,
            intArrayOf(0x77FFE6A8.toInt(), 0x3DFFC53D, 0x1AFB7185, 0x00000000),
            floatArrayOf(0f, 0.32f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(sunX, sunY, w * 0.55f, fill)

        fill.shader = RadialGradient(
            sunX, sunY, w * 0.085f,
            intArrayOf(0xFFFFFBE9.toInt(), 0xE6FFE29A.toInt(), 0x00FFE29A),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(sunX, sunY, w * 0.085f, fill)

        // Étoiles et poussières lointaines.
        fill.shader = null
        dotPaint.color = 0xFFFFE29A.toInt()
        for (index in 0 until 34) {
            val x = ((index * 61 + 17) % 211) / 211f * w
            val y = ((index * 37 + 5) % 97) / 97f * h * 0.42f
            dotPaint.alpha = if (index % 3 == 0) 120 else 55
            canvas.drawCircle(x, y, (index % 3 + 1) * 0.7f * density, dotPaint)
        }
    }

    private fun drawClouds(canvas: Canvas, w: Float, h: Float) {
        drawCloud(canvas, w * 0.18f, h * 0.17f, w * 0.13f, 0x557FE8D3, 0x2E9DF2DA)
        drawCloud(canvas, w * 0.72f, h * 0.12f, w * 0.17f, 0x44B9F6E4, 0x2A7FE8D3)
        drawCloud(canvas, w * 0.90f, h * 0.29f, w * 0.11f, 0x3DFFB4C8, 0x228B5CF6)
        drawCloud(canvas, w * 0.40f, h * 0.38f, w * 0.09f, 0x33B9F6E4, 0x1F7FE8D3)
    }

    private fun drawCloud(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        shade: Int,
    ) {
        fill.shader = null
        for (index in 0 until 5) {
            val offsetX = (index - 2) * radius * 0.38f
            val offsetY = ((index * 29 + 11) % 100) / 100f * radius * 0.16f
            val scale = 0.62f + ((index * 17) % 40) / 100f
            oval(rect, cx + offsetX, cy + offsetY, radius * scale, radius * 0.42f * scale)
            fill.color = if (index % 2 == 0) color else shade
            fill.alpha = 150
            canvas.drawOval(rect, fill)
        }
    }

    private fun drawMountains(canvas: Canvas, w: Float, h: Float) {
        // Chaîne lointaine, très désaturée.
        val far = Path().apply {
            moveTo(0f, h * 0.66f)
            lineTo(w * 0.07f, h * 0.56f)
            lineTo(w * 0.13f, h * 0.60f)
            lineTo(w * 0.20f, h * 0.49f)
            lineTo(w * 0.27f, h * 0.58f)
            lineTo(w * 0.35f, h * 0.53f)
            lineTo(w * 0.43f, h * 0.60f)
            lineTo(w * 0.52f, h * 0.50f)
            lineTo(w * 0.60f, h * 0.58f)
            lineTo(w * 0.70f, h * 0.51f)
            lineTo(w * 0.78f, h * 0.59f)
            lineTo(w * 0.87f, h * 0.54f)
            lineTo(w * 0.94f, h * 0.60f)
            lineTo(w, h * 0.57f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        fill.shader = LinearGradient(
            0f, h * 0.50f, 0f, h * 0.72f,
            intArrayOf(0xCC223A5E.toInt(), 0xAA123E48.toInt(), 0x000A2A28),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(far, fill)

        // Relief intermédiaire plus vert.
        val mid = Path().apply {
            moveTo(0f, h * 0.72f)
            lineTo(w * 0.10f, h * 0.62f)
            lineTo(w * 0.18f, h * 0.68f)
            lineTo(w * 0.28f, h * 0.60f)
            lineTo(w * 0.38f, h * 0.68f)
            lineTo(w * 0.48f, h * 0.63f)
            lineTo(w * 0.58f, h * 0.70f)
            lineTo(w * 0.68f, h * 0.61f)
            lineTo(w * 0.76f, h * 0.68f)
            lineTo(w * 0.87f, h * 0.63f)
            lineTo(w * 0.95f, h * 0.69f)
            lineTo(w, h * 0.65f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        fill.shader = LinearGradient(
            0f, h * 0.58f, 0f, h * 0.82f,
            intArrayOf(0xDD0C3B3E.toInt(), 0xAA0B2C2B.toInt(), 0x00061312),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(mid, fill)

        // Brume lumineuse à l'horizon.
        fill.shader = LinearGradient(
            0f, h * 0.56f, 0f, h * 0.78f,
            intArrayOf(0x00A7F3D0, 0x44A7F3D0, 0x11FB7185, 0x00000000),
            floatArrayOf(0f, 0.45f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, h * 0.52f, w, h * 0.80f, fill)
    }

    private fun drawSunRays(canvas: Canvas, w: Float, h: Float) {
        val sx = w * 0.60f
        val sy = h * 0.30f
        val color = 0x0FFFE29A
        drawRay(canvas, sx, sy, w * 0.10f, h * 0.82f, w * 0.22f, h * 0.90f, color)
        drawRay(canvas, sx, sy, w * 0.52f, h * 0.88f, w * 0.64f, h * 0.94f, color)
        drawRay(canvas, sx, sy, w * 0.78f, h * 0.70f, w * 0.90f, h * 0.76f, color)
    }

    private fun drawRay(
        canvas: Canvas,
        sx: Float,
        sy: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Int,
    ) {
        val ray = Path().apply {
            moveTo(sx, sy)
            lineTo(x1, y1)
            lineTo(x2, y2)
            close()
        }
        fill.shader = LinearGradient(
            sx, sy, (x1 + x2) / 2f, (y1 + y2) / 2f,
            intArrayOf(color, 0x00FFE29A),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(ray, fill)
    }

    private fun drawDistantIslands(canvas: Canvas, w: Float, h: Float) {
        drawIsland(canvas, w * 0.17f, h * 0.30f, w * 0.080f, h * 0.055f, 3)
        drawIsland(canvas, w * 0.83f, h * 0.25f, w * 0.095f, h * 0.060f, 7)
        drawIsland(canvas, w * 0.70f, h * 0.39f, w * 0.055f, h * 0.040f, 11)
        drawIsland(canvas, w * 0.31f, h * 0.42f, w * 0.045f, h * 0.032f, 15)
    }

    private fun drawIsland(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        halfWidth: Float,
        depth: Float,
        seed: Int,
    ) {
        // Rocher suspendu.
        val rock = Path().apply {
            moveTo(cx - halfWidth, cy)
            lineTo(cx + halfWidth, cy)
            lineTo(cx + halfWidth * 0.55f, cy + depth * 0.55f)
            lineTo(cx + halfWidth * 0.18f, cy + depth)
            lineTo(cx - halfWidth * 0.30f, cy + depth * 0.78f)
            lineTo(cx - halfWidth * 0.68f, cy + depth * 0.42f)
            close()
        }
        fill.shader = LinearGradient(
            cx, cy, cx, cy + depth,
            intArrayOf(0xFF15473F.toInt(), 0xFF0A2A27.toInt(), 0xFF041614.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(rock, fill)

        // Herbe au sommet.
        oval(rect, cx, cy - depth * 0.10f, halfWidth, depth * 0.30f)
        fill.shader = LinearGradient(
            cx - halfWidth, cy, cx + halfWidth, cy - depth * 0.35f,
            intArrayOf(Palette.LeafGreen, Palette.TurquoiseDeep, Palette.ForestDeep),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawOval(rect, fill)

        // Petit arbre.
        val treeX = cx - halfWidth * 0.30f
        line.color = 0xFF3C2A1B.toInt()
        line.strokeWidth = halfWidth * 0.10f
        canvas.drawLine(treeX, cy - depth * 0.10f, treeX, cy - depth * 0.55f, line)
        drawCanopy(
            canvas, treeX, cy - depth * 0.62f, halfWidth * 0.44f, seed,
            Palette.CanopyDeep, Palette.ForestDeep, Palette.LeafGreen,
        )

        // Liane.
        line.color = 0x6610B981
        line.strokeWidth = 1.1f * density
        val vine = Path().apply {
            moveTo(cx + halfWidth * 0.30f, cy + depth * 0.10f)
            quadTo(cx + halfWidth * 0.15f, cy + depth * 0.55f, cx + halfWidth * 0.36f, cy + depth * 0.95f)
        }
        canvas.drawPath(vine, line)

        // Lueur sous l'île.
        fill.shader = RadialGradient(
            cx, cy + depth * 0.75f, halfWidth,
            intArrayOf(0x2210B981, 0x0010B981),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy + depth * 0.75f, halfWidth, fill)
    }

    private fun drawGiantTrees(canvas: Canvas, w: Float, h: Float) {
        // Arbre gauche.
        drawTrunk(
            canvas,
            baseX = w * 0.035f, baseY = h * 1.03f,
            topX = w * 0.110f, topY = h * 0.34f,
            baseWidth = w * 0.075f, topWidth = w * 0.026f,
            bend = -0.055f,
        )
        drawCanopy(
            canvas, w * 0.085f, h * 0.175f, w * 0.135f, 21,
            Palette.CanopyDeep, Palette.ForestDeep, Palette.LeafGreen,
        )
        drawCanopy(
            canvas, w * 0.200f, h * 0.225f, w * 0.100f, 23,
            Palette.CanopyDeep, 0xFF0F5F49.toInt(), Palette.Turquoise,
        )
        drawCanopy(
            canvas, w * 0.020f, h * 0.300f, w * 0.085f, 27,
            Palette.CanopyDeep, Palette.ForestDeep, Palette.LeafGreen,
        )
        drawCanopy(
            canvas, w * 0.145f, h * 0.330f, w * 0.080f, 29,
            0xFF0A4535.toInt(), 0xFF0F5F49.toInt(), Palette.Turquoise,
        )

        // Arbre droit.
        drawTrunk(
            canvas,
            baseX = w * 0.985f, baseY = h * 1.03f,
            topX = w * 0.905f, topY = h * 0.36f,
            baseWidth = w * 0.080f, topWidth = w * 0.028f,
            bend = 0.060f,
        )
        drawCanopy(
            canvas, w * 0.925f, h * 0.165f, w * 0.145f, 31,
            Palette.CanopyDeep, 0xFF0F5F49.toInt(), Palette.LeafGreen,
        )
        drawCanopy(
            canvas, w * 0.815f, h * 0.245f, w * 0.095f, 33,
            0xFF0A4535.toInt(), Palette.ForestDeep, Palette.Turquoise,
        )
        drawCanopy(
            canvas, w * 0.990f, h * 0.315f, w * 0.090f, 37,
            Palette.CanopyDeep, Palette.ForestDeep, Palette.LeafLight,
        )
        drawCanopy(
            canvas, w * 0.865f, h * 0.340f, w * 0.075f, 41,
            0xFF0A4535.toInt(), 0xFF0F5F49.toInt(), Palette.LeafGreen,
        )

        // Silhouette d'arbre central lointain.
        line.color = 0x66213F38
        line.strokeWidth = w * 0.006f
        val tree = Path().apply {
            moveTo(w * 0.735f, h * 0.70f)
            quadTo(w * 0.725f, h * 0.58f, w * 0.745f, h * 0.46f)
        }
        canvas.drawPath(tree, line)
        drawCanopy(
            canvas, w * 0.748f, h * 0.445f, w * 0.060f, 43,
            0xCC0B3F33.toInt(), 0xCC0F5F49.toInt(), 0xCC2DD4BF.toInt(),
        )
    }

    private fun drawTrunk(
        canvas: Canvas,
        baseX: Float,
        baseY: Float,
        topX: Float,
        topY: Float,
        baseWidth: Float,
        topWidth: Float,
        bend: Float,
    ) {
        val midX = (baseX + topX) / 2f + bend * width.toFloat()
        val midY = (baseY + topY) / 2f
        val trunk = Path().apply {
            moveTo(baseX - baseWidth / 2f, baseY)
            quadTo(midX - baseWidth * 0.40f, midY, topX - topWidth / 2f, topY)
            lineTo(topX + topWidth / 2f, topY)
            quadTo(midX + baseWidth * 0.30f, midY, baseX + baseWidth / 2f, baseY)
            close()
        }
        fill.shader = LinearGradient(
            baseX - baseWidth / 2f, 0f, baseX + baseWidth / 2f, 0f,
            intArrayOf(0xFF2A1B12.toInt(), 0xFF5E3D26.toInt(), 0xFF3A2416.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(trunk, fill)

        // Veine claire et stries d'écorce.
        val highlight = Path().apply {
            moveTo(baseX - baseWidth * 0.10f, baseY)
            quadTo(midX - baseWidth * 0.10f, midY, topX - topWidth * 0.16f, topY)
        }
        line.color = 0x668A5A36
        line.strokeWidth = baseWidth * 0.08f
        canvas.drawPath(highlight, line)

        line.color = 0x55241209
        line.strokeWidth = 1.2f * density
        for (index in 0 until 5) {
            val t = index / 5f
            val x = baseX + (topX - baseX) * t + bend * width.toFloat() * sin(t * PI.toFloat()) * 0.35f
            val y = baseY + (topY - baseY) * t
            canvas.drawLine(
                x - baseWidth * 0.22f * (1f - t) - 2f,
                y,
                x - baseWidth * 0.10f * (1f - t),
                y - baseWidth * 0.10f,
                line,
            )
        }

        // Branche vers la canopée.
        val branch = Path().apply {
            moveTo(topX - topWidth * 0.5f, topY + (baseY - topY) * 0.10f)
            quadTo(topX - width.toFloat() * 0.045f, topY - width.toFloat() * 0.020f, topX - width.toFloat() * 0.080f, topY - width.toFloat() * 0.050f)
        }
        line.color = 0xFF3D2718.toInt()
        line.strokeWidth = topWidth * 0.28f
        canvas.drawPath(branch, line)
    }

    private fun drawCanopy(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        seed: Int,
        dark: Int,
        mid: Int,
        light: Int,
    ) {
        fill.shader = null
        // Masse sombre.
        for (index in 0 until 9) {
            val angle = index * 0.7f + seed
            val dist = radius * (0.10f + 0.34f * hash(seed, index))
            val x = cx + cos(angle) * dist
            val y = cy + sin(angle) * dist * 0.62f
            val rx = radius * (0.42f + 0.24f * hash(seed + 5, index))
            oval(rect, x, y, rx, rx * 0.80f)
            fill.color = dark
            fill.alpha = 235
            canvas.drawOval(rect, fill)
        }
        // Volume intermédiaire.
        for (index in 0 until 8) {
            val angle = index * 0.9f + seed * 1.7f
            val dist = radius * (0.08f + 0.26f * hash(seed + 2, index))
            val x = cx + cos(angle) * dist
            val y = cy + sin(angle) * dist * 0.55f - radius * 0.06f
            val rx = radius * (0.30f + 0.20f * hash(seed + 9, index))
            oval(rect, x, y, rx, rx * 0.78f)
            fill.color = mid
            fill.alpha = 215
            canvas.drawOval(rect, fill)
        }
        // Feuillage éclairé.
        for (index in 0 until 7) {
            val angle = index * 1.1f + seed * 0.8f
            val dist = radius * (0.06f + 0.30f * hash(seed + 4, index))
            val x = cx + cos(angle) * dist
            val y = cy + sin(angle) * dist * 0.55f - radius * 0.10f
            val rx = radius * (0.16f + 0.16f * hash(seed + 6, index))
            oval(rect, x, y, rx, rx * 0.76f)
            fill.color = light
            fill.alpha = 160
            canvas.drawOval(rect, fill)
        }
        // Petites lueurs.
        for (index in 0 until 5) {
            val x = cx + (hash(seed + 7, index) - 0.5f) * radius * 1.2f
            val y = cy + (hash(seed + 8, index) - 0.5f) * radius * 0.7f
            dotPaint.color = if (index % 2 == 0) Palette.GoldLight else Palette.LeafLight
            dotPaint.alpha = 70
            canvas.drawCircle(x, y, radius * 0.030f, dotPaint)
        }
    }

    private fun drawPlatforms(canvas: Canvas, w: Float, h: Float) {
        drawPlatform(canvas, w * 0.33f, h * 0.555f, w * 0.145f, h * 0.115f, 5, decorative = true)
        drawPlatform(canvas, w * 0.665f, h * 0.575f, w * 0.175f, h * 0.135f, 9, decorative = true)
        drawPlatform(canvas, w * 0.505f, h * 0.760f, w * 0.230f, h * 0.115f, 13, decorative = true)
    }

    private fun drawPlatform(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        halfWidth: Float,
        depth: Float,
        seed: Int,
        decorative: Boolean,
    ) {
        // Roche.
        val rock = Path().apply {
            moveTo(cx - halfWidth, cy)
            lineTo(cx + halfWidth, cy)
            lineTo(cx + halfWidth * 0.72f, cy + depth * 0.42f)
            lineTo(cx + halfWidth * 0.34f, cy + depth * 0.72f)
            lineTo(cx + halfWidth * 0.04f, cy + depth)
            lineTo(cx - halfWidth * 0.30f, cy + depth * 0.66f)
            lineTo(cx - halfWidth * 0.66f, cy + depth * 0.50f)
            lineTo(cx - halfWidth * 0.84f, cy + depth * 0.20f)
            close()
        }
        fill.shader = LinearGradient(
            cx, cy, cx, cy + depth,
            intArrayOf(0xFF1A5247.toInt(), 0xFF0C322C.toInt(), 0xFF051B18.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(rock, fill)

        // Fissures.
        line.color = 0x4424715E
        line.strokeWidth = 1.3f * density
        for (index in 0 until 4) {
            val x = cx - halfWidth * 0.55f + halfWidth * 0.35f * index
            val y = cy + depth * (0.18f + 0.10f * index)
            canvas.drawLine(x, y, x + halfWidth * 0.10f, y + depth * 0.28f, line)
        }

        // Herbe et mousse.
        oval(rect, cx, cy - depth * 0.10f, halfWidth, depth * 0.30f)
        fill.shader = LinearGradient(
            cx - halfWidth, cy - depth * 0.15f, cx + halfWidth, cy + depth * 0.10f,
            intArrayOf(Palette.LeafGreen, Palette.TurquoiseDeep, Palette.ForestDeep),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawOval(rect, fill)

        // Frange de mousse.
        fill.shader = null
        for (index in 0 until 14) {
            val t = index / 13f
            val x = cx - halfWidth * 0.92f + halfWidth * 1.84f * t
            val edgeY = cy + depth * 0.14f + sin(t * PI.toFloat()) * depth * 0.06f
            fill.color = if (index % 2 == 0) Palette.LeafGreen else Palette.Turquoise
            fill.alpha = 190
            val leaf = Path().apply {
                moveTo(x, edgeY)
                lineTo(x + halfWidth * 0.020f, edgeY + depth * 0.12f)
                lineTo(x + halfWidth * 0.045f, edgeY + depth * 0.02f)
                close()
            }
            canvas.drawPath(leaf, fill)
        }

        // Lianes.
        for (index in 0 until 3) {
            val t = 0.25f + index * 0.25f
            val x = cx - halfWidth + halfWidth * 2f * t
            line.color = 0x7710B981
            line.strokeWidth = 1.2f * density
            val vine = Path().apply {
                moveTo(x, cy + depth * 0.20f)
                quadTo(
                    x + halfWidth * 0.08f, cy + depth * 0.55f,
                    x - halfWidth * 0.04f, cy + depth * (0.78f + 0.06f * index),
                )
            }
            canvas.drawPath(vine, line)
        }

        if (!decorative) return

        // Touffes d'herbe.
        for (index in 0 until 7) {
            val x = cx - halfWidth * 0.72f + halfWidth * 1.44f * ((index * 37 + seed * 11) % 100) / 100f
            val baseY = cy - depth * 0.16f
            drawGrass(canvas, x, baseY, (depth * 0.28f) * (0.7f + 0.5f * hash(seed, index)))
        }

        // Champignon lumineux.
        drawMushroom(canvas, cx + halfWidth * 0.42f, cy - depth * 0.16f, depth * 0.24f)
        if (seed % 2 == 1) {
            drawMushroom(canvas, cx - halfWidth * 0.52f, cy - depth * 0.14f, depth * 0.18f)
        }

        // Fleurs chaudes.
        drawFlower(canvas, cx - halfWidth * 0.20f, cy - depth * 0.22f, depth * 0.10f, Palette.WarmCoral)
        drawFlower(canvas, cx + halfWidth * 0.16f, cy - depth * 0.20f, depth * 0.08f, Palette.GoldLight)
        drawFlower(canvas, cx + halfWidth * 0.66f, cy - depth * 0.20f, depth * 0.07f, Palette.VioletSoft)
    }

    private fun drawGrass(canvas: Canvas, x: Float, baseY: Float, height: Float) {
        line.color = 0xCC34D399.toInt()
        line.strokeWidth = 1.4f * density
        for (index in 0 until 4) {
            val spread = (index - 1.5f) * height * 0.20f
            val tipX = x + spread * 1.4f
            val tipY = baseY - height * (0.65f + 0.20f * index)
            canvas.drawLine(x + spread * 0.4f, baseY, tipX, tipY, line)
        }
        line.color = 0x99A7F3D0.toInt()
        canvas.drawLine(x, baseY, x + height * 0.10f, baseY - height, line)
    }

    private fun drawMushroom(canvas: Canvas, x: Float, baseY: Float, size: Float) {
        fill.shader = null
        fill.color = 0xFFD8F7EC.toInt()
        fill.alpha = 220
        rect.set(x - size * 0.09f, baseY - size * 0.55f, x + size * 0.09f, baseY)
        canvas.drawRoundRect(rect, size * 0.08f, size * 0.08f, fill)

        fill.color = 0xFF22D3EE.toInt()
        fill.alpha = 235
        oval(rect, x, baseY - size * 0.55f, size * 0.32f, size * 0.20f)
        canvas.drawOval(rect, fill)

        fill.color = 0xFFA7F3D0.toInt()
        fill.alpha = 200
        oval(rect, x - size * 0.05f, baseY - size * 0.60f, size * 0.16f, size * 0.08f)
        canvas.drawOval(rect, fill)

        fill.shader = RadialGradient(
            x, baseY - size * 0.55f, size * 0.55f,
            intArrayOf(0x5522D3EE, 0x0022D3EE),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, baseY - size * 0.55f, size * 0.55f, fill)
    }

    private fun drawFlower(canvas: Canvas, x: Float, y: Float, size: Float, color: Int) {
        fill.shader = null
        line.color = 0xCC34D399.toInt()
        line.strokeWidth = 1.2f * density
        canvas.drawLine(x, y, x, y + size * 1.3f, line)

        fill.color = color
        fill.alpha = 230
        for (index in 0 until 5) {
            val angle = index * PI.toFloat() * 0.4f
            canvas.drawCircle(
                x + cos(angle) * size * 0.42f,
                y + sin(angle) * size * 0.42f,
                size * 0.32f,
                fill,
            )
        }
        fill.color = Palette.GoldLight
        canvas.drawCircle(x, y, size * 0.24f, fill)
    }

    private fun drawWaterfall(canvas: Canvas, w: Float, h: Float) {
        val topY = h * 0.615f
        val bottomY = h * 0.855f
        val topX = w * 0.700f
        val bottomX = w * 0.690f
        val ribbon = Path().apply {
            moveTo(topX - w * 0.024f, topY)
            quadTo(topX - w * 0.032f, (topY + bottomY) / 2f, bottomX - w * 0.050f, bottomY)
            lineTo(bottomX + w * 0.050f, bottomY)
            quadTo(topX + w * 0.030f, (topY + bottomY) / 2f, topX + w * 0.024f, topY)
            close()
        }
        fill.shader = LinearGradient(
            topX, topY, bottomX, bottomY,
            intArrayOf(0xCCB9F6E4.toInt(), 0x8822D3EE.toInt(), 0x2238BDF8),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(ribbon, fill)

        line.color = 0x99E6FFFA.toInt()
        line.strokeWidth = 1.6f * density
        for (index in 0 until 5) {
            val t = index / 4f - 0.5f
            val xTop = topX + t * w * 0.030f
            val xBottom = bottomX + t * w * 0.070f
            canvas.drawLine(xTop, topY + h * 0.005f, xBottom, bottomY - h * 0.010f, line)
        }

        // Éclaboussures et brume.
        fill.shader = RadialGradient(
            bottomX, bottomY, w * 0.10f,
            intArrayOf(0x77E6FFFA, 0x3322D3EE, 0x00000000),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(bottomX, bottomY, w * 0.10f, fill)

        dotPaint.color = 0xFFE6FFFA.toInt()
        for (index in 0 until 10) {
            val x = bottomX + (hash(3, index) - 0.5f) * w * 0.12f
            val y = bottomY - h * 0.030f + hash(5, index) * h * 0.020f
            dotPaint.alpha = 120
            canvas.drawCircle(x, y, (1f + hash(7, index)) * density, dotPaint)
        }
    }

    private fun drawPool(canvas: Canvas, w: Float, h: Float) {
        val cx = w * 0.625f
        val cy = h * 0.885f
        val rx = w * 0.265f
        val ry = h * 0.070f

        fill.shader = RadialGradient(
            cx, cy, rx,
            intArrayOf(0xFF176F74.toInt(), 0xFF0B474C.toInt(), 0xFF052B2B.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        oval(rect, cx, cy, rx, ry)
        canvas.drawOval(rect, fill)

        // Reflets et ondulations.
        line.color = 0x66A7F3D0
        line.strokeWidth = 1.3f * density
        for (index in 0 until 4) {
            val t = index / 4f
            val ripple = Path().apply {
                moveTo(cx - rx * 0.55f, cy - ry * 0.20f + ry * 0.30f * t)
                quadTo(cx - rx * 0.15f, cy - ry * 0.40f + ry * 0.30f * t, cx + rx * 0.25f, cy - ry * 0.18f + ry * 0.30f * t)
                quadTo(cx + rx * 0.55f, cy - ry * 0.05f + ry * 0.30f * t, cx + rx * 0.80f, cy - ry * 0.22f + ry * 0.30f * t)
            }
            canvas.drawPath(ripple, line)
        }

        // Reflet doré du soleil.
        fill.shader = RadialGradient(
            cx + rx * 0.18f, cy - ry * 0.20f, rx * 0.34f,
            intArrayOf(0x44FFE29A, 0x00FFC53D),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        oval(rect, cx + rx * 0.18f, cy - ry * 0.15f, rx * 0.34f, ry * 0.42f)
        canvas.drawOval(rect, fill)

        // Nénuphars.
        drawLilyPad(canvas, cx - rx * 0.52f, cy + ry * 0.10f, rx * 0.085f)
        drawLilyPad(canvas, cx + rx * 0.34f, cy + ry * 0.26f, rx * 0.065f)
    }

    private fun drawLilyPad(canvas: Canvas, x: Float, y: Float, radius: Float) {
        fill.shader = null
        fill.color = Palette.ForestDeep
        fill.alpha = 235
        oval(rect, x, y, radius, radius * 0.48f)
        canvas.drawOval(rect, fill)
        fill.color = Palette.LeafGreen
        fill.alpha = 220
        oval(rect, x, y - radius * 0.06f, radius * 0.86f, radius * 0.38f)
        canvas.drawOval(rect, fill)
        fill.color = Palette.LeafLight
        fill.alpha = 120
        oval(rect, x - radius * 0.16f, y - radius * 0.12f, radius * 0.34f, radius * 0.14f)
        canvas.drawOval(rect, fill)
    }

    private fun drawMusic(canvas: Canvas, w: Float, h: Float) {
        // Portée lumineuse traversant la clairière.
        line.color = 0x33A7F3D0
        line.strokeWidth = 1.2f * density
        for (index in 0 until 3) {
            val offset = index * 5f * density
            val staff = Path().apply {
                moveTo(w * 0.50f, h * 0.405f + offset)
                quadTo(w * 0.66f, h * 0.365f + offset, w * 0.88f, h * 0.430f + offset)
            }
            canvas.drawPath(staff, line)
        }

        drawNote(canvas, w * 0.575f, h * 0.370f, w * 0.009f, Palette.GoldLight)
        drawNote(canvas, w * 0.660f, h * 0.345f, w * 0.008f, Palette.Turquoise)
        drawNote(canvas, w * 0.750f, h * 0.368f, w * 0.010f, Palette.WarmCoral)
        drawNote(canvas, w * 0.835f, h * 0.412f, w * 0.008f, Palette.VioletSoft)
        drawNote(canvas, w * 0.455f, h * 0.455f, w * 0.007f, Palette.LeafLight)

        // Vigne musicale avec feuilles en forme de notes.
        line.color = 0x6610B981
        line.strokeWidth = 1.5f * density
        val vine = Path().apply {
            moveTo(w * 0.300f, h * 0.790f)
            quadTo(w * 0.370f, h * 0.700f, w * 0.420f, h * 0.745f)
            quadTo(w * 0.470f, h * 0.790f, w * 0.520f, h * 0.720f)
        }
        canvas.drawPath(vine, line)
        drawNote(canvas, w * 0.362f, h * 0.715f, w * 0.006f, Palette.LeafLight)
        drawNote(canvas, w * 0.482f, h * 0.760f, w * 0.005f, Palette.Gold)
    }

    private fun drawNote(canvas: Canvas, x: Float, y: Float, size: Float, color: Int) {
        fill.shader = null
        fill.color = color
        fill.alpha = 215
        oval(rect, x, y, size, size * 0.72f)
        canvas.drawOval(rect, fill)
        line.color = color
        line.alpha = 215
        line.strokeWidth = size * 0.30f
        canvas.drawLine(x + size * 0.82f, y, x + size * 0.82f, y - size * 3.0f, line)
        val flag = Path().apply {
            moveTo(x + size * 0.82f, y - size * 3.0f)
            quadTo(x + size * 2.1f, y - size * 2.5f, x + size * 1.9f, y - size * 1.6f)
        }
        canvas.drawPath(flag, line)
        line.alpha = 255
    }

    private fun drawSceneryDetails(canvas: Canvas, w: Float, h: Float) {
        // Roseaux lumineux au bord du bassin.
        for (index in 0 until 8) {
            val x = w * 0.330f + index * w * 0.018f
            val baseY = h * 0.935f
            line.color = if (index % 2 == 0) 0xAA10B981.toInt() else 0x8822D3EE.toInt()
            line.strokeWidth = 1.5f * density
            canvas.drawLine(x, baseY, x - w * 0.006f + index * 0.3f, baseY - h * (0.035f + 0.012f * (index % 3)), line)
            dotPaint.color = if (index % 2 == 0) Palette.LeafLight else Palette.Turquoise
            dotPaint.alpha = 150
            canvas.drawCircle(
                x - w * 0.006f + index * 0.3f,
                baseY - h * (0.035f + 0.012f * (index % 3)),
                1.6f * density,
                dotPaint,
            )
        }

        // Champignons du premier plan.
        drawMushroom(canvas, w * 0.155f, h * 0.955f, h * 0.070f)
        drawMushroom(canvas, w * 0.225f, h * 0.985f, h * 0.045f)
        drawMushroom(canvas, w * 0.880f, h * 0.960f, h * 0.060f)

        // Fleurs éparpillées.
        drawFlower(canvas, w * 0.240f, h * 0.900f, h * 0.020f, Palette.WarmCoral)
        drawFlower(canvas, w * 0.905f, h * 0.885f, h * 0.018f, Palette.GoldLight)
        drawFlower(canvas, w * 0.460f, h * 0.945f, h * 0.015f, Palette.VioletSoft)

        // Lums lointains intégrés au décor (les Lums animés passent par-dessus).
        drawStaticLum(canvas, w * 0.118f, h * 0.420f, h * 0.020f, Palette.Gold)
        drawStaticLum(canvas, w * 0.312f, h * 0.270f, h * 0.014f, Palette.LeafLight)
        drawStaticLum(canvas, w * 0.795f, h * 0.500f, h * 0.016f, Palette.Gold)
        drawStaticLum(canvas, w * 0.905f, h * 0.420f, h * 0.012f, Palette.Turquoise)
        drawStaticLum(canvas, w * 0.430f, h * 0.610f, h * 0.013f, Palette.GoldLight)
        drawStaticLum(canvas, w * 0.595f, h * 0.300f, h * 0.017f, Palette.Gold)
        drawStaticLum(canvas, w * 0.245f, h * 0.680f, h * 0.011f, Palette.WarmCoral)

        // Oiseaux minuscules.
        line.color = 0x8831473F.toInt()
        line.strokeWidth = 1.1f * density
        for (index in 0 until 3) {
            val x = w * (0.44f + index * 0.035f)
            val y = h * (0.22f + index * 0.012f)
            canvas.drawLine(x - 4f * density, y, x, y - 2.5f * density, line)
            canvas.drawLine(x, y - 2.5f * density, x + 4f * density, y, line)
        }
    }

    private fun drawStaticLum(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        fill.shader = RadialGradient(
            x, y, radius * 3.4f,
            intArrayOf(0x55FFE29A, 0x22FFC53D, 0x00FFC53D),
            floatArrayOf(0f, 0.40f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, radius * 3.4f, fill)
        fill.shader = null
        fill.color = color
        fill.alpha = 245
        canvas.drawCircle(x, y, radius, fill)
        fill.color = 0xFFFFFFFF.toInt()
        fill.alpha = 190
        canvas.drawCircle(x - radius * 0.28f, y - radius * 0.28f, radius * 0.34f, fill)
        line.color = color
        line.alpha = 120
        line.strokeWidth = 1.2f * density
        canvas.drawLine(x - radius * 1.8f, y, x + radius * 1.8f, y, line)
        canvas.drawLine(x, y - radius * 1.8f, x, y + radius * 1.8f, line)
        line.alpha = 255
    }

    // ------------------------------------------------------------ Couches animées

    private fun drawAnimatedLums(canvas: Canvas, w: Float, h: Float) {
        val tau = (2.0 * PI).toFloat()
        val shader = lumGlowShader ?: return
        lumGlowPaint.shader = shader

        for (index in 0 until LUM_COUNT) {
            val depth = lumDepth[index]
            val angle = phase * tau * lumSpeed[index] + lumOffset[index]
            val x = lumX[index] * w + sin(angle) * w * 0.014f * depth
            val y = lumY[index] * h + cos(angle * 0.83f) * h * 0.012f * depth
            val twinkle = 0.55f + 0.45f * sin(phase * tau * 1.4f + lumOffset[index] * 2.1f)
            val glowRadius = (7f + 12f * depth) * density * (0.88f + 0.22f * twinkle)
            val coreRadius = (2.2f + 1.6f * depth) * density

            lumGlowPaint.alpha = (90 + 110f * twinkle).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(glowRadius, glowRadius)
            canvas.drawCircle(0f, 0f, 1f, lumGlowPaint)
            canvas.restore()

            dotPaint.color = lumColor[index]
            dotPaint.alpha = (170 + 85f * twinkle).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, coreRadius, dotPaint)
            dotPaint.color = 0xFFFFFFFF.toInt()
            dotPaint.alpha = 210
            canvas.drawCircle(x - coreRadius * 0.30f, y - coreRadius * 0.30f, coreRadius * 0.36f, dotPaint)

            if (index % 3 == 0) {
                line.color = lumColor[index]
                line.alpha = (70 + 80f * twinkle).toInt().coerceIn(0, 255)
                line.strokeWidth = 1.1f * density
                canvas.drawLine(x - coreRadius * 2.1f, y, x + coreRadius * 2.1f, y, line)
                canvas.drawLine(x, y - coreRadius * 2.1f, x, y + coreRadius * 2.1f, line)
                line.alpha = 255
            }
        }
    }

    private fun drawPollen(canvas: Canvas, w: Float, h: Float) {
        val tau = (2.0 * PI).toFloat()
        for (index in 0 until POLLEN_COUNT) {
            val depth = pollenDepth[index]
            val y = ((pollenY[index] - phase * pollenSpeed[index] * depth) % 1f + 1f) % 1f * h
            val x = (pollenX[index] + sin(phase * tau * depth + index) * 0.012f) * w
            dotPaint.color = if (index % 4 == 0) Palette.Gold else Palette.LeafLight
            dotPaint.alpha = (45 + 55f * (0.5f + 0.5f * sin(phase * tau + index * 1.7f))).toInt()
            canvas.drawCircle(x, y, pollenRadius[index] * density, dotPaint)
        }
    }

    private fun drawSwayingFerns(canvas: Canvas) {
        if (fernLeft.isEmpty && fernRight.isEmpty) return
        val sway = sin(phase * PI.toFloat() * 2f) * 1.3f
        canvas.save()
        canvas.rotate(sway, fernLeftX, fernLeftY)
        canvas.drawPath(fernLeft, fernPaint)
        canvas.restore()

        canvas.save()
        canvas.rotate(-sway * 0.8f, fernRightX, fernRightY)
        canvas.drawPath(fernRight, fernPaint)
        canvas.restore()
    }

    private fun buildScrims(w: Float, h: Float) {
        leftScrim = LinearGradient(
            0f, 0f, w * 0.62f, 0f,
            intArrayOf(0xC4071A18.toInt(), 0x7A071A18.toInt(), 0x00071A18),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        topScrim = LinearGradient(
            0f, 0f, 0f, h * 0.20f,
            intArrayOf(0x66020D0C, 0x00020D0C),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        bottomScrim = LinearGradient(
            0f, h * 0.78f, 0f, h,
            intArrayOf(0x00000000, 0xCC020D0C.toInt()),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        vignette = RadialGradient(
            w * 0.58f, h * 0.46f, maxOf(w, h) * 0.72f,
            intArrayOf(0x00000000, 0x22000000, 0x8A020D0C.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun buildForeground(w: Float, h: Float) {
        fernLeft.reset()
        fernLeftX = 0f
        fernLeftY = h
        fernPaint.color = 0xE6061F1B.toInt()
        buildFern(fernLeft, 0f, h + h * 0.02f, w * 0.20f, h * 0.30f, -1f)

        fernRight.reset()
        fernRightX = w
        fernRightY = h
        fernPaint.color = 0xCC06231E.toInt()
        buildFern(fernRight, w, h + h * 0.02f, w * 0.16f, h * 0.24f, 1f)
    }

    private fun buildFern(
        path: Path,
        baseX: Float,
        baseY: Float,
        width: Float,
        height: Float,
        direction: Float,
    ) {
        for (index in 0 until 7) {
            val spread = (index - 2.5f) / 7f
            val tipX = baseX + direction * width * (0.30f + 0.70f * (index / 7f)) * -spread - direction * width * 0.10f
            val tipY = baseY - height * (0.55f + 0.45f * (1f - (index / 7f)))
            val midX = baseX + (tipX - baseX) * 0.45f
            val midY = baseY + (tipY - baseY) * 0.55f

            // Tige.
            path.moveTo(baseX, baseY)
            path.quadTo(midX, midY, tipX, tipY)
            path.quadTo(midX + width * 0.05f, midY, baseX + width * 0.02f, baseY)
            path.close()

            // Folioles.
            val leaflets = 5
            for (leafIndex in 2 until leaflets) {
                val t = leafIndex / leaflets.toFloat()
                val lx = baseX + (tipX - baseX) * t
                val ly = baseY + (tipY - baseY) * t
                val size = width * 0.055f * (1f - t * 0.35f)
                path.moveTo(lx, ly)
                path.quadTo(lx - size * 2.2f, ly - size * 0.8f, lx - size * 3.0f, ly + size * 0.2f)
                path.quadTo(lx - size * 1.6f, ly + size * 0.8f, lx, ly)
                path.close()
                path.moveTo(lx, ly)
                path.quadTo(lx + size * 2.2f, ly - size * 0.8f, lx + size * 3.0f, ly + size * 0.2f)
                path.quadTo(lx + size * 1.6f, ly + size * 0.8f, lx, ly)
                path.close()
            }
        }
    }

    // ------------------------------------------------------------------- Helpers

    private fun oval(rect: RectF, cx: Float, cy: Float, rx: Float, ry: Float) {
        rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
    }

    /** Bruit déterministe -0,5..0,5, sans allocation ni générateur aléatoire. */
    private fun hash(seed: Int, index: Int): Float {
        val value = ((index * 73 + seed * 37 + 19) % 101 + 101) % 101
        return value / 101f - 0.3f
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !animationsEnabled) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 28_000L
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
        const val LUM_COUNT = 14
        const val POLLEN_COUNT = 18
        const val STATIC_PHASE = 0.32f

        val lumX = floatArrayOf(
            0.090f, 0.205f, 0.285f, 0.390f, 0.470f, 0.545f, 0.610f,
            0.700f, 0.770f, 0.850f, 0.930f, 0.340f, 0.660f, 0.515f,
        )
        val lumY = floatArrayOf(
            0.500f, 0.360f, 0.640f, 0.300f, 0.520f, 0.700f, 0.270f,
            0.560f, 0.400f, 0.300f, 0.560f, 0.800f, 0.820f, 0.140f,
        )
        val lumDepth = floatArrayOf(
            0.90f, 0.55f, 0.80f, 0.40f, 0.65f, 0.95f, 0.35f,
            0.70f, 0.50f, 0.60f, 0.85f, 0.75f, 0.65f, 0.30f,
        )
        val lumSpeed = floatArrayOf(
            0.45f, 0.60f, 0.35f, 0.55f, 0.40f, 0.30f, 0.65f,
            0.42f, 0.58f, 0.38f, 0.50f, 0.33f, 0.47f, 0.62f,
        )
        val lumOffset = floatArrayOf(
            0.0f, 1.1f, 2.3f, 3.4f, 4.2f, 5.1f, 0.8f,
            1.9f, 2.8f, 3.9f, 4.8f, 5.6f, 0.4f, 1.6f,
        )
        val lumColor = intArrayOf(
            Palette.GoldLight, Palette.LeafLight, Palette.Gold,
            Palette.Turquoise, Palette.GoldLight, Palette.Gold,
            Palette.LeafLight, Palette.Gold, Palette.Turquoise,
            Palette.GoldLight, Palette.Gold, Palette.LeafLight,
            Palette.GoldLight, Palette.Gold,
        )

        val pollenX = floatArrayOf(
            0.08f, 0.14f, 0.21f, 0.28f, 0.34f, 0.41f, 0.47f, 0.53f, 0.59f,
            0.65f, 0.71f, 0.77f, 0.83f, 0.89f, 0.94f, 0.18f, 0.55f, 0.73f,
        )
        val pollenY = floatArrayOf(
            0.20f, 0.55f, 0.35f, 0.75f, 0.12f, 0.62f, 0.42f, 0.86f, 0.28f,
            0.70f, 0.48f, 0.90f, 0.18f, 0.58f, 0.38f, 0.82f, 0.10f, 0.66f,
        )
        val pollenDepth = floatArrayOf(
            0.40f, 0.75f, 0.55f, 0.90f, 0.35f, 0.65f, 0.85f, 0.50f, 0.70f,
            0.45f, 0.95f, 0.60f, 0.38f, 0.80f, 0.52f, 0.68f, 0.42f, 0.88f,
        )
        val pollenSpeed = floatArrayOf(
            0.030f, 0.055f, 0.042f, 0.065f, 0.035f, 0.050f, 0.060f, 0.045f, 0.038f,
            0.058f, 0.068f, 0.047f, 0.033f, 0.062f, 0.041f, 0.052f, 0.036f, 0.066f,
        )
        val pollenRadius = floatArrayOf(
            0.9f, 1.4f, 1.1f, 1.6f, 0.8f, 1.2f, 1.5f, 1.0f, 1.3f,
            1.1f, 1.7f, 1.2f, 0.9f, 1.4f, 1.0f, 1.3f, 0.8f, 1.5f,
        )
    }
}
