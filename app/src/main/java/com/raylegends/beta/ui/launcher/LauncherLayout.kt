package com.raylegends.beta.ui.launcher

import android.graphics.RectF
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

enum class LauncherAction { PLAY, GAL, SET, DIR, LOG, HERO, FULLSCREEN, LEGACY }

data class LauncherGeometry(
    val play: RectF,
    val gal: RectF,
    val set: RectF,
    val dir: RectF,
    val log: RectF,
) {
    fun tile(action: LauncherAction): RectF? = when (action) {
        LauncherAction.PLAY -> play
        LauncherAction.GAL -> gal
        LauncherAction.SET -> set
        LauncherAction.DIR -> dir
        LauncherAction.LOG -> log
        else -> null
    }
}

/** Marges de sécurité (encoche et barres système) dans l'unité demandée par l'appelant. */
data class LauncherInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

/** Transformation entre les coordonnées logiques 915×412 et l'écran. */
data class LauncherFraming(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
)

/**
 * Calcule le cadrage du lanceur :
 * - [cover] remplit tout l'écran (fond, aucune bande noire) ;
 * - [fit] tient dans la zone sûre (textes, boutons et scène hors encoche).
 */
object LauncherViewport {
    const val LOGICAL_W = 915f
    const val LOGICAL_H = 412f

    fun cover(width: Float, height: Float): LauncherFraming {
        if (width <= 0f || height <= 0f) return LauncherFraming(0f, 0f, 0f)
        val scale = max(width / LOGICAL_W, height / LOGICAL_H)
        return LauncherFraming(
            scale = scale,
            offsetX = (width - LOGICAL_W * scale) / 2f,
            offsetY = (height - LOGICAL_H * scale) / 2f,
        )
    }

    fun fit(width: Float, height: Float, insets: LauncherInsets): LauncherFraming {
        if (width <= 0f || height <= 0f) return LauncherFraming(0f, 0f, 0f)
        val safeW = max(1f, width - insets.left - insets.right)
        val safeH = max(1f, height - insets.top - insets.bottom)
        val scale = min(safeW / LOGICAL_W, safeH / LOGICAL_H)
        return LauncherFraming(
            scale = scale,
            offsetX = insets.left + (safeW - LOGICAL_W * scale) / 2f,
            offsetY = insets.top + (safeH - LOGICAL_H * scale) / 2f,
        )
    }

    fun toLogical(framing: LauncherFraming, x: Float, y: Float): Pair<Float, Float> {
        if (framing.scale <= 0f) return 0f to 0f
        return ((x - framing.offsetX) / framing.scale) to ((y - framing.offsetY) / framing.scale)
    }
}

/**
 * Coordonnées logiques 915×412 reprises de la maquette HTML pour les cinq tuiles.
 * Mis en cache : aucune allocation pendant le dessin ou les tests de collision.
 */
object LauncherLayout {
    private val cache = ConcurrentHashMap<String, LauncherGeometry>()

    fun geometry(style: LauncherStyle, theme: LauncherTheme): LauncherGeometry {
        val key = style.key + "|" + theme.id
        return cache.getOrPut(key) { build(style, theme.id) }
    }

    private fun build(style: LauncherStyle, themeId: String): LauncherGeometry {
        val tileW: Float
        val tileH: Float
        val play = RectF()
        val tiles = Array(4) { RectF() }
        when (style) {
            LauncherStyle.NORMAL -> {
                val left = 915f - 30f - 350f
                val top = 42f
                play.set(left, top, left + 350f, top + 104f)
                tileW = (350f - 10f) / 2f
                tileH = 88f
                val secondTop = top + 104f + 10f
                tiles[0].set(left, secondTop, left + tileW, secondTop + tileH)
                tiles[1].set(left + tileW + 10f, secondTop, left + 350f, secondTop + tileH)
                val thirdTop = secondTop + tileH + 10f
                tiles[2].set(left, thirdTop, left + tileW, thirdTop + tileH)
                tiles[3].set(left + tileW + 10f, thirdTop, left + 350f, thirdTop + tileH)
            }
            LauncherStyle.GACHA -> {
                tileW = 236f
                tileH = 52f
                play.set(915f - 28f - 300f, 412f - 26f - 80f, 915f - 28f, 412f - 26f)
                tiles[0].set(96f, 118f, 96f + 236f * .86f, 118f + 52f * .86f)
                tiles[1].set(72f, 174f, 72f + 236f * .93f, 174f + 52f * .93f)
                tiles[2].set(48f, 234f, 48f + 238f, 234f + 52f)
                tiles[3].set(24f, 298f, 24f + 236f * 1.08f, 298f + 52f * 1.08f)
            }
            LauncherStyle.VERT -> {
                tileW = 238f
                tileH = 52f
                play.set(915f - 24f - 320f, 412f - 18f - 84f, 915f - 24f, 412f - 18f)
                tiles[0].set(915f - 66f - 238f * .88f, 66f, 915f - 66f, 66f + 52f * .88f)
                tiles[1].set(915f - 52f - 238f * .94f, 123f, 915f - 52f, 123f + 52f * .94f)
                tiles[2].set(915f - 38f - 238f, 183f, 915f - 38f, 183f + 52f)
                tiles[3].set(915f - 24f - 238f * 1.07f, 248f, 915f - 24f, 248f + 52f * 1.07f)
            }
            LauncherStyle.BLEU -> when (themeId) {
                "b1" -> {
                    tileW = 86f
                    tileH = 156f
                    play.set(915f - 24f - 300f, 412f - 16f - 74f, 915f - 24f, 412f - 16f)
                    tiles[0].set(538f, 144f, 538f + 86f, 144f + 156f)
                    tiles[1].set(629f, 128f, 629f + 86f, 128f + 156f)
                    tiles[2].set(720f, 128f, 720f + 86f, 128f + 156f)
                    tiles[3].set(811f, 144f, 811f + 86f, 144f + 156f)
                }
                "b2" -> {
                    tileW = 252f
                    tileH = 58f
                    play.set(915f - 22f - 270f, 412f - 14f - 66f, 915f - 22f, 412f - 14f)
                    tiles[0].set(640f, 66f, 892f, 124f)
                    tiles[1].set(620f, 132f, 872f, 190f)
                    tiles[2].set(620f, 198f, 872f, 256f)
                    tiles[3].set(640f, 264f, 892f, 322f)
                }
                else -> {
                    tileW = 190f
                    tileH = 52f
                    play.set(915f - 14f - 158f, 412f - 127f - 158f, 915f - 14f, 412f - 127f)
                    tiles[0].set(533f, 33f, 723f, 85f)
                    tiles[1].set(490f, 128f, 680f, 180f)
                    tiles[2].set(490f, 232f, 680f, 284f)
                    tiles[3].set(533f, 327f, 723f, 379f)
                }
            }
        }
        return LauncherGeometry(play, tiles[0], tiles[1], tiles[2], tiles[3])
    }
}
