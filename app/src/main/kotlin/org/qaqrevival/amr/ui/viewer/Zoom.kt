package org.qaqrevival.amr.ui.viewer

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import kotlin.math.abs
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
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import org.qaqrevival.amr.ui.BackHandler
import top.yukonga.miuix.kmp.basic.Text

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
fun Modifier.zoomable(
    state: ZoomState, onTap: (() -> Unit)? = null,
    dragHandle: ((Offset, IntSize) -> ((Offset) -> Unit)?)? = null,
): Modifier = this
    .pointerInput(state, dragHandle) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // Pick a handle at touch-down in viewport coordinates. It owns the
            // drag even when zoomed, until a second finger starts a pinch.
            var drag = dragHandle?.invoke(down.position, size)
            do {
                val event = awaitPointerEvent()
                val fingers = event.changes.count { it.pressed }
                if (fingers >= 2) drag = null
                if (fingers == 1 && drag != null) {
                    val change = event.changes.first { it.pressed }
                    if (change.positionChanged()) {
                        drag(change.position)
                        change.consume()
                    }
                } else if (fingers >= 2 || (fingers == 1 && state.zoomed)) {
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

/** Which preview is shown over the whole screen; a page without a host shows none. */
@Stable
internal class Fullscreen(val enabled: Boolean) {
    var shown by mutableStateOf<PreviewSlot?>(null)
        private set

    fun show(slot: PreviewSlot) {
        if (enabled) shown = slot
    }

    fun close() {
        shown = null
    }
}

internal class FullscreenContent(val content: @Composable (Modifier) -> Unit, val controls: @Composable () -> Unit)
internal val LocalFullscreen = staticCompositionLocalOf { Fullscreen(enabled = false) }

private val PageGap = 24.dp

/** Lets the previews in [content] open over all of it; inside another host they open over all of that one. */
@Composable
fun FullscreenHost(content: @Composable () -> Unit) {
    if (LocalFullscreen.current.enabled) return content()
    val fullscreen = remember { Fullscreen(enabled = true) }
    CompositionLocalProvider(LocalFullscreen provides fullscreen) {
        Box(Modifier.fillMaxSize()) {
            content()
            fullscreen.shown?.let { root -> FullscreenView(root, fullscreen::close) }
        }
    }
}

/**
 * One preview over the whole screen, with the choices its card has: those above the picture at
 * the top, those below it and the playback controls at the bottom. A sideways drag turns the page
 * as a pager does: the next one comes in beside it, through every choice in turn.
 */
@Composable
private fun FullscreenView(root: PreviewSlot, onClose: () -> Unit) {
    BackHandler(enabled = true, onBack = onClose)
    val scope = rememberCoroutineScope()
    // How far the page is dragged, and the page a swipe ended on until the card's own pagers follow.
    var drag by remember(root) { mutableFloatStateOf(0f) }
    var landing by remember(root) { mutableStateOf<PreviewSlot?>(null) }
    var settling by remember(root) { mutableStateOf<Job?>(null) }
    val moving by remember(root) { derivedStateOf { drag != 0f } }
    val current = landing ?: root.selected
    val next = root.children?.peek(1)
    val previous = root.children?.peek(-1)
    val zoom = remember(current) { ZoomState() }
    val levels = generateSequence(root.children) { it.current.children }.filter { (it.labels?.size ?: 0) > 1 }.toList()
    val strips = remember { StripHost() }
    var top by remember { mutableIntStateOf(0) }
    var bottom by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val span = constraints.maxWidth + with(density) { PageGap.toPx() }

        /** Lets the page go to the next ([direction] 1), the one before (-1), or back where it was (0). */
        fun settle(direction: Int) {
            // Asked for now, not when this was composed: the pages have turned since.
            val target = if (direction == 0) null else root.children?.peek(direction)
            settling = scope.launch {
                if (target == null) {
                    animate(drag, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ -> drag = value }
                    return@launch
                }
                animate(drag, -direction * span, animationSpec = tween(200)) { value, _ -> drag = value }
                withContext(NonCancellable) {
                    // In one step: the page that slid in is the one shown, where it came to rest.
                    Snapshot.withMutableSnapshot {
                        landing = target
                        drag = 0f
                    }
                    root.children?.step(direction)
                    withTimeoutOrNull(600) { snapshotFlow { root.selected }.first { it === target } }
                    landing = null
                }
            }
        }

        val paging = Modifier.pointerInput(root, zoom, span) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // A finger put down on a page still sliding takes it from where it is.
                settling?.cancel()
                val tracker = VelocityTracker()
                val start = drag
                var horizontal = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.singleOrNull() ?: break
                    if (change.isConsumed || zoom.zoomed || landing != null) break
                    tracker.addPosition(change.uptimeMillis, change.position)
                    if (!change.pressed) break
                    val delta = change.position - down.position
                    if (!horizontal && delta.getDistance() > viewConfiguration.touchSlop) {
                        if (abs(delta.y) >= abs(delta.x)) break
                        horizontal = true
                    }
                    if (horizontal) {
                        val to = start + delta.x
                        // Nothing that way: the page gives a little and comes back.
                        val end = root.children?.peek(if (to < 0) 1 else -1) == null
                        drag = if (end) to * 0.3f else to
                        change.consume()
                    }
                }
                if (drag != 0f) {
                    val velocity = tracker.calculateVelocity().x
                    val far = abs(drag) > size.width * 0.22f
                    val flung = abs(velocity) > 500.dp.toPx() && (velocity < 0) == (drag < 0)
                    settle(if (far || flung) (if (drag < 0) 1 else -1) else 0)
                }
            }
        }

        Box(
            Modifier.fillMaxSize()
                .padding(top = with(density) { top.toDp() }, bottom = with(density) { bottom.toDp() })
                .clipToBounds().then(paging),
        ) {
            val pages = buildList {
                if (moving && previous != null && previous !== current) add(previous to -1)
                add(current to 0)
                if (moving && next != null && next !== current) add(next to 1)
            }
            for ((slot, position) in pages) key(slot) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer { translationX = drag + position * span }
                        .then(if (position == 0) Modifier.zoomable(zoom, onClose) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    val body = slot.renderer
                    if (body == null) Text(stringResource(R.string.viewer_loading), color = Color.White)
                    else body.content(Modifier.fillMaxSize().then(if (position == 0) Modifier.zoomed(zoom) else Modifier))
                }
            }
        }
        // The choices read on black as they do on a card in the dark theme.
        MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.Dark) }) {
            CompositionLocalProvider(LocalStripHost provides strips) {
                val swallow = Modifier.pointerInput(Unit) { detectTapGestures { } }
                Column(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().onSizeChanged { top = it.height }
                        .background(Color.Black.copy(alpha = 0.6f)).statusBarsPadding().then(swallow),
                ) {
                    for (level in levels.filter { !it.below }) key(level) {
                        ChoiceStrip(level.labels.orEmpty(), level.index, marked = level.marked) { level.select(it) }
                    }
                }
                Column(
                    // Opened to show all its choices, a strip lies over the picture instead of squeezing it.
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { if (strips.expanded == 0) bottom = it.height }
                        .background(Color.Black.copy(alpha = 0.6f)).navigationBarsPadding().padding(bottom = 8.dp).then(swallow),
                ) {
                    for (level in levels.filter { it.below }) key(level) {
                        ChoiceStrip(level.labels.orEmpty(), level.index, marked = level.marked) { level.select(it) }
                    }
                    current.renderer?.controls?.invoke()
                }
            }
        }
    }
}
