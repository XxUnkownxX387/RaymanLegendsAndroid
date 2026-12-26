package com.raylegends.beta.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import com.raylegends.beta.R
import kotlin.math.roundToInt

/**
 * Chargement des trois illustrations fournies pour le menu (Mission K).
 *
 * - `home_backdrop` : fond panoramique, opaque.
 * - `logo_rayman_legends` : logo détouré, alpha conservé.
 * - `emblem_medallion` : emblème détouré, alpha conservé.
 *
 * Aucun autre asset n'est embarqué et aucune de ces images n'est redessinée :
 * elles sont uniquement décodées puis affichées. Le décodage utilise
 * [BitmapFactory] avec `inSampleSize`, sans dépendance AndroidX ni loader externe.
 */
object Artwork {

    val Backdrop = R.drawable.home_backdrop
    val Logo = R.drawable.logo_rayman_legends
    val Emblem = R.drawable.emblem_medallion

    // Dimensions des fichiers sources : elles servent uniquement à calculer des ratios.
    private const val BACKDROP_WIDTH = 1672
    private const val BACKDROP_HEIGHT = 941
    private const val LOGO_WIDTH = 2095
    private const val LOGO_HEIGHT = 751
    private const val EMBLEM_WIDTH = 1273
    private const val EMBLEM_HEIGHT = 1236

    const val BackdropAspect = BACKDROP_WIDTH.toFloat() / BACKDROP_HEIGHT
    const val LogoAspect = LOGO_WIDTH.toFloat() / LOGO_HEIGHT
    const val EmblemAspect = EMBLEM_WIDTH.toFloat() / EMBLEM_HEIGHT

    private val cache = HashMap<Int, Bitmap>()

    /** Hauteur proportionnelle à une largeur donnée : aucune déformation. */
    fun heightForWidth(width: Int, aspect: Float): Int =
        (width / aspect).roundToInt().coerceAtLeast(1)

    /** Largeur proportionnelle à une hauteur donnée : aucune déformation. */
    fun widthForHeight(height: Int, aspect: Float): Int =
        (height * aspect).roundToInt().coerceAtLeast(1)

    /**
     * Décode et met en cache le logo ou l'emblème.
     *
     * Le cache conserve l'alpha en ARGB_8888. `reqWidth` limite la résolution
     * décodée sans jamais changer le ratio de l'image.
     */
    @Synchronized
    fun bitmap(context: Context, resId: Int, reqWidth: Int = 0): Bitmap? {
        cache[resId]?.let { if (!it.isRecycled) return it }
        val decoded = decode(context.applicationContext, resId, reqWidth, opaque = false)
            ?: return null
        cache[resId] = decoded
        return decoded
    }

    /** Décode le fond opaque en RGB_565 pour limiter la mémoire. */
    fun decodeBackdrop(context: Context, targetWidth: Int): Bitmap? =
        decode(context.applicationContext, Backdrop, targetWidth, opaque = true)

    /**
     * Charge une image dans une [ImageView] hors du thread principal.
     * L'image est décodée une fois puis réutilisée via le cache.
     */
    fun loadInto(
        view: ImageView,
        context: Context,
        resId: Int,
        reqWidth: Int,
        animations: Boolean,
    ) {
        view.setImageDrawable(null)
        view.alpha = if (animations) 0f else 1f
        Thread {
            val decoded = bitmap(context.applicationContext, resId, reqWidth)
            view.post {
                if (decoded == null || decoded.isRecycled) return@post
                view.setImageBitmap(decoded)
                if (animations) {
                    view.animate().alpha(1f).setDuration(220L).start()
                } else {
                    view.alpha = 1f
                }
            }
        }.apply {
            name = "artwork-load"
            isDaemon = true
        }.start()
    }

    private fun decode(
        context: Context,
        resId: Int,
        reqWidth: Int,
        opaque: Boolean,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, resId, bounds)
        val sourceWidth = bounds.outWidth
        if (sourceWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        if (reqWidth > 0) {
            while (sourceWidth / (sampleSize * 2) >= reqWidth) {
                sampleSize *= 2
            }
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inScaled = false
            inPreferredConfig = if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeResource(context.resources, resId, options)
            ?.takeIf { !it.isRecycled }
    }
}
