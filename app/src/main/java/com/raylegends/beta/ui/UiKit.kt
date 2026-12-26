package com.raylegends.beta.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

private fun tint(color: Int, alpha: Int): Int =
    (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

private fun mix(from: Int, to: Int, amount: Float): Int {
    val t = amount.coerceIn(0f, 1f)
    fun channel(shift: Int): Int {
        val a = (from shr shift) and 0xFF
        val b = (to shr shift) and 0xFF
        return (a + (b - a) * t).toInt().coerceIn(0, 255)
    }
    return Color.argb(channel(24), channel(16), channel(8), channel(0))
}

/** Fabriques de vues communes : textes, cartes, séparateurs, pastilles. */
object UiKit {

    fun text(
        context: Context,
        ui: Ui,
        value: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        letterSpacing: Float = 0f,
    ): TextView = TextView(context).apply {
        text = value
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, ui.sp(sizeSp))
        typeface = Typeface.create(
            if (bold) "sans-serif-medium" else "sans-serif",
            if (bold) Typeface.BOLD else Typeface.NORMAL,
        )
        this.letterSpacing = letterSpacing
        includeFontPadding = false
    }

    fun card(context: Context, ui: Ui, paddingDp: Float = 20f): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(paddingDp), ui.dp(paddingDp), ui.dp(paddingDp), ui.dp(paddingDp))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ui.dp(26f).toFloat()
                gradientType = GradientDrawable.LINEAR_GRADIENT
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(Palette.CardFillTop, Palette.CardFillBottom)
                setStroke(ui.rawDp(1f).coerceAtLeast(1), Palette.CardStrokeStrong)
            }
            elevation = ui.rawDp(14f).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Palette.ForestDeep
                outlineSpotShadowColor = 0xFF000000.toInt()
            }
        }

    /**
     * Carte translucide et interactive : utilisée pour les lignes d'options.
     * Le contenu reste dessiné par Android, seule la surface change.
     */
    fun glassRow(context: Context, ui: Ui, paddingDp: Float = 12f): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(paddingDp), ui.dp(paddingDp), ui.dp(paddingDp), ui.dp(paddingDp))
            val radius = ui.dp(18f).toFloat()
            val content = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                gradientType = GradientDrawable.LINEAR_GRADIENT
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(0x26FFFFFF, 0x08FFFFFF)
                setStroke(ui.rawDp(1f).coerceAtLeast(1), 0x24A7F3D0)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(0xFFFFFFFF.toInt())
            }
            background = RippleDrawable(
                ColorStateList.valueOf(0x33A7F3D0),
                content,
                mask,
            )
            isClickable = true
            isFocusable = true
        }

    fun iconBadge(
        context: Context,
        ui: Ui,
        glyph: Glyph,
        accent: Int,
        sizeDp: Float = 30f,
    ): FrameLayout {
        val size = ui.dp(sizeDp)
        return FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(tint(accent, 0x24))
                setStroke(ui.rawDp(1f).coerceAtLeast(1), tint(accent, 0x66))
            }
            addView(
                GlyphView(context, glyph, accent),
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ).apply { setMargins(ui.dp(sizeDp * 0.24f), ui.dp(sizeDp * 0.24f), ui.dp(sizeDp * 0.24f), ui.dp(sizeDp * 0.24f)) },
            )
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
    }

    /** En-tête de section : pastille d'icône, libellé en petites capitales et filet. */
    fun sectionHeader(
        context: Context,
        ui: Ui,
        label: String,
        glyph: Glyph,
        accent: Int = Palette.Gold,
    ): LinearLayout = row(context).apply {
        addView(
            iconBadge(context, ui, glyph, accent, 24f),
            LinearLayout.LayoutParams(ui.dp(24f), ui.dp(24f)),
        )
        addView(
            text(context, ui, label, 9f, Palette.Gold, bold = true, letterSpacing = 0.30f).apply {
                setShadowLayer(
                    ui.rawDp(6f).toFloat(),
                    0f,
                    ui.rawDp(1.5f).toFloat(),
                    0xE602100E.toInt(),
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = ui.dp(8f) },
        )
        addView(
            View(context).apply { setBackgroundColor(0x26A7F3D0) },
            LinearLayout.LayoutParams(
                0,
                ui.rawDp(1f).coerceAtLeast(1),
                1f,
            ).apply { marginStart = ui.dp(10f) },
        )
    }

    fun divider(context: Context, ui: Ui, marginDp: Float = 12f): View = View(context).apply {
        setBackgroundColor(0x1FA7F3D0)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            ui.rawDp(1f).coerceAtLeast(1),
        ).apply {
            topMargin = ui.dp(marginDp)
            bottomMargin = ui.dp(marginDp)
        }
    }

    fun spacer(context: Context, ui: Ui, heightDp: Float): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            ui.dp(heightDp),
        )
    }

    fun row(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun keyValue(context: Context, ui: Ui, key: String, value: String): LinearLayout =
        row(context).apply {
            addView(
                text(context, ui, key, 12f, Palette.TextSecondary),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                text(context, ui, value, 12f, Palette.TextPrimary, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.END
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = ui.dp(12f) },
            )
        }

    fun pill(context: Context, ui: Ui, label: String, fill: Int, textColor: Int): TextView =
        text(context, ui, label, 9f, textColor, bold = true, letterSpacing = 0.18f).apply {
            setPadding(ui.dp(10f), ui.dp(4f), ui.dp(10f), ui.dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = ui.rawDp(20f).toFloat()
                setColor(fill)
                setStroke(ui.rawDp(1f).coerceAtLeast(1), tint(textColor, 0x33))
            }
        }

    fun statusRow(context: Context, ui: Ui, label: String, color: Int): LinearLayout =
        row(context).apply {
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(ui.rawDp(1f).coerceAtLeast(1), tint(color, 0x88))
                }
            }
            addView(dot, LinearLayout.LayoutParams(ui.rawDp(8f), ui.rawDp(8f)))
            addView(
                text(context, ui, label, 12f, Palette.TextSecondary).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = ui.dp(9f) }
                },
            )
        }

    /**
     * Ligne de progression compacte : pastille d'icône teintée + intitulé + état réel.
     * Utilisée par le panneau « État du projet » pour rester lisible sur petit écran.
     */
    fun statusItem(
        context: Context,
        ui: Ui,
        glyph: Glyph,
        accent: Int,
        title: String,
        value: String,
    ): LinearLayout = row(context).apply {
        setPadding(0, ui.dp(3f), 0, ui.dp(3f))

        val badge = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(tint(accent, 0x26))
                setStroke(ui.rawDp(1f).coerceAtLeast(1), tint(accent, 0x66))
            }
        }
        badge.addView(
            GlyphView(context, glyph, accent),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ).apply { setMargins(ui.dp(4f), ui.dp(4f), ui.dp(4f), ui.dp(4f)) },
        )
        addView(
            badge,
            LinearLayout.LayoutParams(ui.dp(20f), ui.dp(20f)),
        )

        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(
            text(context, ui, title, 9.5f, Palette.TextPrimary, bold = true),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        texts.addView(
            text(context, ui, value, 8.5f, Palette.TextSecondary).apply {
                maxLines = 2
                setLineSpacing(0f, 1.05f)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(1f) },
        )
        addView(
            texts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(8f)
            },
        )
    }
}

