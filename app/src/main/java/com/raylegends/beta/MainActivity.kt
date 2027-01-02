package com.raylegends.beta

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.provider.Settings
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.File
import java.io.FileWriter
import java.io.RandomAccessFile
import org.json.JSONArray
import org.json.JSONObject
import com.raylegends.beta.ui.ArtworkBackdropView
import com.raylegends.beta.ui.BuildView
import com.raylegends.beta.ui.Copy
import com.raylegends.beta.ui.GameSettingsSection
import com.raylegends.beta.ui.LauncherHost
import com.raylegends.beta.ui.LauncherWebView
import com.raylegends.beta.ui.NativeLauncherData
import com.raylegends.beta.ui.Palette
import com.raylegends.beta.ui.Screen
import com.raylegends.beta.ui.Screens
import com.raylegends.beta.ui.Ui

/**
 * Menu d'accueil de RaymanLegendsAndroid.
 *
 * L'activité ne contient toujours aucune logique de jeu. Elle héberge :
 * - les écrans d'accueil, d'information et de paramètres (vues Android natives) ;
 * - un diagnostic sans vue de surface ni lancement Vulkan : export du journal et retour ;
 *   le pont JNI existant (`nativeStart` / `nativeStop`) reste déclaré sans changer
 *   `librl_runtime.so`.
 */
class MainActivity : Activity(), LauncherHost {

    private lateinit var ui: Ui
    private lateinit var store: SettingsStore
    private lateinit var background: ArtworkBackdropView
    private lateinit var content: FrameLayout

    private var currentView: View? = null
    private var launcherView: LauncherWebView? = null
    private var safeLeft = 0
    private var safeTop = 0
    private var safeRight = 0
    private var safeBottom = 0
    private var currentScreen: Screen = Screen.HOME
    private val history = ArrayDeque<Screen>()
    private var buildView: BuildView? = null
    private val buildHandler = Handler(Looper.getMainLooper())
    private var buildPolling = false

    private var backCallback: Any? = null

    private var versionName = "0.1.0-m1"
    private var versionCode = 1L

    private val versionLine: String
        get() = "v$versionName · code $versionCode"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        window.setBackgroundDrawable(ColorDrawable(Palette.BackgroundBottom))

