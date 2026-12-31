package com.raylegends.beta.ui.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** Réglages du personnage, repris tels quels du JSON `fx` de la maquette. */
data class HeroFx(
    val size: Float = 100f,
    val width: Float = 100f,
    val height: Float = 100f,
    val x: Float = 0f,
    val y: Float = 0f,
    val rotation: Float = -12f,
    val perspectiveY: Float = 0f,
    val skew: Float = 0f,
    val perspectiveX: Float = 0f,
    val opacity: Float = 100f,
    val glow: Float = 3f,
    val shadow: Float = 18f,
    val brightness: Float = 100f,
    val saturation: Float = 100f,
    val hue: Float = 0f,
    val blur: Float = 0f,
    val mirror: Boolean = false,
    val frame: Boolean = true,
)

/** Images personnelles de l'utilisateur, décodées hors du fil principal et bornées. */
class LauncherMedia(
    val backgrounds: List<Bitmap>,
    val backgroundsBlurred: List<Bitmap>,
    val hero: Bitmap?,
    val heroBlur: Bitmap?,
    val heroShadow: Bitmap?,
    val fx: HeroFx,
) {
    companion object {
        val Empty = LauncherMedia(emptyList(), emptyList(), null, null, null, HeroFx())
    }
}

object LauncherMediaLoader {
    fun load(store: LauncherStore): LauncherMedia {
        val backgrounds = parseStringArray(store.picsJson)
            .take(6)
            .mapNotNull { decodeBounded(it, 1280) }
        val hero = decodeBounded(store.heroData, 900)
        val fx = parseFx(store.fxJson)
        return LauncherMedia(
            backgrounds = backgrounds,
            backgroundsBlurred = backgrounds.map(::makeBlurThumb),
            hero = hero,
            heroBlur = hero?.let(::makeBlurThumb),
            heroShadow = hero?.let(::makeShadowThumb),
            fx = fx,
        )
    }

    private fun parseStringArray(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val value = array.optString(index, "")
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseFx(raw: String): HeroFx {
        if (raw.isBlank()) return HeroFx()
        return runCatching {
            val json = JSONObject(raw)
            val defaults = HeroFx()
            fun number(key: String, fallback: Float): Float =
                if (json.has(key)) json.optDouble(key, fallback.toDouble()).toFloat() else fallback
            HeroFx(
                size = number("s", defaults.size),
                width = number("w", defaults.width),
                height = number("h", defaults.height),
                x = number("x", defaults.x),
                y = number("y", defaults.y),
                rotation = number("r", defaults.rotation),
                perspectiveY = number("ry", defaults.perspectiveY),
                skew = number("k", defaults.skew),
                perspectiveX = number("rx", defaults.perspectiveX),
                opacity = number("o", defaults.opacity),
                glow = number("g", defaults.glow),
                shadow = number("sh", defaults.shadow),
                brightness = number("br", defaults.brightness),
                saturation = number("sa", defaults.saturation),
                hue = number("hu", defaults.hue),
                blur = number("bl", defaults.blur),
                mirror = json.optBoolean("m", defaults.mirror),
                frame = json.optBoolean("c", defaults.frame),
            )
        }.getOrDefault(HeroFx())
    }

    private fun decodeBounded(raw: String, maxDimension: Int): Bitmap? {
        if (raw.isBlank()) return null
        val payload = when {
            raw.startsWith("data:") -> raw.substringAfter(',', "")
            raw.startsWith("/9j/") || raw.startsWith("iVBOR") || raw.startsWith("UklGR") -> raw
            else -> return null
        }
        if (payload.isEmpty()) return null
        val bytes = runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / sample > maxDimension * 2) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }.getOrNull()
    }

    /** Une vignette minuscule étirée avec filtrage donne un flou doux sans allocation par image. */
    private fun makeBlurThumb(source: Bitmap): Bitmap {
        val width = 48
        val height = max(1, (source.height * width / max(1, source.width)).coerceAtLeast(1))
        return Bitmap.createScaledBitmap(source, width, height, true)
    }

    /** Silhouette noire basse résolution, étirée derrière le personnage pour son ombre portée. */
    private fun makeShadowThumb(source: Bitmap): Bitmap {
        val width = 40
        val height = max(1, source.height * width / max(1, source.width))
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
            alpha = (255 * 0.62f).toInt()
        }
        canvas.drawBitmap(source, null, android.graphics.Rect(0, 0, width, height), paint)
        return out
    }
}
