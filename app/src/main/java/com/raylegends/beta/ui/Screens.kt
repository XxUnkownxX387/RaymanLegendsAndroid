package com.raylegends.beta.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.raylegends.beta.BuildService
import com.raylegends.beta.SettingsStore

/** Écrans du menu d'accueil. */
enum class Screen { HOME, PLAY_INFO, SETTINGS, DIAGNOSTIC, BUILD }

/** Textes de l'interface, centralisés pour faciliter une future localisation. */
object Copy {
    const val AppTitle = "RAYMAN LEGENDS"
    const val AppSubtitle = "ANDROID"
    const val Badge = "PRÉ-ALPHA"
    const val Tagline = "PORTAGE ANDROID · MENU D'ACCUEIL"
    const val Play = "PLAY"
    const val Settings = "SETTINGS"
    const val Diagnostics = "DIAGNOSTICS"
    const val Quit = "QUIT"
    const val MenuLabel = "MENU PRINCIPAL"
    const val Installed = "Runtime natif intégré"
    const val StatusLine = "PRÉ-ALPHA · RUNTIME NATIF INSTALLÉ"
    const val EngineOff = "RUNTIME NATIF INSTALLÉ"
    const val LogoDescription = "Logo Rayman Legends"
    const val EmblemDescription = "Emblème décoratif Rayman Legends"

    const val StateLabel = "ÉTAT DU PROJET"
    const val StateValue = "Pré-alpha"
    const val StateHint = "Progression réelle du portage"
    const val KeyVersion = "Version"
    const val Disclaimer =
        "Projet indépendant, non affilié à Ubisoft.\nAucune donnée de jeu n'est incluse."

    // Progression réelle : rien n'est présenté comme terminé si ce n'est pas le cas.
    const val ProgressInterfaceTitle = "Interface Android"
    const val ProgressInterfaceValue = "Opérationnelle"
    const val ProgressNavTitle = "Navigation"
    const val ProgressNavValue = "Implémentée"
    const val ProgressSettingsTitle = "Paramètres"
    const val ProgressSettingsValue = "Base disponible"
    const val ProgressRuntimeTitle = "Runtime natif"
    const val ProgressRuntimeValue = "Runtime natif intégré"
    const val ProgressGameTitle = "Jeu"
    const val ProgressGameValue = "Pas encore jouable"
    const val ProgressNextTitle = "Prochaine étape"
    const val ProgressNextValue = "Intégration du jeu"
    const val FooterDisclaimer = "Projet indépendant · aucune donnée de jeu"

    const val PlayTitle = "Moteur en cours d'intégration"
    const val PlayBody =
        "Le socle Android (interface + runtime natif de diagnostic) est installé ; " +
            "le jeu proprement dit (code, données, dump) n'est pas inclus dans l'APK. " +
            "Aucun lancement n'est simulé."
    const val PlaySocle = "Socle Android (interface + runtime natif) : installé"
    const val PlayEngine = "Moteur de jeu : non intégré"
    const val PlayData = "Données de jeu : non incluses"
    const val PlayInfoAccess = "Informations du jeu"
    const val LaunchRuntime = "Lancer le runtime SDL"
    const val BackHome = "Retour à l'accueil"

    const val SettingsTitle = "Paramètres"
    const val SettingsSubtitle = "Réglages réellement implémentés"
    const val SectionInterface = "INTERFACE"
    const val KeepScreenTitle = "Maintenir l'écran allumé"
    const val KeepScreenDesc = "Empêche la veille pendant le menu."
    const val AnimationsTitle = "Animations de l'interface"
    const val AnimationsDesc = "Halos, particules, emblème et transitions."
    const val SectionDiagnostic = "DIAGNOSTIC"
    const val DiagnosticTitle = "Tester le rendu Vulkan (provisoire)"
    const val DiagnosticDesc =
        "Ouvre la surface native de validation (#FF7A1A). Aucune logique de jeu."
    const val FutureNote =
        "Les réglages graphiques, audio et commandes seront ajoutés avec le moteur."
    const val Back = "Retour"

    const val DiagnosticBadge = "DIAGNOSTIC VULKAN · #FF7A1A"
    const val DiagnosticHint = "Rendu natif de validation — aucune logique de jeu."
    const val DiagnosticExit = "Quitter le diagnostic"
    const val DiagnosticLog = "Copier le journal"
    const val DiagnosticLogHint = "raylegends.log / raylegends-previous.log"
    const val DiagnosticExport = "Exporter"

