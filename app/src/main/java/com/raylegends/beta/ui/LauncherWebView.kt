package com.raylegends.beta.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Hôte WebView du lanceur embarqué (`assets/launcher/index.html`).
 *
 * Le fichier est chargé hors ligne depuis les assets de l'APK ; aucune ressource
 * distante n'est nécessaire (police Saira et illustrations SVG incluses).
 */
@SuppressLint("SetJavaScriptEnabled")
class LauncherWebView(
    private val activity: Activity,
    private val onLegacy: () -> Unit,
) : WebView(activity) {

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
        }
        webChromeClient = WebChromeClient()
        addJavascriptInterface(Bridge(), "RayLegends")
        loadUrl(ASSET_URL)
    }

    /** Pont JavaScript minimal pour l'écran de repli natif. */
    inner class Bridge {
        @JavascriptInterface
        fun openLegacy() {
            post { onLegacy() }
        }
    }

    companion object {
        const val ASSET_PREFIX = "file:///android_asset/launcher/"
        const val ASSET_URL = ASSET_PREFIX + "index.html"
    }
}
