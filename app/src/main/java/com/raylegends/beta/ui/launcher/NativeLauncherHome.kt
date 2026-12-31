package com.raylegends.beta.ui.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Accueil natif en Jetpack Compose.
 *
 * Le Canvas ne lit l'état de [LauncherHomeSession] qu'en phase de dessin (`onDraw`),
 * ce qui évite toute recomposition à chaque image. La boucle d'animation
 * `withFrameNanos` est annulée quand l'écran est masqué ou mis en pause, et les
 * images personnelles sont décodées hors du fil principal.
 */
@Composable
fun NativeLauncherHome(
    session: LauncherHomeSession,
    insets: LauncherInsets,
    modifier: Modifier = Modifier,
) {
    val renderer = remember(session) {
        LauncherHomeRenderer(LauncherFonts(session.appContext))
    }
    val paused = session.paused

    LaunchedEffect(session) {
        session.markInitialized()
    }

    LaunchedEffect(session.mediaGeneration) {
        val generation = session.mediaGeneration
        val store = session.launcherStore
        val loaded = withContext(Dispatchers.IO) { LauncherMediaLoader.load(store) }
        if (generation == session.mediaGeneration) {
            session.onMediaLoaded(loaded)
        }
    }

    LaunchedEffect(session, paused) {
        if (!paused) {
            while (true) {
                withFrameNanos { frameNs ->
                    session.tick(frameNs)
                }
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(session, insets) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun logical(x: Float, y: Float): Pair<Float, Float> {
                        val framing = LauncherViewport.fit(
                            size.width.toFloat(),
                            size.height.toFloat(),
                            insets,
                        )
                        return LauncherViewport.toLogical(framing, x, y)
                    }
                    val start = logical(down.position.x, down.position.y)
                    session.onPointerDown(start.first, start.second)
                    down.consume()
                    var pointerId = down.id
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId }
                        if (change == null) {
                            session.onPointerCancel()
                            break
                        }
                        val point = logical(change.position.x, change.position.y)
                        if (!change.pressed) {
                            session.onPointerUp(point.first, point.second)
                            break
                        }
                        session.onPointerMove(point.first, point.second)
                        change.consume()
                    }
                }
            },
    ) {
        drawIntoCanvas { canvas ->
            renderer.draw(
                canvas = canvas.nativeCanvas,
                width = size.width,
                height = size.height,
                insets = insets,
                session = session,
            )
        }
    }
}