    const val BuildTitle = "Construction du code du jeu"
    const val BuildSubtitle =
        "Le dump est lu sur place ; le code compilé reste dans le stockage privé de l'application."
    const val BuildNote =
        "La compilation peut prendre plusieurs minutes. Vous pouvez laisser l'écran s'éteindre : le service continue."
    const val BuildPreparing = "Préparation…"
    const val BuildFinished = "Terminé"
    const val BuildFailed = "Échec"
    const val BuildLaunch = "Lancer le jeu"
    const val BuildRetry = "Réessayer"
    const val BuildCopyLog = "Copier le journal"
    const val BuildErrorFallback = "La construction du code du jeu a échoué."
}

object Screens {

    // ------------------------------------------------------------------ Accueil

    fun home(
        activity: Activity,
        ui: Ui,
        versionLine: String,
        animations: Boolean,
        onPlay: () -> Unit,
        onSettings: () -> Unit,
        onDiagnostic: () -> Unit,
        onQuit: () -> Unit,
    ): View {
        // Android 16 peut ignorer le verrou paysage sur grand écran : le portrait
        // recompose le même fond avec un recadrage focalisé, sans l'écraser.
        return if (ui.widthDp < ui.heightDp) {
            homePortrait(
                activity, ui, versionLine, animations,
                onPlay, onSettings, onDiagnostic, onQuit,
            )
        } else {
            homeLandscape(
                activity, ui, versionLine, animations,
                onPlay, onSettings, onDiagnostic, onQuit,
            )
        }
    }

