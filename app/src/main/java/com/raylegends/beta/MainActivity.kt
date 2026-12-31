package com.raylegends.beta

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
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
import com.raylegends.beta.ui.Palette
import com.raylegends.beta.ui.Screen
import com.raylegends.beta.ui.Screens
import com.raylegends.beta.ui.Ui
import com.raylegends.beta.ui.launcher.LauncherHomeActions
import com.raylegends.beta.ui.launcher.LauncherHomeSession
import com.raylegends.beta.ui.launcher.LauncherInsets
import com.raylegends.beta.ui.launcher.LauncherStore
import com.raylegends.beta.ui.launcher.NativeLauncherHome

/**
 * Menu d'accueil de RaymanLegendsAndroid.
 *
 * L'activité ne contient toujours aucune logique de jeu. Elle héberge :
 * - les écrans d'accueil, d'information et de paramètres (vues Android natives) ;
 * - un diagnostic sans vue de surface ni lancement Vulkan : export du journal et retour ;
 *   le pont JNI existant (`nativeStart` / `nativeStop`) reste déclaré sans changer
 *   `librl_runtime.so`.
 */
class MainActivity : ComponentActivity(), LauncherHost, LauncherHomeActions {

    private lateinit var ui: Ui
    private lateinit var store: SettingsStore
    private lateinit var background: ArtworkBackdropView
    private lateinit var content: FrameLayout

