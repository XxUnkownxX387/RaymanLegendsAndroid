package com.raylegends.beta.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/** Fonctionnalités Android exposées au lanceur WebView. */
interface LauncherHost {
    fun launcherOpenLegacy()
    fun launcherPlay(): String
    fun launcherVersionName(): String
    fun launcherVersionLine(): String
    fun launcherGameDirInfo(): String
    fun launcherChooseGameDir()
    fun launcherJournal(): String
    fun launcherExportLog(): String
    fun launcherIsFullscreen(): Boolean
    fun launcherSetFullscreen(on: Boolean)
    fun launcherSettings(): String
    fun launcherSetSetting(id: String, value: String): Boolean
    fun launcherBuildState(): String
    fun launcherStartBuild()
    fun launcherCopyBuildLog(): String
    fun launcherImportState(state: String): Boolean
    fun launcherSafeInsets(): String
    fun launcherClosePage()
}

/**
 * Hôte WebView du lanceur embarqué (`assets/launcher/index.html`).
 *
 * Le fichier est chargé hors ligne depuis les assets de l'APK ; aucune ressource
 * distante n'est nécessaire (police Saira et illustrations SVG incluses). Le pont
 * `RayLegends` donne au JavaScript les actions réelles (jeu, dossier, journal,
 * plein écran) et le sélecteur de fichiers Android pour la galerie/musique.
 */
@SuppressLint("SetJavaScriptEnabled")
class LauncherWebView(
    private val activity: Activity,
    private val host: LauncherHost,
) : WebView(activity) {

    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var pageLoaded = false
    private var pendingPage: String? = null
    private val pendingScripts = ArrayDeque<String>()

    init {
        setBackgroundColor(Color.parseColor("#101116"))
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            builtInZoomControls = false
            displayZoomControls = false
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString() ?: return true
                return !url.startsWith(ASSET_PREFIX)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageLoaded = true
                pendingPage?.let { page ->
                    pendingPage = null
                    evaluateJavascript("window.RL&&RL.show('$page');", null)
                }
                while (pendingScripts.isNotEmpty()) {
                    evaluateJavascript(pendingScripts.removeFirst(), null)
                }
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                return try {
                    activity.startActivityForResult(
                        Intent.createChooser(intent, "Choisir un fichier"),
                        REQUEST_FILE_CHOOSER,
                    )
                    true
                } catch (_: Exception) {
                    pendingFileCallback = null
                    filePathCallback?.onReceiveValue(null)
                    false
                }
            }
        }
        addJavascriptInterface(Bridge(), "RayLegends")
        loadUrl(ASSET_URL)
    }

    /** À appeler depuis [Activity.onActivityResult]. */
    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_FILE_CHOOSER) return false
        val callback = pendingFileCallback ?: return true
        pendingFileCallback = null
        val result = if (resultCode == Activity.RESULT_OK) {
            FileChooserParams.parseResult(resultCode, data)
        } else {
            null
        }
        callback.onReceiveValue(result)
        return true
    }

    /** Affiche une page de la maquette (gal/set/dir/log/build), même avant la fin du chargement. */
    fun showPage(page: String) {
        if (page.isBlank()) return
        if (pageLoaded) {
            evaluateJavascript("window.RL&&RL.show('$page');", null)
        } else {
            pendingPage = page
        }
    }

    fun evaluate(script: String) {
        if (pageLoaded) evaluateJavascript(script, null) else pendingScripts.addLast(script)
    }

    /** Demande l'état courant (JSON) au JavaScript pour le synchroniser vers le natif. */
    fun exportState(onState: (String?) -> Unit) {
        if (!pageLoaded) {
            onState(null)
            return
        }
        evaluateJavascript("(window.RL&&RL.exportState)?RL.exportState():null") { raw ->
            onState(decodeJsString(raw))
        }
    }

    fun refresh(kind: String) {
        evaluate("window.RL&&RL.refresh('$kind');")
    }

    fun requestFit() {
        evaluate("window.RL&&RL.fit&&RL.fit();")
    }

    private fun decodeJsString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return try {
            org.json.JSONObject("{\"v\":$raw}").optString("v").takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    fun destroyLauncher() {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        pageLoaded = false
        pendingPage = null
        pendingScripts.clear()
        stopLoading()
        removeJavascriptInterface("RayLegends")
        destroy()
    }

    /** Pont JavaScript `window.RayLegends`. */
    inner class Bridge {
        @JavascriptInterface
        fun openLegacy() {
            post { host.launcherOpenLegacy() }
        }

        @JavascriptInterface
        fun play(): String = host.launcherPlay()

        @JavascriptInterface
        fun getVersionName(): String = host.launcherVersionName()

        @JavascriptInterface
        fun getVersionLine(): String = host.launcherVersionLine()

        @JavascriptInterface
        fun getGameDirInfo(): String = host.launcherGameDirInfo()

        @JavascriptInterface
        fun chooseGameDir() {
            post { host.launcherChooseGameDir() }
        }

        @JavascriptInterface
        fun getJournal(): String = host.launcherJournal()

        @JavascriptInterface
        fun exportLog(): String = host.launcherExportLog()

        @JavascriptInterface
        fun isFullscreen(): Boolean = host.launcherIsFullscreen()

        @JavascriptInterface
        fun setFullscreen(on: Boolean) {
            post { host.launcherSetFullscreen(on) }
        }

        @JavascriptInterface
        fun getSettings(): String = host.launcherSettings()

        @JavascriptInterface
        fun setSetting(id: String, value: String): Boolean = host.launcherSetSetting(id, value)

        @JavascriptInterface
        fun getBuildState(): String = host.launcherBuildState()

        @JavascriptInterface
        fun startBuild() {
            post { host.launcherStartBuild() }
        }

        @JavascriptInterface
        fun copyBuildLog(): String = host.launcherCopyBuildLog()

        @JavascriptInterface
        fun importState(state: String): Boolean = host.launcherImportState(state)

        @JavascriptInterface
        fun getInsets(): String = host.launcherSafeInsets()

        @JavascriptInterface
        fun closePage() {
            post { host.launcherClosePage() }
        }
    }

    companion object {
        const val ASSET_PREFIX = "file:///android_asset/launcher/"
        const val ASSET_URL = ASSET_PREFIX + "index.html"
        private const val REQUEST_FILE_CHOOSER = 1002
    }
}