/**
 * Micro-mouvement doux et réversible pour le logo et l'emblème : léger flottement
 * vertical et rotation infime. L'animateur est libéré dès que la vue est détachée.
 */
object MicroMotion {
    private val running = WeakHashMap<View, ValueAnimator>()

    fun float(
        view: View,
        ui: Ui,
        animations: Boolean,
        amplitudeDp: Float = 2.2f,
        periodMs: Long = 7_200L,
        rotationDegrees: Float = 0.55f,
    ) {
        running.remove(view)?.cancel()
        view.translationY = 0f
        view.rotation = 0f
        if (!animations || !ValueAnimator.areAnimatorsEnabled()) return

        val amplitude = ui.rawDp(amplitudeDp).toFloat()
        val animator = ValueAnimator.ofFloat(-1f, 1f).apply {
            duration = periodMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val value = it.animatedValue as Float
                view.translationY = value * amplitude
                view.rotation = value * rotationDegrees
            }
            start()
        }
        running[view] = animator
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit

            override fun onViewDetachedFromWindow(v: View) {
                running.remove(v)?.cancel()
                v.translationY = 0f
                v.rotation = 0f
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }
}

/** Icône vectorielle autonome, utile hors bouton. */
@SuppressLint("ViewConstructor")
class GlyphView(
    context: Context,
    private val glyph: Glyph,
    private val color: Int,
) : View(context) {
    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat() * 0.82f
        if (size <= 0f) return
        Glyphs.draw(canvas, glyph, width / 2f, height / 2f, size, color)
    }
}

/**
 * Interrupteur dessiné à la main : piste teintée, curseur doré et coche animée.
 * Il remplace le `Switch` système pour rester cohérent avec le reste du menu.
 */
class ToggleSwitchView(context: Context) : View(context) {