        ui = Ui(this)
        store = SettingsStore(this)
        loadVersion()
        Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
            recordJavaException(throwable)
        }

        val root = FrameLayout(this)
        background = ArtworkBackdropView(this)
        root.addView(
            background,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        content = FrameLayout(this)
        root.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
                safeLeft = bars.left
                safeTop = bars.top
                safeRight = bars.right
                safeBottom = bars.bottom
            }
            launcherView?.requestFit()
            insets
        }
        setContentView(root)
        hideSystemBars()
        applySettings()
        installBackHandler()
        show(Screen.HOME, recordHistory = false, animate = false)
    }

    // ------------------------------------------------------------- Navigation

    private fun show(
        target: Screen,
        recordHistory: Boolean = true,
        animate: Boolean? = null,
        force: Boolean = false,
    ) {
        if (!force && currentView != null && target == currentScreen) return
        if (recordHistory) history.addLast(currentScreen)
        val shouldAnimate = animate ?: store.animations

        val previous = currentView
        currentScreen = target
        background.visibility = if (target == Screen.DIAGNOSTIC) View.GONE else View.VISIBLE
        background.dimAmount = when (target) {
            Screen.SETTINGS -> 0.46f
            Screen.PLAY_INFO -> 0.24f
            Screen.BUILD -> 0.24f
            Screen.HOME -> 0f
            Screen.LEGACY_HOME -> 0f
            Screen.DIAGNOSTIC -> 0f
        }
        val next = when (target) {
            Screen.HOME -> launcherView ?: LauncherWebView(this, this, ::onWebViewFailure).also { launcherView = it }
            Screen.LEGACY_HOME -> Screens.home(
                this, ui, versionLine, store.animations,
                ::openGame, ::openSettings, ::openDiagnostic, ::quit,
            )
            Screen.PLAY_INFO -> Screens.playInfo(this, ui, versionLine, ::goBack, ::openSettings, ::openGame)
            Screen.SETTINGS -> Screens.settings(
                this, ui, store, versionLine, ::goBack, ::openDiagnostic, ::applySettings,
                ::openPlayInfo, ::chooseGameDir,
            )
            Screen.DIAGNOSTIC -> buildDiagnostic()
            Screen.BUILD -> Screens.buildView(
                this, ui, ::openGame, ::retryBuild, ::copyBuildLog, ::goBack, ::chooseGameDir,
            )
        }
        if (next === previous) {
            currentView = next
            return
        }
        currentView = next
        if (next is BuildView) {
            buildView = next
            refreshBuild()
        } else {
            buildView = null
        }
        (next.parent as? android.view.ViewGroup)?.removeView(next)
        content.addView(
            next,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        if (shouldAnimate && previous != null) {
            next.alpha = 0f
            next.translationY = ui.dp(12f).toFloat()
            next.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            previous.animate()
                .alpha(0f)
                .translationY(-ui.dp(10f).toFloat())
                .scaleX(0.985f)
                .scaleY(0.985f)
                .setDuration(190L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .withEndAction { content.removeView(previous) }
                .start()
        } else {
            previous?.let { content.removeView(it) }
            next.alpha = 1f
            next.translationY = 0f
            next.scaleX = 1f
            next.scaleY = 1f
        }
    }

    private fun openPlayInfo() = show(Screen.PLAY_INFO)

    private fun openGame() {
        if (!canManageAllFilesAccess()) {
            showAllFilesAccessDialog()
            return
        }
        if (!BuildService.gameCodePresent(this)) {
            startBuild()
            return
        }
        startActivity(Intent(this, GameActivity::class.java))
    }

    // --------------------------------------------------- Construction du code du jeu

    private val buildPoller = object : Runnable {
        override fun run() {
            if (currentScreen != Screen.BUILD) {
                buildPolling = false
                return
            }
            refreshBuild()
            if (BuildService.isRunning()) {
                buildHandler.postDelayed(this, 300L)
            } else {
                buildPolling = false
            }
        }
    }

    private fun startBuild(fromLauncher: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_POST_NOTIFICATIONS,
            )
        }
        BuildService.start(this)
        if (fromLauncher) {
            refreshLauncher("build")
        } else {
            show(Screen.BUILD)
            startBuildPolling()
        }
    }

    private fun retryBuild() {
        BuildService.start(this)
        startBuildPolling()
    }

    private fun startBuildPolling() {
        if (buildPolling) return
        buildPolling = true
        buildHandler.removeCallbacks(buildPoller)
        buildHandler.post(buildPoller)
    }

    private fun stopBuildPolling() {
        buildPolling = false
        buildHandler.removeCallbacks(buildPoller)
    }

    private fun refreshBuild() {
        val view = buildView ?: return
        view.update(
            BuildService.getState(),
            BuildService.getPercent(),
            BuildService.getStep(),
            BuildService.getError(),
        )
    }

    private fun recordJavaException(t: Throwable) {
        javaExceptions.add("Java exception " + t.javaClass.name + ": " + t.message)
    }

    private fun diagnosticLogPaths(): List<File> {
        val bases = mutableListOf<File?>()
        bases.add(getExternalFilesDir(null))
        bases.add(filesDir)
        val names = listOf("raylegends.log", "raylegends-previous.log")
        val versions = listOf("v160", "v182", "v190")
        val paths = mutableListOf<File>()
        for (base in bases) {
            if (base == null) continue
            for (name in names) paths.add(File(base, name))
            for (version in versions) {
                val dir = File(base, version)
                if (dir.isDirectory) {
                    for (name in names) paths.add(File(dir, name))
                }
            }
        }
        return paths.filter { it.isFile }
    }

    /** Read persisted WAITDIAG v2 export from waitdiag-v2.txt in the same locations as logs. */
    private fun readPersistedWaitDiagV2(): String? {
        val bases = listOfNotNull(getExternalFilesDir(null), filesDir)
        val versions = listOf("", "v160", "v182", "v190")
        for (base in bases) {
            for (version in versions) {
                val dir = if (version.isEmpty()) base else File(base, version)
                val file = File(dir, "waitdiag-v2.txt")
                if (file.isFile) {
                    return try { file.readText() } catch (_: Exception) { null }
                }
            }
        }
        return null
    }

    private fun isCrashMarker(line: String): Boolean {
        val t = line.trim()
        return t.startsWith("=====") && t.endsWith("=====")
    }

    // Tag of a journal line: the native runtime prefixes every line with "HH:MM:SS.mmm "
    // (runtime/platform/android.c log_file_line), so the tag is not at the start of the line.
    private fun logTagLine(line: String): String {
        val t = line.trimStart()
        if (t.length > 13 && t[2] == ':' && t[5] == ':' && t[8] == '.' && t[12] == ' ') return t.substring(13)
        return t
    }

    private fun exportDiagnosticLog() {
        val message = exportDiagnosticLogToFile()
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun exportDiagnosticLogToFile(): String {
        return try {
            exportDiagnosticLogImpl()
        } catch (t: Throwable) {
            recordJavaException(t)
            "Erreur pendant l'export : " + t.message
        }
    }

    private fun exportDiagnosticLogImpl(): String {
        val src = diagnosticLogPaths().firstOrNull { it.isFile }
        if (src == null) return "Journal introuvable."
        val external = Environment.getExternalStorageDirectory()
            ?: return "Stockage externe indisponible."
        val dir = File(external, "Download")
        if (!dir.isDirectory) dir.mkdirs()
        val dst = File(dir, "raylegends-export.txt")
        val reader = src.inputStream().bufferedReader()
        val before = mutableListOf<String>()
        val crashLines = mutableListOf<String>()
        val twatchLines = mutableListOf<String>()
        val fsOpenLines = mutableListOf<String>()
        val movieLines = mutableListOf<String>()
        val audioTapLines = mutableListOf<String>()
        val frameLines = mutableListOf<String>()
        val hitchLines = mutableListOf<String>()
        val paceLines = mutableListOf<String>()
        val waitDiagLines = ArrayDeque<String>()
        var crashFound = false
        for (line in reader.lineSequence()) {
            if (!crashFound) {
                if (isCrashMarker(line)) {
                    crashFound = true
                } else {
                    before.add(line)
                    if (before.size > 500) before.removeAt(0)
                }
            } else {
                crashLines.add(line)
            }
            val tag = logTagLine(line)
            if (tag.startsWith("[twatch]")) twatchLines.add(line)
            if (tag.startsWith("[fs-open]")) fsOpenLines.add(line)
            if (tag.startsWith("[movie]")) movieLines.add(line)
            if (tag.startsWith("[audio-tap]")) audioTapLines.add(line)
            if (tag.startsWith("[frame]")) {
                frameLines.add(line)
                if (frameLines.size > 400) frameLines.removeAt(0)
            }
            if (tag.startsWith("[hitch]")) hitchLines.add(line)
            if (tag.startsWith("[pace]")) paceLines.add(line)
            if (tag.startsWith("[waitdiag]")) {
                waitDiagLines.addLast(line)
                if (waitDiagLines.size > 6000) waitDiagLines.removeFirst()
            }
        }
        val writer = FileWriter(dst)
        for (l in crashLines) writer.write(l + "\n")
        for (l in before) writer.write(l + "\n")
        writer.write("\n===== TWATCH =====\n")
        for (l in twatchLines) writer.write(l + "\n")
        writer.write("\n===== FS OPEN =====\n")
        for (l in fsOpenLines) writer.write(l + "\n")
        writer.write("\n===== MOVIE =====\n")
        for (l in movieLines) writer.write(l + "\n")
        writer.write("\n===== AUDIO TAP =====\n")
        for (l in audioTapLines) writer.write(l + "\n")
        writer.write("\n===== FRAME =====\n")
        for (l in frameLines) writer.write(l + "\n")
        writer.write("\n===== HITCH =====\n")
        for (l in hitchLines) writer.write(l + "\n")
        writer.write("\n===== PACE =====\n")
        for (l in paceLines) writer.write(l + "\n")
        writer.write("\n===== WAITDIAG =====\n")
        for (l in waitDiagLines) writer.write(l + "\n")
        writer.write("\n===== WAITDIAG v2 =====\n")
        val waitDiagV2 = try { nativeWaitDiagExport() } catch (e: UnsatisfiedLinkError) { "wait_diag not available" }
        // Fallback: if native export says disabled/no session, or only carries the independent
        // game-sleep-shortening line, try reading persisted waitdiag-v2.txt and keep that line.
        val nativeOnlySleepShort = waitDiagV2.startsWith("===== WAITDIAG v2 =====") &&
            !waitDiagV2.contains("[HITCH_SUMMARY]") && !waitDiagV2.contains("[SENDER_TABLE]")
        var finalWaitDiagV2 = waitDiagV2
        if (waitDiagV2.startsWith("wait_diag disabled") || waitDiagV2 == "wait_diag not available" || nativeOnlySleepShort) {
            val persisted = readPersistedWaitDiagV2()
            if (persisted != null) {
                val sleepShortLine = waitDiagV2.lineSequence().firstOrNull { it.startsWith("[SLEEP_SHORT]") }
                finalWaitDiagV2 = if (sleepShortLine == null) {
                    persisted
                } else {
                    val kept = persisted.lineSequence().filterNot { it.startsWith("[SLEEP_SHORT]") }.toList()
                    (kept + sleepShortLine).joinToString("\n") + "\n"
                }
            }
        }
        writer.write(finalWaitDiagV2 + "\n")
        writer.write("\n===== JAVA EXCEPTIONS =====\n")
        for (e in javaExceptions) writer.write(e + "\n")
        writer.close()
        return "Exporté : $dst"
    }

    private fun copyBuildLog() {
        Toast.makeText(this, copyBuildLogToClipboard(), Toast.LENGTH_SHORT).show()
    }

    private fun copyBuildLogToClipboard(): String {
        val text = BuildService.logText(this).ifEmpty { "Journal de construction vide." }
        val clipboard = getSystemService(ClipboardManager::class.java)
        return if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Journal de construction", text))
            "Journal copié dans le presse-papiers."
        } else {
            "Presse-papiers indisponible."
        }
    }

    private fun canManageAllFilesAccess(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        // API 30+ : l'accès « Tous les fichiers » est l'état système (Environment.isExternalStorageManager).
        return Environment.isExternalStorageManager()
    }

    private fun showAllFilesAccessDialog() {
        AlertDialog.Builder(this)
            .setTitle("Accès « Tous les fichiers »")
            .setMessage(
                "Le runtime SDL du jeu nécessite l'accès « Tous les fichiers » " +
                    "pour démarrer. Ouvrir les paramètres ?",
            )
            .setPositiveButton("Ouvrir les paramètres") { _, _ ->
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + packageName),
                    )
                )
            }
            .setNegativeButton("Annuler") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun openSettings() = show(Screen.SETTINGS)

    // ------------------------------------------------------------- Choix du dossier du jeu

    /**
     * Ouvre un dialogue pour saisir le dossier du jeu. Le dossier choisi doit
     * contenir exefs/main et romfs/ ; sinon, chaque élément manquant est affiché.
     */
    private fun chooseGameDir() {
        chooseGameDirThen { refreshLauncher("dir") }
    }

    private fun chooseGameDirThen(onDone: () -> Unit) {
        val input = EditText(this)
        input.setText(GameDir.get(this))
        AlertDialog.Builder(this)
            .setTitle(Copy.GameDirChoose)
            .setMessage(Copy.GameDirDesc)
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                val path = input.text.toString().trim()
                val problems = GameDir.problems(path)
                if (problems.isEmpty()) {
                    GameDir.set(this, path)
                    Toast.makeText(this, "Dossier du jeu enregistré : $path", Toast.LENGTH_SHORT).show()
                    onDone()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Dossier incomplet")
                        .setMessage(problems.joinToString("\n") { "- $it" })
                        .setPositiveButton("OK") { _, _ -> }
                        .show()
                }
            }
            .setNegativeButton("Annuler") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    // ------------------------------------------------------ Pont du lanceur WebView

    override fun launcherPlay(): String {
        if (!canManageAllFilesAccess()) {
            runOnUiThread { showAllFilesAccessDialog() }
            return "permission"
        }
        if (!BuildService.gameCodePresent(this)) {
            runOnUiThread { startBuild(fromLauncher = true) }
            return "build"
        }
        runOnUiThread { startActivity(Intent(this, GameActivity::class.java)) }
        return "launch"
    }

    override fun launcherVersionName(): String = versionName

    override fun launcherVersionLine(): String = versionLine

    override fun launcherGameDirInfo(): String {
        val dir = GameDir.get(this)
        val mainInfo = GameDir.inspectMain(dir)
        val mainOk = mainInfo.valid && File(dir, "exefs/main").isFile
        val romfsOk = File(dir, "romfs").isDirectory
        val problems = GameDir.problems(dir)
        return JSONObject()
            .put("dir", dir)
            .put("mainOk", mainOk)
            .put("mainLine", mainInfo.detectedLine)
            .put("romfsOk", romfsOk)
            .put("ok", problems.isEmpty())
            .put("problems", JSONArray(problems))
            .toString()
    }

    override fun launcherChooseGameDir() {
        chooseGameDirThen { refreshLauncher("dir") }
    }

    override fun launcherJournal(): String {
        val path = diagnosticLogPaths().firstOrNull { it.isFile }
        val lines = if (path != null) tailLines(path, 160) else emptyList()
        return JSONObject()
            .put("source", path?.absolutePath ?: "")
            .put("lines", JSONArray(lines))
            .toString()
    }

    private fun tailLines(file: File, maxLines: Int): List<String> {
        val maxBytes = 64 * 1024
        val length = file.length()
        val start = maxOf(0L, length - maxBytes)
        val bytes = ByteArray((length - start).toInt())
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            raf.readFully(bytes)
        }
        val lines = String(bytes, Charsets.UTF_8).split('\n').map { it.trimEnd('\r') }
        val sliced = if (start > 0 && lines.isNotEmpty()) lines.drop(1) else lines
        return sliced.filter { it.isNotEmpty() }.takeLast(maxLines)
    }

    override fun launcherExportLog(): String = exportDiagnosticLogToFile()

    override fun launcherSettings(): String {
        val root = JSONObject(GameSettingsSection.schemaJson(this))
        root.put(
            "app",
            JSONObject()
                .put("keepScreenOn", store.keepScreenOn)
                .put("animations", store.animations)
                .put("audioExport", store.audioExport),
        )
        root.put("gameDir", GameDir.get(this))
        return root.toString()
    }

    override fun launcherSetSetting(id: String, value: String): Boolean {
        val on = value == "1" || value.equals("true", ignoreCase = true)
        when (id) {
            "app.keepScreenOn" -> {
                runOnUiThread { store.keepScreenOn = on; applySettings() }
                return true
            }
            "app.animations" -> {
                runOnUiThread { store.animations = on; applySettings() }
                return true
            }
            "app.audioExport" -> {
                runOnUiThread { store.audioExport = on; applySettings() }
                return true
            }
        }
        return GameSettingsSection.writeSetting(this, id, value)
    }

    override fun launcherBuildState(): String {
        return JSONObject()
            .put("state", BuildService.getState())
            .put("percent", BuildService.getPercent())
            .put("step", BuildService.getStep())
            .put("error", BuildService.getError())
            .put("running", BuildService.isRunning())
            .put("codePresent", BuildService.gameCodePresent(this))
            .toString()
    }

    override fun launcherStartBuild() {
        startBuild(fromLauncher = true)
    }

    override fun launcherCopyBuildLog(): String = copyBuildLogToClipboard()

    private fun refreshLauncher(kind: String) {
        launcherView?.evaluateJavascript("window.RL&&RL.refresh('$kind');", null)
    }

    /** Secours automatique : l'ancien écran natif si la WebView ne démarre pas. */
    private fun onWebViewFailure() {
        if (currentScreen == Screen.HOME) show(Screen.LEGACY_HOME)
    }

    override fun launcherSafeInsets(): String {
        val density = resources.displayMetrics.density
        return JSONObject()
            .put("left", (safeLeft / density).toDouble())
            .put("top", (safeTop / density).toDouble())
            .put("right", (safeRight / density).toDouble())
            .put("bottom", (safeBottom / density).toDouble())
            .toString()
    }

    override fun launcherNativeState(): String? {
        return try {
            NativeLauncherData.read(this)
        } catch (_: Exception) {
            null
        }
    }

    private fun openDiagnostic() = show(Screen.DIAGNOSTIC)

    private fun goBack() {
        val target = history.removeLastOrNull() ?: Screen.HOME
        show(target, recordHistory = false)
    }

    private fun handleBack() {
        if (currentScreen == Screen.DIAGNOSTIC || history.isNotEmpty()) {
            goBack()
        } else {
            finish()
        }
    }

    private fun quit() {
        finishAndRemoveTask()
    }

    /**
     * Compatibilité API 26–32 uniquement. À partir d'Android 13 (API 33), et donc sur
     * Android 16, c'est le [OnBackInvokedCallback] enregistré dans [installBackHandler]
     * qui reçoit les gestes de retour : cet override n'est alors jamais appelé.
     */
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        handleBack()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val previousWidth = ui.widthPx
        val previousHeight = ui.heightPx
        ui = Ui(this)
        if (ui.widthPx == previousWidth && ui.heightPx == previousHeight) return
        applySettings()
        show(currentScreen, recordHistory = false, animate = false, force = true)
    }

    private fun installBackHandler() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val callback = OnBackInvokedCallback { handleBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback,
            )
            backCallback = callback
        }
    }

    // ---------------------------------------------------------- Diagnostic natif

    private fun buildDiagnostic(): View {
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        frame.addView(
            Screens.diagnosticOverlay(this, ui, ::goBack, ::exportDiagnosticLog),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        return frame
    }

    // ------------------------------------------------------------- Réglages

    private fun applySettings() {
        if (store.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        background.animationsEnabled = store.animations
        applyAudioExportEnv()
    }

    private fun applyAudioExportEnv() {
        if (!store.audioExport) {
            // Désactivé : efface les variables pour qu'aucune capture ni fichier ne soit créé,
            // même si l'option vient d'être désactivée dans la même session.
            try {
                Os.setenv("LARECOMP_AUDIO_WAV", "", true)
                Os.setenv("LARECOMP_AUDIO_TAPS", "0", true)
                Os.setenv("LARECOMP_AUDIO_TAPS_DIR", "", true)
            } catch (_: Exception) {
                // setenv échoue rarement sur ces clés
            }
            return
        }
        try {
            val external = Environment.getExternalStorageDirectory() ?: return
            val dir = File(external, "Download")
            if (!dir.isDirectory) dir.mkdirs()
            val path = File(dir, "raylegends-audio.wav").absolutePath
            Os.setenv("LARECOMP_AUDIO_WAV", path, true)
            val taps = File(dir, "raylegends-audio-taps")
            if (!taps.isDirectory) taps.mkdirs()
            Os.setenv("LARECOMP_AUDIO_TAPS", "1", true)
            Os.setenv("LARECOMP_AUDIO_TAPS_DIR", taps.absolutePath, true)
        } catch (_: Exception) {
            // setenv échoue rarement sur ces clés
        }
    }

    // -------------------------------------------------------------- Divers

    private fun loadVersion() {
        try {
            val info = packageManager.getPackageInfo(packageName, 0)
            versionName = info.versionName ?: versionName
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        } catch (_: Exception) {
            // Conserve les valeurs de repli définies au-dessus.
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() = applyImmersive(true)

    private fun applyImmersive(hide: Boolean) {
        // Le lanceur occupe toujours tout l'écran : barres masquées en permanence.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        launcherView?.onResume()
        if (currentScreen == Screen.BUILD) {
            refreshBuild()
            if (BuildService.isRunning()) startBuildPolling()
        }
    }

    override fun onPause() {
        launcherView?.onPause()
        stopBuildPolling()
        super.onPause()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (launcherView?.handleActivityResult(requestCode, resultCode, data) == true) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        launcherView?.destroyLauncher()
        launcherView = null
        stopBuildPolling()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
        }
        backCallback = null
        super.onDestroy()
    }

    private external fun nativeStart(surface: Surface)
    private external fun nativeStop()
    private external fun nativeWaitDiagExport(): String

    companion object {
        private const val REQUEST_POST_NOTIFICATIONS = 1001
        val javaExceptions = mutableListOf<String>()

        init {
            System.loadLibrary("rl_runtime")
            System.loadLibrary("main")
        }
    }
}
