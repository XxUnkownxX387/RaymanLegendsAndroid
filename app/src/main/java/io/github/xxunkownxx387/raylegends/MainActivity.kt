package io.github.xxunkownxx387.raylegends

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * Mission 1 — coquille Android minimale.
 *
 * Elle ne contient aucune logique de jeu : elle crée une surface et la transmet au runtime
 * natif, qui initialise Vulkan et affiche une couleur unie (preuve de bout en bout).
 */
class MainActivity : Activity(), SurfaceHolder.Callback {

    private lateinit var surfaceView: SurfaceView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        setContentView(surfaceView)
        hideSystemBars()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        nativeStart(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        // La recréation de swapchain est gérée côté natif (VK_ERROR_OUT_OF_DATE_KHR).
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Doit être terminé avant que le système ne détruise la surface.
        nativeStop()
    }

    override fun onDestroy() {
        nativeStop()
        super.onDestroy()
    }

    private external fun nativeStart(surface: Surface)
    private external fun nativeStop()

    companion object {
        init {
            System.loadLibrary("rl_runtime")
        }
    }
}