    private fun homeLandscape(
        activity: Activity,
        ui: Ui,
        versionLine: String,
        animations: Boolean,
        onPlay: () -> Unit,
        onSettings: () -> Unit,
        onDiagnostic: () -> Unit,
        onQuit: () -> Unit,
    ): View {
        val root = FrameLayout(activity)

        val menuWidth = minOf(
            (ui.widthPx * 0.46f).toInt(),
            ui.dp(430f),
        ).coerceAtLeast(ui.dp(248f))

        val scroll = ScrollView(activity).apply {
            isFillViewport = false
            clipToPadding = false
        }
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                menuWidth,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.TOP or Gravity.START,
            ),
        )

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(ui.dp(30f), ui.dp(14f), ui.dp(12f), ui.dp(12f))
        }
        scroll.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val innerWidth = (menuWidth - ui.dp(42f)).coerceAtLeast(ui.dp(180f))
        val logoWidth = (innerWidth * 0.84f).toInt()
        addBrandHeader(column, activity, ui, logoWidth, animations, centered = false)
        addMenuButtons(
            column, activity, ui, innerWidth,
            onPlay, onSettings, onDiagnostic, onQuit,
        )
        addFooter(column, activity, ui, versionLine, animations, centered = false)

        // Fine séparation dorée entre le menu et l'emblème décoratif.
        val divider = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00FFC53D, 0x66FFC53D, 0x00FFC53D),
            )
        }
        root.addView(
            divider,
            FrameLayout.LayoutParams(
                ui.rawDp(1f).coerceAtLeast(1),
                (ui.heightPx * 0.58f).toInt(),
                Gravity.START or Gravity.CENTER_VERTICAL,
            ).apply { leftMargin = menuWidth + ui.dp(8f) },
        )

        // L'emblème est décoratif et ne recouvre jamais les commandes.
        val available = ui.widthPx - menuWidth - ui.dp(80f)
        val emblemWidth = minOf(
            (ui.heightPx * 0.58f).toInt(),
            available,
        ).coerceAtLeast(ui.dp(64f))
        val emblemHeight = Artwork.heightForWidth(emblemWidth, Artwork.EmblemAspect)
        root.addView(
            artwork(
                activity, ui, Artwork.Emblem, emblemWidth, emblemHeight,
                animations, Copy.EmblemDescription,
            ),
            FrameLayout.LayoutParams(
                emblemWidth, emblemHeight,
                Gravity.END or Gravity.CENTER_VERTICAL,
            ).apply { marginEnd = ui.dp(34f) },
        )
        return root
    }

    private fun homePortrait(
        activity: Activity,
        ui: Ui,
        versionLine: String,
        animations: Boolean,
        onPlay: () -> Unit,
        onSettings: () -> Unit,
        onDiagnostic: () -> Unit,
        onQuit: () -> Unit,
    ): View {
        val root = FrameLayout(activity)

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(ui.dp(20f), ui.dp(16f), ui.dp(20f), ui.dp(14f))
        }
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        scroll.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val innerWidth = (ui.widthPx * 0.88f).toInt()
            .coerceAtMost(ui.dp(560f))
            .coerceAtLeast(ui.dp(220f))

        val logoWidth = minOf(innerWidth, (ui.widthPx * 0.92f).toInt())
        addBrandHeader(column, activity, ui, logoWidth, animations, centered = true)

        val emblemWidth = minOf(
            (logoWidth * 0.40f).toInt(),
            (ui.heightPx * 0.20f).toInt(),
        ).coerceAtLeast(ui.dp(96f))
        val emblemHeight = Artwork.heightForWidth(emblemWidth, Artwork.EmblemAspect)
        column.addView(
            artwork(
                activity, ui, Artwork.Emblem, emblemWidth, emblemHeight,
                animations, Copy.EmblemDescription,
            ),
            LinearLayout.LayoutParams(emblemWidth, emblemHeight).apply {
                topMargin = ui.dp(10f)
            },
        )

        // Sur écran haut, les commandes descendent ; sur écran court, ça défile.
        column.addView(
            View(activity),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )

        addMenuButtons(
            column, activity, ui, innerWidth,
            onPlay, onSettings, onDiagnostic, onQuit,
        )
        addFooter(column, activity, ui, versionLine, animations, centered = true)
        return root
    }

    private fun addBrandHeader(
        column: LinearLayout,
        activity: Activity,
        ui: Ui,
        width: Int,
        animations: Boolean,
        centered: Boolean,
    ) {
        val logoHeight = Artwork.heightForWidth(width, Artwork.LogoAspect)
        column.addView(
            artwork(
                activity, ui, Artwork.Logo, width, logoHeight,
                animations, Copy.LogoDescription,
            ),
            LinearLayout.LayoutParams(width, logoHeight),
        )

        column.addView(
            UiKit.text(
                activity, ui, Copy.Tagline, 10f, Palette.TextSecondary,
                letterSpacing = 0.16f,
            ).apply {
                if (centered) gravity = Gravity.CENTER
                setShadowLayer(
                    ui.rawDp(6f).toFloat(), 0f, ui.rawDp(1.5f).toFloat(),
                    0xCC02100E.toInt(),
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(2f) },
        )

        val status = UiKit.row(activity).apply {
            if (centered) gravity = Gravity.CENTER
        }
        status.addView(
            UiKit.pill(activity, ui, Copy.Badge, 0x332DD4BF, Palette.LeafLight),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        status.addView(
            UiKit.text(
                activity, ui, Copy.EngineOff, 9f, Palette.Gold,
                bold = true, letterSpacing = 0.10f,
            ).apply {
                setShadowLayer(
                    ui.rawDp(5f).toFloat(),
                    0f,
                    ui.rawDp(1.2f).toFloat(),
                    0xE602100E.toInt(),
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = ui.dp(8f) },
        )
        column.addView(
            status,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(7f) },
        )
    }

    private fun addMenuButtons(
        column: LinearLayout,
        activity: Activity,
        ui: Ui,
        width: Int,
        onPlay: () -> Unit,
        onSettings: () -> Unit,
        onDiagnostic: () -> Unit,
        onQuit: () -> Unit,
    ) {
        column.addView(
            UiKit.sectionHeader(activity, ui, Copy.MenuLabel, Glyph.SPARK, Palette.Gold),
            LinearLayout.LayoutParams(
                width,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(12f) },
        )
        column.addView(
            GlowButton(activity, Copy.Play, Glyph.PLAY, ButtonStyle.PRIMARY, onPlay),
            LinearLayout.LayoutParams(
                width,
                maxOf(ui.dp(56f), ui.rawDp(50f)),
            ).apply { topMargin = ui.dp(8f) },
        )
        column.addView(
            GlowButton(activity, Copy.Settings, Glyph.GEAR, ButtonStyle.SECONDARY, onSettings),
            LinearLayout.LayoutParams(
                width,
                maxOf(ui.dp(48f), ui.rawDp(48f)),
            ).apply { topMargin = ui.dp(6f) },
        )
        column.addView(
            GlowButton(activity, Copy.Diagnostics, Glyph.INFO, ButtonStyle.SECONDARY, onDiagnostic),
            LinearLayout.LayoutParams(
                width,
                maxOf(ui.dp(48f), ui.rawDp(48f)),
            ).apply { topMargin = ui.dp(6f) },
        )
        column.addView(
            GlowButton(activity, Copy.Quit, Glyph.EXIT, ButtonStyle.GHOST, onQuit),
            LinearLayout.LayoutParams(
                width,
                maxOf(ui.dp(44f), ui.rawDp(48f)),
            ).apply { topMargin = ui.dp(6f) },
        )
    }

    private fun addFooter(
        column: LinearLayout,
        activity: Activity,
        ui: Ui,
        versionLine: String,
        animations: Boolean,
        centered: Boolean,
    ) {
        val row = UiKit.row(activity).apply {
            if (centered) gravity = Gravity.CENTER
        }
        row.addView(
            PulseDotView(activity).apply { animationsEnabled = animations },
            LinearLayout.LayoutParams(ui.rawDp(9f), ui.rawDp(9f)),
        )
        row.addView(
            UiKit.text(activity, ui, Copy.Installed, 10f, Palette.TextSecondary),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = ui.dp(8f) },
        )
        row.addView(
            UiKit.text(activity, ui, "·", 10f, Palette.TextMuted),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = ui.dp(6f)
                marginEnd = ui.dp(6f)
            },
        )
        row.addView(
            UiKit.text(activity, ui, versionLine, 10f, Palette.TextMuted),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        column.addView(
            row,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(10f) },
        )
        column.addView(
            UiKit.text(
                activity, ui, Copy.StatusLine, 9f, Palette.Gold,
                bold = true, letterSpacing = 0.12f,
            ).apply {
                if (centered) gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(4f) },
        )
    }

    /**
     * Image affichée en `fitCenter` avec des dimensions calculées depuis le ratio
     * source : elle n'est jamais étirée. Le décodage se fait hors du thread UI.
     */
    private fun artwork(
        activity: Activity,
        ui: Ui,
        resId: Int,
        width: Int,
        height: Int,
        animations: Boolean,
        description: String,
    ): ImageView = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        adjustViewBounds = false
        contentDescription = description
        setPadding(0, 0, 0, 0)
        Artwork.loadInto(this, activity, resId, width, animations)
        MicroMotion.float(
            this,
            ui,
            animations,
            amplitudeDp = if (resId == Artwork.Emblem) 2.4f else 1.1f,
            periodMs = if (resId == Artwork.Emblem) 7_600L else 9_400L,
            rotationDegrees = if (resId == Artwork.Emblem) 0.55f else 0.18f,
        )
    }

    // ------------------------------------------------------- Moteur non intégré

    fun playInfo(
        activity: Activity,
        ui: Ui,
        versionLine: String,
        onBack: () -> Unit,
        onSettings: () -> Unit,
        onLaunch: () -> Unit,
    ): View {
        val root = FrameLayout(activity)
        val card = UiKit.card(activity, ui, 22f)
        val width = ui.adaptiveWidth(0.72f, 560f, insetDp = 48f)

        val header = UiKit.row(activity)
        header.addView(
            GlyphView(activity, Glyph.SPARK, Palette.Gold),
            LinearLayout.LayoutParams(ui.dp(26f), ui.dp(26f)),
        )
        header.addView(
            UiKit.text(activity, ui, Copy.PlayTitle, 21f, Palette.TextPrimary, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(10f)
            },
        )
        card.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        card.addView(
            UiKit.text(activity, ui, Copy.PlayBody, 13f, Palette.TextSecondary).apply {
                setLineSpacing(0f, 1.30f)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(12f) },
        )

        card.addView(
            UiKit.text(activity, ui, versionLine, 10f, Palette.TextMuted),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(8f) },
        )

        card.addView(UiKit.divider(activity, ui))

        card.addView(
            UiKit.statusRow(activity, ui, Copy.PlaySocle, Palette.Success),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        card.addView(
            UiKit.statusRow(activity, ui, Copy.PlayEngine, Palette.Gold),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(7f) },
        )
        card.addView(
            UiKit.statusRow(activity, ui, Copy.PlayData, Palette.Blue),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(7f) },
        )

        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val actionHeight = maxOf(ui.dp(46f), ui.rawDp(48f))
        actions.addView(
            GlowButton(activity, Copy.BackHome, Glyph.BACK, ButtonStyle.PRIMARY, onBack),
            LinearLayout.LayoutParams(0, actionHeight, 1f),
        )
        actions.addView(
            GlowButton(activity, Copy.Settings, Glyph.GEAR, ButtonStyle.SECONDARY, onSettings),
            LinearLayout.LayoutParams(0, actionHeight, 1f).apply { marginStart = ui.dp(10f) },
        )
        actions.addView(
            GlowButton(activity, Copy.LaunchRuntime, Glyph.PLAY, ButtonStyle.SECONDARY, onLaunch),
            LinearLayout.LayoutParams(0, actionHeight, 1f).apply { marginStart = ui.dp(6f) },
        )
        card.addView(
            actions,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(16f) },
        )

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(ui.dp(20f), ui.dp(14f), ui.dp(20f), ui.dp(14f))
        }
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        val inner = FrameLayout(activity)
        scroll.addView(
            inner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        inner.addView(
            card,
            FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
                topMargin = ui.dp(4f)
                bottomMargin = ui.dp(4f)
            },
        )
        return root
    }

    // ------------------------------------------------------- Construction du jeu

    fun buildView(
        activity: Activity,
        ui: Ui,
        onLaunch: () -> Unit,
        onRetry: () -> Unit,
        onCopyLog: () -> Unit,
        onBack: () -> Unit,
    ): BuildView = BuildView(activity, ui, onLaunch, onRetry, onCopyLog, onBack)

    // -------------------------------------------------------------- Paramètres

    fun settings(
        activity: Activity,
        ui: Ui,
        store: SettingsStore,
        versionLine: String,
        onBack: () -> Unit,
        onDiagnostic: () -> Unit,
        onChanged: () -> Unit,
        onOpenPlayInfo: () -> Unit,
    ): View {
        val root = FrameLayout(activity)
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(ui.dp(24f), ui.dp(14f), ui.dp(24f), ui.dp(14f))
        }
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val inner = FrameLayout(activity)
        scroll.addView(
            inner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val card = UiKit.card(activity, ui, 20f)
        val width = ui.adaptiveWidth(0.84f, 610f, insetDp = 48f)
        inner.addView(
            card,
            FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
                topMargin = ui.dp(4f)
                bottomMargin = ui.dp(4f)
            },
        )

        val header = UiKit.row(activity)
        header.addView(
            UiKit.iconBadge(activity, ui, Glyph.GEAR, Palette.Gold, 44f),
            LinearLayout.LayoutParams(ui.dp(44f), ui.dp(44f)),
        )
        val headerTexts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        headerTexts.addView(
            UiKit.text(activity, ui, Copy.SettingsTitle, 26f, Palette.TextPrimary, bold = true),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        headerTexts.addView(
            UiKit.text(activity, ui, Copy.SettingsSubtitle, 12f, Palette.TextSecondary),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(2f) },
        )
        headerTexts.addView(
            UiKit.text(activity, ui, versionLine, 10f, Palette.TextMuted),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(2f) },
        )
        header.addView(
            headerTexts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(12f)
            },
        )
        card.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        card.addView(UiKit.divider(activity, ui))

        card.addView(
            UiKit.sectionHeader(activity, ui, Copy.SectionInterface, Glyph.SPARK, Palette.LeafGreen),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        card.addView(
            toggleRow(
                activity, ui,
                Copy.KeepScreenTitle, Copy.KeepScreenDesc,
                store.keepScreenOn, store.animations,
                Glyph.SPARK, Palette.Lagoon,
            ) { value ->
                store.keepScreenOn = value
                onChanged()
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(8f) },
        )
        card.addView(
            toggleRow(
                activity, ui,
                Copy.AnimationsTitle, Copy.AnimationsDesc,
                store.animations, store.animations,
                Glyph.NEXT, Palette.Gold,
            ) { value ->
                store.animations = value
                onChanged()
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(8f) },
        )
        card.addView(
            GlowButton(activity, Copy.PlayInfoAccess, Glyph.INFO, ButtonStyle.SECONDARY, onOpenPlayInfo),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(ui.dp(48f), ui.rawDp(46f)),
            ).apply { topMargin = ui.dp(8f) },
        )

        card.addView(UiKit.divider(activity, ui))

        card.addView(
            UiKit.sectionHeader(activity, ui, Copy.SectionDiagnostic, Glyph.INFO, Palette.Gold),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val diagnosticNote = UiKit.glassRow(activity, ui, 12f).apply {
            isClickable = false
            isFocusable = false
            addView(
                UiKit.iconBadge(activity, ui, Glyph.INFO, Palette.Gold, 28f),
                LinearLayout.LayoutParams(ui.dp(28f), ui.dp(28f)),
            )
            addView(
                UiKit.text(activity, ui, Copy.DiagnosticDesc, 11f, Palette.TextSecondary).apply {
                    setLineSpacing(0f, 1.20f)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = ui.dp(10f)
                },
            )
        }
        card.addView(
            diagnosticNote,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(8f) },
        )
        card.addView(
            GlowButton(activity, Copy.DiagnosticTitle, Glyph.INFO, ButtonStyle.SECONDARY, onDiagnostic),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(ui.dp(48f), ui.rawDp(46f)),
            ).apply { topMargin = ui.dp(8f) },
        )

        card.addView(UiKit.divider(activity, ui))

        val futureNote = UiKit.glassRow(activity, ui, 12f).apply {
            isClickable = false
            isFocusable = false
            addView(
                UiKit.iconBadge(activity, ui, Glyph.NEXT, Palette.TextMuted, 26f),
                LinearLayout.LayoutParams(ui.dp(26f), ui.dp(26f)),
            )
            addView(
                UiKit.text(activity, ui, Copy.FutureNote, 10f, Palette.TextMuted).apply {
                    setLineSpacing(0f, 1.25f)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = ui.dp(10f)
                },
            )
        }
        card.addView(
            futureNote,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        card.addView(
            GlowButton(activity, Copy.Back, Glyph.BACK, ButtonStyle.PRIMARY, onBack),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(ui.dp(48f), ui.rawDp(48f)),
            ).apply { topMargin = ui.dp(14f) },
        )

        return root
    }

    private fun toggleRow(
        activity: Activity,
        ui: Ui,
        title: String,
        description: String,
        checked: Boolean,
        animations: Boolean,
        glyph: Glyph,
        accent: Int,
        onChange: (Boolean) -> Unit,
    ): View {
        val row = UiKit.glassRow(activity, ui, 12f).apply {
            contentDescription = title
        }
        row.addView(
            UiKit.iconBadge(activity, ui, glyph, accent, 30f),
            LinearLayout.LayoutParams(ui.dp(30f), ui.dp(30f)),
        )

        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(
            UiKit.text(activity, ui, title, 14f, Palette.TextPrimary, bold = true),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        texts.addView(
            UiKit.text(activity, ui, description, 11f, Palette.TextSecondary).apply {
                setLineSpacing(0f, 1.12f)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(1f) },
        )
        row.addView(
            texts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(10f)
            },
        )

        val toggle = ToggleSwitchView(activity).apply {
            contentDescription = title
            animationsEnabled = animations
            isChecked = checked
            setOnCheckedChangeListener(onChange)
        }
        row.addView(
            toggle,
            LinearLayout.LayoutParams(ui.dp(52f), ui.dp(32f)).apply { marginStart = ui.dp(10f) },
        )
        row.setOnClickListener { toggle.toggle() }
        return row
    }

    // --------------------------------------------------------------- Diagnostic

    fun diagnosticOverlay(activity: Activity, ui: Ui, onBack: () -> Unit, onCopyLog: () -> Unit, onExportLog: () -> Unit): View {
        val overlay = FrameLayout(activity)

        val badge = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(12f), ui.dp(8f), ui.dp(12f), ui.dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = ui.rawDp(20f).toFloat()
                setColor(0xCC05030C.toInt())
                setStroke(ui.rawDp(1f).coerceAtLeast(1), 0x66FFC53D)
            }
        }
        badge.addView(
            GlyphView(activity, Glyph.SPARK, Palette.Gold),
            LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f)),
        )
        badge.addView(
            UiKit.text(activity, ui, Copy.DiagnosticBadge, 10f, Palette.GoldLight, bold = true, letterSpacing = 0.12f),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = ui.dp(8f) },
        )
        overlay.addView(
            badge,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ).apply { setMargins(ui.dp(18f), ui.dp(14f), 0, 0) },
        )

        val logScroll = ScrollView(activity)
        val logPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        logPanel.addView(
            UiKit.text(activity, ui, Copy.DiagnosticLogHint, 10f, Palette.TextSecondary),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        logPanel.addView(
            GlowButton(activity, Copy.DiagnosticLog, Glyph.INFO, ButtonStyle.SECONDARY, onCopyLog),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(ui.dp(42f), ui.rawDp(46f)),
            ).apply { topMargin = ui.dp(10f) },
        )
        logPanel.addView(
            GlowButton(activity, Copy.DiagnosticExport, Glyph.INFO, ButtonStyle.SECONDARY, onExportLog),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(ui.dp(42f), ui.rawDp(46f)),
            ).apply { topMargin = ui.dp(10f) },
        )
        logScroll.addView(
            logPanel,
            FrameLayout.LayoutParams(
                ui.dp(420f),
                ui.dp(110f),
                Gravity.TOP or Gravity.CENTER,
            ).apply { setMargins(ui.dp(18f), ui.dp(14f), ui.dp(14f), 0) },
        )
        overlay.addView(
            logScroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply { gravity = Gravity.TOP or Gravity.CENTER },
        )

        overlay.addView(
            UiKit.text(activity, ui, Copy.DiagnosticHint, 11f, 0xE6FFFFFF.toInt()),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START,
            ).apply { setMargins(ui.dp(18f), 0, 0, ui.dp(20f)) },
        )

        overlay.addView(
            GlowButton(activity, Copy.DiagnosticExit, Glyph.BACK, ButtonStyle.GHOST, onBack),
            FrameLayout.LayoutParams(
                ui.dp(240f),
                maxOf(ui.dp(42f), ui.rawDp(46f)),
                Gravity.BOTTOM or Gravity.END,
            ).apply { setMargins(0, 0, ui.dp(18f), ui.dp(14f)) },
        )

        return overlay
    }
}

