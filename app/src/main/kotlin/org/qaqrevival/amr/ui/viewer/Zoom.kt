package org.qaqrevival.amr.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.ui.BackHandler

/** How far a preview is zoomed in and moved, about its centre. */
@Stable
class ZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    val zoomed: Boolean get() = scale > 1.01f

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    /** Zooms by [zoom] keeping the point under [centroid] still, then moves by [pan]. */
    fun transform(zoom: Float, pan: Offset, centroid: Offset, size: IntSize) {
        // Once every finger is up there is no centre to zoom about; skip rather than move by NaN.
        if (!centroid.isSpecified || zoom.isNaN() || zoom <= 0f || !pan.isSpecified) return
        val newScale = (scale * zoom).coerceIn(1f, MAX)
        val center = Offset(size.width / 2f, size.height / 2f)
        var next = offset + (centroid - center - offset) * (1 - newScale / scale) + pan
        val limitX = (newScale - 1) * size.width / 2
        val limitY = (newScale - 1) * size.height / 2
        next = Offset(next.x.coerceIn(-limitX, limitX), next.y.coerceIn(-limitY, limitY))
        scale = newScale
        offset = if (newScale <= 1f) Offset.Zero else next
    }

    fun toggle(at: Offset, size: IntSize) {
        if (zoomed) reset() else transform(DOUBLE_TAP / scale, Offset.Zero, at, size)
    }

    private companion object {
        const val MAX = 8f
        const val DOUBLE_TAP = 2.5f
    }
}

/**
 * Pinch to zoom, double-tap to zoom in or back, [onTap] for a single tap. One finger only moves
 * a zoomed picture; otherwise it is left to the page, which scrolls or turns its tabs.
 */
fun Modifier.zoomable(state: ZoomState, onTap: (() -> Unit)? = null): Modifier = this
    .pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val event = awaitPointerEvent()
                val fingers = event.changes.count { it.pressed }
                if (fingers >= 2 || (fingers == 1 && state.zoomed)) {
                    state.transform(event.calculateZoom(), event.calculatePan(), event.calculateCentroid(useCurrent = true), size)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
    .pointerInput(state, onTap) {
        detectTapGestures(
            onDoubleTap = { state.toggle(it, size) },
            onTap = { onTap?.invoke() },
        )
    }

/** Applies [state] to what is drawn. */
fun Modifier.zoomed(state: ZoomState): Modifier = graphicsLayer {
    scaleX = state.scale
    scaleY = state.scale
    translationX = state.offset.x
    translationY = state.offset.y
}

/**
 * Opens content over the whole screen; given by [FullscreenHost]. Called with just the content it
 * zooms that; [open] can add controls that stay at the bottom, unzoomed.
 */
class Fullscreen internal constructor(private val show: (FullscreenContent) -> Unit) {
    fun open(controls: (@Composable () -> Unit)?, content: @Composable (Modifier) -> Unit) = show(FullscreenContent(content, controls))

    operator fun invoke(content: @Composable (Modifier) -> Unit) = open(null, content)
}

internal class FullscreenContent(val content: @Composable (Modifier) -> Unit, val controls: (@Composable () -> Unit)?)

val LocalFullscreen = staticCompositionLocalOf { Fullscreen {} }

/**
 * Lets previews inside [content] open over the whole screen, on black, where they zoom the same
 * way; a tap or back closes it.
 */
@Composable
fun FullscreenHost(content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf<FullscreenContent?>(null) }
    val fullscreen = remember { Fullscreen { shown = it } }
    CompositionLocalProvider(LocalFullscreen provides fullscreen) {
        Box(Modifier.fillMaxSize()) {
            content()
            shown?.let { body ->
                BackHandler(enabled = true) { shown = null }
                val state = remember(body) { ZoomState() }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    Box(
                        Modifier.fillMaxSize().zoomable(state) { shown = null },
                        contentAlignment = Alignment.Center,
                    ) {
                        body.content(Modifier.fillMaxSize().zoomed(state))
                    }
                    body.controls?.let { controls ->
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(bottom = 12.dp)
                                // Taps between the controls must not close the view.
                                .pointerInput(Unit) { detectTapGestures { } },
                        ) {
                            controls()
                        }
                    }
                }
            }
        }
    }
}