    private val ui = Ui(context)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val track = RectF()
    private var offShader: Shader? = null
    private var onShader: Shader? = null
    private var progress = 0f
    private var animator: ValueAnimator? = null

    var animationsEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                animator?.cancel()
                animator = null
                progress = if (isChecked) 1f else 0f
                invalidate()
            }
        }

    var isChecked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            animateTo(if (value) 1f else 0f)
            invalidate()
        }

    private var changeListener: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        minimumWidth = ui.rawDp(52f)
        minimumHeight = ui.rawDp(32f)
        setOnClickListener { toggle() }
    }

    fun setOnCheckedChangeListener(listener: (Boolean) -> Unit) {
        changeListener = listener
    }

    fun toggle() {
        isChecked = !isChecked
        changeListener?.invoke(isChecked)
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        offShader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(0xFF173B35.toInt(), 0xFF0A2420.toInt()),
            null,
            Shader.TileMode.CLAMP,
        )
        onShader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(
                Palette.TurquoiseDeep,
                Palette.Turquoise,
                Palette.LeafLight,
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val inset = h * 0.08f
        track.set(inset, inset, w - inset, h - inset)
        val radius = track.height() / 2f

        trackPaint.shader = offShader
        trackPaint.alpha = 255
        canvas.drawRoundRect(track, radius, radius, trackPaint)

        if (progress > 0f) {
            trackPaint.shader = onShader
            trackPaint.alpha = (progress * 255f).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(track, radius, radius, trackPaint)
            glowPaint.color = tint(Palette.Turquoise, (progress * 0x66).toInt())
            glowPaint.strokeWidth = ui.rawDp(1.4f).toFloat()
            canvas.drawRoundRect(track, radius, radius, glowPaint)
        }
        trackPaint.alpha = 255

        val thumbRadius = track.height() * 0.40f
        val padding = h * 0.07f
        val startX = track.left + thumbRadius + padding
        val endX = track.right - thumbRadius - padding
        val cx = startX + (endX - startX) * progress
        val cy = track.centerY()

        thumbPaint.color = 0x33000000
        canvas.drawCircle(cx, cy + ui.rawDp(0.8f), thumbRadius, thumbPaint)
        thumbPaint.color = mix(0xFFE8F4EF.toInt(), Palette.GoldLight, progress)
        canvas.drawCircle(cx, cy, thumbRadius, thumbPaint)
        thumbPaint.color = 0x66FFFFFF
        canvas.drawCircle(
            cx - thumbRadius * 0.24f,
            cy - thumbRadius * 0.28f,
            thumbRadius * 0.32f,
            thumbPaint,
        )

        if (progress > 0.55f) {
            val alpha = ((progress - 0.55f) / 0.45f * 255f).toInt().coerceIn(0, 255)
            checkPaint.color = tint(Palette.TextOnGold, alpha)
            checkPaint.strokeWidth = ui.rawDp(1.6f).toFloat()
            val s = thumbRadius * 0.55f
            canvas.drawLine(cx - s * 0.8f, cy, cx - s * 0.15f, cy + s * 0.6f, checkPaint)
            canvas.drawLine(cx - s * 0.15f, cy + s * 0.6f, cx + s * 0.9f, cy - s * 0.7f, checkPaint)
        }

        if (isPressed) {
            trackPaint.shader = null
            trackPaint.color = 0x1AFFFFFF
            canvas.drawRoundRect(track, radius, radius, trackPaint)
        }
    }

    @Suppress("DEPRECATION")
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"
        info.isCheckable = true
        info.isChecked = isChecked
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        if (!animationsEnabled || !ValueAnimator.areAnimatorsEnabled()) {
            progress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 240L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
}

/** Pastille d'état avec pulsation douce et anneau diffus, désactivable. */
class PulseDotView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.Success }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Palette.Success
    }
    private var animator: ValueAnimator? = null
    private var pulse = 0f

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

    override fun onDraw(canvas: Canvas) {
        val radius = minOf(width, height) / 2f * 0.66f
        val cx = width / 2f
        val cy = height / 2f
        val breathe = 0.62f + 0.38f * sin(pulse * PI).toFloat()

        ringPaint.alpha = ((1f - pulse) * 90f).toInt().coerceIn(0, 255)
        ringPaint.strokeWidth = max(1f, radius * 0.34f)
        canvas.drawCircle(cx, cy, radius * (1f + pulse * 1.15f), ringPaint)

        paint.alpha = (breathe * 255f).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !animationsEnabled) return
        if (!ValueAnimator.areAnimatorsEnabled()) {
            pulse = 0.35f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1_700L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener {
                pulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
        pulse = 0f
        invalidate()
    }
}