/** Barre de progression dessinée à la main (aucun drawable XML). */
@SuppressLint("ViewConstructor")
class BuildProgressBar(context: Context) : View(context) {

    private val ui = Ui(context)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = RectF()
    private val fill = RectF()
    private var shader: Shader? = null

    var progress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field == clamped) return
            field = clamped
            invalidate()
        }

    fun setProgress(percent: Int) {
        progress = percent / 100f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        shader = LinearGradient(
            0f,
            0f,
            w.toFloat(),
            0f,
            intArrayOf(Palette.TurquoiseDeep, Palette.Turquoise, Palette.GoldLight),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val inset = h * 0.18f
        track.set(inset, inset, w - inset, h - inset)
        val radius = track.height() / 2f

        trackPaint.style = Paint.Style.FILL
        trackPaint.color = Palette.BarFill
        canvas.drawRoundRect(track, radius, radius, trackPaint)

        trackPaint.style = Paint.Style.STROKE
        trackPaint.strokeWidth = ui.rawDp(1f).coerceAtLeast(1).toFloat()
        trackPaint.color = Palette.BarStroke
        canvas.drawRoundRect(track, radius, radius, trackPaint)
        trackPaint.style = Paint.Style.FILL

        val p = progress.coerceIn(0f, 1f)
        if (p > 0f) {
            fill.set(track.left, track.top, track.left + track.width() * p, track.bottom)
            fillPaint.shader = shader
            canvas.drawRoundRect(fill, radius, radius, fillPaint)
        }
    }
}

