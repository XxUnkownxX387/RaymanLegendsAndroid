package com.raylegends.beta.ui.launcher

import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Rendu natif complet de l'accueil de la maquette (`assets/launcher/index.html`).
 *
 * Tout est dessiné dans un unique Canvas en coordonnées logiques 915×412. La phase
 * de dessin lit l'état de [LauncherHomeSession] sans provoquer de recomposition ;
 * les dégradés, tracés et peintures sont mis en cache. Les images personnelles
 * arrivent déjà décodées et prédimensionnées par [LauncherMediaLoader].
 */
class LauncherHomeRenderer(private val fonts: LauncherFonts) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val path2 = Path()
    private val r = RectF()
    private val r2 = RectF()
    private val src = Rect()
    private val dst = RectF()
    private val matrix = Matrix()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shaders = HashMap<String, Shader>()
    private val paths = HashMap<String, Path>()
    private val colorFilters = HashMap<String, ColorFilter>()
    private val mono = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    private val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)

    private val dash22 = DashPathEffect(floatArrayOf(22f, 22f), 0f)
    private val dash8 = DashPathEffect(floatArrayOf(8f, 10f), 0f)
    private val dash5 = DashPathEffect(floatArrayOf(5f, 4f), 0f)

    companion object {
        const val LOGICAL_W = 915f
        const val LOGICAL_H = 412f
        private const val BG = 0xFF101116.toInt()
        private const val INK = 0xFF101116.toInt()
        private const val PAPER = 0xFFF2F2EE.toInt()
        private const val WARM = 0xFFD9FF43.toInt()
    }

    // -------------------------------------------------------------- utilitaires

    private fun argb(alpha: Float, color: Int): Int {
        val a = (255f * alpha.coerceIn(0f, 1f)).roundToInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    private fun k(key: String, build: () -> Shader): Shader =
        shaders.getOrPut(key, build)

    private fun linear(key: String, x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, stops: FloatArray? = null): Shader =
        k(key) { LinearGradient(x0, y0, x1, y1, colors, stops, Shader.TileMode.CLAMP) }

    private fun radial(key: String, cx: Float, cy: Float, radius: Float, colors: IntArray, stops: FloatArray? = null): Shader =
        k(key) { RadialGradient(cx, cy, radius, colors, stops, Shader.TileMode.CLAMP) }

    private fun sweep(key: String, cx: Float, cy: Float, colors: IntArray, positions: FloatArray? = null): Shader =
        k(key) { SweepGradient(cx, cy, colors, positions) }

    private fun paintFor(shader: Shader): Paint = fill.apply { this.shader = shader }

    private fun rect(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        fill.shader = null
        fill.style = Paint.Style.FILL
        fill.color = color
        canvas.drawRect(left, top, right, bottom, fill)
    }

    private fun roundRect(canvas: Canvas, l: Float, t: Float, rr: Float, b: Float, radius: Float, color: Int) {
        fill.shader = null
        fill.style = Paint.Style.FILL
        fill.color = color
        r.set(l, t, rr, b)
        canvas.drawRoundRect(r, radius, radius, fill)
    }

    private fun circle(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        fill.shader = null
        fill.style = Paint.Style.FILL
        fill.color = color
        canvas.drawCircle(cx, cy, radius, fill)
    }

    private fun ring(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int, width: Float, dash: DashPathEffect? = null) {
        stroke.shader = null
        stroke.color = color
        stroke.strokeWidth = width
        stroke.pathEffect = dash
        canvas.drawCircle(cx, cy, radius, stroke)
    }

    private fun line(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {
        linePaint.shader = null
        linePaint.color = color
        linePaint.strokeWidth = width
        canvas.drawLine(x0, y0, x1, y1, linePaint)
    }

    private fun text(
        canvas: Canvas,
        value: String,
        x: Float,
        y: Float,
        size: Float,
        face: Typeface,
        color: Int,
        align: Paint.Align = Paint.Align.LEFT,
        shadowColor: Int? = null,
        shadowDx: Float = 0f,
        shadowDy: Float = 0f,
        shadowRadius: Float = 0f,
        letterSpacing: Float = 0f,
    ) {
        text.shader = null
        text.typeface = face
        text.textSize = size
        text.color = color
        text.textAlign = if (letterSpacing > 0f) Paint.Align.LEFT else align
        text.setShadowLayer(shadowRadius, shadowDx, shadowDy, shadowColor ?: 0)
        if (letterSpacing <= 0f) {
            canvas.drawText(value, x, y, text)
            text.clearShadowLayer()
            return
        }
        val widths = FloatArray(value.length)
        text.getTextWidths(value, widths)
        var total = 0f
        for (i in widths.indices) total += widths[i] + if (i < widths.size - 1) letterSpacing else 0f
        var px = when (align) {
            Paint.Align.CENTER -> x - total / 2f
            Paint.Align.RIGHT -> x - total
            else -> x
        }
        val chars = value.toCharArray()
        for (i in chars.indices) {
            canvas.drawText(chars, i, 1, px, y, text)
            px += widths[i] + letterSpacing
        }
        text.clearShadowLayer()
    }

    private fun multiline(
        canvas: Canvas,
        value: String,
        x: Float,
        y: Float,
        maxWidth: Float,
        size: Float,
        face: Typeface,
        color: Int,
        lineHeight: Float,
    ): Float {
        text.shader = null
        text.typeface = face
        text.textSize = size
        text.color = color
        text.textAlign = Paint.Align.LEFT
        text.clearShadowLayer()
        var py = y
        for (paragraph in value.split('\n')) {
            var lineStart = 0
            var lastSpace = -1
            var i = 0
            while (i < paragraph.length) {
                val c = paragraph[i]
                if (c == ' ') lastSpace = i
                if (text.measureText(paragraph, lineStart, i + 1) > maxWidth && i > lineStart) {
                    val cut = if (lastSpace > lineStart) lastSpace else i
                    canvas.drawText(paragraph, lineStart, cut, x, py, text)
                    py += lineHeight
                    lineStart = if (cut < paragraph.length && paragraph[cut] == ' ') cut + 1 else cut
                    lastSpace = -1
                }
                i++
            }
            if (lineStart <= paragraph.length) {
                canvas.drawText(paragraph, lineStart, paragraph.length, x, py, text)
                py += lineHeight
            }
        }
        return py
    }

    private fun path(key: String, build: (Path) -> Unit): Path =
        paths.getOrPut(key) { Path().also(build) }

    private fun drawCover(canvas: Canvas, bitmap: Bitmap, alpha: Float, blur: Boolean = false, scale: Float = 1f) {
        val iw = bitmap.width.toFloat()
        val ih = bitmap.height.toFloat()
        if (iw <= 0f || ih <= 0f) return
        val s = max(915f / iw, 412f / ih) * scale
        val dw = iw * s
        val dh = ih * s
        val left = (915f - dw) / 2f
        val top = 20f * (412f - dh) / 100f + (412f - dh) / 2f
        src.set(0, 0, bitmap.width, bitmap.height)
        dst.set(left - (dw - 915f) / 2f, top - (dh - 412f) / 2f, left + dw - (dw - 915f) / 2f, top + dh - (dh - 412f) / 2f)
        bmpPaint.shader = null
        bmpPaint.alpha = (255f * alpha.coerceIn(0f, 1f)).roundToInt()
        bmpPaint.colorFilter = if (blur) null else bmpPaint.colorFilter
        canvas.drawBitmap(bitmap, src, dst, bmpPaint)
        bmpPaint.alpha = 255
    }

    private fun drawBitmapIn(canvas: Canvas, bitmap: Bitmap, left: Float, top: Float, width: Float, height: Float, paint: Paint) {
        src.set(0, 0, bitmap.width, bitmap.height)
        dst.set(left, top, left + width, top + height)
        canvas.drawBitmap(bitmap, src, dst, paint)
    }

    // ------------------------------------------------------------------ dessin

    fun draw(canvas: Canvas, width: Float, height: Float, session: LauncherHomeSession) {
        val k = min(width / LOGICAL_W, height / LOGICAL_H)
        if (k <= 0f) return
        val ox = (width - LOGICAL_W * k) / 2f
        val oy = (height - LOGICAL_H * k) / 2f
        canvas.save()
        canvas.drawColor(BG)
        canvas.translate(ox, oy)
        canvas.scale(k, k)
        canvas.clipRect(0f, 0f, LOGICAL_W, LOGICAL_H)

        val look = session.look
        val now = session.nowNs
        val anim = session.animationsEnabled
        val t = if (anim && !session.paused) session.elapsedMs(now) / 1000f else 0f
        drawScene(canvas, session, look, now, t, anim)
        drawFloatingButtons(canvas, session, look)
        val cine = session.cine
        if (anim && cine != null) drawCine(canvas, session, cine, now)
        if (session.bootShowing(now)) drawBoot(canvas, session, look, now)
        drawSpark(canvas, session, look, now)
        canvas.restore()
    }

    private fun drawScene(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, now: Long, t: Float, anim: Boolean) {
        val media = session.media
        val hasHero = media.hero != null
        if (media.backgrounds.isNotEmpty()) {
            drawCustomBackground(canvas, session, media, t, anim)
        } else {
            drawSky(canvas, look, t, anim)
        }
        if (hasHero && media.backgrounds.isEmpty()) {
            rect(canvas, 0f, 0f, LOGICAL_W, LOGICAL_H, Color.argb(70, 0, 0, 0))
        }
        drawWorldDecor(canvas, look, t, anim)
        drawDots(canvas, look, t, anim)
        drawShade(canvas, look, t, anim)
        drawMarquee(canvas, look, t, anim)
        drawHome(canvas, session, look, now, t, anim)
    }

    private fun drawCustomBackground(canvas: Canvas, session: LauncherHomeSession, media: LauncherMedia, t: Float, anim: Boolean) {
        val list = media.backgrounds
        val blurred = media.backgroundsBlurred
        val hasHero = media.hero != null
        val cycle = if (anim) 6f else 0f
        val count = list.size
        val index = if (cycle <= 0f) 0 else floor(t / cycle).toInt() % count
        val phase = if (cycle <= 0f) 10f else t - floor(t / cycle) * cycle
        val source = if (hasHero) blurred else list
        val bitmap = source.getOrElse(index) { list[index] }
        val alphaIn = if (phase < 1.2f) phase / 1.2f else 1f
        val scale = if (anim && phase < 7f) 1.12f - 0.12f * (phase / 7f) else 1f
        rect(canvas, 0f, 0f, LOGICAL_W, LOGICAL_H, BG)
        if (count > 1 && phase < 1.2f) {
            val prevIndex = (index - 1 + count) % count
            val prev = source.getOrElse(prevIndex) { list[prevIndex] }
            rect(canvas, 0f, 0f, LOGICAL_W, LOGICAL_H, BG)
            drawCover(canvas, prev, 1f - alphaIn, blur = false)
        }
        drawCover(canvas, bitmap, alphaIn, blur = false, scale = scale)
        if (hasHero) rect(canvas, 0f, 0f, LOGICAL_W, LOGICAL_H, Color.argb(58, 0, 0, 0))
    }

    private fun skyPaint(key: String, shader: Shader) {
        fill.shader = shader
        fill.style = Paint.Style.FILL
    }

    private fun drawSky(canvas: Canvas, look: HomeLook, t: Float, anim: Boolean) {
        when (look.style) {
            LauncherStyle.NORMAL -> drawNormalSky(canvas, look.theme, t, anim)
            LauncherStyle.GACHA -> drawGachaSky(canvas, look.theme, t, anim)
            LauncherStyle.VERT -> drawVertSky(canvas, look.theme, t, anim)
            LauncherStyle.BLEU -> drawBleuSky(canvas, look.theme, t, anim)
        }
    }

    private fun drawNormalSky(canvas: Canvas, theme: LauncherTheme, t: Float, anim: Boolean) {
        when (theme.id) {
            "" -> {
                skyPaint("", linear("n-dusk", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF140F33.toInt(), 0xFF4A2466.toInt(), 0xFFC2496B.toInt(), 0xFFFF9A5A.toInt(), 0xFFFFD08A.toInt()),
                    floatArrayOf(0f, .35f, .62f, .8f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                // étoiles
                fill.shader = null
                fill.color = Color.argb(180, 255, 255, 255)
                val starPos = floatArrayOf(20f, 30f, 240f, 80f, 600f, 30f, 800f, 60f)
                var i = 0
                while (i < starPos.size) {
                    canvas.drawCircle(starPos[i], starPos[i + 1], 1.2f, fill)
                    i += 2
                }
                // soleil rétro
                val sunY = if (anim) 18f * (0.5f - 0.5f * cos(t * 2f * PI.toFloat() / 18f)) else 0f
                canvas.save()
                canvas.translate(0f, sunY)
                fill.shader = linear("n-sun", 300f, 100f, 300f, 400f,
                    intArrayOf(0xFFFFF3B0.toInt(), 0xFFFF7A59.toInt(), 0xFFFF3D7A.toInt()), floatArrayOf(0f, .6f, 1f))
                canvas.drawCircle(450f, 250f, 150f, fill)
                // bandes horizontales du masque
                fill.shader = null
                fill.color = 0xFFC2496B.toInt()
                canvas.drawRect(300f, 100f + 150f * 2f * .555f, 600f, 100f + 150f * 2f * .57f, fill)
                canvas.drawRect(300f, 100f + 150f * 2f * .64f, 600f, 100f + 150f * 2f * .67f, fill)
                canvas.drawRect(300f, 100f + 150f * 2f * .73f, 600f, 100f + 150f * 2f * .78f, fill)
                canvas.restore()
                // montagnes
                val m1 = path("n-m1") { p ->
                    p.moveTo(0f, 412f - 200f + 120f * 200f / 200f)
                    p.lineTo(130f * 915f / 960f, 412f - 200f + 50f)
                    p.lineTo(230f * 915f / 960f, 412f - 200f + 110f)
                    p.lineTo(370f * 915f / 960f, 412f - 200f + 20f)
                    p.lineTo(520f * 915f / 960f, 412f - 200f + 115f)
                    p.lineTo(660f * 915f / 960f, 412f - 200f + 55f)
                    p.lineTo(800f * 915f / 960f, 412f - 200f + 105f)
                    p.lineTo(960f * 915f / 960f, 412f - 200f + 40f)
                    p.lineTo(960f * 915f / 960f, 412f)
                    p.lineTo(0f, 412f)
                    p.close()
                }
                fill.shader = null
                fill.color = 0xFF6B2F63.toInt()
                canvas.drawPath(m1, fill)
                val m2 = path("n-m2") { p ->
                    p.moveTo(0f, 412f - 200f + 160f)
                    p.lineTo(170f * 915f / 960f, 412f - 200f + 95f)
                    p.lineTo(300f * 915f / 960f, 412f - 200f + 150f)
                    p.lineTo(470f * 915f / 960f, 412f - 200f + 90f)
                    p.lineTo(620f * 915f / 960f, 412f - 200f + 160f)
                    p.lineTo(790f * 915f / 960f, 412f - 200f + 100f)
                    p.lineTo(960f * 915f / 960f, 412f - 200f + 150f)
                    p.lineTo(960f * 915f / 960f, 412f)
                    p.lineTo(0f, 412f)
                    p.close()
                }
                fill.color = 0xFF331A46.toInt()
                canvas.drawPath(m2, fill)
                val m3 = path("n-m3") { p ->
                    p.moveTo(0f, 412f - 200f + 180f)
                    p.quadTo(240f * 915f / 960f, 412f - 200f + 140f, 480f * 915f / 960f, 412f - 200f + 175f)
                    p.quadTo(720f * 915f / 960f, 412f - 200f + 205f, 960f * 915f / 960f, 412f - 200f + 165f)
                    p.lineTo(960f * 915f / 960f, 412f)
                    p.lineTo(0f, 412f)
                    p.close()
                }
                fill.color = 0xFF140D24.toInt()
                canvas.drawPath(m3, fill)
            }
            "neon" -> {
                skyPaint("neon", linear("n-neon", 915f, 0f, 0f, 412f,
                    intArrayOf(0xFF07051A.toInt(), 0xFF3A0F6B.toInt(), 0xFFFF3D9A.toInt()), floatArrayOf(0f, .55f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                // étoiles
                fill.shader = null
                val stars = floatArrayOf(243f,303f,937f,309f,594f,33f,265f,282f,734f,240f,654f,77f,155f,267f,15f,343f,776f,302f,798f,15f,609f,368f,807f,218f,820f,295f,899f,187f,139f,253f,688f,223f,519f,197f)
                var i = 0
                while (i < stars.size) {
                    val alpha = if (i % 6 == 0) 0.5f else 0.85f
                    fill.color = Color.argb((255 * alpha).toInt(), 255, 255, 255)
                    canvas.drawCircle(stars[i], stars[i + 1], 1.5f, fill)
                    i += 2
                }
                // planète
                val floatY = if (anim) -7f + 7f * cos(t * 2f * PI.toFloat() / 8f) else 0f
                canvas.save()
                canvas.translate(0f, floatY)
                canvas.rotate(-16f, 480f, 197f)
                linePaint.shader = null
                linePaint.color = Color.argb(140, 201, 168, 255)
                linePaint.strokeWidth = 9f
                r.set(480f - 185f, 197f - 42f, 480f + 185f, 197f + 42f)
                canvas.drawOval(r, linePaint)
                fill.shader = linear("n-planet", 480f, 197f - 100f, 480f, 197f + 100f,
                    intArrayOf(0xFFFFD9A8.toInt(), 0xFFD9688F.toInt(), 0xFF241247.toInt()), floatArrayOf(0f, .45f, 1f))
                canvas.drawCircle(480f, 197f, 100f, fill)
                canvas.restore()
                val moonY = if (anim) 7f * sin(t * 2f * PI.toFloat() / 5f) else 0f
                fill.shader = radial("n-moon", 150f + 44f * .12f, 90f + 44f * .12f + moonY, 44f * 1.2f,
                    intArrayOf(0xFFE8E6F5.toInt(), 0xFF6A6590.toInt(), 0xFF25213F.toInt()), floatArrayOf(0f, .7f, 1f))
                canvas.drawCircle(150f, 90f + moonY, 44f, fill)
            }
            "indus" -> {
                skyPaint("indus", linear("n-indus", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF5B3A78.toInt(), 0xFFB86A9A.toInt(), 0xFFFFA9BD.toInt(), 0xFFFFE0D2.toInt()), floatArrayOf(0f, .4f, .68f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                // pétales de fond
                fill.shader = null
                val fall = if (anim) (t * 40f) % 412f else 0f
                var i = 0
                while (i < 36) {
                    val x = ((i * 137 + 40) % 880).toFloat()
                    val y = ((i * 71 + fall) % 500f) - 40f
                    fill.color = Color.argb(150, 255, 190, 215)
                    r.set(x, y, x + 12f, y + 8f)
                    canvas.drawOval(r, fill)
                    i++
                }
                // montagne / temple
                fill.color = 0xFF8A5A94.toInt()
                path("n-indus-m1") { p ->
                    p.moveTo(120f, 412f); p.lineTo(400f, 412f - 200f); p.quadTo(420f, 412f - 212f, 440f, 412f - 200f)
                    p.lineTo(720f, 412f); p.close()
                }.let { canvas.drawPath(it, fill) }
                fill.color = 0xFFFFF0F5.toInt()
                path("n-indus-snow") { p ->
                    p.moveTo(336f, 412f - 154f); p.lineTo(400f, 412f - 200f); p.quadTo(420f, 412f - 212f, 440f, 412f - 200f)
                    p.lineTo(504f, 412f - 154f); p.lineTo(478f, 412f - 164f); p.lineTo(460f, 412f - 142f)
                    p.lineTo(432f, 412f - 160f); p.lineTo(408f, 412f - 138f); p.lineTo(386f, 412f - 162f)
                    p.lineTo(362f, 412f - 144f); p.close()
                }.let { canvas.drawPath(it, fill) }
                fill.color = 0xFF4A2450.toInt()
                path("n-indus-ground") { p ->
                    p.moveTo(0f, 412f); p.lineTo(0f, 200f); p.quadTo(200f, 165f, 420f, 215f); p.quadTo(700f, 250f, 960f, 190f)
                    p.lineTo(960f, 412f); p.lineTo(0f, 412f); p.close()
                }.let { canvas.drawPath(it, fill) }
                fill.color = 0xFF2A0F2C.toInt()
                canvas.drawRect(148f, 144f, 252f, 153f, fill)
                canvas.drawRect(156f, 122f, 169f, 232f, fill)
                canvas.drawRect(231f, 122f, 244f, 232f, fill)
                fill.color = 0xFFF2B8CF.toInt()
                canvas.drawRect(160f, 124f, 165f, 230f, fill)
                canvas.drawRect(235f, 124f, 240f, 230f, fill)
            }
            else -> { // pop
                rect(canvas, 0f, 0f, 915f, 412f, 0xFFFF2E74.toInt())
                fill.shader = null
                fill.color = 0xFF7A2CFF.toInt()
                path("n-pop1") { p -> p.moveTo(915f * .45f, 0f); p.lineTo(915f * .70f, 0f); p.lineTo(915f * .70f, 412f); p.lineTo(915f * .45f, 412f); p.close() }.let { canvas.drawPath(it, fill) }
                fill.color = 0xFF00C2B8.toInt()
                path("n-pop2") { p -> p.moveTo(915f * .70f, 0f); p.lineTo(915f, 0f); p.lineTo(915f, 412f); p.lineTo(915f * .70f, 412f); p.close() }.let { canvas.drawPath(it, fill) }
                fill.color = Color.argb(40, 0, 0, 0)
                var y = 0f
                var row = 0
                while (y < 412f) {
                    var x = if (row % 2 == 0) 0f else 7f
                    while (x < 915f) {
                        canvas.drawCircle(x, y, 2f, fill)
                        x += 14f
                    }
                    y += 14f
                    row++
                }
            }
        }
    }

    private fun drawGachaSky(canvas: Canvas, theme: LauncherTheme, t: Float, anim: Boolean) {
        when (theme.id) {
            "" -> {
                skyPaint("g0", linear("g0-bg", 0f, 0f, 915f, 412f,
                    intArrayOf(0xFF07080B.toInt(), 0xFF1A222E.toInt(), 0xFF3A2A24.toInt(), 0xFF0B0B0E.toInt()),
                    floatArrayOf(0f, .62f, .85f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                skyPaint("g0-r", radial("g0-rad", 531f, 173f, 260f,
                    intArrayOf(Color.argb(90, 143, 163, 184), Color.TRANSPARENT), floatArrayOf(0f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
            "trou" -> {
                rect(canvas, 0f, 0f, 915f, 412f, 0xFF05020C.toInt())
                skyPaint("g-trou", radial("g-trou", 512f, 185f, 300f,
                    intArrayOf(0xFF3B1660.toInt(), 0xFF05020C.toInt()), floatArrayOf(0f, .55f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                fill.shader = null
                var i = 0
                while (i < 30) {
                    fill.color = Color.argb(180, 255, 255, 255)
                    canvas.drawCircle(((i * 173 + 37) % 915).toFloat(), ((i * 89 + 23) % 412).toFloat(), 1f, fill)
                    i++
                }
            }
            "abysse" -> {
                skyPaint("g-aby", linear("g-aby", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF0B6C80.toInt(), 0xFF05303F.toInt(), 0xFF010A12.toInt()), floatArrayOf(0f, .45f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
            "lune" -> {
                skyPaint("g-lune", linear("g-lune", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF0A0206.toInt(), 0xFF2A0510.toInt(), 0xFF6B0A1C.toInt()), floatArrayOf(0f, .6f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
            "grille" -> {
                skyPaint("g-grille", linear("g-grille", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF020314.toInt(), 0xFF0A1650.toInt(), 0xFFFF2FD0.toInt(), 0xFF12032B.toInt()),
                    floatArrayOf(0f, .52f, .56f, .57f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
            else -> { // orage
                skyPaint("g-orage", linear("g-orage", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF141A2C.toInt(), 0xFF05070D.toInt())))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                skyPaint("g-orage-r", radial("g-orage-r", 549f, 0f, 320f,
                    intArrayOf(0xFF4A5A86.toInt(), Color.TRANSPARENT), floatArrayOf(0f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
        }
    }

    private fun drawVertSky(canvas: Canvas, theme: LauncherTheme, t: Float, anim: Boolean) {
        when (theme.id) {
            "v1" -> {
                rect(canvas, 0f, 0f, 915f, 412f, 0xFF0A0F02.toInt())
                skyPaint("v1-sky", radial("v1-sky", 402f, 206f, 320f,
                    intArrayOf(0xFF4D7A00.toInt(), Color.TRANSPARENT), floatArrayOf(0f, .5f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
            "v2" -> rect(canvas, 0f, 0f, 915f, 412f, 0xFF000A04.toInt())
            else -> {
                skyPaint("v3-sky", linear("v3-sky", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF04201C.toInt(), 0xFF0F5A4A.toInt(), 0xFF9FDCC0.toInt()), floatArrayOf(0f, .6f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
        }
    }

    private fun drawBleuSky(canvas: Canvas, theme: LauncherTheme, t: Float, anim: Boolean) {
        when (theme.id) {
            "b1" -> {
                skyPaint("b1-sky", linear("b1-sky", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF2F7FE8.toInt(), 0xFFA9DCFF.toInt(), 0xFFF2FBFF.toInt()), floatArrayOf(0f, .6f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                skyPaint("b1-glow", radial("b1-glow", 340f, 200f, 330f,
                    intArrayOf(Color.argb(220, 255, 255, 255), Color.TRANSPARENT), floatArrayOf(0f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                canvas.save()
                canvas.translate(340f, 200f)
                fill.shader = null
                fill.color = Color.argb(30, 255, 255, 255)
                var i = 0
                while (i < 24) {
                    canvas.rotate(15f)
                    path2.reset()
                    path2.moveTo(0f, 0f); path2.lineTo(900f, -34f); path2.lineTo(900f, 34f); path2.close()
                    canvas.drawPath(path2, fill)
                    i++
                }
                canvas.restore()
            }
            "b2" -> {
                skyPaint("b2-sky", linear("b2-sky", 0f, 0f, 0f, 412f,
                    intArrayOf(0xFF1238D8.toInt(), 0xFF050B3A.toInt())))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                skyPaint("b2-glow", radial("b2-glow", 330f, 190f, 360f,
                    intArrayOf(Color.argb(170, 63, 216, 255), Color.TRANSPARENT), floatArrayOf(0f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                fill.shader = null
                var j = 0
                while (j <= 412) {
                    var i = 0
                    while (i <= 915) {
                        val radius = 2.6f * max(0f, (i + j) / 1300f - .25f)
                        if (radius > .3f) {
                            fill.color = Color.argb(102, 95, 228, 255)
                            canvas.drawCircle(i + if ((j / 13) % 2 == 0) 0f else 6f, j.toFloat(), radius, fill)
                        }
                        i += 13
                    }
                    j += 13
                }
                fill.color = Color.argb(23, 255, 255, 255)
                path2.reset(); path2.moveTo(560f, 0f); path2.lineTo(586f, 0f); path2.lineTo(436f, 412f); path2.lineTo(410f, 412f); path2.close()
                canvas.drawPath(path2, fill)
                path2.reset(); path2.moveTo(600f, 0f); path2.lineTo(609f, 0f); path2.lineTo(459f, 412f); path2.lineTo(450f, 412f); path2.close()
                canvas.drawPath(path2, fill)
                path2.reset(); path2.moveTo(622f, 0f); path2.lineTo(626f, 0f); path2.lineTo(476f, 412f); path2.lineTo(472f, 412f); path2.close()
                canvas.drawPath(path2, fill)
            }
            else -> { // b3
                rect(canvas, 0f, 0f, 915f, 412f, 0xFF020A1F.toInt())
                skyPaint("b3-glow", radial("b3-glow", 375f, 200f, 430f,
                    intArrayOf(Color.argb(204, 22, 104, 208), Color.TRANSPARENT), floatArrayOf(0f, 1f)))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                fill.shader = null
                var seed = 3 * 97
                var i = 0
                while (i < 130) {
                    seed = (seed * 16807) % 2147483647
                    val rx = (seed / 2147483647f) * 915f
                    seed = (seed * 16807) % 2147483647
                    val ry = (seed / 2147483647f) * 330f
                    fill.color = Color.argb(160, 223, 242, 255)
                    canvas.drawCircle(rx, ry, 1f, fill)
                    i++
                }
            }
        }
    }

    // ------------------------------------------------------ décors et effets

    private fun drawWorldDecor(canvas: Canvas, look: HomeLook, t: Float, anim: Boolean) {
        when (look.style) {
            LauncherStyle.GACHA -> drawGachaFx(canvas, look.theme, t, anim)
            LauncherStyle.VERT -> drawVertDecor(canvas, look.theme, t, anim)
            LauncherStyle.BLEU -> drawBleuDecor(canvas, look.theme, t, anim)
            else -> Unit
        }
    }

    private fun drawGachaFx(canvas: Canvas, theme: LauncherTheme, t: Float, anim: Boolean) {
        when (theme.id) {
            "trou" -> {
                // anneau conique flou
                val ang = if (anim) (t * 72f) % 360f else 0f
                canvas.save()
                canvas.translate(512f, 186f)
                canvas.rotate(ang)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 26f
                stroke.pathEffect = null
                stroke.shader = sweep("g-trou-ring", 0f, 0f,
                    intArrayOf(Color.TRANSPARENT, 0xFFFF9A4D.toInt(), 0xFFFFF3D0.toInt(), 0xFFB44DFF.toInt(), Color.TRANSPARENT, 0xFFFF5E3A.toInt(), Color.TRANSPARENT),
                    floatArrayOf(0f, .12f, .25f, .42f, .6f, .85f, 1f))
                canvas.drawCircle(0f, 0f, 132f, stroke)
                stroke.shader = null
                stroke.alpha = 255
                canvas.restore()
                // halo + trou noir
                fill.shader = radial("g-trou-glow", 512f, 186f, 100f,
                    intArrayOf(Color.argb(150, 255, 122, 61), Color.TRANSPARENT), floatArrayOf(.3f, 1f))
                canvas.drawCircle(512f, 186f, 105f, fill)
                circle(canvas, 512f, 186f, 85f, Color.BLACK)
                // particules aspirées
                fill.shader = null
                var i = 0
                while (i < 26) {
                    val p = if (anim) ((t * .33f + i * .21f) % 1f) else 0.6f
                    val deg = i * 47f + p * 220f
                    val dist = 340f - p * 260f
                    val rad = Math.toRadians(deg.toDouble())
                    val x = 512f + cos(rad).toFloat() * dist
                    val y = 186f + sin(rad).toFloat() * dist
                    fill.color = Color.argb(((1f - p) * 255).toInt(), 255, 255, 255)
                    canvas.drawCircle(x, y, 1.8f, fill)
                    i++
                }
            }
            "abysse" -> {
                val sway = if (anim) 110f * (0.5f - 0.5f * cos(t * 2f * PI.toFloat() / 14f)) else 0f
                canvas.save()
                canvas.skew(if (anim) -0.12f * (0.5f - 0.5f * cos(t * 2f * PI.toFloat() / 7f)) else 0f, 0f)
                fill.shader = null
                fill.color = Color.argb(28, 159, 255, 240)
                var x = -340f + sway
                while (x < 1100f) {
                    path2.reset(); path2.moveTo(x, -40f); path2.lineTo(x + 50f, -40f); path2.lineTo(x - 90f, 322f); path2.lineTo(x - 140f, 322f); path2.close()
                    canvas.drawPath(path2, fill)
                    x += 170f
                }
                canvas.restore()
                // bulles
                var i = 0
                while (i < 26) {
                    val loop = if (anim) ((t * .14f + i * .053f) % 1f) else (i / 26f)
                    val x = (i * 137 % 960) + 18f * sin((loop * 6.28f + i).toDouble()).toFloat()
                    val y = 430f - loop * 470f
                    val size = 5f + (i * 3 % 13)
                    stroke.style = Paint.Style.STROKE
                    stroke.strokeWidth = 1f
                    stroke.color = Color.argb(((1f - loop) * 130).toInt().coerceAtLeast(20), 207, 255, 245)
                    stroke.pathEffect = null
                    stroke.shader = null
                    canvas.drawCircle(x, y, size, stroke)
                    if (loop < .8f) {
                        fill.shader = null
                        fill.color = Color.argb(48, 255, 255, 255)
                        canvas.drawCircle(x - size * .3f, y - size * .3f, size * .35f, fill)
                    }
                    i++
                }
            }
            "lune" -> {
                val fy = if (anim) -12f * (0.5f - 0.5f * cos(t * 2f * PI.toFloat() / 6f)) else 0f
                fill.shader = radial("g-lune-moon", 382f + 260f * .4f, 28f + 260f * .38f + fy, 260f,
                    intArrayOf(0xFFFFD7C2.toInt(), 0xFFFF4D5E.toInt(), 0xFFA30D2A.toInt()), floatArrayOf(0f, .45f, 1f))
                canvas.drawCircle(382f + 130f, 28f + 130f + fy, 130f, fill)
                fill.shader = radial("g-lune-glow", 512f, 158f + fy, 160f,
                    intArrayOf(Color.argb(90, 255, 31, 68), Color.TRANSPARENT), floatArrayOf(.4f, 1f))
                canvas.drawCircle(512f, 158f + fy, 160f, fill)
                // montagne
                fill.shader = null
                fill.color = 0xFF050103.toInt()
                path("g-lune-ground") { p ->
                    p.moveTo(0f, 412f * .4f + 412f * .6f)
                    p.lineTo(0f, 412f * .4f + 120f * .6f)
                    p.lineTo(915f * .09f, 412f - 120f + 120f * .38f)
                    p.lineTo(915f * .15f, 412f - 120f + 120f * .7f)
                    p.lineTo(915f * .26f, 412f - 120f + 120f * .2f)
                    p.lineTo(915f * .33f, 412f - 120f + 120f * .66f)
                    p.lineTo(915f * .45f, 412f - 120f + 120f * .48f)
                    p.lineTo(915f * .55f, 412f - 120f + 120f * .8f)
                    p.lineTo(915f * .66f, 412f - 120f + 120f * .3f)
                    p.lineTo(915f * .74f, 412f - 120f + 120f * .62f)
                    p.lineTo(915f * .85f, 412f - 120f + 120f * .12f)
                    p.lineTo(915f * .92f, 412f - 120f + 120f * .58f)
                    p.lineTo(915f, 412f - 120f + 120f * .4f)
                    p.lineTo(915f, 412f)
                    p.lineTo(0f, 412f)
                    p.close()
                }.let { canvas.drawPath(it, fill) }
                // pétales
                var i = 0
                while (i < 26) {
                    val p = if (anim) ((t * .16f + i * .041f) % 1f) else (i / 26f)
                    val x = (i * 137 % 960) - p * 160f
                    val y = -20f + p * 460f
                    canvas.save()
                    canvas.translate(x, y)
                    canvas.rotate(p * 720f + i * 23f)
                    fill.color = Color.argb(220, 255, 143, 160)
                    r.set(-5.5f, -3.5f, 5.5f, 3.5f)
                    canvas.drawOval(r, fill)
                    canvas.restore()
                    i++
                }
            }
            "grille" -> {
                // grille en perspective
                val scroll = if (anim) (t * 60f) % 60f else 0f
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 2f
                stroke.color = Color.argb(140, 77, 252, 255)
                var y = 230f + (scroll % 60f) * 4f
                var step = 1f
                while (y < 650f) {
                    stroke.color = Color.argb((170 / step).toInt().coerceAtLeast(40), 77, 252, 255)
                    canvas.drawLine(-500f, y, 1415f, y, stroke)
                    y += 60f * step
                    step += .65f
                }
                var x = -500f
                while (x <= 1415f) {
                    stroke.color = Color.argb(120, 77, 252, 255)
                    canvas.drawLine(457f + (x - 457f) * .18f, 230f, x, 650f, stroke)
                    x += 60f
                }
                // flèche / vaisseau
                val fy = if (anim) 6f * sin(t * 2f * PI.toFloat() / 4f) else 0f
                canvas.save()
                canvas.translate(0f, fy)
                fill.shader = linear("g-grille-tri", 0f, 70f, 0f, 235f,
                    intArrayOf(Color.WHITE, 0xFFFF2FD0.toInt()))
                path("g-grille-tri") { p ->
                    p.moveTo(507f, 70f); p.lineTo(602f, 235f); p.lineTo(412f, 235f); p.close()
                    p.moveTo(507f, 88f); p.lineTo(575f, 228f); p.lineTo(439f, 228f); p.close()
                }.let { canvas.drawPath(it, fill) }
                canvas.restore()
                // barre de balayage
                val wy = if (anim) (t * 0.4f) % 1f * 412f else 200f
                rect(canvas, 0f, wy, 915f, wy + 3f, Color.argb(120, 255, 255, 255))
            }
            "orage" -> {
                // pluie
                val shift = if (anim) (t * 0.6f) % 1f else 0f
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 1f
                stroke.pathEffect = null
                var i = 0
                while (i < 26) {
                    val p = ((shift + i * .137f) % 1f)
                    val x = (i * 137 % 960) + 28f - p * 130f
                    val y = -80f + p * 540f
                    stroke.color = Color.argb(150, 207, 224, 255)
                    canvas.drawLine(x, y, x - 15f, y + 60f, stroke)
                    i++
                }
                // éclair clignotant
                val cycle = if (anim) t % 4f else 0f
                val flash = when {
                    cycle < .16f -> 1f
                    cycle < .28f -> 0f
                    cycle < .36f -> .7f
                    cycle < .52f -> 0f
                    else -> 0f
                }
                if (flash > 0f) {
                    fill.shader = null
                    fill.color = Color.argb((255 * flash).toInt(), 207, 224, 255)
                    canvas.drawRect(0f, 0f, 915f, 412f, fill)
                    fill.color = Color.argb((255 * min(1f, flash)).toInt(), 255, 255, 255)
                    path("g-orage-bolt") { p ->
                        p.moveTo(540f + 54f, 0f); p.lineTo(540f + 72f, 0f); p.lineTo(540f + 40f, 120f)
                        p.lineTo(540f + 63f, 126f); p.lineTo(540f + 18f, 300f); p.lineTo(540f + 38f, 159f); p.lineTo(540f + 14f, 150f); p.close()
                    }.let { canvas.drawPath(it, fill) }
                }
            }
            else -> {
                // rayons lents du lanceur gacha de base
                val loop = if (anim) (t % 6f) / 6f else .5f
                val left = -260f + loop.coerceAtMost(0.55f) / 0.55f * 1360f
                canvas.save()
                canvas.rotate(18f, 0f, 206f)
                fill.shader = linear("g-ray", left, 0f, left + 140f, 0f,
                    intArrayOf(Color.TRANSPARENT, Color.argb(23, 255, 255, 255), Color.TRANSPARENT))
                canvas.drawRect(left, -124f, left + 140f, 536f, fill)
                canvas.restore()
            }
        }
    }

    private fun drawVertDecor(canvas: Canvas, theme: LauncherTheme, t: Float, anim: Boolean) {
        when (theme.id) {
            "v1" -> {
                canvas.save()
                canvas.translate(400f, 206f)
                canvas.rotate(if (anim) (t * 40f) % 360f else 0f)
                ring(canvas, 0f, 0f, 190f, Color.argb(102, 182, 255, 0), 22f, dash22)
                canvas.restore()
                ring(canvas, 400f, 206f, 150f, 0xFFB6FF00.toInt(), 6f)
                canvas.save()
                canvas.translate(400f, 206f)
                canvas.rotate(if (anim) -(t * 60f) % 360f else 0f)
                ring(canvas, 0f, 0f, 118f, 0xFFE8FF9A.toInt(), 12f)
                canvas.restore()
                // cœur du réacteur
                val pulse = if (anim) .94f + .12f * sin(t * 2f * PI.toFloat() / 1.8f) else 1f
                fill.shader = radial("v1-core", 370f, 176f, 140f,
                    intArrayOf(Color.WHITE, 0xFFB6FF00.toInt(), 0xFF1C3300.toInt()), floatArrayOf(0f, .45f, 1f))
                canvas.drawCircle(400f, 206f, 70f * pulse, fill)
                fill.shader = radial("v1-glow", 400f, 206f, 200f,
                    intArrayOf(Color.argb(100, 140, 255, 0), Color.TRANSPARENT), floatArrayOf(.3f, 1f))
                canvas.drawCircle(400f, 206f, 200f, fill)
                // bulles
                var i = 0
                while (i < 22) {
                    val size = 8f + (i * 13 % 30)
                    val p = if (anim) ((t / 3f + i * .09f) % 1f) else (i / 22f)
                    val x = (i * 97 % 915) + 20f * p
                    val y = 420f - p * 450f
                    stroke.style = Paint.Style.STROKE
                    stroke.strokeWidth = 2f
                    stroke.pathEffect = null
                    stroke.color = Color.argb(((1f - p) * 190).toInt().coerceAtLeast(30), 212, 255, 102)
                    canvas.drawCircle(x, y, size / 2f, stroke)
                    i++
                }
                // flaque lumineuse
                fill.shader = linear("v1-sludge", 0f, 330f, 0f, 440f,
                    intArrayOf(0xFFB6FF00.toInt(), 0xFF2A4A00.toInt()))
                val bob = if (anim) -10f + 10f * cos(t * 2f * PI.toFloat() / 5.2f) else 0f
                r.set(-180f + bob, 330f, 920f + bob, 470f)
                canvas.drawRoundRect(r, 55f, 55f, fill)
            }
            "v2" -> {
                // pluie de caractères
                text.typeface = Typeface.MONOSPACE
                text.textSize = 14f
                text.textAlign = Paint.Align.CENTER
                text.color = 0xFF00FF77.toInt()
                text.shader = null
                val chars = "01アカネン0123456789"
                var col = 0
                while (col < 46) {
                    val x = col * 20f + 9f
                    val offset = if (anim) ((t / 3.4f + (col * 13 % 17) / 17f) % 1f) * 380f - 340f else 0f
                    var row = 0
                    while (row < 22) {
                        val y = offset + row * 15f
                        if (y > -20f && y < 420f) {
                            val alpha = (255 * (row / 22f)).toInt().coerceIn(40, 255)
                            text.color = Color.argb(alpha, 0, 255, 119)
                            val ch = chars[(col * 7 + row * 13) % chars.length]
                            canvas.drawText(ch.toString(), x, y, text)
                        }
                        row++
                    }
                    col++
                }
                canvas.save()
                canvas.rotate(if (anim) 45f + (t * 360f / 14f) % 360f else 45f, 400f, 206f)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 2f
                stroke.pathEffect = null
                stroke.color = 0xFF00FF77.toInt()
                r.set(290f, 96f, 510f, 316f)
                canvas.drawRect(r, stroke)
                canvas.restore()
                val inner = 110f * (.6f + .4f * if (anim) (0.5f + 0.5f * sin(t * 2f * PI.toFloat() / 5f)) else 1f)
                canvas.save()
                canvas.rotate(if (anim) -(t * 360f / 5f) % 360f else 0f, 400f, 206f)
                fill.shader = null
                fill.color = 0xFF00FF77.toInt()
                r.set(400f - inner / 2f, 206f - inner / 2f, 400f + inner / 2f, 206f + inner / 2f)
                canvas.drawRect(r, fill)
                canvas.restore()
            }
            else -> { // v3
                fill.shader = radial("v3-moon", 380f + 155f * .4f, 199f + 155f * .4f, 180f,
                    intArrayOf(0xFFF3FFE9.toInt(), 0xFF9FE8C4.toInt()), floatArrayOf(.4f, 1f))
                canvas.drawCircle(405f, 199f, 155f, fill)
                canvas.save()
                canvas.rotate(if (anim) (t * 6f) % 360f else 0f, 405f, 199f)
                ring(canvas, 405f, 199f, 183f, 0xFF0B3B30.toInt(), 16f)
                ring(canvas, 405f, 199f, 195f, 0xFF7DFFC9.toInt(), 3f)
                canvas.restore()
                fill.shader = null
                fill.color = 0xFF0D4A3C.toInt()
                path("v3-mtn1") { p ->
                    p.moveTo(0f, 412f); p.lineTo(0f, 240f + 180f * .7f)
                    p.lineTo(140f, 240f + 180f * .25f); p.lineTo(240f, 240f + 180f * .6f)
                    p.lineTo(380f, 240f); p.lineTo(520f, 240f + 180f * .65f)
                    p.lineTo(660f, 240f + 180f * .3f); p.lineTo(780f, 240f + 180f * .7f)
                    p.lineTo(900f, 240f + 180f * .2f); p.lineTo(1000f, 240f + 180f * .6f)
                    p.lineTo(1000f, 420f); p.lineTo(0f, 420f); p.close()
                }.let { canvas.drawPath(it, fill) }
                fill.color = 0xFF072B23.toInt()
                path("v3-mtn2") { p ->
                    p.moveTo(0f, 412f); p.lineTo(0f, 290f + 180f * .7f)
                    p.lineTo(160f, 290f + 180f * .25f); p.lineTo(300f, 290f + 180f * .6f)
                    p.lineTo(440f, 290f); p.lineTo(600f, 290f + 180f * .65f)
                    p.lineTo(740f, 290f + 180f * .3f); p.lineTo(880f, 290f + 180f * .7f)
                    p.lineTo(1000f, 290f + 180f * .3f); p.lineTo(1000f, 420f); p.lineTo(0f, 420f); p.close()
                }.let { canvas.drawPath(it, fill) }
                // bambous
                var i = 0
                while (i < 9) {
                    val x = if (i < 5) i * 30f - 10f else 780f + (i - 5) * 34f
                    val sway = if (anim) 3f * sin(t * 2f * PI.toFloat() / 3f + i) else 0f
                    canvas.save()
                    canvas.rotate(sway, x + 6f, 412f)
                    fill.color = 0xFF3FAE7C.toInt()
                    canvas.drawRect(x, -20f, x + 13f, 412f, fill)
                    fill.color = 0xFF063300.toInt()
                    var y = 40f
                    while (y < 412f) {
                        canvas.drawRect(x, y, x + 13f, y + 6f, fill)
                        y += 66f
                    }
                    canvas.restore()
                    i++
                }
            }
        }
    }

    private fun drawBleuDecor(canvas: Canvas, theme: LauncherTheme, t: Float, anim: Boolean) {
        when (theme.id) {
            "b1" -> {
                // anneaux derrière le cristal
                canvas.save()
                canvas.rotate(if (anim) (t * 360f / 50f) % 360f else 0f, 340f, 200f)
                ring(canvas, 340f, 200f, 178f, Color.WHITE, 12f)
                ring(canvas, 340f, 200f, 160f, 0xFF128CFF.toInt(), 3f, DashPathEffect(floatArrayOf(120f, 30f), 0f))
                canvas.restore()
                canvas.save()
                canvas.rotate(if (anim) -(t * 360f / 38f) % 360f else 0f, 340f, 200f)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 3f
                stroke.pathEffect = null
                stroke.color = Color.argb(204, 255, 255, 255)
                path("b1-hex") { p ->
                    p.moveTo(340f, 60f); p.lineTo(461f, 270f); p.lineTo(219f, 270f); p.close()
                    p.moveTo(340f, 340f); p.lineTo(219f, 130f); p.lineTo(461f, 130f); p.close()
                }.let { canvas.drawPath(it, stroke) }
                ring(canvas, 340f, 200f, 140f, Color.WHITE, 2f)
                canvas.restore()
                // cristal facetté
                val bob = if (anim) 9f * sin(t * 2f * PI.toFloat() / 5.2f) else 0f
                canvas.save()
                canvas.translate(0f, bob)
                val facets = arrayOf(
                    Triple(floatArrayOf(340f, 50f, 270f, 160f, 340f, 190f), 0xFFBFEAFF.toInt(), "c1"),
                    Triple(floatArrayOf(340f, 50f, 410f, 160f, 340f, 190f), 0xFF63C2FF.toInt(), "c2"),
                    Triple(floatArrayOf(270f, 160f, 340f, 190f, 340f, 350f), 0xFF2F9BFF.toInt(), "c3"),
                    Triple(floatArrayOf(410f, 160f, 340f, 190f, 340f, 350f), 0xFF0D63D8.toInt(), "c4"),
                    Triple(floatArrayOf(340f, 104f, 320f, 156f, 340f, 166f), Color.WHITE, "c5"),
                )
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 2f
                stroke.pathEffect = null
                stroke.color = Color.WHITE
                for ((pts, col, key) in facets) {
                    val facet = path("b1-$key") { p -> p.moveTo(pts[0], pts[1]); p.lineTo(pts[2], pts[3]); p.lineTo(pts[4], pts[5]); p.close() }
                    fill.shader = null; fill.color = col
                    canvas.drawPath(facet, fill)
                    canvas.drawPath(facet, stroke)
                }
                canvas.restore()
                // halo
                val pulse = if (anim) 1.15f + .65f * (0.5f + .5f * sin(t * 2f * PI.toFloat() / 1.5f)) else 1.4f
                fill.shader = radial("b1-pulse", 340f, 190f, 90f * pulse,
                    intArrayOf(Color.WHITE, Color.TRANSPARENT), floatArrayOf(0f, 1f))
                canvas.drawCircle(340f, 190f, 90f * pulse, fill)
                // éclats orbitaux
                var i = 0
                while (i < 10) {
                    val a = i * .628f
                    val rad = 185f + (i % 3) * 24f
                    val size = 12f + (i % 4) * 7f
                    val bx = 340f + cos(a) * rad * 1.15f - size / 2f
                    val by = 200f + sin(a) * rad * .75f + if (anim) 12f * sin(t * 2f * PI.toFloat() / 2f + i * .5f) else 0f
                    canvas.save()
                    canvas.translate(bx + size / 2f, by + size)
                    canvas.rotate(if (anim) 14f * sin(t * 2f * PI.toFloat() / 2f + i * .4f) else 0f)
                    fill.shader = linear("b1-shard", -size / 2f, -size, size / 2f, size,
                        intArrayOf(Color.WHITE, if (i % 3 == 0) 0xFFFFD84D.toInt() else 0xFF128CFF.toInt()), floatArrayOf(.5f, .5f))
                    path("b1-shard") { p -> p.moveTo(0f, -size); p.lineTo(size / 2f, -size * .55f); p.lineTo(0f, 0f); p.lineTo(-size / 2f, -size * .55f); p.close() }
                    canvas.drawPath(paths["b1-shard"]!!, fill)
                    canvas.restore()
                    i++
                }
                // mer de nuages
                val drift = if (anim) (t * 70f / 9f) % 60f else 0f
                fill.shader = null
                fill.color = Color.argb(230, 220, 239, 255)
                canvas.drawRect(-150f, 382f, 1110f, 412f, fill)
                var cx = -150f - drift % 60f
                while (cx < 1110f) {
                    canvas.drawCircle(cx, 360f, 44f, fill)
                    cx += 60f
                }
                fill.color = Color.WHITE
                var cx2 = -150f + drift % 60f
                while (cx2 < 1110f) {
                    canvas.drawCircle(cx2, 386f, 46f, fill)
                    cx2 += 60f
                }
            }
            "b2" -> {
                // ondes
                for (i in 0 until 3) {
                    val p = if (anim) ((t / 2.7f + i / 3f) % 1f) else 0f
                    stroke.style = Paint.Style.STROKE
                    stroke.strokeWidth = 3f
                    stroke.pathEffect = null
                    stroke.color = Color.argb(((1f - p) * 204).toInt(), 127, 239, 255)
                    canvas.drawCircle(335f, 206f, 185f * (.8f + p * 1.1f), stroke)
                }
                // vinyle
                canvas.save()
                canvas.rotate(if (anim) (t * 360f / 7f) % 360f else 0f, 335f, 206f)
                fill.shader = null
                fill.color = 0xFF050A24.toInt()
                canvas.drawCircle(335f, 206f, 184f, fill)
                ring(canvas, 335f, 206f, 184f, 0xFF7FEFFF.toInt(), 4f)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 1.5f
                stroke.pathEffect = null
                stroke.color = 0xFF2A3F8F.toInt()
                var gr = 82f
                while (gr < 180f) {
                    canvas.drawCircle(335f, 206f, gr, stroke)
                    gr += 7f
                }
                fill.color = 0xFFEAFCFF.toInt()
                canvas.drawCircle(335f, 206f, 74f, fill)
                fill.color = 0xFF23B8FF.toInt()
                path2.reset(); path2.moveTo(335f, 206f); path2.arcTo(261f, 132f, 409f, 280f, -90f, 180f, false); path2.close()
                canvas.drawPath(path2, fill)
                fill.color = 0xFFFF5A8A.toInt()
                canvas.drawCircle(335f, 206f, 12f, fill)
                ring(canvas, 335f, 206f, 12f, 0xFF06154D.toInt(), 4f)
                canvas.restore()
                // reflets fixes
                fill.shader = sweep("b2-reflect", 335f, 206f,
                    intArrayOf(Color.TRANSPARENT, Color.argb(38, 255, 255, 255), Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(28, 255, 255, 255), Color.TRANSPARENT),
                    floatArrayOf(0f, .05f, .18f, .5f, .58f, .75f))
                canvas.drawCircle(335f, 206f, 185f, fill)
                // bras de lecture
                canvas.save()
                canvas.translate(470f, 6f)
                linePaint.shader = null
                linePaint.color = 0xFFEAFCFF.toInt()
                linePaint.strokeWidth = 9f
                linePaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(80f, 34f, 80f, 150f, linePaint)
                canvas.drawLine(80f, 150f, 28f, 214f, linePaint)
                linePaint.color = 0xFFFF5A8A.toInt()
                linePaint.strokeWidth = 22f
                canvas.drawLine(42f, 196f, 8f, 230f, linePaint)
                linePaint.strokeCap = Paint.Cap.BUTT
                circle(canvas, 80f, 34f, 27f, 0xFF06154D.toInt())
                ring(canvas, 80f, 34f, 27f, 0xFF7FEFFF.toInt(), 5f)
                circle(canvas, 80f, 34f, 9f, 0xFFEAFCFF.toInt())
                canvas.restore()
                // égaliseur
                var i = 0
                while (i < 46) {
                    val hh = 18f + (i * 37 % 52)
                    val scale = if (anim) .25f + .85f * (0.5f + 0.5f * sin(t * 2f * PI.toFloat() / (0.34f + (i * 83 % 420) / 1000f) + i * .7f)) else .7f
                    fill.shader = null
                    fill.color = Color.argb(166, 95, 228, 255)
                    canvas.drawRect(i * 20f + 2f, 412f - hh * scale, i * 20f + 16f, 412f, fill)
                    i++
                }
            }
            else -> { // b3 astrolabe
                var i = 0
                while (i < 4) {
                    fill.shader = linear("b3-side", 0f, 0f, 0f, 412f,
                        intArrayOf(Color.argb(178 - i * 38, 77, 184, 255), 0xFF0A3A80.toInt()))
                    val alpha = if (anim) (.45f + .25f * sin(t * 2f * PI.toFloat() / (2.4f + i * .3f) + i)) else .7f
                    fill.alpha = (255 * alpha).toInt()
                    canvas.drawRect(i * 26f, 0f, i * 26f + 10f, 412f, fill)
                    fill.alpha = 255
                    i++
                }
                // grand astre
                fill.shader = radial("b3-sun", 375f + 150f * .55f, 206f + 150f * .55f, 160f,
                    intArrayOf(0xFFF4FCFF.toInt(), 0xFFA8DCFF.toInt(), 0xFF5AB4FF.toInt()), floatArrayOf(0f, .35f, .7f))
                canvas.drawCircle(375f, 206f, 150f, fill)
                fill.shader = radial("b3-glow2", 375f, 206f, 240f,
                    intArrayOf(Color.argb(90, 77, 184, 255), Color.TRANSPARENT), floatArrayOf(.3f, 1f))
                canvas.drawCircle(375f, 206f, 240f, fill)
                // cadran rotatif
                canvas.save()
                canvas.rotate(if (anim) (t * 360f / 90f) % 360f else 0f, 375f, 206f)
                ring(canvas, 375f, 206f, 163f, 0xFF06214D.toInt(), 20f)
                ring(canvas, 375f, 206f, 177f, 0xFF7FD0FF.toInt(), 3f)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 2f
                stroke.pathEffect = null
                stroke.color = 0xFFBFE8FF.toInt()
                var tick = 0
                while (tick < 60) {
                    val rad = Math.toRadians(tick * 6.0)
                    val len = if (tick % 5 == 0) 14f else 7f
                    val x0 = 375f + cos(rad).toFloat() * 172f
                    val y0 = 206f + sin(rad).toFloat() * 172f
                    val x1 = 375f + cos(rad).toFloat() * (172f - len)
                    val y1 = 206f + sin(rad).toFloat() * (172f - len)
                    canvas.drawLine(x0, y0, x1, y1, stroke)
                    tick++
                }
                canvas.restore()
                // orbites
                canvas.save()
                canvas.rotate(if (anim) (t * 360f / 26f) % 360f else 0f, 375f, 206f)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 3f
                stroke.pathEffect = null
                stroke.color = 0xFF06214D.toInt()
                canvas.save(); canvas.rotate(-30f, 375f, 206f); r.set(375f - 148f, 206f - 52f, 375f + 148f, 206f + 52f); canvas.drawOval(r, stroke); canvas.restore()
                canvas.restore()
                canvas.save()
                canvas.rotate(if (anim) -(t * 360f / 38f) % 360f else 0f, 375f, 206f)
                stroke.color = 0xFF1668D0.toInt()
                canvas.save(); canvas.rotate(62f - 30f, 375f, 206f); r.set(375f - 148f, 206f - 52f, 375f + 148f, 206f + 52f); canvas.drawOval(r, stroke); canvas.restore()
                canvas.restore()
                // étoiles/aiguille
                canvas.save()
                canvas.translate(375f, 206f)
                canvas.rotate(90f)
                fill.shader = null
                fill.color = 0xFF2F8FE8.toInt()
                path("b3-needle") { p ->
                    p.moveTo(0f, -132f); p.lineTo(17f, -17f); p.lineTo(0f, 0f); p.close()
                    p.moveTo(132f, 0f); p.lineTo(17f, 17f); p.lineTo(0f, 0f); p.close()
                    p.moveTo(0f, 132f); p.lineTo(-17f, 17f); p.lineTo(0f, 0f); p.close()
                    p.moveTo(-132f, 0f); p.lineTo(-17f, -17f); p.lineTo(0f, 0f); p.close()
                }.let { canvas.drawPath(it, fill) }
                circle(canvas, 0f, 0f, 16f, 0xFFF4FCFF.toInt())
                ring(canvas, 0f, 0f, 16f, 0xFF06214D.toInt(), 7f)
                canvas.restore()
                // cadran du menu à droite
                canvas.save()
                canvas.rotate(if (anim) (t * 360f / 120f) % 360f else 0f, 900f, 206f)
                ring(canvas, 900f, 206f, 250f, 0xFF4DB8FF.toInt(), 2f)
                canvas.restore()
                canvas.save()
                canvas.rotate(if (anim) -(t * 360f / 50f) % 360f else 0f, 900f, 206f)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = 14f
                stroke.pathEffect = DashPathEffect(floatArrayOf(90f, 24f), 0f)
                stroke.color = Color.argb(102, 77, 184, 255)
                canvas.drawCircle(900f, 206f, 208f, stroke)
                stroke.pathEffect = null
                canvas.restore()
                // vagues
                val waveCols = intArrayOf(0xFF0C3F85.toInt(), 0xFF072A5E.toInt(), 0xFF031431.toInt())
                for (w in 0 until 3) {
                    val baseY = 352f + w * 20f
                    val drift = if (anim) ((t * 90f / (9f - w * 2f)) % 90f) else 0f
                    fill.shader = null
                    fill.color = waveCols[w]
                    path2.reset()
                    path2.moveTo(-180f - drift, baseY + 30f)
                    var wx = -180f - drift
                    while (wx < 1080f) {
                        path2.quadTo(wx + 22.5f, baseY + 30f - (44f - w * 6f), wx + 45f, baseY + 30f)
                        path2.quadTo(wx + 67.5f, baseY + 30f + (44f - w * 6f) * .4f, wx + 90f, baseY + 30f)
                        wx += 90f
                    }
                    path2.lineTo(1080f, 520f); path2.lineTo(-180f, 520f); path2.close()
                    canvas.drawPath(path2, fill)
                }
            }
        }
    }

    private fun drawDots(canvas: Canvas, look: HomeLook, t: Float, anim: Boolean) {
        if (look.style == LauncherStyle.VERT || look.style == LauncherStyle.BLEU) return
        val gacha = look.style == LauncherStyle.GACHA
        var i = 0
        while (i < 18) {
            val dur = (6 + i % 5).toFloat()
            val delay = i * .45f
            val p = if (anim) {
                var v = (t / dur - delay / dur) % 1f
                if (v < 0f) v += 1f
                v
            } else 0f
            val x = i * 137 % 915
            val y = 412f + 10f - p * 440f
            val alpha = when {
                !anim -> 0f
                p < .2f -> p / .2f * .8f
                else -> (1f - p) * .8f
            }
            val col = if (look.style == LauncherStyle.GACHA) themeAccent(look) else WARM
            fill.shader = null
            fill.color = Color.argb((alpha * 255).toInt().coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))
            if (gacha) {
                canvas.save()
                canvas.translate(x + 40f * p, y)
                canvas.drawRect(-1f, -7f, 1f, 7f, fill)
                canvas.restore()
            } else {
                canvas.save()
                canvas.translate(x + 40f * p, y)
                canvas.rotate(45f + 400f * p)
                canvas.drawRect(-3f, -3f, 3f, 3f, fill)
                canvas.restore()
            }
            i++
        }
    }

    private fun themeAccent(look: HomeLook): Int = when (look.style) {
        LauncherStyle.NORMAL -> when (look.theme.id) {
            "" -> 0xFFD9FF43.toInt()
            "neon" -> 0xFFC9A8FF.toInt()
            "indus" -> 0xFFFF9AB5.toInt()
            else -> 0xFFFFE600.toInt()
        }
        LauncherStyle.GACHA -> look.theme.accent
        LauncherStyle.VERT -> when (look.theme.id) {
            "v1" -> 0xFFB6FF00.toInt()
            "v2" -> 0xFF00FF77.toInt()
            else -> 0xFF7DFFC9.toInt()
        }
        LauncherStyle.BLEU -> when (look.theme.id) {
            "b1" -> 0xFF128CFF.toInt()
            "b2" -> 0xFF5FE4FF.toInt()
            else -> 0xFF4DB8FF.toInt()
        }
    }

    private fun drawShade(canvas: Canvas, look: HomeLook, t: Float, anim: Boolean) {
        when (look.style) {
            LauncherStyle.NORMAL -> {
                fill.shader = linear("n-shade", 0f, 0f, 915f, 0f,
                    intArrayOf(Color.argb(204, 16, 17, 22), Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(217, 16, 17, 22)),
                    floatArrayOf(0f, .35f, .55f, 1f))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
            LauncherStyle.GACHA -> {
                if (look.theme.id == "") {
                    fill.shader = linear("g-shade-l", 0f, 0f, 915f, 0f,
                        intArrayOf(Color.argb(242, 7, 8, 11), Color.TRANSPARENT), floatArrayOf(0f, .42f))
                    canvas.drawRect(0f, 0f, 915f, 412f, fill)
                    fill.shader = linear("g-shade-b", 0f, 412f, 0f, 0f,
                        intArrayOf(Color.argb(230, 7, 8, 11), Color.TRANSPARENT), floatArrayOf(0f, .40f))
                    canvas.drawRect(0f, 0f, 915f, 412f, fill)
                    // lignes diagonales accent
                    fill.shader = null
                    fill.color = argb(153f, themeAccent(look))
                    path("g0-diag1") { p -> p.moveTo(915f * .63f, 0f); p.lineTo(915f * .6325f, 0f); p.lineTo(915f * .6325f, 412f); p.lineTo(915f * .63f, 412f); p.close() }
                    canvas.drawPath(paths["g0-diag1"]!!, fill)
                    fill.color = Color.argb(85, 255, 255, 255)
                    path("g0-diag2") { p -> p.moveTo(915f * .65f, 0f); p.lineTo(915f * .651f, 0f); p.lineTo(915f * .651f, 412f); p.lineTo(915f * .65f, 412f); p.close() }
                    canvas.drawPath(paths["g0-diag2"]!!, fill)
                }
            }
            LauncherStyle.VERT -> {
                val cols = when (look.theme.id) {
                    "v1" -> intArrayOf(Color.argb(242, 3, 10, 6), Color.TRANSPARENT)
                    else -> intArrayOf(Color.argb(242, 3, 10, 6), Color.TRANSPARENT)
                }
                fill.shader = linear("v-shade", 915f, 0f, 0f, 0f, cols, floatArrayOf(0f, .45f))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                fill.shader = linear("v-shade-b", 0f, 412f, 0f, 0f,
                    intArrayOf(Color.argb(204, 3, 10, 6), Color.TRANSPARENT), floatArrayOf(0f, .35f))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
            LauncherStyle.BLEU -> {
                if (look.theme.id == "b1") return
                val key = "b-shade-" + look.theme.id
                fill.shader = linear(key, 915f, 0f, 0f, 0f,
                    intArrayOf(Color.argb(176, 2, 6, 23), Color.TRANSPARENT), floatArrayOf(0f, .34f))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                fill.shader = linear("b-shade-t", 0f, 0f, 0f, 412f,
                    intArrayOf(Color.argb(136, 2, 6, 23), Color.TRANSPARENT), floatArrayOf(0f, .24f))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
                fill.shader = linear("b-shade-b", 0f, 412f, 0f, 0f,
                    intArrayOf(Color.argb(153, 2, 6, 23), Color.TRANSPARENT), floatArrayOf(0f, .24f))
                canvas.drawRect(0f, 0f, 915f, 412f, fill)
            }
        }
    }

    private fun drawMarquee(canvas: Canvas, look: HomeLook, t: Float, anim: Boolean) {
        if (look.style == LauncherStyle.BLEU) return
        val gacha = look.style == LauncherStyle.GACHA
        val txt = "MON PORTAGE ◆ MON PORTAGE ◆ MON PORTAGE ◆ MON PORTAGE ◆ "
        val size = if (gacha) 120f else if (look.style == LauncherStyle.VERT) 110f else 80f
        val duration = if (gacha) 40f else 24f
        val bottom = if (gacha || look.style == LauncherStyle.VERT) -12f else 0f
        text.typeface = fonts.blackItalic
        text.textSize = size
        text.textAlign = Paint.Align.LEFT
        val width = text.measureText(txt)
        val offset = if (anim) -((t % duration) / duration) * width else 0f
        val baseline = 412f + bottom - (if (gacha) 12f else 0f)
        if (gacha || look.style == LauncherStyle.VERT) {
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = 1f
            stroke.pathEffect = null
            stroke.shader = null
            stroke.color = if (look.style == LauncherStyle.VERT) Color.argb(28, 255, 255, 255) else Color.argb(36, 255, 255, 255)
            var x = offset
            while (x < 915f) {
                canvas.drawText(txt, x, baseline, stroke)
                x += width
            }
        } else {
            text.color = Color.argb(28, 255, 255, 255)
            text.shader = null
            var x = offset
            while (x < 915f) {
                canvas.drawText(txt, x, baseline, text)
                x += width
            }
        }
    }

    // -------------------------------------------------------------- accueil

    private fun drawHome(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, now: Long, t: Float, anim: Boolean) {
        val px = session.px
        val py = session.py
        val introMs = session.introElapsedMs(now)
        drawTitle(canvas, session, look, px, py, introMs, anim)
        drawHero(canvas, session, look, now, introMs, anim, t)
        drawNews(canvas, session, look, px, py, t, anim)
        drawClock(canvas, session, look, px, py)
        drawMenu(canvas, session, look, px, py, introMs, anim)
        drawSay(canvas, session, look, now)
    }

    private fun drawTitle(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, px: Float, py: Float, introMs: Float, anim: Boolean) {
        canvas.save()
        canvas.translate(px * .8f, py * .5f)
        when (look.style) {
            LauncherStyle.NORMAL -> {
                val face = fonts.blackItalic
                val size = 40f
                text.typeface = face
                text.textSize = size
                val w = text.measureText("Mon portage")
                // ombre portée en relief
                text.shader = null
                text.textAlign = Paint.Align.LEFT
                for (i in 3 downTo 1) {
                    text.color = Color.argb(150 - i * 20, 0, 0, 0)
                    canvas.drawText("Mon portage", 28f + i, 62f + i, text)
                }
                text.color = PAPER
                text.setShadowLayer(10f, 6f, 8f, Color.argb(140, 0, 0, 0))
                canvas.drawText("Mon portage", 28f, 62f, text)
                text.clearShadowLayer()
                val accent = themeAccent(look)
                fill.shader = null
                fill.color = accent
                canvas.drawRect(28f, 65f, 32f, 83f, fill)
                text.typeface = fonts.regular
                text.textSize = 14f
                text.color = PAPER
                canvas.drawText(session.greeting, 40f, 79f, text)
            }
            LauncherStyle.GACHA -> {
                val accent = themeAccent(look)
                text.typeface = fonts.blackItalic
                text.textSize = 34f
                text.color = PAPER
                text.textAlign = Paint.Align.LEFT
                text.shader = null
                canvas.drawText("MON PORTAGE", 30f, 52f, text)
                // trait souligné
                val prog = introProgress(introMs - 500f, 1000f, anim)
                if (prog > 0f) {
                    canvas.save()
                    canvas.scale(prog, 1f, 30f, 55f)
                    rect(canvas, 30f, 55f, 30f + 210f * .70f, 58f, accent)
                    rect(canvas, 30f + 210f * .74f, 55f, 30f + 210f, 58f, PAPER)
                    canvas.restore()
                }
                text.typeface = fonts.semibold
                text.textSize = 11f
                text.color = Color.argb(178, 242, 242, 238)
                drawSpaced(canvas, session.greeting.uppercase(), 30f, 75f, 2f, text)
            }
            LauncherStyle.VERT -> {
                val accent = themeAccent(look)
                rect(canvas, 24f, 16f, 32f, 67f, accent)
                text.typeface = fonts.blackItalic
                text.textSize = 32f
                text.color = PAPER
                text.textAlign = Paint.Align.LEFT
                text.shader = null
                canvas.drawText("MON PORTAGE", 40f, 48f, text)
                text.typeface = fonts.semibold
                text.textSize = 10f
                text.color = accent
                drawSpaced(canvas, session.greeting.uppercase(), 40f, 64f, 3f, text)
            }
            LauncherStyle.BLEU -> {
                val accent = themeAccent(look)
                if (look.theme.id == "b1") {
                    val nv = 0xFF16325C.toInt()
                    text.typeface = fonts.blackItalic
                    text.textSize = 21f
                    val wB = text.measureText("MON PORTAGE")
                    text.typeface = fonts.semibold
                    text.textSize = 9f
                    val wS = text.measureText(session.greeting.uppercase())
                    val total = max(wB, wS) + 16f + 34f
                    val left = 18f
                    val top = 14f
                    val height = 48f
                    fill.shader = null; fill.color = Color.argb(240, 255, 255, 255)
                    path2.reset()
                    path2.moveTo(left, top); path2.lineTo(left + total, top)
                    path2.lineTo(left + total - 18f, top + height); path2.lineTo(left, top + height); path2.close()
                    canvas.drawPath(path2, fill)
                    rect(canvas, left, top, left + 6f, top + height, accent)
                    text.typeface = fonts.blackItalic
                    text.textSize = 21f
                    text.color = nv
                    canvas.drawText("MON PORTAGE", left + 6f + 16f, top + 7f + 21f, text)
                    text.typeface = fonts.semibold
                    text.textSize = 9f
                    text.color = accent
                    drawSpaced(canvas, session.greeting.uppercase(), left + 6f + 16f, top + 7f + 21f + 13f, 1.5f, text)
                } else {
                    val left = if (look.theme.id == "b3") 122f else 26f
                    text.typeface = fonts.blackItalic
                    text.textSize = 32f
                    text.color = PAPER
                    text.textAlign = Paint.Align.LEFT
                    text.shader = null
                    canvas.drawText("MON PORTAGE", left, 48f, text)
                    fill.shader = linear("bleu-underline-" + look.theme.id, left, 0f, left + 220f, 0f,
                        intArrayOf(accent, Color.TRANSPARENT))
                    canvas.drawRect(left, 53f, left + 220f, 54f, fill)
                    text.typeface = fonts.semibold
                    text.textSize = 10f
                    text.color = accent
                    drawSpaced(canvas, session.greeting.uppercase(), left, 68f, 3f, text)
                }
            }
        }
        canvas.restore()
    }

    private fun drawSpaced(canvas: Canvas, value: String, x: Float, baseline: Float, spacing: Float, paint: Paint) {
        var px = x
        val chars = value.toCharArray()
        for (ch in chars) {
            val s = ch.toString()
            canvas.drawText(s, px, baseline, paint)
            px += paint.measureText(s) + spacing
        }
    }

    private fun introProgress(elapsedMs: Float, durationMs: Float, anim: Boolean): Float {
        if (!anim) return 1f
        if (elapsedMs <= 0f) return 0f
        if (elapsedMs >= durationMs) return 1f
        val x = elapsedMs / durationMs
        return 1f - (1f - x) * (1f - x) * (1f - x)
    }

    private fun easeOutBack(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val p = x - 1f
        return 1f + c3 * p * p * p + c1 * p * p
    }

    private fun drawClock(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, px: Float, py: Float) {
        val value = session.clockText
        if (value.isEmpty()) return
        canvas.save()
        canvas.translate(px * .8f, py * .5f)
        when (look.style) {
            LauncherStyle.NORMAL -> {
                text.typeface = fonts.semibold
                text.textSize = 22f
                text.color = PAPER
                text.textAlign = Paint.Align.LEFT
                text.shader = null
                val fm = text.fontMetrics
                val baseline = 412f - 92f - fm.bottom
                canvas.drawText(value, 28f, baseline, text)
            }
            LauncherStyle.GACHA -> {
                text.typeface = fonts.blackItalic
                text.textSize = 28f
                text.color = PAPER
                text.textAlign = Paint.Align.RIGHT
                text.shader = null
                canvas.drawText(value, 915f - 30f, 40f, text)
            }
            LauncherStyle.VERT -> {
                text.typeface = fonts.blackItalic
                text.textSize = 26f
                text.color = themeAccent(look)
                text.textAlign = Paint.Align.RIGHT
                text.shader = null
                canvas.drawText(value, 915f - 26f, 40f, text)
            }
            LauncherStyle.BLEU -> {
                val accent = themeAccent(look)
                if (look.theme.id == "b1") {
                    val nv = 0xFF16325C.toInt()
                    text.typeface = fonts.semibold
                    text.textSize = 17f
                    val tw = measureSpaced(value, 1f, text)
                    val right = 915f - 152f
                    roundRect(canvas, right - tw - 28f, 15f, right, 49f, 18f, Color.argb(217, 22, 50, 92))
                    text.shader = null
                    text.color = Color.WHITE
                    val fm = text.fontMetrics
                    val baseline = 15f + 34f / 2f - (fm.ascent + fm.descent) / 2f
                    drawSpaced(canvas, value, right - 14f - tw, baseline, 1f, text)
                } else {
                    val left = if (look.theme.id == "b3") 122f else 26f
                    text.typeface = fonts.blackItalic
                    text.textSize = 24f
                    text.color = PAPER
                    text.textAlign = Paint.Align.LEFT
                    text.shader = null
                    drawSpaced(canvas, value, left, 72f + 24f, 2f, text)
                }
            }
        }
        canvas.restore()
    }

    private fun measureSpaced(value: String, spacing: Float, paint: Paint): Float {
        var total = 0f
        for (i in value.indices) {
            total += paint.measureText(value, i, i + 1)
            if (i < value.length - 1) total += spacing
        }
        return total
    }

    private fun drawNews(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, px: Float, py: Float, t: Float, anim: Boolean) {
        val value = session.newsText
        val accent = themeAccent(look)
        when (look.style) {
            LauncherStyle.NORMAL -> drawNewsBox(canvas, 915f - 30f - 350f, 8f, 350f, 24f, value, t, anim, 0xCC101116.toInt(), accent, 4f, false, 0f, 0f, PAPER, 12f, fonts.regular)
            LauncherStyle.GACHA -> drawNewsBox(canvas, 915f - 28f - 270f, 56f, 270f, 24f, value, t, anim, 0xCC101116.toInt(), accent, 4f, true, 0f, 0f, PAPER, 12f, fonts.regular)
            LauncherStyle.VERT -> drawNewsBox(canvas, 24f, 412f - 18f - 24f, 300f, 24f, value, t, anim, 0xDD06140B.toInt(), accent, 10f, false, 1f, 0f, PAPER, 12f, fonts.regular)
            LauncherStyle.BLEU -> {
                when (look.theme.id) {
                    "b1" -> drawNewsBox(canvas, 18f, 412f - 14f - 34f, 262f, 34f, value, t, anim, 0xF0FFFFFF.toInt(), 0xFFFFE14D.toInt(), 0f, false, 0f, 5f, 0xFF16325C.toInt(), 12f, fonts.regular, bottomBorder = 4f, radius = 10f)
                    "b2" -> drawNewsBox(canvas, 18f, 412f - 14f - 24f, 250f, 24f, value, t, anim, 0xE604081F.toInt(), accent, 2f, false, 0f, 0f, PAPER, 12f, fonts.regular)
                    else -> drawNewsBox(canvas, 122f, 412f - 22f - 24f, 260f, 24f, value, t, anim, 0, accent, 2f, false, 0f, 0f, PAPER, 12f, fonts.regular, gradientTo = Color.argb(0, 6, 22, 54))
                }
            }
        }
    }

    private fun drawNewsBox(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        value: String,
        t: Float,
        anim: Boolean,
        bg: Int,
        borderColor: Int,
        borderWidth: Float,
        borderRight: Boolean,
        borderTop: Float,
        paddingBlock: Float,
        textColor: Int,
        fontSize: Float,
        face: Typeface,
        bottomBorder: Float = 0f,
        radius: Float = 0f,
        gradientTo: Int? = null,
    ) {
        canvas.save()
        if (radius > 0f) {
            path2.reset(); path2.addRoundRect(left, top, left + width, top + height, radius, radius, Path.Direction.CW)
            canvas.clipPath(path2)
        } else {
            canvas.clipRect(left, top, left + width, top + height)
        }
        if (gradientTo != null) {
            fill.shader = linear("news-" + left + "-" + top, left, 0f, left + width, 0f, intArrayOf(bg, gradientTo))
            canvas.drawRect(left, top, left + width, top + height, fill)
        } else if (Color.alpha(bg) > 0) {
            rect(canvas, left, top, left + width, top + height, bg)
        }
        text.typeface = face
        text.textSize = fontSize
        text.color = textColor
        text.textAlign = Paint.Align.LEFT
        text.shader = null
        text.clearShadowLayer()
        val textWidth = text.measureText(value)
        val totalSpan = width + textWidth
        val progress = if (anim) (t / 18f) % 1f else 0f
        val textX = left + width - progress * totalSpan
        val baseline = top + paddingBlock + fontSize * 1.35f
        canvas.drawText(value, textX, baseline, text)
        canvas.restore()
        if (borderWidth > 0f) {
            if (borderRight) rect(canvas, left + width - borderWidth, top, left + width, top + height, borderColor)
            else rect(canvas, left, top, left + borderWidth, top + height, borderColor)
        }
        if (borderTop > 0f) {
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = borderTop
            stroke.pathEffect = null
            stroke.color = borderColor
            if (radius > 0f) { r.set(left + borderTop / 2, top + borderTop / 2, left + width - borderTop / 2, top + height - borderTop / 2); canvas.drawRoundRect(r, radius, radius, stroke) }
            else { r.set(left + borderTop / 2, top + borderTop / 2, left + width - borderTop / 2, top + height - borderTop / 2); canvas.drawRect(r, stroke) }
        }
        if (bottomBorder > 0f) {
            rect(canvas, left, top + height - bottomBorder, left + width, top + height, borderColor)
        }
    }

    // ---------------------------------------------------------------- accueil

    private fun progress(ms: Float, delay: Float, duration: Float): Float {
        if (duration <= 0f) return if (ms >= delay) 1f else 0f
        return ((ms - delay) / duration).coerceIn(0f, 1f)
    }

    private fun easeOutCubic(x: Float): Float {
        val p = x.coerceIn(0f, 1f)
        val q = 1f - p
        return 1f - q * q * q
    }

    private fun easeInCubic(x: Float): Float {
        val p = x.coerceIn(0f, 1f)
        return p * p * p
    }

    private fun easeInOutCubic(x: Float): Float {
        val p = x.coerceIn(0f, 1f)
        return if (p < .5f) 4f * p * p * p else 1f - (-2f * p + 2f).let { it * it * it } / 2f
    }

    private fun easeOutStrong(x: Float): Float {
        val p = x.coerceIn(0f, 1f)
        var q = 1f - p
        q *= q; q *= q
        return 1f - q
    }

    private fun heroColorFilter(brightness: Float, saturation: Float, hue: Float): ColorFilter {
        val br = (brightness.coerceIn(0f, 4f) * 100f).roundToInt()
        val sa = (saturation.coerceIn(0f, 3f) * 100f).roundToInt()
        val hu = (((hue % 360f) + 360f) % 360f * 10f).roundToInt()
        return colorFilters.getOrPut("hero:$br:$sa:$hu") {
            val cm = ColorMatrix()
            cm.setSaturation(sa / 100f)
            if (hu != 0) {
                val h = ColorMatrix()
                h.setRotate(0, hu / 10f)
                h.setRotate(1, hu / 10f)
                h.setRotate(2, hu / 10f)
                cm.postConcat(h)
            }
            val b = br / 100f
            val scale = ColorMatrix(floatArrayOf(
                b, 0f, 0f, 0f, 0f,
                0f, b, 0f, 0f, 0f,
                0f, 0f, b, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ))
            cm.postConcat(scale)
            ColorMatrixColorFilter(cm)
        }
    }

    private fun whiteColorFilter(): ColorFilter = colorFilters.getOrPut("white-tint") {
        ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            0f, 0f, 0f, 0f, 1f,
            0f, 0f, 0f, 0f, 1f,
            0f, 0f, 0f, 0f, 1f,
            0f, 0f, 0f, 1f, 0f,
        )))
    }

    private fun drawHero(
        canvas: Canvas,
        session: LauncherHomeSession,
        look: HomeLook,
        now: Long,
        introMs: Float,
        anim: Boolean,
        t: Float,
    ) {
        val media = session.media
        val bitmap = media.hero ?: return
        val fx = media.fx
        val left = session.heroLeft()
        val top = 30f
        val boxW = 310f
        val boxH = 390f

        var introAlpha = 1f
        var introDx = 0f
        var introDy = 0f
        var brightness = 1f
        if (anim) {
            if (look.style == LauncherStyle.NORMAL) {
                val p = progress(introMs, 200f, 900f)
                val e = easeOutStrong(p)
                introAlpha = p
                introDx = (1f - e) * 420f
                introDy = (1f - e) * 320f
            } else {
                val p = progress(introMs, 100f, 1400f)
                val e = easeOutStrong(p)
                introAlpha = (p / .45f).coerceIn(0f, 1f)
                introDx = (1f - e) * 160f
                brightness = when {
                    p < .45f -> 0f
                    p < .70f -> 3f * ((p - .45f) / .25f)
                    else -> 3f - 2f * ((p - .70f) / .30f)
                }.coerceIn(0f, 3f)
            }
        }
        val bounceAge = (now - session.heroBounceStartNs) / 1_000_000f
        val bounceY = if (session.heroBounceStartNs > 0L && bounceAge in 0f..400f) {
            -16f * sin(PI.toFloat() * (bounceAge / 400f))
        } else 0f

        val baseAlpha = introAlpha * (fx.opacity / 100f).coerceIn(0f, 1f)
        if (baseAlpha <= 0.001f) return

        val iw = bitmap.width.toFloat()
        val ih = bitmap.height.toFloat()
        if (iw <= 0f || ih <= 0f) return
        val scale = min(boxW / iw, boxH / ih)
        val dw = iw * scale
        val dh = ih * scale
        val dx = (boxW - dw) / 2f
        val dy = boxH - dh

        canvas.save()
        canvas.translate(
            left + session.px * 2.2f + introDx,
            top + session.py * 1.0f + introDy + bounceY,
        )
        canvas.rotate(fx.rotation, boxW / 2f, boxH / 2f)

        // transform-origin : bas centré de l'image (comme le CSS).
        val originX = boxW / 2f
        val originY = boxH
        canvas.translate(originX + fx.x, originY + fx.y)
        if (fx.perspectiveX != 0f || fx.perspectiveY != 0f) {
            val camera = Camera()
            camera.save()
            camera.setLocation(0f, 0f, -700f * (72f / 160f))
            camera.rotateX(fx.perspectiveX)
            camera.rotateY(fx.perspectiveY)
            camera.getMatrix(matrix)
            camera.restore()
            canvas.concat(matrix)
        }
        if (fx.skew != 0f) {
            canvas.skew(kotlin.math.tan(Math.toRadians(fx.skew.toDouble())).toFloat(), 0f)
        }
        val sx = (if (fx.mirror) -1f else 1f) * fx.size * fx.width / 10_000f
        val sy = fx.size * fx.height / 10_000f
        canvas.scale(sx, sy)
        canvas.translate(-originX, -originY)

        // Lueur blanche (drop-shadow 0 0 g #fff) puis ombre portée noire.
        if (fx.glow > 0.05f && media.heroShadow != null) {
            bmpPaint.shader = null
            bmpPaint.colorFilter = whiteColorFilter()
            bmpPaint.alpha = (255f * baseAlpha * min(.65f, .18f + fx.glow / 28f)).roundToInt().coerceIn(0, 255)
            drawBitmapIn(canvas, media.heroShadow, dx, dy, dw, dh, bmpPaint)
        }
        if (fx.shadow > 0.05f && media.heroShadow != null) {
            bmpPaint.shader = null
            bmpPaint.colorFilter = null
            bmpPaint.alpha = (255f * baseAlpha).roundToInt().coerceIn(0, 255)
            drawBitmapIn(canvas, media.heroShadow, dx - fx.shadow, dy + fx.shadow * .8f, dw, dh, bmpPaint)
        }

        bmpPaint.shader = null
        bmpPaint.colorFilter = heroColorFilter(brightness * fx.brightness / 100f, fx.saturation / 100f, fx.hue)
        bmpPaint.alpha = (255f * baseAlpha).roundToInt().coerceIn(0, 255)
        drawBitmapIn(canvas, bitmap, dx, dy, dw, dh, bmpPaint)

        if (fx.blur > 0.05f && media.heroBlur != null) {
            val blurAmount = (fx.blur / 8f).coerceIn(0f, 1f)
            bmpPaint.colorFilter = heroColorFilter(brightness * fx.brightness / 100f, fx.saturation / 100f, fx.hue)
            bmpPaint.alpha = (255f * baseAlpha * blurAmount * .8f).roundToInt().coerceIn(0, 255)
            drawBitmapIn(canvas, media.heroBlur, dx, dy, dw, dh, bmpPaint)
        }
        bmpPaint.alpha = 255
        bmpPaint.colorFilter = null
        canvas.restore()
    }

    private fun drawSay(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, now: Long) {
        val value = session.sayText ?: return
        val elapsed = (now - session.sayStartNs) / 1_000_000f
        val until = (session.sayUntilNs - session.sayStartNs) / 1_000_000f
        if (elapsed < 0f || elapsed > until + 350f) return
        val inP = (elapsed / 350f).coerceIn(0f, 1f)
        val outP = if (elapsed > until) ((elapsed - until) / 350f).coerceIn(0f, 1f) else 0f
        val e = easeOutStrong(inP)
        val alpha = (inP * (1f - outP)).coerceIn(0f, 1f)
        val scale = .7f + .3f * e * (1f - outP * .3f)

        val font = 14f
        text.typeface = fonts.semibold
        text.textSize = font
        text.textAlign = Paint.Align.LEFT
        text.shader = null
        text.clearShadowLayer()
        val maxContent = 202f
        val measured = text.measureText(value)
        val contentW = min(measured, maxContent)
        val fm = text.fontMetrics
        val paddingX = 14f
        val paddingY = 8f
        val bubbleW = contentW + paddingX * 2f
        val lineHeight = fm.descent - fm.ascent
        var lines = arrayListOf<String>()
        if (measured <= maxContent) {
            lines.add(value)
        } else {
            var start = 0
            var lastSpace = -1
            var i = 0
            while (i < value.length) {
                if (value[i] == ' ') lastSpace = i
                if (text.measureText(value, start, i + 1) > maxContent && i > start) {
                    val cut = if (lastSpace > start) lastSpace else i
                    lines.add(value.substring(start, cut))
                    start = if (cut < value.length && value[cut] == ' ') cut + 1 else cut
                    lastSpace = -1
                }
                i++
            }
            if (start <= value.length) lines.add(value.substring(start))
        }
        val bubbleH = lineHeight * lines.size + paddingY * 2f
        val baseLeft = when (look.style) {
            LauncherStyle.GACHA -> 300f
            else -> 150f
        }
        val baseTop = 96f
        val fillColor = PAPER
        val textColor = if (look.style == LauncherStyle.BLEU && look.theme.id == "b1") 0xFF16325C.toInt() else INK

        canvas.save()
        canvas.translate(baseLeft + bubbleW / 2f, baseTop + bubbleH / 2f)
        canvas.scale(scale, scale)
        canvas.translate(-bubbleW / 2f, -bubbleH / 2f)
        val alphaI = (255f * alpha).roundToInt().coerceIn(0, 255)
        if (look.style == LauncherStyle.GACHA) {
            rect(canvas, 0f, 0f, bubbleW, bubbleH, argb(alpha, fillColor))
            rect(canvas, 0f, 0f, 4f, bubbleH, argb(alpha, themeAccent(look)))
        } else {
            fill.shader = null
            fill.style = Paint.Style.FILL
            fill.color = argb(alpha, fillColor)
            path2.reset()
            val rad = 16f
            path2.moveTo(rad, 0f)
            path2.lineTo(bubbleW - rad, 0f)
            path2.quadTo(bubbleW, 0f, bubbleW, rad)
            path2.lineTo(bubbleW, bubbleH - rad)
            path2.quadTo(bubbleW, bubbleH, bubbleW - rad, bubbleH)
            path2.lineTo(0f, bubbleH)
            path2.lineTo(0f, rad)
            path2.quadTo(0f, 0f, rad, 0f)
            path2.close()
            canvas.drawPath(path2, fill)
        }
        text.typeface = fonts.semibold
        text.textSize = font
        text.color = argb(alpha, textColor)
        text.textAlign = Paint.Align.LEFT
        text.shader = null
        text.clearShadowLayer()
        var y = paddingY - fm.ascent
        for (line in lines) {
            canvas.drawText(line, paddingX, y, text)
            y += lineHeight
        }
        canvas.restore()
        if (alphaI == 0) return
    }

    private fun drawSpark(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, now: Long) {
        if (session.sparkStartNs <= 0L) return
        val age = (now - session.sparkStartNs) / 1_000_000f
        if (age < 0f || age > 450f) return
        val p = age / 450f
        val e = easeOutCubic(p)
        val scale = .2f + 1.6f * e
        val alpha = 1f - p
        if (alpha <= 0f) return
        val accent = argb(alpha, themeAccent(look))
        canvas.save()
        canvas.translate(session.sparkX, session.sparkY)
        canvas.rotate(45f)
        canvas.scale(scale, scale)
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 2f
        stroke.pathEffect = null
        stroke.color = accent
        canvas.drawRect(-22f, -22f, 22f, 22f, stroke)
        canvas.restore()
    }

    private fun drawFloatingButtons(canvas: Canvas, session: LauncherHomeSession, look: HomeLook) {
        val geom = LauncherLayout.geometry(look.style, look.theme)
        val accent = themeAccent(look)
        val full = if (session.fullscreen) geom.fullOn else geom.fullOff
        val gacha = look.style == LauncherStyle.GACHA
        val b1 = look.style == LauncherStyle.BLEU && look.theme.id == "b1"
        val bg = when {
            b1 -> 0xF0FFFFFF.toInt()
            look.style == LauncherStyle.BLEU -> 0xCC061636.toInt()
            else -> 0xCC101116.toInt()
        }
        val radius = when {
            gacha || look.style == LauncherStyle.VERT -> 0f
            b1 -> 18f
            else -> 20f
        }
        val border = if (b1) 0f else 1f
        val borderColor = argb(.9f, accent)
        val buttonText = if (session.fullscreen) "Quitter le plein écran" else "⛶ Plein écran"
        val textColor = if (b1) 0xFF16325C.toInt() else PAPER
        val fontSize = if (gacha) 11f else 14f
        val height = full.height()

        if (radius > 0f) {
            roundRect(canvas, full.left, full.top, full.right, full.bottom, radius, bg)
        } else {
            rect(canvas, full.left, full.top, full.right, full.bottom, bg)
        }
        if (border > 0f) {
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = border
            stroke.pathEffect = null
            stroke.shader = null
            stroke.color = borderColor
            if (radius > 0f) {
                r.set(full.left + border / 2f, full.top + border / 2f, full.right - border / 2f, full.bottom - border / 2f)
                canvas.drawRoundRect(r, radius, radius, stroke)
            } else {
                r.set(full.left + border / 2f, full.top + border / 2f, full.right - border / 2f, full.bottom - border / 2f)
                canvas.drawRect(r, stroke)
            }
        }
        text.typeface = fonts.semibold
        text.textSize = fontSize
        text.color = textColor
        text.textAlign = Paint.Align.CENTER
        text.shader = null
        text.clearShadowLayer()
        val fm = text.fontMetrics
        val baseline = full.top + height / 2f - (fm.ascent + fm.descent) / 2f
        if (!session.fullscreen) {
            // Le glyphe ⛶ vient de la police système (comme le repli du navigateur).
            val symbol = "⛶"
            val symbolPaint = text
            val textFace = fonts.semibold
            symbolPaint.typeface = Typeface.DEFAULT
            val sw = symbolPaint.measureText(symbol)
            symbolPaint.typeface = textFace
            val tw = symbolPaint.measureText(" Plein écran")
            val total = sw + tw
            val start = full.centerX() - total / 2f
            symbolPaint.typeface = Typeface.DEFAULT
            canvas.drawText(symbol, start, baseline, symbolPaint)
            symbolPaint.typeface = textFace
            canvas.drawText(" Plein écran", start + sw, baseline, symbolPaint)
        } else {
            canvas.drawText(buttonText, full.centerX(), baseline, text)
        }

        val legacy = geom.legacy
        val gachaLegacy = gacha
        roundRect(canvas, legacy.left, legacy.top, legacy.right, legacy.bottom, 16f, 0xB8101116.toInt())
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 1f
        stroke.pathEffect = null
        stroke.shader = null
        stroke.color = 0x44FFFFFF
        r.set(legacy.left + .5f, legacy.top + .5f, legacy.right - .5f, legacy.bottom - .5f)
        canvas.drawRoundRect(r, 16f, 16f, stroke)
        text.typeface = fonts.semibold
        text.textSize = 12f
        text.color = PAPER
        text.textAlign = Paint.Align.CENTER
        val lfm = text.fontMetrics
        val lb = legacy.top + legacy.height() / 2f - (lfm.ascent + lfm.descent) / 2f
        if (gachaLegacy) {
            // même rendu, la position vient déjà de LauncherLayout
        }
        canvas.drawText("Ancien écran", legacy.centerX(), lb, text)
    }

    // ------------------------------------------------------------ menu accueil

    private fun withAlpha(color: Int, factor: Float): Int {
        val a = Color.alpha(color) / 255f * factor.coerceIn(0f, 1f)
        return argb(a, color)
    }

    private fun cutPath(p: Path, l: Float, t: Float, rr: Float, b: Float, cut: Float) {
        p.reset()
        p.moveTo(l + cut, t)
        p.lineTo(rr, t)
        p.lineTo(rr, b - cut)
        p.lineTo(rr - cut, b)
        p.lineTo(l, b)
        p.lineTo(l, t + cut)
        p.close()
    }

    private fun arrowState(t: Float, duration: Float = 1.2f): Pair<Float, Float> {
        val p = ((t / duration) % 1f + 1f) % 1f
        val alpha = if (p < .4f) p / .4f else 1f - (p - .4f) / .6f
        return (-20f + 28f * p) to alpha.coerceIn(0f, 1f)
    }

    private fun drawMenu(
        canvas: Canvas,
        session: LauncherHomeSession,
        look: HomeLook,
        px: Float,
        py: Float,
        introMs: Float,
        anim: Boolean,
    ) {
        versionNameHolder = session.versionName
        val geom = LauncherLayout.geometry(look.style, look.theme)
        val accent = themeAccent(look)
        val t = if (anim && !session.paused) session.elapsedMs(session.nowNs) / 1000f else 0f
        val entries = arrayOf(
            Triple("play", geom.play, 1),
            Triple("gal", geom.gal, 2),
            Triple("set", geom.set, 3),
            Triple("dir", geom.dir, 4),
            Triple("log", geom.log, 5),
        )
        canvas.save()
        if (look.style != LauncherStyle.NORMAL) canvas.translate(px * 1.2f, py * .8f)
        for ((key, box, index) in entries) {
            val pressed = session.pressedTile == key
            when (look.style) {
                LauncherStyle.NORMAL -> drawNormalTile(canvas, key, box, index, introMs, anim, t, look, pressed, accent)
                LauncherStyle.GACHA -> drawGachaTile(canvas, key, box, index, introMs, anim, t, look, pressed, accent)
                LauncherStyle.VERT -> drawVertTile(canvas, key, box, index, introMs, anim, t, look, pressed, accent)
                LauncherStyle.BLEU -> drawBleuTile(canvas, key, box, index, introMs, anim, t, look, pressed, accent)
            }
        }
        canvas.restore()
    }

    private fun tileLabel(key: String): Pair<String, String> = when (key) {
        "play" -> "Jouer" to ""
        "gal" -> "Galerie" to "Vos images"
        "set" -> "Réglages" to "Image et son"
        "dir" -> "Dossier" to "Fichiers du jeu"
        else -> "Journal" to "Historique"
    }

    private fun drawPlayGlow(canvas: Canvas, box: RectF, accent: Int, t: Float, anim: Boolean) {
        if (!anim) return
        val p = ((t - 1f) / 2f)
        val phase = p - floor(p)
        val glow = sin(phase * PI.toFloat()).coerceAtLeast(0f)
        if (glow <= .01f) return
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.pathEffect = null
        stroke.strokeWidth = 10f
        stroke.color = Color.argb((70 * glow).toInt(), Color.red(accent), Color.green(accent), Color.blue(accent))
        r.set(box.left - 2f, box.top - 2f, box.right + 2f, box.bottom + 2f)
        canvas.drawRoundRect(r, 12f, 12f, stroke)
    }

    private fun drawNormalTile(
        canvas: Canvas, key: String, box: RectF, index: Int, introMs: Float, anim: Boolean,
        t: Float, look: HomeLook, pressed: Boolean, accent: Int,
    ) {
        val isPlay = key == "play"
        val raw = if (!anim) 1f else progress(introMs, index * 70f, 800f)
        val p = easeOutStrong(raw)
        val alpha = raw
        val tx = if (anim) 120f * (1f - p) else 0f
        val layer = alpha < .999f
        if (layer) canvas.saveLayerAlpha(0f, 0f, LOGICAL_W, LOGICAL_H, (alpha * 255).toInt())
        canvas.save()
        canvas.translate(tx, 0f)
        val cx = box.centerX()
        val cy = box.centerY()
        if (pressed) {
            canvas.translate(-4f, 0f)
            canvas.scale(.95f, .95f, cx, cy)
        }
        if (anim && raw < 1f) {
            // inclinaison d'entrée (skew -14deg -> 0)
            canvas.translate(cx, cy)
            canvas.skew(-.24f * (1f - p), 0f)
            canvas.translate(-cx, -cy)
        }
        if (isPlay) drawPlayGlow(canvas, box, accent, t, anim)
        cutPath(path2, box.left, box.top, box.right, box.bottom, 16f)
        canvas.save()
        canvas.clipPath(path2)
        when (look.theme.id) {
            "" -> if (isPlay) {
                fill.shader = linear("nm-play-", box.left, box.top, box.right, box.bottom,
                    intArrayOf(0xFFFFD08A.toInt(), 0xFFFF6F61.toInt()))
                canvas.drawRect(box, fill)
            } else {
                fill.shader = linear("nm-tile-", box.left, box.top, box.right, box.bottom,
                    intArrayOf(0xCC4A2A5C.toInt(), 0xE61A1030.toInt()))
                canvas.drawRect(box, fill)
            }
            "neon" -> if (isPlay) {
                fill.shader = linear("nm-play-neon", box.left, box.top, box.right, box.bottom,
                    intArrayOf(0xFFE7D6FF.toInt(), 0xFFFF9AB5.toInt()))
                canvas.drawRect(box, fill)
            } else {
                fill.shader = linear("nm-tile-neon", box.left, box.top, box.right, box.bottom,
                    intArrayOf(0xCC211B4A.toInt(), 0xE6090718.toInt()))
                canvas.drawRect(box, fill)
            }
            "indus" -> if (isPlay) {
                fill.shader = linear("nm-play-indus", box.left, box.top, box.right, box.bottom,
                    intArrayOf(0xFFFFE3EA.toInt(), 0xFFFF8FB0.toInt()))
                canvas.drawRect(box, fill)
            } else {
                fill.shader = linear("nm-tile-indus", box.left, box.top, box.right, box.bottom,
                    intArrayOf(0xCC7A3A66.toInt(), 0xE635102F.toInt()))
                canvas.drawRect(box, fill)
            }
            else -> if (isPlay) {
                rect(canvas, box.left, box.top, box.right, box.bottom, accent)
            } else {
                rect(canvas, box.left, box.top, box.right, box.bottom, 0xCC101116.toInt())
            }
        }
        // reflets/épaisseur (box-shadow inset)
        if (isPlay) {
            rect(canvas, box.left, box.top, box.right, box.top + 2f, Color.argb(119, 255, 255, 255))
            rect(canvas, box.left, box.bottom - 7f, box.right, box.bottom, Color.argb(119, 0, 0, 0))
        } else {
            rect(canvas, box.left, box.top, box.right, box.top + 1f, Color.argb(69, 255, 255, 255))
            rect(canvas, box.left, box.top, box.left + 2f, box.bottom, Color.argb(32, 255, 255, 255))
            rect(canvas, box.left, box.bottom - 6f, box.right, box.bottom, Color.argb(136, 0, 0, 0))
        }
        if (pressed) rect(canvas, box.left, box.top, box.right, box.bottom, Color.argb(46, 242, 242, 238))
        canvas.restore()

        val (label, sub) = tileLabel(key)
        val ink = when {
            isPlay -> when (look.theme.id) {
                "" -> 0xFF2A1030.toInt()
                "neon" -> 0xFF170C33.toInt()
                "indus" -> 0xFF3A0C25.toInt()
                else -> INK
            }
            else -> PAPER
        }
        if (isPlay) {
            text.shader = null
            text.color = ink
            text.typeface = fonts.blackItalic
            text.textSize = 40f
            text.textAlign = Paint.Align.LEFT
            canvas.drawText(label, box.left + 14f, box.top + 62f, text)
            text.typeface = fonts.regular
            text.textSize = 12f
            text.color = withAlpha(ink, .75f)
            canvas.drawText("Version " + lookVersionName(look, currentVersion = versionNameHolder), box.left + 14f, box.top + 84f, text)
            val (xoff, aa) = arrowState(t)
            if (aa > 0f) {
                text.typeface = fonts.black
                text.textSize = 30f
                text.color = withAlpha(ink, aa)
                text.textAlign = Paint.Align.LEFT
                canvas.drawText("▶▶▶", box.right - 20f - 78f + xoff, box.top + 32f + 26f, text)
            }
        } else {
            text.shader = null
            text.color = if (pressed) INK else PAPER
            text.typeface = fonts.black
            text.textSize = 19f
            text.textAlign = Paint.Align.LEFT
            canvas.drawText(label, box.left + 14f, box.bottom - 34f, text)
            text.typeface = fonts.regular
            text.textSize = 12f
            text.color = withAlpha(if (pressed) INK else PAPER, .7f)
            canvas.drawText(sub, box.left + 14f, box.bottom - 14f, text)
        }
        canvas.restore()
        if (layer) canvas.restore()
    }

    private var versionNameHolder: String = ""

    private fun lookVersionName(look: HomeLook, currentVersion: String): String = currentVersion

    private fun drawGachaTile(
        canvas: Canvas, key: String, box: RectF, index: Int, introMs: Float, anim: Boolean,
        t: Float, look: HomeLook, pressed: Boolean, accent: Int,
    ) {
        val isPlay = key == "play"
        val raw = if (!anim) 1f else if (isPlay) progress(introMs, 450f, 700f) else progress(introMs, index * 90f, 750f)
        val p = easeOutStrong(raw)
        val alpha = if (isPlay) raw else raw.coerceAtMost(1f)
        val layer = alpha < .999f
        if (layer) canvas.saveLayerAlpha(0f, 0f, LOGICAL_W, LOGICAL_H, (alpha * 255).toInt())
        canvas.save()
        val cx = box.centerX()
        val cy = box.centerY()
        if (isPlay) {
            if (anim && raw < 1f) {
                val s = 2.4f - 1.4f * p
                canvas.scale(s, s, cx, cy)
            }
            if (pressed) canvas.scale(.95f, .95f, cx, cy)
            canvas.translate(cx, cy)
            canvas.skew(-0.2126f, 0f) // skewX(-12deg)
            canvas.translate(-cx, -cy)
            // contour décalé (outline 1px offset 6)
            stroke.shader = null
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = 1f
            stroke.pathEffect = null
            stroke.color = accent
            r.set(box.left - 6f, box.top - 6f, box.right + 6f, box.bottom + 6f)
            canvas.drawRect(r, stroke)
            rect(canvas, box.left, box.top, box.right, box.bottom, accent)
            text.shader = null
            text.typeface = fonts.blackItalic
            text.textSize = 42f
            text.color = INK
            text.textAlign = Paint.Align.LEFT
            canvas.drawText("JOUER", box.left + 24f, box.top + 52f, text)
            text.typeface = fonts.semibold
            text.textSize = 10f
            text.color = INK
            canvas.drawText("Version " + versionNameHolder, box.left + 24f, box.top + 68f, text)
            val (xoff, aa) = arrowState(t)
            if (aa > 0f) {
                text.typeface = fonts.blackItalic
                text.textSize = 26f
                text.color = withAlpha(INK, aa)
                var px = box.right - 18f - 52f + xoff
                for (ch in "❯❯❯") {
                    canvas.drawText(ch.toString(), px, box.top + 22f + 22f, text)
                    px += 11f
                }
            }
        } else {
            if (anim) {
                val slide = -140f * (1f - p)
                canvas.translate(slide, 0f)
                val a2 = (raw / .6f).coerceAtMost(1f)
                if (a2 < .999f) {
                    canvas.restore()
                    if (layer) canvas.restore()
                    canvas.saveLayerAlpha(0f, 0f, LOGICAL_W, LOGICAL_H, (alpha * a2 * 255).toInt())
                    canvas.save()
                    canvas.translate(slide, 0f)
                }
            }
            if (pressed) {
                canvas.translate(16f, 0f)
                canvas.scale(.97f, .97f, cx, cy)
            }
            canvas.translate(cx, cy)
            canvas.rotate(-7f)
            canvas.translate(-cx, -cy)
            if (isPlay) canvas.skew(-0.2126f, 0f)
            cutPath(path2, box.left, box.top, box.right, box.bottom, 16f)
            canvas.save()
            canvas.clipPath(path2)
            if (pressed) {
                rect(canvas, box.left, box.top, box.right, box.bottom, PAPER)
                rect(canvas, box.left, box.top, box.left + 6f, box.bottom, accent)
            } else {
                fill.shader = linear("gm-tile-" + key, box.left, box.top, box.right, box.bottom,
                    intArrayOf(0xEE14161D.toInt(), 0x7714161D.toInt()))
                canvas.drawRect(box, fill)
            }
            rect(canvas, box.left, box.bottom - 3f, box.right, box.bottom, Color.argb(170, 0, 0, 0))
            canvas.restore()
            val (label, sub) = tileLabel(key)
            val num = when (key) { "gal" -> "01"; "set" -> "02"; "dir" -> "03"; else -> "04" }
            val fg = if (pressed) INK else PAPER
            text.shader = null
            text.typeface = fonts.blackItalic
            text.textSize = 20f
            text.color = if (pressed) INK else accent
            text.textAlign = Paint.Align.LEFT
            canvas.drawText(num, box.left + 14f, box.top + 12f + 16f, text)
            text.typeface = fonts.blackItalic
            text.textSize = 19f
            text.color = fg
            canvas.drawText(label.uppercase(), box.left + 54f, box.centerY() - 1f, text)
            text.typeface = fonts.semibold
            text.textSize = 10f
            text.color = withAlpha(fg, .7f)
            drawSpaced(canvas, sub.uppercase(), box.left + 54f, box.centerY() + 14f, 1f, text)
        }
        canvas.restore()
        if (layer) canvas.restore()
    }

    private fun drawVertTile(
        canvas: Canvas, key: String, box: RectF, index: Int, introMs: Float, anim: Boolean,
        t: Float, look: HomeLook, pressed: Boolean, accent: Int,
    ) {
        val isPlay = key == "play"
        val raw = if (!anim) 1f else progress(introMs, index * 90f, 800f)
        val p = easeOutStrong(raw)
        val alpha = (raw / .6f).coerceAtMost(1f)
        val layer = alpha < .999f
        if (layer) canvas.saveLayerAlpha(0f, 0f, LOGICAL_W, LOGICAL_H, (alpha * 255).toInt())
        canvas.save()
        val cx = box.centerX()
        val cy = box.centerY()
        if (anim) canvas.translate(-140f * (1f - p), 0f)
        if (pressed) {
            if (isPlay) canvas.scale(.95f, .95f, cx, cy)
            else canvas.translate(-18f, 0f)
        }
        if (isPlay) {
            canvas.translate(cx, cy)
            canvas.skew(-0.1763f, 0f)
            canvas.translate(-cx, -cy)
            cutPath(path2, box.left, box.top, box.right, box.bottom, 0f)
            path2.reset()
            path2.moveTo(box.left, box.top)
            path2.lineTo(box.right, box.top)
            path2.lineTo(box.right, box.top + box.height() * .70f)
            path2.lineTo(box.left + box.width() * .92f, box.bottom)
            path2.lineTo(box.left, box.bottom)
            path2.close()
            canvas.save()
            canvas.clipPath(path2)
            rect(canvas, box.left, box.top, box.right, box.bottom, accent)
            canvas.restore()
            text.shader = null
            text.typeface = fonts.blackItalic
            text.textSize = 44f
            text.color = 0xFF06140B.toInt()
            text.textAlign = Paint.Align.LEFT
            canvas.drawText("JOUER", box.left + 26f, box.centerY() + 1f, text)
            text.typeface = fonts.semibold
            text.textSize = 11f
            text.color = 0xFF06140B.toInt()
            canvas.drawText("Version " + versionNameHolder, box.left + 26f, box.centerY() + 18f, text)
            val (xoff, aa) = arrowState(t)
            if (aa > 0f) {
                text.typeface = fonts.blackItalic
                text.textSize = 24f
                text.color = withAlpha(0xFF06140B.toInt(), aa)
                canvas.drawText("▶▶", box.right - 24f - 30f + xoff, box.top + 24f + 20f, text)
            }
        } else {
            canvas.translate(cx, cy)
            canvas.rotate(5f)
            canvas.translate(-cx, -cy)
            cutPath(path2, box.left, box.top, box.right, box.bottom, 14f)
            canvas.save()
            canvas.clipPath(path2)
            if (pressed) {
                rect(canvas, box.left, box.top, box.right, box.bottom, accent)
            } else {
                fill.shader = linear("vt-tile-" + key, box.left, box.top, box.right, box.top,
                    intArrayOf(0xF20D1F14.toInt(), 0xAA0D1F14.toInt()))
                canvas.drawRect(box, fill)
                val bright = when (key) { "gal" -> .8f; "set" -> .9f; else -> 1f }
                if (bright < 1f) rect(canvas, box.left, box.top, box.right, box.bottom, Color.argb(((1f - bright) * 255).toInt(), 0, 0, 0))
            }
            rect(canvas, box.left, box.top, box.left + 50f, box.bottom, accent)
            rect(canvas, box.left, box.top, box.right, box.top + 1f, Color.argb(85, 255, 255, 255))
            canvas.restore()
            val (label, sub) = tileLabel(key)
            val fg = if (pressed) 0xFF06140B.toInt() else PAPER
            val num = when (key) { "gal" -> "01"; "set" -> "02"; "dir" -> "03"; else -> "04" }
            text.shader = null
            text.typeface = fonts.blackItalic
            text.textSize = 20f
            text.color = 0xFF06140B.toInt()
            text.textAlign = Paint.Align.LEFT
            canvas.drawText(num, box.left + 12f, box.centerY() + 7f, text)
            text.typeface = fonts.blackItalic
            text.textSize = 19f
            text.color = fg
            canvas.drawText(label.uppercase(), box.left + 64f, box.centerY() - 1f, text)
            text.typeface = fonts.regular
            text.textSize = 9f
            text.color = fg
            drawSpaced(canvas, sub.uppercase(), box.left + 64f, box.centerY() + 13f, 2f, text)
        }
        canvas.restore()
        if (layer) canvas.restore()
    }

    private fun drawBleuTile(
        canvas: Canvas, key: String, box: RectF, index: Int, introMs: Float, anim: Boolean,
        t: Float, look: HomeLook, pressed: Boolean, accent: Int,
    ) {
        val isPlay = key == "play"
        val raw = if (!anim) 1f else progress(introMs, index * 90f, 800f)
        val p = easeOutStrong(raw)
        val alpha = (raw / .6f).coerceAtMost(1f)
        val layer = alpha < .999f
        if (layer) canvas.saveLayerAlpha(0f, 0f, LOGICAL_W, LOGICAL_H, (alpha * 255).toInt())
        canvas.save()
        if (anim) canvas.translate(-140f * (1f - p), 0f)
        when (look.theme.id) {
            "b1" -> drawBleuB1Tile(canvas, key, box, look, pressed, accent, t)
            "b2" -> drawBleuB2Tile(canvas, key, box, look, pressed, accent, t)
            else -> drawBleuB3Tile(canvas, key, box, look, pressed, accent, t)
        }
        canvas.restore()
        if (layer) canvas.restore()
    }

    private fun drawBleuB1Tile(canvas: Canvas, key: String, box: RectF, look: HomeLook, pressed: Boolean, accent: Int, t: Float) {
        val nv = 0xFF16325C.toInt()
        val isPlay = key == "play"
        val cx = box.centerX()
        val cy = box.centerY()
        if (isPlay) {
            if (pressed) canvas.scale(.96f, .96f, cx, cy)
            path2.reset()
            path2.moveTo(box.left + 22f, box.top)
            path2.lineTo(box.right, box.top)
            path2.lineTo(box.right, box.bottom - 20f)
            path2.lineTo(box.right - 20f, box.bottom)
            path2.lineTo(box.left, box.bottom)
            path2.lineTo(box.left, box.top + 22f)
            path2.close()
            canvas.save()
            canvas.clipPath(path2)
            fill.shader = linear("b1-play", box.left, box.top, box.right, box.bottom,
                intArrayOf(0xFF0F7DFF.toInt(), 0xFF28C4FF.toInt()))
            canvas.drawRect(box, fill)
            canvas.restore()
            text.shader = null
            text.typeface = fonts.blackItalic
            text.textSize = 36f
            text.color = Color.WHITE
            text.textAlign = Paint.Align.LEFT
            drawSpaced(canvas, "JOUER", box.left + 24f, box.centerY() + 3f, 3f, text)
            text.typeface = fonts.regular
            text.textSize = 12f
            text.color = 0xFFE3F6FF.toInt()
            canvas.drawText("Version " + versionNameHolder, box.left + 24f, box.centerY() + 20f, text)
            // triangle jaune
            fill.shader = null
            fill.style = Paint.Style.FILL
            fill.color = 0xFFFFE14D.toInt()
            path.reset()
            val tx = box.right - 26f - 34f
            val ty = box.top + 20f
            path.moveTo(tx + 3.4f, ty); path.lineTo(tx + 34f, ty + 17f); path.lineTo(tx + 3.4f, ty + 34f); path.close()
            canvas.drawPath(path, fill)
            return
        }
        val angle = when (key) { "gal" -> -12f; "set" -> -4f; "dir" -> 4f; else -> 12f }
        val trim = if (pressed) 0f else angle
        canvas.save()
        if (pressed) {
            canvas.translate(0f, -22f)
            canvas.scale(1.1f, 1.1f, cx, box.bottom)
        }
        canvas.rotate(trim, cx, box.bottom)
        // ombre
        roundRect(canvas, box.left, box.top + 8f, box.right, box.bottom + 8f, 10f, Color.argb(85, 11, 63, 128))
        roundRect(canvas, box.left, box.top, box.right, box.bottom, 10f, Color.WHITE)
        canvas.save()
        path2.reset(); path2.addRoundRect(box, 10f, 10f, Path.Direction.CW); canvas.clipPath(path2)
        fill.shader = linear("b1-card-" + key, box.left, box.top, box.left, box.bottom,
            intArrayOf(Color.WHITE, if (pressed) 0xFFFFE98A.toInt() else 0xFFBFE2FF.toInt()), floatArrayOf(0f, 1f))
        canvas.drawRect(box, fill)
        canvas.restore()
        // contour intérieur bleu (outline offset -9)
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 2f
        stroke.pathEffect = null
        stroke.color = accent
        r.set(box.left + 9f, box.top + 9f, box.right - 9f, box.bottom - 9f)
        canvas.drawRoundRect(r, 6f, 6f, stroke)
        drawB1Icon(canvas, key, box.left + 19f, box.top + 40f, 40f, accent)
        val (label, _) = tileLabel(key)
        text.shader = null
        text.typeface = fonts.blackItalic
        text.textSize = 12f
        text.color = nv
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(label.uppercase(), cx, box.bottom - 14f, text)
        canvas.restore()
    }

    private fun drawB1Icon(canvas: Canvas, key: String, left: Float, top: Float, size: Float, color: Int) {
        val s = size / 24f
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(s, s)
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 1.8f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.pathEffect = null
        stroke.color = color
        when (key) {
            "gal" -> {
                r.set(3f, 4f, 21f, 20f); canvas.drawRoundRect(r, 2f, 2f, stroke)
                canvas.drawCircle(9f, 10f, 2f, stroke)
                path.reset(); path.moveTo(4f, 19f); path.lineTo(10f, 13f); path.lineTo(14f, 17f); path.lineTo(17f, 14f); path.lineTo(20f, 17f)
                canvas.drawPath(path, stroke)
            }
            "set" -> {
                canvas.drawLine(4f, 7f, 14f, 7f, stroke); canvas.drawLine(18f, 7f, 20f, 7f, stroke)
                canvas.drawLine(4f, 17f, 6f, 17f, stroke); canvas.drawLine(10f, 17f, 20f, 17f, stroke)
                canvas.drawCircle(16f, 7f, 2.5f, stroke); canvas.drawCircle(8f, 17f, 2.5f, stroke)
            }
            "dir" -> {
                path.reset()
                path.moveTo(3f, 6f); path.lineTo(9f, 6f); path.lineTo(11f, 9f); path.lineTo(21f, 9f)
                path.lineTo(21f, 19f); path.lineTo(3f, 19f); path.close()
                canvas.drawPath(path, stroke)
            }
            else -> {
                r.set(6f, 3f, 18f, 21f); canvas.drawRect(r, stroke)
                canvas.drawLine(9f, 8f, 15f, 8f, stroke)
                canvas.drawLine(9f, 12f, 15f, 12f, stroke)
                canvas.drawLine(9f, 16f, 13f, 16f, stroke)
            }
        }
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeJoin = Paint.Join.MITER
        canvas.restore()
    }

    private fun drawBleuB2Tile(canvas: Canvas, key: String, box: RectF, look: HomeLook, pressed: Boolean, accent: Int, t: Float) {
        val isPlay = key == "play"
        if (isPlay) {
            if (pressed) canvas.scale(.96f, .96f, box.centerX(), box.centerY())
            // halo
            stroke.shader = null
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = 10f
            stroke.pathEffect = null
            stroke.color = Color.argb(70, 255, 90, 138)
            r.set(box.left - 5f, box.top - 5f, box.right + 5f, box.bottom + 5f)
            canvas.drawRoundRect(r, 38f, 38f, stroke)
            roundRect(canvas, box.left, box.top, box.right, box.bottom, 33f, 0xFFFF5A8A.toInt())
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = 3f
            stroke.color = Color.WHITE
            r.set(box.left + 1.5f, box.top + 1.5f, box.right - 1.5f, box.bottom - 1.5f)
            canvas.drawRoundRect(r, 32f, 32f, stroke)
            circle(canvas, box.left + 8f + 24f, box.top + 6f + 24f, 24f, Color.WHITE)
            fill.shader = null; fill.style = Paint.Style.FILL; fill.color = 0xFFFF5A8A.toInt()
            path.reset(); path.moveTo(box.left + 34f, box.top + 20f); path.lineTo(box.left + 48f, box.top + 30f); path.lineTo(box.left + 34f, box.top + 40f); path.close()
            canvas.drawPath(path, fill)
            text.shader = null
            text.typeface = fonts.blackItalic
            text.textSize = 32f
            text.color = Color.WHITE
            text.textAlign = Paint.Align.LEFT
            drawSpaced(canvas, "JOUER", box.left + 78f, box.centerY() - 1f, 3f, text)
            text.typeface = fonts.semibold
            text.textSize = 10f
            text.color = Color.WHITE
            canvas.drawText("Version " + versionNameHolder, box.left + 78f, box.centerY() + 16f, text)
            return
        }
        val dx = if (pressed) -30f else 0f
        // ombre dure
        roundRect(canvas, box.left + 5f + dx, box.top + 5f, box.right + 5f + dx, box.bottom + 5f, 9f, 0xCC04081F.toInt())
        roundRect(canvas, box.left + dx, box.top, box.right + dx, box.bottom, 9f, Color.WHITE)
        canvas.save()
        path2.reset(); path2.addRoundRect(box.left + dx, box.top, box.right + dx, box.bottom, 9f, 9f, Path.Direction.CW)
        canvas.clipPath(path2)
        fill.shader = linear("b2-tile-" + key, box.left + dx, 0f, box.right + dx, 0f,
            intArrayOf(Color.WHITE, Color.WHITE, if (pressed) 0xFFFF5A8A.toInt() else 0xFF23B8FF.toInt()),
            floatArrayOf(0f, .58f, .58f))
        canvas.drawRect(box.left + dx, box.top, box.right + dx, box.bottom, fill)
        canvas.restore()
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 3f
        stroke.pathEffect = null
        stroke.color = 0xFF06154D.toInt()
        r.set(box.left + dx + 1.5f, box.top + 1.5f, box.right + dx - 1.5f, box.bottom - 1.5f)
        canvas.drawRoundRect(r, 8f, 8f, stroke)
        // cassette
        val cx0 = box.right + dx - 12f - 74f
        val cy0 = box.top + 11f
        roundRect(canvas, cx0, cy0, cx0 + 74f, cy0 + 30f, 15f, 0xFF9FE4FF.toInt())
        stroke.strokeWidth = 2f
        r.set(cx0 + 1f, cy0 + 1f, cx0 + 73f, cy0 + 29f)
        canvas.drawRoundRect(r, 14f, 14f, stroke)
        for (rx in floatArrayOf(cx0 + 15f, cx0 + 59f)) {
            circle(canvas, rx, cy0 + 15f, 10f, 0xFF06154D.toInt())
            circle(canvas, rx, cy0 + 15f, 6f, Color.WHITE)
            circle(canvas, rx, cy0 + 15f, 3f, 0xFF06154D.toInt())
        }
        val (label, sub) = tileLabel(key)
        text.shader = null
        text.typeface = fonts.blackItalic
        text.textSize = 17f
        text.color = 0xFF06154D.toInt()
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(label.uppercase(), box.left + 16f + dx, box.centerY() - 1f, text)
        text.typeface = fonts.semibold
        text.textSize = 8f
        text.color = 0xFF06154D.toInt()
        drawSpaced(canvas, sub.uppercase(), box.left + 16f + dx, box.centerY() + 13f, 1f, text)
    }

    private fun drawBleuB3Tile(canvas: Canvas, key: String, box: RectF, look: HomeLook, pressed: Boolean, accent: Int, t: Float) {
        val isPlay = key == "play"
        val cx = box.centerX()
        val cy = box.centerY()
        if (isPlay) {
            if (pressed) canvas.scale(.97f, .97f, cx, cy)
            val radius = box.width() / 2f
            // halo extérieur
            stroke.shader = null
            stroke.style = Paint.Style.STROKE
            stroke.pathEffect = null
            stroke.strokeWidth = 16f
            stroke.color = Color.argb(110, 77, 184, 255)
            canvas.drawCircle(cx, cy, radius + 13f, stroke)
            stroke.strokeWidth = 3f
            stroke.color = accent
            canvas.drawCircle(cx, cy, radius + 9.5f, stroke)
            stroke.strokeWidth = 8f
            stroke.color = 0xFF06214D.toInt()
            canvas.drawCircle(cx, cy, radius + 4f, stroke)
            fill.shader = radial("b3-play", cx, cy, radius,
                intArrayOf(Color.WHITE, Color.WHITE, 0xFF7FD0FF.toInt()), floatArrayOf(0f, .30f, 1f))
            canvas.drawCircle(cx, cy, radius, fill)
            text.shader = null
            text.typeface = fonts.blackItalic
            text.textSize = 30f
            text.color = 0xFF06214D.toInt()
            text.textAlign = Paint.Align.CENTER
            drawSpacedCentered(canvas, "JOUER", cx, cy + 4f, 3f, text)
            text.typeface = fonts.semibold
            text.textSize = 10f
            text.color = 0xFF06214D.toInt()
            canvas.drawText("Version " + versionNameHolder, cx, cy + 22f, text)
            return
        }
        val dx = if (pressed) -14f else 0f
        path2.reset()
        path2.moveTo(box.left + dx, box.top)
        path2.lineTo(box.right + dx - 26f, box.top)
        path2.quadTo(box.right + dx, box.top, box.right + dx, box.top + 26f)
        path2.lineTo(box.right + dx, box.bottom - 26f)
        path2.quadTo(box.right + dx, box.bottom, box.right + dx - 26f, box.bottom)
        path2.lineTo(box.left + dx, box.bottom)
        path2.close()
        canvas.save()
        canvas.clipPath(path2)
        val c0 = if (pressed) 0xFF1668D0.toInt() else 0xF206214D.toInt()
        val c1 = if (pressed) 0x001668D0 else 0x0006214D
        fill.shader = linear("b3-tile-" + key, box.right + dx, 0f, box.left + dx, 0f,
            intArrayOf(c0, c0, c1), floatArrayOf(0f, .30f, 1f))
        canvas.drawRect(box.left + dx, box.top, box.right + dx, box.bottom, fill)
        canvas.restore()
        // icône ronde à droite
        val ix = box.right + dx - 3f - 21f
        val iy = box.top + 3f + 21f
        circle(canvas, ix, iy, 21f, 0xFF06214D.toInt())
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 2f
        stroke.pathEffect = null
        stroke.color = accent
        canvas.drawCircle(ix, iy, 21f, stroke)
        val sym = when (key) { "gal" -> "❖"; "set" -> "✦"; "dir" -> "◈"; else -> "✧" }
        text.shader = null
        text.typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        text.textSize = 20f
        text.color = if (pressed) Color.WHITE else Color.argb(230, 255, 255, 255)
        text.textAlign = Paint.Align.CENTER
        val fm = text.fontMetrics
        canvas.drawText(sym, ix, iy - (fm.ascent + fm.descent) / 2f, text)
        val (label, sub) = tileLabel(key)
        val fg = if (pressed) Color.WHITE else PAPER
        text.typeface = fonts.blackItalic
        text.textSize = 18f
        text.color = fg
        text.textAlign = Paint.Align.RIGHT
        canvas.drawText(label.uppercase(), box.right + dx - 64f, box.centerY() - 1f, text)
        text.typeface = fonts.regular
        text.textSize = 8f
        text.color = fg
        text.textAlign = Paint.Align.LEFT
        val sw = measureSpaced(sub.uppercase(), 1.5f, text)
        drawSpaced(canvas, sub.uppercase(), box.right + dx - 64f - sw, box.centerY() + 13f, 1.5f, text)
    }

    private fun drawSpacedCentered(canvas: Canvas, value: String, cx: Float, baseline: Float, spacing: Float, paint: Paint) {
        paint.textAlign = Paint.Align.LEFT
        val total = measureSpaced(value, spacing, paint)
        drawSpaced(canvas, value, cx - total / 2f, baseline, spacing, paint)
    }

    // --------------------------------------------------------------- boot natif

    private fun lineBaseline(top: Float, lineHeight: Float, paint: Paint): Float {
        val fm = paint.fontMetrics
        return top + (lineHeight - (fm.descent - fm.ascent)) / 2f - fm.ascent
    }

    private fun drawBoot(canvas: Canvas, session: LauncherHomeSession, look: HomeLook, now: Long) {
        val elapsed = session.bootElapsedMs(now)
        if (elapsed >= 3900f) return
        val accent = themeAccent(look)
        val gacha = look.style == LauncherStyle.GACHA

        // volets mécaniques (fermés jusqu'à 3,1 s puis ouverture 0,7 s)
        val openP = easeOutStrong(progress(elapsed, 3100f, 700f))
        val shift = 211f * openP
        drawShutter(canvas, 0f - shift, 207f - shift, topBorder = true, accent = accent)
        drawShutter(canvas, 205f + shift, 412f + shift, topBorder = false, accent = accent)

        val goneP = progress(elapsed, 3000f, 300f)
        val layer = goneP > 0f
        if (layer) {
            val a = ((1f - goneP) * 255f).roundToInt().coerceIn(0, 255)
            if (a <= 0) return
            canvas.saveLayerAlpha(0f, 0f, LOGICAL_W, LOGICAL_H, a)
            val s = 1f + .3f * goneP
            canvas.translate(457.5f, 206f)
            canvas.scale(s, s)
            canvas.translate(-457.5f, -206f)
        }
        canvas.save()
        if (gacha) {
            drawBootGachaWord(canvas, elapsed, accent)
            drawBootBar(canvas, elapsed, 157f, 270f, 600f, 2f, accent)
        } else {
            drawBootNormalUi(canvas, elapsed, accent)
        }
        canvas.restore()
        if (layer) canvas.restore()
    }

    private fun drawShutter(canvas: Canvas, top: Float, bottom: Float, topBorder: Boolean, accent: Int) {
        if (bottom <= 0f || top >= 412f) return
        canvas.save()
        canvas.clipRect(0f, top, 915f, bottom)
        rect(canvas, 0f, top, 915f, bottom, Color.BLACK)
        var y = top + 3f
        fill.shader = null
        fill.style = Paint.Style.FILL
        fill.color = 0xFF0D0F14.toInt()
        while (y < bottom) {
            canvas.drawRect(0f, y, 915f, y + 1f, fill)
            y += 4f
        }
        if (topBorder) rect(canvas, 0f, bottom - 2f, 915f, bottom, accent)
        else rect(canvas, 0f, top, 915f, top + 2f, accent)
        canvas.restore()
    }

    private fun drawBootNormalUi(canvas: Canvas, elapsed: Float, accent: Int) {
        // ligne centrale
        val lineP = progress(elapsed, 0f, 1000f)
        if (lineP > 0f) {
            val e = easeOutStrong(lineP.coerceAtMost(.55f) / .55f)
            if (lineP < .55f) {
                val w = 915f * e
                rect(canvas, 457.5f - w / 2f, 204f, 457.5f + w / 2f, 208f, withAlpha(accent, .35f))
                rect(canvas, 457.5f - w / 2f, 205f, 457.5f + w / 2f, 207f, Color.WHITE)
            } else {
                val q = ((lineP - .55f) / .45f).coerceIn(0f, 1f)
                val h = 2f + 178f * q
                val a = 1f - q
                rect(canvas, 0f, 206f - h / 2f, 915f, 206f + h / 2f, withAlpha(Color.WHITE, a))
                rect(canvas, 0f, 206f - h / 2f - 2f, 915f, 206f - h / 2f + 2f, withAlpha(accent, a * .35f))
                rect(canvas, 0f, 206f + h / 2f - 2f, 915f, 206f + h / 2f + 2f, withAlpha(accent, a * .35f))
            }
        }
        // barres de glitch (3)
        val glitches = arrayOf(
            floatArrayOf(0f, 14f, 900f, 1f),
            floatArrayOf(120f, 5f, 1300f, 2f),
            floatArrayOf(300f, 28f, 1100f, 3f),
        )
        for ((gi, g) in glitches.withIndex()) {
            val local = elapsed - g[2]
            if (local < 0f || local > 1300f) continue
            val p = local / 1300f
            var alpha = 0f
            var tx = 0f
            var ty = 0f
            when {
                p < .2f -> { alpha = .8f; tx = -60f; ty = 40f }
                p < .4f -> alpha = 0f
                p < .55f -> { alpha = .7f; tx = 90f; ty = 130f }
                p < .75f -> alpha = 0f
                p < .9f -> { alpha = .6f; tx = -30f; ty = 80f }
            }
            if (alpha > 0f) {
                val col = when (gi) {
                    0 -> accent
                    1 -> 0xFF4DE8FF.toInt()
                    else -> Color.argb(85, 255, 77, 154)
                }
                rect(canvas, tx, g[0] + ty, 915f + tx, g[0] + ty + g[1], withAlpha(col, alpha))
            }
        }
        // losanges assemblés
        drawBootDiamond(canvas, 457f, 103f, 55f, elapsed, 700f, accent)
        drawBootDiamond(canvas, 457f, 103f, 37f, elapsed, 900f, Color.WHITE)
        // mot
        val wordLocal = elapsed - 700f
        if (wordLocal in 0f..2000f) {
            val q = wordLocal / 2000f
            var visible = true
            var glitch = true
            when {
                q < .15f -> { visible = true; glitch = true }
                q < .25f -> visible = false
                q < .38f -> { visible = true; glitch = true }
                q < .45f -> visible = false
                q < .55f -> { visible = true; glitch = true }
                q < .80f -> { visible = true; glitch = false }
                else -> { visible = true; glitch = true }
            }
            if (visible) {
                val bx = 457.5f + if (glitch) 5f else 0f
                val base = lineBaseline(190f, 56f, text.also { it.typeface = fonts.blackItalic; it.textSize = 56f; it.textAlign = Paint.Align.CENTER })
                text.shader = null
                if (glitch) {
                    text.color = 0xFFFF4D9A.toInt()
                    canvas.drawText("Mon portage", bx - 6f, base, text)
                    text.color = 0xFF4DE8FF.toInt()
                    canvas.drawText("Mon portage", bx + 6f, base, text)
                }
                text.color = Color.WHITE
                canvas.drawText("Mon portage", bx, base, text)
            }
        }
        // barre de chargement
        drawBootBar(canvas, elapsed, 257f, 262f, 400f, 4f, accent)
        // lignes de statut (effet machine à écrire)
        val lines = arrayOf("Alimentation… OK", "Affichage… OK", "Fichiers du jeu… OK", "Système prêt")
        text.typeface = fonts.semibold
        text.textSize = 13f
        text.color = accent
        text.textAlign = Paint.Align.LEFT
        text.shader = null
        text.clearShadowLayer()
        val lineH = 13f * 1.7f
        val pTop = 412f - 22f - lineH * lines.size
        for ((i, line) in lines.withIndex()) {
            val local = elapsed - (600f + i * 600f)
            if (local < 0f) continue
            val q = (local / 350f).coerceIn(0f, 1f)
            val steps = floor(q * 18f) / 18f
            if (steps <= 0f) continue
            canvas.save()
            canvas.clipRect(28f, pTop + i * lineH - 2f, 28f + 240f * steps, pTop + (i + 1) * lineH + 2f)
            canvas.drawText(line, 28f, lineBaseline(pTop + i * lineH, lineH, text), text)
            canvas.restore()
        }
    }

    private fun drawBootDiamond(canvas: Canvas, cx: Float, cy: Float, half: Float, elapsed: Float, delay: Float, color: Int) {
        if (elapsed < delay) return
        val raw = progress(elapsed, delay, 1000f)
        val p = easeOutStrong(raw)
        val scale = 3f - 2f * p
        val rot = -225f + 270f * p
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rot)
        canvas.scale(scale, scale)
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 3f / scale
        stroke.pathEffect = null
        stroke.color = withAlpha(color, raw)
        canvas.drawRect(-half, -half, half, half, stroke)
        canvas.restore()
    }

    private fun drawBootBar(canvas: Canvas, elapsed: Float, left: Float, top: Float, width: Float, height: Float, accent: Int) {
        val local = elapsed - 900f
        if (local <= 0f) return
        val p = easeInOutCubic((local / 2000f).coerceIn(0f, 1f))
        if (p <= 0f) return
        rect(canvas, left, top, left + width * p, top + height, accent)
    }

    private fun drawBootGachaWord(canvas: Canvas, elapsed: Float, accent: Int) {
        val local = elapsed - 400f
        if (local < 0f) return
        val raw = (local / 1000f).coerceIn(0f, 1f)
        val p = easeOutStrong(raw)
        val scale = 2.4f - 1.4f * p
        if (raw <= 0f) return
        canvas.save()
        canvas.translate(457.5f, 196f)
        canvas.scale(scale, scale)
        canvas.translate(-457.5f, -196f)
        text.shader = null
        text.typeface = fonts.blackItalic
        text.textSize = 72f
        text.color = withAlpha(Color.WHITE, raw)
        text.textAlign = Paint.Align.CENTER
        val base = lineBaseline(160f, 72f, text)
        canvas.drawText("MON PORTAGE", 457.5f, base, text)
        canvas.restore()
        rect(canvas, 0f, 232f, 915f, 235f, withAlpha(accent, raw))
    }

    // ----------------------------------------------------------- cinématiques

    private fun mixColor(a: Int, b: Int, t: Float): Int {
        val p = t.coerceIn(0f, 1f)
        val aa = Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * p
        val rr = Color.red(a) + (Color.red(b) - Color.red(a)) * p
        val gg = Color.green(a) + (Color.green(b) - Color.green(a)) * p
        val bb = Color.blue(a) + (Color.blue(b) - Color.blue(a)) * p
        return Color.argb(aa.roundToInt(), rr.roundToInt(), gg.roundToInt(), bb.roundToInt())
    }

    private fun drawCineKey(
        canvas: Canvas, left: Float, top: Float, symbol: String, accent: Int,
        alpha: Float, scale: Float, fillFlash: Float = 0f,
    ) {
        if (alpha <= 0f) return
        val cx = left + 30f
        val cy = top + 30f
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(scale, scale)
        canvas.rotate(45f)
        if (fillFlash > 0f) rect(canvas, -30f, -30f, 30f, 30f, withAlpha(accent, fillFlash * alpha))
        stroke.shader = null
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 2f
        stroke.pathEffect = null
        stroke.color = withAlpha(accent, alpha)
        canvas.drawRect(-30f, -30f, 30f, 30f, stroke)
        canvas.restore()
        val fg = if (fillFlash > .5f) withAlpha(Color.BLACK, alpha) else withAlpha(accent, alpha)
        if (symbol == "dial") {
            stroke.color = fg
            stroke.strokeWidth = 5f
            stroke.pathEffect = DashPathEffect(floatArrayOf(4.6f, 4.04f), 0f)
            canvas.drawCircle(cx, cy, 11f, stroke)
            stroke.pathEffect = null
            stroke.strokeWidth = 4f
            canvas.drawCircle(cx, cy, 7f, stroke)
        } else {
            text.shader = null
            text.typeface = fonts.black
            text.textSize = 32f
            text.color = fg
            text.textAlign = Paint.Align.CENTER
            val fm = text.fontMetrics
            canvas.drawText(symbol, cx, cy - (fm.ascent + fm.descent) / 2f, text)
        }
    }

    private fun drawCineTitle(
        canvas: Canvas,
        value: String,
        accent: Int,
        color: Int,
        alpha: Float,
        scale: Float,
        rotation: Float = 0f,
        glitchShadow: Boolean = true,
        glowAccent: Boolean = true,
        size: Float = 62f,
        lineHeight: Float = if (size > 65f) 92f else 96f,
        top: Float = 158f,
        offsetY: Float = 0f,
        glowColor: Int? = null,
        glowRadius: Float = 24f,
        hardShadowColor: Int? = null,
        hardShadowDx: Float = 4f,
        hardShadowDy: Float = 4f,
    ) {
        if (alpha <= 0f) return
        val valueUp = value.uppercase()
        canvas.save()
        canvas.translate(457.5f, 206f)
        if (rotation != 0f) canvas.rotate(rotation)
        canvas.scale(scale, scale)
        canvas.translate(-457.5f, -206f)
        text.shader = null
        text.typeface = fonts.blackItalic
        text.textSize = size
        text.textAlign = Paint.Align.LEFT
        val base = lineBaseline(top + offsetY, lineHeight, text)
        if (glitchShadow) {
            text.clearShadowLayer()
            text.color = withAlpha(0xFFFF3B5C.toInt(), alpha * .85f)
            drawSpacedCentered(canvas, valueUp, 457.5f - 5f, base, 6f, text)
            text.color = withAlpha(0xFF3BE0FF.toInt(), alpha * .85f)
            drawSpacedCentered(canvas, valueUp, 457.5f + 5f, base, 6f, text)
        }
        if (hardShadowColor != null) {
            text.clearShadowLayer()
            text.color = withAlpha(hardShadowColor, alpha)
            drawSpacedCentered(canvas, valueUp, 457.5f + hardShadowDx, base + hardShadowDy, 6f, text)
        }
        if (glowColor != null) {
            text.setShadowLayer(glowRadius, 0f, 0f, withAlpha(glowColor, alpha * .9f))
        } else if (glowAccent) {
            text.setShadowLayer(22f, 0f, 0f, withAlpha(accent, alpha * .8f))
        } else {
            text.clearShadowLayer()
        }
        text.color = withAlpha(color, alpha)
        drawSpacedCentered(canvas, valueUp, 457.5f, base, 6f, text)
        text.clearShadowLayer()
        canvas.restore()
    }

    private fun drawCine(canvas: Canvas, session: LauncherHomeSession, cine: HomeCine, now: Long) {
        val e = (now - cine.startNs) / 1_000_000f
        if (e < 0f) return
        canvas.save()
        when (cine.kind) {
            CineKind.GACHA -> drawCineGacha(canvas, cine, e)
            CineKind.THEMED_G -> drawCineThemedG(canvas, cine, e)
            CineKind.BASED -> drawCineBased(canvas, cine, e)
            CineKind.WORLD -> drawCineWorld(canvas, cine, e, short = false)
            CineKind.WORLD_SHORT -> drawCineWorld(canvas, cine, e, short = true)
            CineKind.MORPH -> drawCineMorph(canvas, cine, e)
        }
        canvas.restore()
    }

    private fun drawCineGacha(canvas: Canvas, cine: HomeCine, e: Float) {
        val accent = cine.accent
        val back = cine.back
        val swap = cine.swapAtMs.toFloat()
        val afterSwap = e >= swap
        val localSwap = e - swap

        // secousse de l'écran 1300-1580 ms
        if (e >= 1300f && e <= 1580f) {
            val q = (e - 1300f) / 280f
            val sx = when {
                q < .25f -> -12f * (q / .25f)
                q < .5f -> -12f + 22f * ((q - .25f) / .25f)
                q < .75f -> 10f - 15f * ((q - .5f) / .25f)
                else -> -5f + 5f * ((q - .75f) / .25f)
            }
            val sy = when {
                q < .25f -> 7f * (q / .25f)
                q < .5f -> 7f - 13f * ((q - .25f) / .25f)
                q < .75f -> -6f + 9f * ((q - .5f) / .25f)
                else -> 3f - 3f * ((q - .75f) / .25f)
            }
            canvas.translate(sx, sy)
        }

        // voile sombre
        if (!afterSwap) {
            val a = .82f * progress(e, 0f, 300f)
            rect(canvas, 0f, 0f, 915f, 412f, Color.argb((255 * a).roundToInt(), 0, 0, 0))
        }

        // touches clavier (5)
        if (!afterSwap) {
            val keys = arrayOf("↑", "←", "↓", "dial", "▶")
            for (i in keys.indices) {
                val local = e - i * 90f
                if (local < 0f) continue
                val p = easeOutStrong((local / 300f).coerceIn(0f, 1f))
                val scale = 2.6f - 1.6f * p
                val flash = if (local in 180f..240f) 1f else 0f
                drawCineKey(canvas, 210f + i * 108f, 176f, keys[i], accent, p, scale, flash)
            }
        }

        // trait de coupe
        val cutLocal = e - 520f
        if (cutLocal in 0f..420f) {
            val p = cutLocal / 420f
            val sy: Float
            val sx: Float
            val alpha: Float
            if (p < .6f) {
                sy = easeOutStrong(p / .6f)
                sx = 1f
                alpha = 1f
            } else {
                val q = (p - .6f) / .4f
                sy = 1f; sx = 1f + 7f * q; alpha = 1f - q
            }
            canvas.save()
            canvas.translate(457f, 210f)
            canvas.rotate(41.6f)
            canvas.scale(sx, sy)
            rect(canvas, -2f, -290f, 2f, 290f, withAlpha(Color.WHITE, alpha))
            rect(canvas, -7f, -290f, 7f, 290f, withAlpha(accent, alpha * .35f))
            canvas.restore()
        }

        // volets A/B
        val enter = easeOutStrong(progress(e, 660f, 260f))
        val exit = if (afterSwap) easeOutCubic(progress(localSwap, 150f, 650f)) else 0f
        if (!back) {
            val ax: Float
            val ay: Float
            val bx: Float
            val by: Float
            if (!afterSwap) {
                ax = -686f * (1f - enter); ay = -124f * (1f - enter)
                bx = 686f * (1f - enter); by = 124f * (1f - enter)
            } else {
                ax = -732f * exit; ay = -144f * exit
                bx = 732f * exit; by = 144f * exit
            }
            canvas.save(); canvas.translate(ax, ay)
            path2.reset(); path2.moveTo(0f, 0f); path2.lineTo(640.5f, 0f); path2.lineTo(274.5f, 412f); path2.lineTo(0f, 412f); path2.close()
            canvas.drawPath(path2, fill.also { it.shader = null; it.style = Paint.Style.FILL; it.color = 0xFF0B0C11.toInt() })
            canvas.restore()
            canvas.save(); canvas.translate(bx, by)
            path2.reset(); path2.moveTo(640.5f, 0f); path2.lineTo(915f, 0f); path2.lineTo(915f, 412f); path2.lineTo(274.5f, 412f); path2.close()
            canvas.drawPath(path2, fill.also { it.shader = null; it.style = Paint.Style.FILL; it.color = 0xFF0B0C11.toInt() })
            canvas.restore()
        } else {
            val off = if (!afterSwap) 206f * (1f - enter) else 226f * exit
            canvas.save(); canvas.translate(0f, -off)
            canvas.clipRect(0f, 0f, 915f, 206f)
            rect(canvas, 0f, 0f, 915f, 206f, Color.BLACK)
            var y = 3f
            fill.shader = null; fill.style = Paint.Style.FILL; fill.color = 0xFF0D0F14.toInt()
            while (y < 206f) { canvas.drawRect(0f, y, 915f, y + 1f, fill); y += 4f }
            canvas.restore()
            canvas.save(); canvas.translate(0f, off)
            canvas.clipRect(0f, 206f, 915f, 412f)
            rect(canvas, 0f, 206f, 915f, 412f, Color.BLACK)
            var y2 = 209f
            fill.color = 0xFF0D0F14.toInt()
            while (y2 < 412f) { canvas.drawRect(0f, y2, 915f, y2 + 1f, fill); y2 += 4f }
            canvas.restore()
        }

        // lignes de vitesse
        val linesIn = progress(e, 900f, 100f)
        val linesOut = if (afterSwap) 1f - progress(localSwap, 100f, 300f) else 1f
        val linesAlpha = linesIn * linesOut.coerceIn(0f, 1f)
        if (linesAlpha > 0f) {
            var y = 21f
            fill.shader = null; fill.style = Paint.Style.FILL; fill.color = Color.argb((48 * linesAlpha).toInt(), 255, 255, 255)
            while (y < 412f) {
                canvas.drawRect(-100f, y, 1015f, y + 1f, fill)
                y += 47f
            }
        }

        // bande colorée
        val bandIn = progress(e, 920f, 300f)
        if (bandIn > 0f) {
            var sx = easeOutStrong(bandIn)
            var sy = 1f
            var alpha = 1f
            if (afterSwap) {
                val q = progress(localSwap, 100f, 400f)
                sy = 1f + 3f * q
                alpha = 1f - q
            }
            canvas.save()
            canvas.translate(457.5f, 206f)
            if (!back) canvas.rotate(-7f)
            canvas.scale(sx, sy)
            rect(canvas, -517f, -60f, 517f, 60f, withAlpha(accent, alpha))
            canvas.restore()
        }

        // texte principal
        val textIn = progress(e, 1050f, 320f)
        if (textIn > 0f) {
            var alpha = easeOutCubic(textIn)
            var scale = 3.5f - 2.5f * easeOutStrong(textIn)
            if (afterSwap) {
                val q = progress(localSwap, 100f, 400f)
                scale = 1f + 1.2f * q
                alpha *= 1f - q
            }
            val value = if (back) "RETOUR BASE" else "ACCÈS SECRET"
            drawCineTitle(
                canvas, value, accent, 0xFF0B0C11.toInt(), alpha, scale,
                rotation = if (back) 0f else -7f, glitchShadow = true, glowAccent = false,
                size = 68f,
            )
        }

        // flash blanc au basculement
        if (afterSwap && localSwap in 0f..600f) {
            val a = if (localSwap < 150f) localSwap / 150f else 1f - (localSwap - 150f) / 450f
            rect(canvas, 0f, 0f, 915f, 412f, withAlpha(Color.WHITE, a.coerceIn(0f, 1f)))
        }
    }

    private fun drawCineThemedG(canvas: Canvas, cine: HomeCine, e: Float) {
        val accent = cine.accent
        val z = 800f
        val swap = cine.swapAtMs.toFloat()
        val afterSwap = e >= swap
        val localSwap = e - swap

        // flèches de séquence
        if (cine.arrows && !afterSwap) {
            val keys = arrayOf("↑", "←", "↓", "dial")
            val fade = if (e < 770f) 1f else (1f - (e - 770f) / 150f).coerceIn(0f, 1f)
            if (fade > 0f) {
                for (i in keys.indices) {
                    val local = e - i * 100f
                    if (local < 0f) continue
                    val p = easeOutStrong((local / 300f).coerceIn(0f, 1f))
                    val scale = 2.6f - 1.6f * p
                    drawCineKey(canvas, 210f + i * 108f, 176f, keys[i], accent, p * fade, scale, if (p > .3f) 1f else 0f)
                }
            }
        }

        when (cine.variant) {
            "trou" -> {
                // rayons aspirés
                for (i in 0 until 40) {
                    val local = e - (z + i * 14f)
                    if (local < 0f || local > 700f) continue
                    val p = easeOutCubic(local / 700f)
                    val ang = Math.toRadians((i * 67f + 200f * p * if (cine.back) -1f else 1f).toDouble())
                    val r = 560f * (1f - p)
                    val len = 60f * (3f - 2.8f * p)
                    val cs = cos(ang).toFloat()
                    val sn = sin(ang).toFloat()
                    val x0 = 456f + cs * r
                    val y0 = 205f + sn * r
                    val x1 = 456f + cs * (r + len)
                    val y1 = 205f + sn * (r + len)
                    val alpha = 1f - p
                    line(canvas, x0, y0, x1, y1, withAlpha(0xFFFF3D9A.toInt(), alpha * .45f), 5f)
                    line(canvas, x0, y0, x1, y1, withAlpha(Color.WHITE, alpha), 2f)
                }
                // trou noir et anneau en expansion
                val hEnter = progress(e, z + 100f, 900f)
                if (hEnter > 0f) {
                    val q = easeOutStrong(hEnter)
                    val scale: Float
                    if (e < swap) {
                        scale = when {
                            q < .45f -> q / .45f
                            q < .60f -> 1f - .3f * ((q - .45f) / .15f)
                            else -> .7f + 9.3f * ((q - .60f) / .40f)
                        }
                    } else {
                        scale = 10f * (1f - easeOutStrong(progress(e - swap, 0f, 600f)))
                    }
                    if (scale > 0f) {
                        val bx = 397f + 60f
                        val by = 146f + 60f
                        // lueurs
                        fill.shader = radial("trou-glow", bx, by, 60f * scale + 130f, intArrayOf(
                            withAlpha(accent, .55f), withAlpha(accent, .25f), withAlpha(0xFFFFD9A0.toInt(), .12f), Color.TRANSPARENT
                        ), floatArrayOf(0f, .25f, .5f, 1f))
                        fill.style = Paint.Style.FILL
                        canvas.drawCircle(bx, by, 60f * scale + 110f, fill)
                        circle(canvas, bx, by, 60f * scale, if (cine.back) Color.WHITE else Color.BLACK)
                    }
                }
                val rp = progress(e - swap, 350f, 450f)
                if (e >= swap && rp > 0f && rp < 1f) {
                    val q = easeOutStrong(rp)
                    val sc = 12f * q
                    if (sc > 0f) {
                        ring(canvas, 407f + 50f, 156f + 50f, 50f * sc, withAlpha(Color.WHITE, 1f - q), 4f * sc)
                    }
                }
            }
            "abysse" -> {
                // rideau d'eau
                val enter = progress(e, z, 900f)
                val leave = progress(e, swap + 100f, 600f)
                val startY = if (cine.back) -530f else 480f
                val endY = if (cine.back) 480f else -530f
                val offY = if (!afterSwap) startY * (1f - easeOutStrong(enter)) else endY * easeOutStrong(leave)
                drawAbyssWave(canvas, offY)
                // bulles
                for (i in 0 until 45) {
                    val dur = 900f + (i % 5) * 150f
                    val local = e - (z + i * 28f)
                    if (local < 0f || local > dur) continue
                    val p = local / dur
                    val r = (6 + i * 13 % 34) / 2f
                    val x = (i * 197 % 915) + (if (i % 2 == 0) -30f else 30f) * p
                    val y = 420f - 480f * p
                    val alpha = (1f - p).coerceIn(0f, 1f)
                    circle(canvas, x, y, r, Color.argb((32 * alpha).toInt(), 159, 255, 240))
                    ring(canvas, x, y, r, withAlpha(0xFFDFFFF8.toInt(), alpha), 1f)
                    circle(canvas, x - r * .3f, y - r * .3f, r * .25f, Color.argb((130 * alpha).toInt(), 255, 255, 255))
                }
            }
            "lune" -> drawCineLune(canvas, cine, e, z, swap, afterSwap, localSwap)
            "grille" -> drawCineGrille(canvas, cine, e, z, swap, afterSwap, localSwap)
            "orage" -> drawCineOrage(canvas, cine, e, z, swap, afterSwap, localSwap)
            else -> {
                // stores de rideaux (thème doré / repli)
                for (i in 0 until 7) {
                    val dir = if (i % 2 == 0) 1f else -1f
                    val enterDelay = z + i * 60f
                    val yIn: Float
                    if (!afterSwap) {
                        yIn = dir * 470f * (1f - easeOutStrong(progress(e, enterDelay, 450f)))
                    } else {
                        val leaveDelay = i * 50f
                        yIn = dir * 470f * easeOutCubic(progress(localSwap, leaveDelay, 450f))
                    }
                    if (Math.abs(yIn) >= 469f) continue
                    canvas.save()
                    canvas.translate(0f, yIn)
                    val l = i * 150f - 110f
                    canvas.translate(l, 0f)
                    canvas.skew(-0.2493f, 0f)
                    rect(canvas, 0f, -20f, 175f, 432f, if (i % 2 == 0) accent else 0xFF0B0C11.toInt())
                    canvas.restore()
                }
            }
        }

        // titre
        val titleIn = easeOutStrong(progress(e, z + 850f, 350f))
        if (titleIn > 0f) {
            var alpha = titleIn
            var scale = 3f - 2f * titleIn
            if (afterSwap) {
                val q = easeOutStrong(progress(localSwap, 0f, 300f))
                scale = 1f + .8f * q
                alpha *= 1f - q
            }
            val value = if (cine.back) "Retour base" else cine.title
            val titleColor = when (cine.variant) {
                "trou" -> if (cine.back) Color.BLACK else Color.WHITE
                "abysse" -> 0xFFDFFFF8.toInt()
                "grille" -> 0xFF4DFCFF.toInt()
                else -> Color.WHITE
            }
            drawCineTitle(canvas, value, accent, titleColor, alpha, scale, glowAccent = true)
        }
    }

    private fun drawAbyssWave(canvas: Canvas, offsetY: Float) {
        if (offsetY >= 530f || offsetY <= -530f) return
        val xs = floatArrayOf(0f, .12f, .25f, .38f, .50f, .63f, .75f, .88f, 1f)
        val ft = floatArrayOf(.08f, .03f, .09f, .02f, .08f, .03f, .10f, .02f, .07f)
        val fb = floatArrayOf(.92f, .97f, .91f, .98f, .92f, .98f, .91f, .97f, .92f)
        canvas.save()
        canvas.translate(0f, offsetY)
        path2.reset()
        val top = -50f
        val h = 520f
        path2.moveTo(0f, top + h * ft[0])
        for (i in 1 until xs.size) path2.lineTo(xs[i] * 915f, top + h * ft[i])
        for (i in xs.indices.reversed()) path2.lineTo(xs[i] * 915f, top + h * fb[i])
        path2.close()
        fill.shader = linear("cine-abyss-wave", 0f, 0f, 0f, 412f,
            intArrayOf(0xFF38F5C9.toInt(), 0xFF0B6C80.toInt(), 0xFF010A12.toInt()),
            floatArrayOf(0f, .12f, 1f))
        fill.style = Paint.Style.FILL
        canvas.drawPath(path2, fill)
        canvas.restore()
    }

    private fun drawCineLune(canvas: Canvas, cine: HomeCine, e: Float, z: Float, swap: Float, afterSwap: Boolean, localSwap: Float) {
        val accent = cine.accent
        // voile sombre
        if (!afterSwap) {
            val p = progress(e, z, 200f)
            if (p > 0f) rect(canvas, 0f, 0f, 915f, 412f, Color.argb((255 * p).roundToInt(), 5, 1, 3))
        }
        // lune
        if (!afterSwap) {
            val p = progress(e, z, 900f)
            if (p > 0f) {
                val pe = easeInOutCubic(p)
                val ty = 300f * (1f - easeOutCubic((p / .6f).coerceAtMost(1f)))
                val scale = if (p < .6f) .6f + .4f * (p / .6f) else 1f + 5f * ((p - .6f) / .4f)
                canvas.save()
                canvas.translate(457f, 206f + ty)
                canvas.scale(scale, scale)
                circle(canvas, 0f, 0f, 118f, Color.argb(110, 255, 31, 68))
                fill.shader = radial("cine-moon", 0f, 0f, 100f,
                    intArrayOf(0xFFFF7A7A.toInt(), 0xFFD31233.toInt()))
                fill.style = Paint.Style.FILL
                canvas.drawCircle(0f, 0f, 100f, fill)
                canvas.restore()
            }
        }
        // éclairs de lame
        drawCineSlash(canvas, e, z + 450f, if (cine.back) 24f else -24f, accent)
        drawCineSlash(canvas, e, z + 620f, if (cine.back) -18f else 18f, accent)
        if (afterSwap) drawCineSlash(canvas, e, swap, -19f, accent)
        // volets rouges
        val redIn = progress(e, z + 780f, 120f)
        if (redIn > 0f) {
            var alpha = redIn
            var tx = 0f
            var ty = 0f
            if (afterSwap) {
                val q = easeOutCubic(progress(localSwap, 150f, 600f))
                alpha *= 1f - q
                tx = -60f * q; ty = -300f * q
            }
            if (alpha > 0f) {
                canvas.save(); canvas.translate(tx, ty)
                path2.reset(); path2.moveTo(0f, 0f); path2.lineTo(915f, 0f); path2.lineTo(915f, 123.6f); path2.lineTo(0f, 288.4f); path2.close()
                rectPath(canvas, path2, withAlpha(0xFFC10F2D.toInt(), alpha))
                canvas.restore()
            }
            var alpha2 = redIn
            var tx2 = 0f
            var ty2 = 0f
            if (afterSwap) {
                val q = easeOutCubic(progress(localSwap, 150f, 600f))
                alpha2 *= 1f - q
                tx2 = 60f * q; ty2 = 300f * q
            }
            if (alpha2 > 0f) {
                canvas.save(); canvas.translate(tx2, ty2)
                path2.reset(); path2.moveTo(0f, 288.4f); path2.lineTo(915f, 123.6f); path2.lineTo(915f, 412f); path2.lineTo(0f, 412f); path2.close()
                rectPath(canvas, path2, withAlpha(0xFF8D0A20.toInt(), alpha2))
                canvas.restore()
            }
        }
        // pétales
        if (afterSwap) {
            val p = progress(localSwap, 150f, 700f)
            if (p > 0f) {
                for (i in 0 until 50) {
                    val ang = i * 2.4
                    val tx = 457f + cos(ang).toFloat() * (200f + i * 7f) * p
                    val ty = 206f + sin(ang).toFloat() * (120f + i * 4f) * p
                    drawPetal(canvas, tx, ty, 14f, 9f, 700f * p * (if (i % 2 == 0) 1f else -1f), withAlpha(0xFFFFB3BF.toInt(), (1f - p) * .9f))
                }
            }
        }
    }

    private fun rectPath(canvas: Canvas, p: Path, color: Int) {
        fill.shader = null
        fill.style = Paint.Style.FILL
        fill.color = color
        canvas.drawPath(p, fill)
    }

    private fun drawCineSlash(canvas: Canvas, e: Float, delay: Float, angle: Float, accent: Int) {
        val local = e - delay
        if (local < 0f || local > 300f) return
        val p = local / 300f
        val sx: Float
        val sy: Float
        val alpha: Float
        if (p < .4f) {
            sx = easeOutStrong(p / .4f); sy = 1f; alpha = 1f
        } else {
            val q = (p - .4f) / .6f
            sx = 1f; sy = 1f - .8f * q; alpha = 1f - q
        }
        canvas.save()
        canvas.translate(457.5f, 206.5f)
        canvas.rotate(angle)
        canvas.scale(sx, sy)
        rect(canvas, -557f, -3f, 557f, 3f, withAlpha(accent, alpha * .35f))
        rect(canvas, -557f, -2f, 557f, 2f, withAlpha(Color.WHITE, alpha))
        canvas.restore()
    }

    private fun drawPetal(canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float, rotation: Float, color: Int) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotation)
        path2.reset()
        path2.moveTo(-w / 2f, h / 2f)
        path2.quadTo(-w / 2f, -h / 2f, 0f, -h / 2f)
        path2.quadTo(w / 2f, -h / 2f, w / 2f, h / 2f)
        path2.quadTo(0f, h * .9f, -w / 2f, h / 2f)
        path2.close()
        rectPath(canvas, path2, color)
        canvas.restore()
    }
    private fun drawCineGrille(canvas: Canvas, cine: HomeCine, e: Float, z: Float, swap: Float, afterSwap: Boolean, localSwap: Float) {
        val accent = cine.accent
        for (y in 0..4) {
            for (x in 0..8) {
                val off = if (cine.back) (12 - x - y).toFloat() else (x + y).toFloat()
                val delay = z + off * 50f
                val p = progress(e, delay, 300f)
                if (p > 0f) {
                    val left = x * 102f
                    val top = y * 83f
                    rect(canvas, left, top, left + 102f, top + 83f, 0xFF060B2E.toInt())
                    line(canvas, left, top, left + 102f, top, withAlpha(accent, p), 1f)
                    line(canvas, left, top + 83f, left + 102f, top + 83f, withAlpha(accent, p), 1f)
                    line(canvas, left, top, left, top + 83f, withAlpha(accent, p), 1f)
                    line(canvas, left + 102f, top, left + 102f, top + 83f, withAlpha(accent, p), 1f)
                }
            }
        }
        val lq = progress(e, z + 700f, 600f)
        if (lq > 0f) {
            val top = 412f * lq
            rect(canvas, 0f, top, 915f, top + 3f, withAlpha(0xFF2FD0.toInt(), lq))
            rect(canvas, 0f, top, 915f, top + 3f, withAlpha(Color.WHITE, lq))
        }
    }

    private fun drawCineOrage(canvas: Canvas, cine: HomeCine, e: Float, z: Float, swap: Float, afterSwap: Boolean, localSwap: Float) {
        val sky = progress(e, z, 500f)
        if (sky > 0f) {
            val colors = intArrayOf(0xFF3B4A75.toInt(), 0xFF05070D.toInt())
            val shader = linear("cine-orage-sky", 0f, 0f, 0f, 412f, colors, floatArrayOf(0f, 1f))
            fill.shader = shader
            fill.style = Paint.Style.FILL
            canvas.drawRect(0f, 0f, 915f, 412f, fill)
        }
        val clouds = arrayOf(120f to 350f, 690f to 600f, 410f to 850f)
        for (i in clouds.indices) {
            val (cx, d) = clouds[i]
            val p = progress(e, z + d, 420f)
            if (p > 0f) {
                path2.reset()
                path2.moveTo(cx, 0f)
                path2.lineTo(cx + 65f, 206f)
                path2.lineTo(cx - 65f, 206f)
                path2.close()
                fill.shader = null
                fill.style = Paint.Style.FILL
                fill.color = withAlpha(0xFFDBE7FF.toInt(), p)
                canvas.drawPath(path2, fill)
            }
        }
    }

    private fun drawCineBased(canvas: Canvas, cine: HomeCine, e: Float) {
        val accent = cine.accent
        val z = if (cine.arrows) 650f else 0f
        when (cine.variant) {
            "" -> {
                val h = 412f / 9f
                for (i in 0..8) {
                    val p = progress(e, z + i * 55f, 400f)
                    if (p > 0f) rect(canvas, 0f, i * h, 915f, i * h + h + 1f, withAlpha(0xFF1B1D3A.toInt(), p))
                }
                val sunQ = progress(e, z + 350f, 1150f)
                if (sunQ > 0f) {
                    val ty = -260f + 510f * easeInOutCubic(sunQ)
                    circle(canvas, 372f, 60f + ty, 85f, withAlpha(0xFFFF6C8B.toInt(), sunQ))
                }
                val seaQ = progress(e, z + 300f, 400f)
                if (seaQ > 0f) {
                    val ty = 130f * (1f - seaQ)
                    rect(canvas, 0f, 290f + ty, 915f, 290f + ty + 122f, withAlpha(0xFF2A2C62.toInt(), seaQ))
                }
                for (i in 0 until 30) {
                    val p = progress(e, z + 850f + i * 18f, 450f)
                    if (p > 0f) circle(canvas, ((i * 211) % 915).toFloat(), ((i * 67) % 240).toFloat(), 2f, withAlpha(Color.WHITE, p))
                }
            }
            "neon" -> {
                val fond = progress(e, z, 350f)
                if (fond > 0f) {
                    val colors = intArrayOf(0xFF231143.toInt(), 0xFF03030D.toInt())
                    val shader = linear("cine-based-neon", 0f, 0f, 0f, 412f, colors, floatArrayOf(0f, 1f))
                    fill.shader = shader
                    fill.style = Paint.Style.FILL
                    canvas.drawRect(0f, 0f, 915f, 412f, fill)
                }
                for (i in 0 until 70) {
                    val r = i * 2.4
                    val ang = r * PI / 180f
                    val q = progress(e, z + 200f + i * 13f, 620f)
                    if (q > 0f) {
                        val c = cos(ang).toFloat()
                        val s = sin(ang).toFloat()
                        line(canvas, 457.5f, 205f, 457.5f + c * 560f * q, 205f + s * 560f * q, withAlpha(if (i % 4 == 0) accent else Color.WHITE, q), 2f)
                    }
                }
            }
            "indus" -> {
                val fond = progress(e, z + 250f, 600f)
                if (fond > 0f) {
                    val colors = intArrayOf(0xFFB86A9A.toInt(), 0xFFFFA9BD.toInt(), 0xFFFFE0D2.toInt())
                    val shader = linear("cine-based-indus", 0f, 0f, 0f, 412f, colors, floatArrayOf(0f, .5f, 1f))
                    fill.shader = shader
                    fill.style = Paint.Style.FILL
                    canvas.drawRect(0f, 0f, 915f, 412f, fill)
                }
                for (i in 0 until 90) {
                    val t = 10f + (i % 6) * 5f
                    val y = (((i * 53) % 440) - 30).toFloat()
                    val q = progress(e, z + i * 13f, 900f + (i % 5) * 90f)
                    if (q > 0f) rect(canvas, -60f, y, -60f + t, y + t * .7f, withAlpha(if (i % 2 == 0) 0xFFFFD0DF.toInt() else 0xFFFF9CBC.toInt(), q))
                }
            }
            else -> {
                val palette = intArrayOf(0xFFFF2E74.toInt(), 0xFF7A2CFF.toInt(), 0xFF00C2B8.toInt(), 0xFFFFE600.toInt())
                for (i in 0 until 28) {
                    val x = ((i % 7) * 150 - 60).toFloat()
                    val y = (((i / 7) * 130) - 70).toFloat()
                    val q = progress(e, z + ((i * 11) % 28) * 22f, 350f)
                    if (q > 0f) circle(canvas, x, y, 110f, withAlpha(palette[i % palette.size], q))
                }
            }
        }
        val t = if (cine.back) "Retour base" else cine.title
        val titleIn = progress(e, z + 900f, 350f)
        if (titleIn > 0f) {
            drawCineTitle(canvas, t, accent, if (cine.back) Color.BLACK else Color.WHITE, titleIn, 3f - 2f * titleIn, glowAccent = true)
        }
    }
    private fun drawCineWorld(canvas: Canvas, cine: HomeCine, e: Float, short: Boolean) {
        val accent = cine.accent
        when (cine.variant) {
            "v1" -> {
                if (short) {
                    for (i in 0 until 28) {
                        val r = 20f + (i * 11 % 70)
                        val q = progress(e, i * 14f, 700f)
                        if (q > 0f) circle(canvas, ((i * 173) % 915).toFloat(), ((i * 97) % 412).toFloat(), r, withAlpha(0xFF5A8F00.toInt(), q))
                    }
                } else {
                    for (i in 0 until 13) {
                        val x = ((i * 72) % 915) - 20
                        val q = progress(e, ((i * 47) % 330).toFloat(), 750f)
                        if (q > 0f) rect(canvas, x.toFloat(), 0f, x.toFloat() + 100f, 520f, withAlpha(0xFF1C3300.toInt(), q))
                    }
                    for (i in 0 until 30) {
                        val r = 10f + (i * 17 % 40)
                        val q = progress(e, 650f + i * 25f, 450f)
                        if (q > 0f) circle(canvas, ((i * 137) % 915).toFloat(), ((i * 89) % 412).toFloat(), r, withAlpha(0xFFefff9a.toInt(), q))
                    }
                }
            }
            "v2" -> {
                if (short) {
                    for (i in 0 until 46) {
                        val q = progress(e, (i * 53 % 400).toFloat(), 600f)
                        if (q > 0f) rect(canvas, ((i * 33) % 915).toFloat(), 0f, ((i * 33) % 915).toFloat() + 26f, 260f, withAlpha(0xFF00ff77.toInt(), q))
                    }
                } else {
                    for (i in 0 until 46) {
                        val q = progress(e, ((i * 37) % 23) * 22f, 500f)
                        if (q > 0f) rect(canvas, ((i * 20) % 915).toFloat(), 0f, ((i * 20) % 915).toFloat() + 21f, 420f, withAlpha(0xFF000a04.toInt(), q))
                    }
                }
            }
            "v3" -> {
                if (short) {
                    for (i in 0..2) {
                        val q = progress(e, i * 120f, 850f)
                        if (q > 0f) rect(canvas, (307f - i * 40f), (56f - i * 40f), (307f - i * 40f) + (300f + i * 80f), (56f - i * 40f) + (300f + i * 80f), withAlpha(0xFF7dffc9.toInt(), q))
                    }
                } else {
                    for (i in 0..1) {
                        val q = progress(e, 0f, 700f)
                        if (q > 0f) rect(canvas, i * 457f, 0f, i * 457f + 458f, 412f, withAlpha(0xFF0b3b30.toInt(), q))
                    }
                    val sealQ = progress(e, 750f, 300f)
                    if (sealQ > 0f) rect(canvas, 397f, 70f, 517f, 190f, withAlpha(0xFFB3261E.toInt(), sealQ))
                }
            }
            "b1" -> {
                if (short) {
                    for (i in 0 until 9) {
                        val q = progress(e, i * 35f, 750f)
                        if (q > 0f) rect(canvas, 415f, 460f, 415f + 86f, 460f + 130f, withAlpha(0xFF28c4ff.toInt(), q))
                    }
                } else {
                    for (i in 0 until 32) {
                        val c = i % 8
                        val r = i / 8
                        val q = progress(e, (c + r) * 55f, 550f)
                        if (q > 0f) rect(canvas, (c * 116f - 4f), (r * 104f - 4f), (c * 116f - 4f) + 122f, (r * 104f - 4f) + 110f, withAlpha(0xFF28c4ff.toInt(), q))
                    }
                }
            }
            "b2" -> {
                if (short) {
                    for (i in 0 until 28) {
                        val h = 60f + (i * 67 % 260)
                        val q = progress(e, i * 11f, 750f)
                        if (q > 0f) rect(canvas, ((i * 33) % 915).toFloat(), 412f - h, ((i * 33) % 915).toFloat() + 30f, 412f, withAlpha(0xFF3df0ff.toInt(), q))
                    }
                } else {
                    circle(canvas, 457.5f, 206f, 550f, 0xFF050a24.toInt())
                }
            }
            else -> {
                if (short) {
                    for (i in 0 until 5) {
                        val q = progress(e, i * 110f, 650f)
                        if (q > 0f) circle(canvas, 457f - 60f, 206f - 60f, 120f, withAlpha(0xFF4db8ff.toInt(), q))
                    }
                } else {
                    for (i in 0 until 4) {
                        val q = progress(e, i * 130f, 550f)
                        if (q > 0f) rect(canvas, -93f, -344f, -93f + 1100f, -344f + 1100f, withAlpha(0xFF1668d0.toInt(), q))
                    }
                }
            }
        }
        val titleIn = progress(e, 850f, 350f)
        if (titleIn > 0f) {
            drawCineTitle(canvas, cine.title.uppercase(), accent, Color.WHITE, titleIn, 3f - 2f * titleIn, glowAccent = true)
        }
    }

    private fun drawCineMorph(canvas: Canvas, cine: HomeCine, e: Float) {
        when (cine.variant) {
            "" -> {
                for (i in 0 until 34) {
                    val q = progress(e, i * 14f, 1000f)
                    if (q > 0f) circle(canvas, ((i * 173) % 915).toFloat(), ((i * 97) % 412).toFloat(), 4.5f, withAlpha(0xFFFFD9B0.toInt(), q))
                }
            }
            "neon" -> {
                for (i in 0 until 30) {
                    val q = progress(e, i * 20f, 700f)
                    if (q > 0f) rect(canvas, ((i * 167) % 915).toFloat(), ((i * 89) % 412).toFloat(), ((i * 167) % 915).toFloat() + 4f, ((i * 89) % 412).toFloat() + 4f, withAlpha(Color.WHITE, q))
                }
            }
            "indus" -> {
                for (i in 0 until 45) {
                    val t = 12f + (i % 4) * 4f
                    val y = (((i * 53) % 440) - 30).toFloat()
                    val q = progress(e, i * 14f, 900f + (i % 5) * 90f)
                    if (q > 0f) rect(canvas, -60f, y, -60f + t, y + t * .7f, withAlpha(0xFFFF9CBC.toInt(), q))
                }
            }
            "pop" -> {
                val texts = arrayOf("BAM !", "POW !", "WOW !")
                for (i in texts.indices) {
                    val q = progress(e, i * 110f, 800f)
                    if (q > 0f) text(canvas, texts[i], 457.5f, 206f, 46f, fonts.black, 0xFF101116.toInt(), Paint.Align.CENTER)
                }
            }
            "gold" -> {
                for (i in 0 until 4) {
                    val q = progress(e, i * 110f, 800f)
                    if (q > 0f) circle(canvas, 357f, 106f, 100f, withAlpha(0xFFFFC21C.toInt(), q))
                }
            }
            "trou" -> {
                for (i in 0 until 6) {
                    val q = progress(e, i * 80f, 700f)
                    if (q > 0f) circle(canvas, 0f, 0f, 500f, withAlpha(0xFFFF9A4D.toInt(), q))
                }
            }
            "abysse" -> {
                for (i in 0 until 5) {
                    val q = progress(e, i * 150f, 900f)
                    if (q > 0f) circle(canvas, ((i * 131) % 915).toFloat(), (((i * 131) % 915) % 412).toFloat(), 60f, withAlpha(0xFF38F5C9.toInt(), q))
                }
            }
            "lune" -> {
                val q = progress(e, 0f, 650f)
                if (q > 0f) circle(canvas, 457.5f, 206f, 250f, withAlpha(0xFFFF7A7A.toInt(), q))
            }
            "grille" -> {
                val q = progress(e, 0f, 700f)
                if (q > 0f) rect(canvas, 0f, 0f, 6f, 412f, withAlpha(Color.WHITE, q))
            }
            else -> {
                for (i in 0 until 5) {
                    val q = progress(e, i * 35f, 500f)
                    if (q > 0f) line(canvas, 0f, 0f, 915f * q, 412f * q, withAlpha(0xFF8fb4ff.toInt(), q), 2f)
                }
            }
        }
        val tq = progress(e, 320f, 900f)
        if (tq > 0f) {
            rect(canvas, 307f, 352f, 607f, 396f, withAlpha(0xFF0B0C11.toInt(), tq))
            if (tq > 0.5f) text(canvas, cine.title.uppercase(), 457.5f, 372f, 26f, fonts.black, Color.WHITE, Paint.Align.CENTER)
        }
    }
}