    private var currentView: View? = null
    private var launcherView: LauncherWebView? = null
    private var migrationView: LauncherWebView? = null
    private var homeView: ComposeView? = null
    private var homeSession: LauncherHomeSession? = null
    private var launcherStore: LauncherStore? = null
    private val homeInsets = mutableStateOf(LauncherInsets())
    @Volatile private var safeInsetsPx = LauncherInsets()
    @Volatile private var safeInsetsDp = LauncherInsets()
    private var launcherPage: String? = null
    @Volatile private var resumed = false
    @Volatile private var immersive = true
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
        launcherStore = LauncherStore(this)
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
            updateSafeInsets(insets)
            insets
        }
        setContentView(root)
        hideSystemBars()
        applySettings()
        installBackHandler()
        show(Screen.HOME, recordHistory = false, animate = false)
        startMigrationIfNeeded()
    }

    // ------------------------------------------------------------- Navigation

    private fun show(
        target: Screen,
        recordHistory: Boolean = true,
        animate: Boolean? = null,
        force: Boolean = false,
    ) {
        if (!force && currentView != null && target == currentScreen) return
        if (launcherPage != null) closeLauncherPage(sync = false)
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
            Screen.HOME -> ensureHomeView()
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
            applyContentInsets()
            return
        }
        currentView = next
        applyContentInsets()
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

    private fun ensureHomeView(): View {
        val session = homeSession ?: LauncherHomeSession(
            this,
            launcherStore ?: LauncherStore(this).also { launcherStore = it },
            this,
            versionName,
            versionLine,
        ).also {
            homeSession = it
            it.setAnimationsEnabledValue(store.animations)
            it.refreshFromStore(store.animations)
        }
        val existing = homeView
        if (existing != null) return existing
        val view = ComposeView(this)
        view.setContent {
            NativeLauncherHome(session = session, insets = homeInsets.value)
        }
        homeView = view
        return view
    }

    private fun startMigrationIfNeeded() {
        val launcherStore = launcherStore ?: return
        if (launcherStore.migratedFromWebView || migrationView != null) return
        val view = LauncherWebView(this, this)
        migrationView = view
        view.alpha = 0f
        content.addView(view, FrameLayout.LayoutParams(1, 1))
    }

    private fun destroyMigrationView() {
        migrationView?.let { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroyLauncher()
        }
        migrationView = null
    }

    private fun ensureLauncherView(): LauncherWebView =
        launcherView ?: LauncherWebView(this, this).also { launcherView = it }

    private fun openLauncherPage(page: String) {
        if (page.isBlank()) return
        val view = ensureLauncherView()
        launcherPage = page
        if (view.parent == null) {
            content.addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        view.visibility = View.VISIBLE
        applyContentInsets()
        homeSession?.setPausedValue(true)
        view.showPage(page)
        if (resumed) view.onResume()
    }

    private fun closeLauncherPage(sync: Boolean) {
        if (launcherPage == null) return
        val view = launcherView
        launcherPage = null
        // Demande l'état avant de mettre la WebView en pause pour ne perdre aucun réglage.
        if (sync && view != null) syncFromLauncherWebView(view)
        if (view != null) {
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.onPause()
        }
        applyContentInsets()
        if (resumed && currentScreen == Screen.HOME) {
            homeSession?.setPausedValue(false)
        }
    }

    private fun syncFromLauncherWebView(view: LauncherWebView) {
        view.exportState { raw ->
            if (raw == null) return@exportState
            if (applyStateSnapshot(raw)) {
                runOnUiThread {
                    homeSession?.refreshFromStore(store.animations)
                }
            }
        }
    }

    private fun applyStateSnapshot(state: String): Boolean = try {
        val json = JSONObject(state)
        val values = json.optJSONObject("values")
        if (values != null) {
            val map = HashMap<String, String?>()
            val keys = values.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = if (values.isNull(key)) null else values.optString(key)
            }
            launcherStore?.applyMigrationValues(map)
        }
        if (json.has("pics")) launcherStore?.picsJson = json.optString("pics", "")
        if (json.has("hero")) launcherStore?.heroData = json.optString("hero", "")
        if (json.has("fx")) launcherStore?.fxJson = json.optString("fx", "")
        true
    } catch (_: Exception) {
        false
    }

    private fun updateSafeInsets(insets: WindowInsets) {
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            left = bars.left
            top = bars.top
            right = bars.right
            bottom = bars.bottom
        } else {
            @Suppress("DEPRECATION")
            left = insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            right = insets.systemWindowInsetRight
            @Suppress("DEPRECATION")
            bottom = insets.systemWindowInsetBottom
        }
        safeInsetsPx = LauncherInsets(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        safeInsetsDp = LauncherInsets(
            left / density,
            top / density,
            right / density,
            bottom / density,
        )
        homeInsets.value = safeInsetsPx
        applyContentInsets()
        launcherView?.requestFit()
    }

    private fun applyContentInsets() {
        val ownSafeArea = currentScreen == Screen.HOME || launcherPage != null
        val i = safeInsetsPx
        if (ownSafeArea) {
            content.setPadding(0, 0, 0, 0)
        } else {
            content.setPadding(i.left.toInt(), i.top.toInt(), i.right.toInt(), i.bottom.toInt())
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

    private fun isCrashMarker(line: String): Boolean {
        val t = line.trim()
        return t.startsWith("=====") && t.endsWith("=====")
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
        val hitchLines = mutableListOf<String>()
        val paceLines = mutableListOf<String>()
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
            if (line.trim().startsWith("[twatch]")) twatchLines.add(line)
            if (line.trim().startsWith("[fs-open]")) fsOpenLines.add(line)
            if (line.trim().startsWith("[movie]")) movieLines.add(line)
            if (line.trim().startsWith("[audio-tap]")) audioTapLines.add(line)
            if (line.trim().startsWith("[hitch]")) hitchLines.add(line)
            if (line.trim().startsWith("[pace]")) paceLines.add(line)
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
        writer.write("\n===== HITCH =====\n")
        for (l in hitchLines) writer.write(l + "\n")
        writer.write("\n===== PACE =====\n")
        for (l in paceLines) writer.write(l + "\n")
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

    override fun launcherOpenLegacy() = show(Screen.LEGACY_HOME)

    // ------------------------------------------------- Actions du lanceur natif

    override fun onPlay() {
        if (!canManageAllFilesAccess()) {
            showAllFilesAccessDialog()
            return
        }
        if (!BuildService.gameCodePresent(this)) {
            openLauncherPage("build")
            startBuild(fromLauncher = true)
            return
        }
        startActivity(Intent(this, GameActivity::class.java))
    }

    override fun onOpenPage(page: String) {
        when (page) {
            "gal", "set", "dir", "log", "build" -> openLauncherPage(page)
            else -> launcherOpenLegacy()
        }
    }

    override fun onOpenLegacy() = launcherOpenLegacy()

    override fun isFullscreen(): Boolean = true

    override fun setFullscreen(on: Boolean) = applyImmersive(true)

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

    override fun launcherIsFullscreen(): Boolean = true

    override fun launcherSetFullscreen(on: Boolean) = applyImmersive(true)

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

    override fun launcherImportState(state: String): Boolean {
        val launcherStore = launcherStore ?: return false
        if (launcherStore.migratedFromWebView) return false
        if (!applyStateSnapshot(state)) return false
        launcherStore.migratedFromWebView = true
        runOnUiThread {
            destroyMigrationView()
            homeSession?.refreshFromStore(store.animations)
        }
        return true
    }

    override fun launcherSafeInsets(): String {
        val i = safeInsetsDp
        return JSONObject()
            .put("left", i.left.toDouble())
            .put("top", i.top.toDouble())
            .put("right", i.right.toDouble())
            .put("bottom", i.bottom.toDouble())
            .toString()
    }

    override fun launcherClosePage() {
        runOnUiThread { closeLauncherPage(sync = true) }
    }

    private fun refreshLauncher(kind: String) {
        launcherView?.refresh(kind)
    }

    private fun openDiagnostic() = show(Screen.DIAGNOSTIC)

    private fun goBack() {
        val target = history.removeLastOrNull() ?: Screen.HOME
        show(target, recordHistory = false)
    }

    private fun handleBack() {
        if (launcherPage != null) {
            closeLauncherPage(sync = true)
            return
        }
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
        homeSession?.setAnimationsEnabledValue(store.animations)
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

    @Suppress("DEPRECATION")
    private fun applyImmersive(hide: Boolean) {
        // Le lanceur occupe toujours tout l'écran : barres masquées et encoche incluse.
        immersive = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        hideSystemBars()
        migrationView?.onResume()
        if (launcherPage != null) {
            launcherView?.onResume()
            homeSession?.setPausedValue(true)
        } else {
            launcherView?.onPause()
            if (currentScreen == Screen.HOME) homeSession?.setPausedValue(false)
        }
        if (currentScreen == Screen.BUILD) {
            refreshBuild()
            if (BuildService.isRunning()) startBuildPolling()
        }
    }

    override fun onPause() {
        resumed = false
        homeSession?.setPausedValue(true)
        migrationView?.onPause()
        launcherView?.onPause()
        stopBuildPolling()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (launcherView?.handleActivityResult(requestCode, resultCode, data) == true) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        homeSession?.setPausedValue(true)
        destroyMigrationView()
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

    companion object {
        private const val REQUEST_POST_NOTIFICATIONS = 1001
        val javaExceptions = mutableListOf<String>()

        init {
            System.loadLibrary("rl_runtime")
            System.loadLibrary("main")
        }
    }
}
