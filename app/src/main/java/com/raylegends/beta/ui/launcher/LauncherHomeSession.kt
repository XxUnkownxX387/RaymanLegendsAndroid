package com.raylegends.beta.ui.launcher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Actions réelles exposées par l'activité au lanceur natif. */
interface LauncherHomeActions {
    fun onPlay()
    fun onOpenPage(page: String)
    fun onOpenLegacy()
    fun isFullscreen(): Boolean
    fun setFullscreen(on: Boolean)
}

data class HomeLook(
    val style: LauncherStyle,
    val themeIndex: Int,
    val theme: LauncherTheme,
)

enum class CineKind { GACHA, BASED, THEMED_G, WORLD, WORLD_SHORT, MORPH }

data class HomeCine(
    val kind: CineKind,
    val variant: String,
    val title: String,
    val accent: Int,
    val startNs: Long,
    val swapAtMs: Long,
    val endMs: Long,
    val arrows: Boolean,
    val back: Boolean,
    val target: HomeLook,
)

/**
 * État et machine à gestes de l'accueil natif. Les valeurs lues par le dessin
 * sont des états Compose modifiés uniquement hors de la phase de dessin, afin
 * d'éviter toute recomposition pendant les animations.
 */
class LauncherHomeSession(
    context: Context,
    private val store: LauncherStore,
    private val actions: LauncherHomeActions,
    versionName: String,
    versionLine: String,
) {
    val versionName: String = versionName
    val versionLine: String = versionLine
    val newsText: String =
        "Nouveau : thèmes et musique dans les réglages ◆ Ajoutez votre personnage dans la Galerie ◆ Version $versionName prête à jouer"
    val appContext: Context = context.applicationContext

    private fun readLook(): HomeLook {
        val style = store.activeStyle()
        val index = store.themeIndex(style)
        return HomeLook(style, index, LauncherThemes.pick(style, index))
    }

    var look by mutableStateOf(readLook())
        private set

    var animationsEnabled by mutableStateOf(true)
        private set

    var paused by mutableStateOf(false)
        private set

    val launcherStore: LauncherStore get() = store

    var nowNs by mutableLongStateOf(System.nanoTime())
        private set

    private val sessionStartNs = System.nanoTime()
    private var bootStartNs = sessionStartNs
    private var introStartNs = sessionStartNs + INTRO_DELAY_MS * 1_000_000L
    var bootDone by mutableStateOf(false)
        private set

    var clockText by mutableStateOf("")
        private set
    var greeting by mutableStateOf("")
        private set
    private var clockHour = -1
    private var clockMinute = -1

    var media by mutableStateOf(LauncherMedia.Empty)
        private set
    var mediaGeneration by mutableIntStateOf(0)
        private set

    var fullscreen by mutableStateOf(actions.isFullscreen())
        private set

    var pressedTile by mutableStateOf<String?>(null)
        private set
    var pressedStartNs by mutableLongStateOf(0L)
        private set

    var sayText by mutableStateOf<String?>(null)
        private set
    var sayStartNs by mutableLongStateOf(0L)
        private set
    var sayUntilNs by mutableLongStateOf(0L)
        private set
    var heroBounceStartNs by mutableLongStateOf(0L)
        private set

    var sparkX by mutableFloatStateOf(-1000f)
        private set
    var sparkY by mutableFloatStateOf(-1000f)
        private set
    var sparkStartNs by mutableLongStateOf(0L)
        private set

    var px by mutableFloatStateOf(0f)
        private set
    var py by mutableFloatStateOf(0f)
        private set
    private var targetPx = 0f
    private var targetPy = 0f
    private var lastPointerNs = 0L

    var cine by mutableStateOf<HomeCine?>(null)
        private set
    private var cineSwapped = false

    private var initialized = false
    private var bootSkipped = false
    private var downX = 0f
    private var downY = 0f
    private var downWasBoot = false
    private var downNs = 0L
    private var lastPointerX = 0f
    private var lastPointerY = 0f

    private var gestureSeq = ArrayList<String>(4)
    private var lastGestureNs = 0L
    private var armedStep = 0
    private var armedUntil = 0L
    private var sayIndex = 0

    init {
        updateClock(System.currentTimeMillis())
    }

    fun setPausedValue(value: Boolean) {
        paused = value
        if (!value) nowNs = System.nanoTime()
    }

    fun setAnimationsEnabledValue(enabled: Boolean) {
        if (animationsEnabled == enabled) return
        animationsEnabled = enabled
        val now = System.nanoTime()
        nowNs = now
        if (!enabled) {
            bootDone = true
            bootSkipped = true
            val currentCine = cine
            if (currentCine != null) {
                applyLook(currentCine.target)
                cine = null
                cineSwapped = false
            }
            pressedTile = null
            sineLock(now)
        } else if (!initialized) {
            // Rien à rejouer : le boot a déjà été passé.
        }
    }

    private fun sineLock(now: Long) {
        targetPx = 0f
        targetPy = 0f
        lastPointerNs = now
    }

    fun refreshFromStore(animations: Boolean) {
        setAnimationsEnabledValue(animations)
        val now = System.nanoTime()
        nowNs = now
        val fresh = readLook()
        if (fresh != look) {
            if (!initialized || bootShowing(now) || cine != null) {
                if (cine == null) applyLook(fresh, persist = false)
            } else {
                val old = look
                val target = fresh
                when {
                    target.style.isWorld && target.style == old.style -> startCine(
                        kind = CineKind.WORLD_SHORT,
                        variant = target.theme.id,
                        title = target.theme.name,
                        accent = target.theme.accent,
                        now = now,
                        swapAtMs = 300L,
                        endMs = 1100L,
                        arrows = false,
                        back = false,
                        target = target,
                    )
                    target.style.isWorld && target.style != old.style -> startCine(
                        kind = CineKind.WORLD,
                        variant = target.theme.id,
                        title = target.theme.name,
                        accent = target.theme.accent,
                        now = now,
                        swapAtMs = 1500L,
                        endMs = 2600L,
                        arrows = false,
                        back = false,
                        target = target,
                    )
                    else -> {
                        val variant = when {
                            target.style == LauncherStyle.GACHA && target.theme.id.isEmpty() -> "gold"
                            else -> target.theme.id
                        }
                        startCine(
                            kind = CineKind.MORPH,
                            variant = variant,
                            title = target.theme.name,
                            accent = target.theme.accent,
                            now = now,
                            swapAtMs = 350L,
                            endMs = 1300L,
                            arrows = false,
                            back = false,
                            target = target,
                        )
                    }
                }
            }
        }
        initialized = true
        reloadMedia()
    }

    fun markInitialized() {
        initialized = true
        reloadMedia()
    }

    fun reloadMedia() {
        mediaGeneration += 1
    }

    fun onMediaLoaded(loaded: LauncherMedia) {
        media = loaded
    }

    private fun updateClock(millis: Long) {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        if (hour != clockHour) {
            clockHour = hour
            greeting = when {
                hour < 5 -> "Encore debout ?, prêt à jouer"
                hour < 18 -> "Bonjour, prêt à jouer"
                else -> "Bonsoir, prêt à jouer"
            }
        }
        if (minute != clockMinute) {
            clockMinute = minute
            clockText = String.format(Locale.FRANCE, "%02d:%02d", hour, minute)
        }
    }

    fun bootShowing(now: Long = nowNs): Boolean =
        animationsEnabled && !bootDone && !bootSkipped && now - bootStartNs < BOOT_TOTAL_MS * 1_000_000L

    fun bootElapsedMs(now: Long = nowNs): Float =
        if (!animationsEnabled || bootSkipped) 10_000f
        else ((now - bootStartNs) / 1_000_000.0).toFloat()

    fun bootReady(now: Long = nowNs): Boolean = bootElapsedMs(now) >= 3_150f || !bootShowing(now)

    fun introElapsedMs(now: Long = nowNs): Float {
        if (!animationsEnabled) return 10_000f
        return ((now - introStartNs) / 1_000_000.0).toFloat()
    }

    fun elapsedMs(now: Long = nowNs): Float = ((now - sessionStartNs) / 1_000_000.0).toFloat()

    fun tick(now: Long) {
        nowNs = now
        updateClock(System.currentTimeMillis())
        if (animationsEnabled) {
            if (!bootSkipped && !bootDone && now - bootStartNs >= BOOT_TOTAL_MS * 1_000_000L) {
                bootDone = true
            }
            val current = cine
            if (current != null) {
                val elapsedMs = (now - current.startNs) / 1_000_000L
                if (!cineSwapped && elapsedMs >= current.swapAtMs) {
                    applyLook(current.target)
                    cineSwapped = true
                }
                if (elapsedMs >= current.endMs) {
                    if (!cineSwapped) applyLook(current.target)
                    cine = null
                    cineSwapped = false
                }
            }
            // Relief : le doigt pilote l'inclinaison, sinon la scène flotte doucement.
            val sincePointer = (now - lastPointerNs) / 1_000_000.0
            val desiredX: Float
            val desiredY: Float
            if (lastPointerNs != 0L && sincePointer < 2500.0) {
                desiredX = targetPx
                desiredY = targetPy
            } else {
                val sec = now / 1_000_000_000.0
                desiredX = (sin(sec / 1.7) * 4.0).toFloat()
                desiredY = (cos(sec / 2.3) * 2.0).toFloat()
            }
            px += (desiredX - px) * 0.08f
            py += (desiredY - py) * 0.08f
        }
    }

    private fun applyLook(target: HomeLook, persist: Boolean = true) {
        look = target
        if (persist) {
            store.applyLook(target)
        }
    }

    private fun startCine(
        kind: CineKind,
        variant: String,
        title: String,
        accent: Int,
        now: Long,
        swapAtMs: Long,
        endMs: Long,
        arrows: Boolean,
        back: Boolean,
        target: HomeLook,
        immediateIfNoAnimations: Boolean = true,
    ) {
        if (!animationsEnabled) {
            if (immediateIfNoAnimations) applyLook(target)
            return
        }
        cineSwapped = false
        cine = HomeCine(kind, variant, title, accent, now, swapAtMs, endMs, arrows, back, target)
        nowNs = now
    }

    private fun geometry(): LauncherGeometry = LauncherLayout.geometry(look.style, look.theme)

    private fun hitAction(x: Float, y: Float): LauncherAction? {
        val geom = geometry()
        val full = if (fullscreen) geom.fullOn else geom.fullOff
        if (full.contains(x, y)) return LauncherAction.FULLSCREEN
        if (geom.legacy.contains(x, y)) return LauncherAction.LEGACY
        if (geom.play.contains(x, y)) return LauncherAction.PLAY
        if (geom.gal.contains(x, y)) return LauncherAction.GAL
        if (geom.set.contains(x, y)) return LauncherAction.SET
        if (geom.dir.contains(x, y)) return LauncherAction.DIR
        if (geom.log.contains(x, y)) return LauncherAction.LOG
        if (heroHit(x, y)) return LauncherAction.HERO
        return null
    }

    private fun heroHit(x: Float, y: Float): Boolean {
        if (media.hero == null) return false
        val left = heroLeft()
        val top = 30f
        val w = 310f
        val h = 390f
        return x in left..(left + w) && y in top..(top + h)
    }

    fun heroLeft(): Float = when (look.style) {
        LauncherStyle.NORMAL -> 180f
        LauncherStyle.GACHA -> 330f
        LauncherStyle.VERT -> 220f
        LauncherStyle.BLEU -> if (look.theme.id == "b1") 215f else 250f
    }

    fun tileKey(action: LauncherAction): String? = when (action) {
        LauncherAction.PLAY -> "play"
        LauncherAction.GAL -> "gal"
        LauncherAction.SET -> "set"
        LauncherAction.DIR -> "dir"
        LauncherAction.LOG -> "log"
        else -> null
    }

    fun onPointerDown(x: Float, y: Float) {
        val now = System.nanoTime()
        nowNs = now
        if (cine != null && animationsEnabled) return
        lastPointerX = x
        lastPointerY = y
        downX = x
        downY = y
        downNs = now
        lastPointerNs = now
        targetPx = ((x / 915f) - 0.5f) * 24f
        targetPy = ((y / 412f) - 0.5f) * 24f
        sparkX = x
        sparkY = y
        sparkStartNs = now
        downWasBoot = bootShowing(now)
        if (downWasBoot) {
            pressedTile = null
            return
        }
        val hit = hitAction(x, y)
        val key = if (hit == null) null else tileKey(hit)
        if (key != null) {
            pressedTile = key
            pressedStartNs = now
        } else {
            pressedTile = null
        }
    }

    fun onPointerMove(x: Float, y: Float) {
        val now = System.nanoTime()
        nowNs = now
        lastPointerNs = now
        lastPointerX = x
        lastPointerY = y
        targetPx = ((x / 915f) - 0.5f) * 24f
        targetPy = ((y / 412f) - 0.5f) * 24f
        if (!downWasBoot && pressedTile != null) {
            if (abs(x - downX) > 24f || abs(y - downY) > 24f) {
                pressedTile = null
            }
        }
    }

    fun onPointerUp(x: Float, y: Float) {
        val now = System.nanoTime()
        nowNs = now
        lastPointerNs = now
        lastPointerX = x
        lastPointerY = y
        pressedTile = null
        if (downWasBoot) {
            downWasBoot = false
            skipBoot(now)
            return
        }
        if (cine != null && animationsEnabled) return
        val dx = x - downX
        val dy = y - downY
        if (max(abs(dx), abs(dy)) >= SWIPE_THRESHOLD) {
            val dir = if (abs(dx) > abs(dy)) {
                if (dx < 0) "gauche" else "droite"
            } else {
                if (dy < 0) "haut" else "bas"
            }
            handleSwipe(dir, now)
        } else {
            handleTap(x, y, now)
        }
    }

    fun onPointerCancel() {
        pressedTile = null
        downWasBoot = false
    }

    private fun skipBoot(now: Long) {
        if (bootDone) return
        bootDone = true
        bootSkipped = true
        introStartNs = now
    }

    private fun handleTap(x: Float, y: Float, now: Long) {
        val action = hitAction(x, y) ?: return
        when (action) {
            LauncherAction.FULLSCREEN -> {
                fullscreen = !fullscreen
                actions.setFullscreen(fullscreen)
            }
            LauncherAction.LEGACY -> actions.onOpenLegacy()
            LauncherAction.HERO -> heroClick(now)
            else -> tilePress(action, now)
        }
    }

    private fun heroClick(now: Long) {
        if (media.hero == null) return
        val lines = arrayOf("Prêt à jouer ?", "Contente de te revoir !", "On lance la partie ?", "Hé, doucement !")
        sayText = lines[sayIndex % lines.size]
        sayIndex += 1
        sayStartNs = now
        sayUntilNs = now + 2_200_000_000L
        heroBounceStartNs = now
    }

    private fun tilePress(action: LauncherAction, now: Long) {
        if (armedStep != 0 && now <= armedUntil && look.style != LauncherStyle.GACHA) {
            if (armedStep == 1 && action == LauncherAction.SET) {
                armedStep = 2
                armedUntil = now + 6_000_000_000L
                return
            }
            if (armedStep == 2 && action == LauncherAction.PLAY) {
                armedStep = 0
                startPlainTransition(secret = true, now = now)
                return
            }
        }
        armedStep = 0
        when (action) {
            LauncherAction.PLAY -> actions.onPlay()
            LauncherAction.GAL -> actions.onOpenPage("gal")
            LauncherAction.SET -> actions.onOpenPage("set")
            LauncherAction.DIR -> actions.onOpenPage("dir")
            LauncherAction.LOG -> actions.onOpenPage("log")
            else -> Unit
        }
    }

    private fun handleSwipe(dir: String, now: Long) {
        if (cine != null && animationsEnabled) return
        if (now - lastGestureNs > 3_000_000_000L) gestureSeq.clear()
        lastGestureNs = now
        gestureSeq.add(dir)
        while (gestureSeq.size > 4) gestureSeq.removeAt(0)
        val last3 = gestureSeq.takeLast(3)
        if (last3.size == 3 && last3[0] == "haut" && last3[1] == "gauche" && last3[2] == "bas") {
            armedStep = 1
            armedUntil = now + 6_000_000_000L
        }
        val code = gestureSeq.joinToString(",")
        if (code == "haut,haut,bas,droite") {
            gestureSeq.clear()
            startWorld(LauncherStyle.VERT, now)
            return
        }
        if (code == "gauche,droite,gauche,haut") {
            gestureSeq.clear()
            startWorld(LauncherStyle.BLEU, now)
            return
        }
        if (code == "bas,bas,haut,gauche" && (look.style.isWorld || look.style == LauncherStyle.GACHA)) {
            gestureSeq.clear()
            startPlainTransition(secret = false, now = now)
        }
    }

    private fun startWorld(style: LauncherStyle, now: Long) {
        if (look.style == style) return
        val index = store.themeIndex(style)
        val theme = LauncherThemes.pick(style, index)
        val target = HomeLook(style, index, theme)
        startCine(
            kind = CineKind.WORLD,
            variant = theme.id,
            title = theme.name,
            accent = theme.accent,
            now = now,
            swapAtMs = 1500L,
            endMs = 2600L,
            arrows = false,
            back = false,
            target = target,
        )
    }

    private fun startPlainTransition(secret: Boolean, now: Long) {
        if (secret) {
            val index = store.themeIndex(LauncherStyle.GACHA)
            val theme = LauncherThemes.pick(LauncherStyle.GACHA, index)
            val target = HomeLook(LauncherStyle.GACHA, index, theme)
            if (theme.id.isEmpty()) {
                startCine(
                    kind = CineKind.GACHA,
                    variant = theme.id,
                    title = theme.name,
                    accent = theme.accent,
                    now = now,
                    swapAtMs = 1900L,
                    endMs = 2800L,
                    arrows = false,
                    back = false,
                    target = target,
                )
            } else {
                startCine(
                    kind = CineKind.THEMED_G,
                    variant = theme.id,
                    title = theme.name,
                    accent = theme.accent,
                    now = now,
                    swapAtMs = 2250L,
                    endMs = 3150L,
                    arrows = true,
                    back = false,
                    target = target,
                )
            }
        } else {
            val index = store.themeIndex(LauncherStyle.NORMAL)
            val theme = LauncherThemes.pick(LauncherStyle.NORMAL, index)
            val target = HomeLook(LauncherStyle.NORMAL, index, theme)
            startCine(
                kind = CineKind.BASED,
                variant = theme.id,
                title = theme.name,
                accent = theme.accent,
                now = now,
                swapAtMs = 2150L,
                endMs = 3050L,
                arrows = true,
                back = false,
                target = target,
            )
        }
    }

    fun toggleFullscreen() {
        fullscreen = !fullscreen
        actions.setFullscreen(fullscreen)
    }

    fun cycleThemeForTestsOrFuture() {
        // Point d'extension pour l'étape Réglages : applique le thème suivant avec le morphing.
        val style = look.style
        val list = LauncherThemes.list(style)
        val nextIndex = (look.themeIndex + 1) % list.size
        val theme = list[nextIndex]
        val target = HomeLook(style, nextIndex, theme)
        store.setThemeIndex(style, nextIndex)
        if (!animationsEnabled) {
            applyLook(target)
            return
        }
        val variant = when {
            style == LauncherStyle.GACHA && theme.id.isEmpty() -> "gold"
            else -> theme.id
        }
        startCine(
            kind = CineKind.MORPH,
            variant = variant,
            title = theme.name,
            accent = theme.accent,
            now = System.nanoTime(),
            swapAtMs = 350L,
            endMs = 1300L,
            arrows = false,
            back = false,
            target = target,
        )
    }

    private fun LauncherStore.applyLook(target: HomeLook) {
        style = when (target.style) {
            LauncherStyle.GACHA -> "g"
            else -> ""
        }
        world = when (target.style) {
            LauncherStyle.VERT -> "vert"
            LauncherStyle.BLEU -> "bleu"
            else -> ""
        }
        setThemeIndex(target.style, target.themeIndex)
    }

    companion object {
        private const val BOOT_TOTAL_MS = 3_900L
        private const val INTRO_DELAY_MS = 3_150L
        private const val SWIPE_THRESHOLD = 34f
    }
}
