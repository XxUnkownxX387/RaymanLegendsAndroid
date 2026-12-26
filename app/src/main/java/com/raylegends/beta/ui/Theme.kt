package com.raylegends.beta.ui

import android.content.Context
import kotlin.math.roundToInt

/**
 * Palette originale du menu d'accueil.
 *
 * Mission G : la base violette laisse place à une palette de clairière fantastique
 * (verts lumineux, turquoise, or des Lums) avec quelques accents chauds. Les anciennes
 * couleurs restent définies comme accents ou valeurs de compatibilité, mais elles ne
 * dominent plus la composition.
 *
 * Aucune ressource graphique externe n'est utilisée : toutes les couleurs sont définies
 * ici et dessinées à la main par les vues du package `ui`.
 */
object Palette {
    // Ciel et fond de la Clairière des Songes.
    val BackgroundTop = 0xFF071C26.toInt()
    val BackgroundMid = 0xFF0A2E2E.toInt()
    val BackgroundBottom = 0xFF041413.toInt()

    // Ancienne base violette, conservée comme accent et valeur de compatibilité.
    val NightViolet = 0xFF1B1038.toInt()

    val Violet = 0xFF8B5CF6.toInt()
    val VioletSoft = 0xFFA78BFA.toInt()
    val VioletDeep = 0xFF4C1D95.toInt()
    val Blue = 0xFF38BDF8.toInt()
    val BlueDeep = 0xFF0369A1.toInt()
    val Gold = 0xFFFFC53D.toInt()
    val GoldLight = 0xFFFFE29A.toInt()
    val GoldDeep = 0xFFF59E0B.toInt()

    // Palette « Clairière des Songes » : verts lumineux, turquoise, touches chaudes.
    val CanopyDeep = 0xFF052E2B.toInt()
    val ForestDeep = 0xFF064E3B.toInt()
    val LeafGreen = 0xFF34D399.toInt()
    val LeafLight = 0xFFA7F3D0.toInt()
    val Turquoise = 0xFF2DD4BF.toInt()
    val TurquoiseDeep = 0xFF0F766E.toInt()
    val Lagoon = 0xFF22D3EE.toInt()
    val WarmCoral = 0xFFFB7185.toInt()
    val Bark = 0xFF6B4226.toInt()

    val TextPrimary = 0xFFF7FFFB.toInt()
    val TextSecondary = 0xFFCBE8DF.toInt()
    val TextMuted = 0xFF9CBDB4.toInt()
    val TextOnGold = 0xFF13211C.toInt()

    val CardFill = 0xCC0B2624.toInt()
    val CardFillTop = 0xE60A2F2B.toInt()
    val CardFillBottom = 0xD0051C1B.toInt()
    val CardStroke = 0x33FFFFFF
    val CardStrokeStrong = 0x40B9F6E4.toInt()
    val BarFill = 0xB3051F1E.toInt()
    val BarStroke = 0x33A7F3D0
    val Success = 0xFF4ADE80.toInt()
    val Danger = 0xFFFF7A88.toInt()

    val GoldGlow = 0x66FFC53D
    val VioletGlow = 0x558B5CF6
    val BlueGlow = 0x4438BDF8
}

/**
 * Conversions dimensionnelles adaptatives.
 *
 * L'échelle combine la largeur et la hauteur de l'écran : un téléphone en paysage
 * (environ 800 × 360 dp) reste compact, une tablette (1280 × 800 dp) agrandit les
 * éléments sans casser la mise en page. Les tailles tactiles ont en plus un plancher
 * en dp réels (voir `rawDp`).
 */
class Ui(context: Context) {
    private val metrics = context.resources.displayMetrics

    val density: Float = metrics.density
    val widthPx: Int = metrics.widthPixels
    val heightPx: Int = metrics.heightPixels
    val widthDp: Float = widthPx / density
    val heightDp: Float = heightPx / density

    val scale: Float = minOf(widthDp / 880f, heightDp / 440f).coerceIn(0.90f, 1.45f)

    fun dp(value: Float): Int = (value * density * scale).roundToInt()
    fun dp(value: Int): Int = dp(value.toFloat())

    /** Dimension en dp indépendante de l'échelle (plancher tactile). */
    fun rawDp(value: Float): Int = (value * density).roundToInt()
    fun rawDp(value: Int): Int = rawDp(value.toFloat())

    /** Taille de texte en sp, éventuellement réduite/agrandie par l'échelle de mise en page. */
    fun sp(value: Float): Float = value * scale

    /** Largeur adaptative : fraction de l'écran, plafonnée en dp de design. */
    fun adaptiveWidth(fraction: Float, maxDp: Float, insetDp: Float = 0f): Int {
        val available = (widthDp - insetDp).coerceAtLeast(240f)
        return minOf(available * fraction, maxDp).times(density).times(scale).roundToInt()
    }
}