/** Écran de construction du code du jeu sur l'appareil (BuildService). */
@SuppressLint("ViewConstructor")
class BuildView(
    activity: Activity,
    ui: Ui,
    onLaunch: () -> Unit,
    onRetry: () -> Unit,
    onCopyLog: () -> Unit,
    onBack: () -> Unit,
) : FrameLayout(activity) {

    val progressBar = BuildProgressBar(activity)
    val stepText: TextView
    val percentText: TextView
    val errorText: TextView
    val launchButton: GlowButton
    val retryButton: GlowButton
    val copyButton: GlowButton
    val backButton: GlowButton

    init {
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(ui.dp(20f), ui.dp(14f), ui.dp(20f), ui.dp(14f))
        }
        addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        val inner = FrameLayout(activity)
        scroll.addView(
            inner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val card = UiKit.card(activity, ui, 22f)
        val width = ui.adaptiveWidth(0.84f, 610f, insetDp = 48f)
        inner.addView(
            card,
            FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
                topMargin = ui.dp(4f)
                bottomMargin = ui.dp(4f)
            },
        )

        val header = UiKit.row(activity)
        header.addView(
            UiKit.iconBadge(activity, ui, Glyph.NEXT, Palette.Gold, 44f),
            LinearLayout.LayoutParams(ui.dp(44f), ui.dp(44f)),
        )
        val headerTexts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        headerTexts.addView(
            UiKit.text(activity, ui, Copy.BuildTitle, 24f, Palette.TextPrimary, bold = true),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        headerTexts.addView(
            UiKit.text(activity, ui, Copy.BuildSubtitle, 11f, Palette.TextSecondary).apply {
                setLineSpacing(0f, 1.18f)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(3f) },
        )
        header.addView(
            headerTexts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(12f)
            },
        )
        card.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        card.addView(UiKit.divider(activity, ui))

        card.addView(
            progressBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ui.dp(24f).coerceAtLeast(ui.rawDp(18f)),
            ),
        )

        val statusRow = UiKit.row(activity)
        stepText = UiKit.text(activity, ui, Copy.BuildPreparing, 13f, Palette.TextPrimary, bold = true)
        statusRow.addView(
            stepText,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        percentText = UiKit.text(activity, ui, "0 %", 13f, Palette.Gold, bold = true)
        statusRow.addView(
            percentText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = ui.dp(10f) },
        )
        card.addView(
            statusRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(10f) },
        )

        errorText = UiKit.text(activity, ui, "", 12f, Palette.Danger).apply {
            setLineSpacing(0f, 1.22f)
            visibility = View.GONE
        }
        card.addView(
            errorText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(10f) },
        )

        card.addView(
            UiKit.text(activity, ui, Copy.BuildNote, 10f, Palette.TextMuted).apply {
                setLineSpacing(0f, 1.20f)
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(10f) },
        )

        val buttonHeight = maxOf(ui.dp(48f), ui.rawDp(48f))
        launchButton = GlowButton(activity, Copy.BuildLaunch, Glyph.PLAY, ButtonStyle.PRIMARY, onLaunch).apply {
            visibility = View.GONE
        }
        card.addView(
            launchButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                buttonHeight,
            ).apply { topMargin = ui.dp(14f) },
        )
        retryButton = GlowButton(activity, Copy.BuildRetry, Glyph.NEXT, ButtonStyle.PRIMARY, onRetry).apply {
            visibility = View.GONE
        }
        card.addView(
            retryButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                buttonHeight,
            ).apply { topMargin = ui.dp(14f) },
        )
        copyButton = GlowButton(activity, Copy.BuildCopyLog, Glyph.INFO, ButtonStyle.SECONDARY, onCopyLog)
        card.addView(
            copyButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(ui.dp(46f), ui.rawDp(46f)),
            ).apply { topMargin = ui.dp(8f) },
        )
        backButton = GlowButton(activity, Copy.Back, Glyph.BACK, ButtonStyle.GHOST, onBack)
        card.addView(
            backButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(ui.dp(44f), ui.rawDp(46f)),
            ).apply { topMargin = ui.dp(8f) },
        )
    }

    fun update(state: Int, percent: Int, step: String, error: String) {
        val pct = percent.coerceIn(0, 100)
        when (state) {
            BuildService.STATE_RUNNING -> {
                progressBar.setProgress(pct)
                percentText.text = "$pct %"
                stepText.text = step.ifBlank { Copy.BuildPreparing }
                launchButton.visibility = View.GONE
                retryButton.visibility = View.GONE
                errorText.visibility = View.GONE
            }
            BuildService.STATE_DONE -> {
                progressBar.setProgress(100)
                percentText.text = "100 %"
                stepText.text = Copy.BuildFinished
                launchButton.visibility = View.VISIBLE
                retryButton.visibility = View.GONE
                errorText.visibility = View.GONE
            }
            BuildService.STATE_ERROR -> {
                progressBar.setProgress(0)
                percentText.text = "0 %"
                stepText.text = Copy.BuildFailed
                errorText.text = error.ifBlank { Copy.BuildErrorFallback }
                errorText.visibility = View.VISIBLE
                launchButton.visibility = View.GONE
                retryButton.visibility = View.VISIBLE
            }
            else -> {
                progressBar.setProgress(0)
                percentText.text = "0 %"
                stepText.text = step.ifBlank { Copy.BuildPreparing }
                launchButton.visibility = View.GONE
                retryButton.visibility = View.GONE
                errorText.visibility = View.GONE
            }
        }
    }
}
