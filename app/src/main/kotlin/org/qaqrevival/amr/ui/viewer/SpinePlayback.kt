package org.qaqrevival.amr.ui.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import org.qaqrevival.amr.unity.spine.SpineAnimator
import org.qaqrevival.amr.unity.spine.SpineMesh
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.viewer.LoadedSpine
import org.qaqrevival.amr.viewer.startAnimation

/**
 * One skeleton being played: which animation, where in it, and whether time runs. Stages draw it
 * (the one on the page and the one over the whole screen share it); the controls change it.
 */
@Stable
class SpinePlayback(val spine: LoadedSpine, looping: Boolean = false) {
    val animator = SpineAnimator(spine.data)
    val mesh = SpineMesh()
    // The card and full-screen stage share the same camera or sampled pose bounds.
    internal var bounds by mutableStateOf(spine.entry.view)

    var animation by mutableStateOf(startAnimation(spine))
        private set
    var playing by mutableStateOf(true)
        private set
    var looping by mutableStateOf(looping)
        private set

    /** Seconds into the animation, within one loop. */
    var time by mutableFloatStateOf(0f)
        private set
    val duration: Float get() = animator.current?.duration ?: 0f

    /** Counts the frames built, so stages redraw when it changes. */
    var frame by mutableLongStateOf(0L)
        private set
    private var dirty by mutableStateOf(true)
    internal val needsFrame: Boolean get() = playing || dirty

    init {
        animator.play(animation, loop = looping, crossfade = false)
    }

    fun play(name: String) {
        animation = name
        animator.play(name, loop = looping, crossfade = frame > 0)
        time = 0f
        playing = true
        dirty = true
    }

    /** Keep the visible position when changing modes; enabling repeat at the end starts it again. */
    fun updateLooping(value: Boolean) {
        if (looping == value) return
        val restart = value && duration > 0f && time >= duration
        looping = value
        animator.play(animation, loop = value, crossfade = false)
        animator.seek(if (restart) 0f else time)
        time = animator.time
        if (restart) playing = true
        dirty = true
    }

    fun pause() { playing = false }

    fun resume() {
        if (duration > 0f && time >= duration) {
            animator.seek(0f)
            time = 0f
            dirty = true
        }
        playing = true
    }

    fun toggle() { if (playing) pause() else resume() }

    /** Shows the pose [seconds] into the animation. */
    fun seek(seconds: Float) {
        val d = duration
        val t = if (d > 0f) seconds.coerceIn(0f, d) else 0f
        animator.seek(t)
        time = t
        if (!looping && t >= d) playing = false
        dirty = true
    }

    /** Called once a display frame with the seconds since the last one. */
    fun tick(delta: Float) {
        if (!playing && !dirty) return
        if (playing) {
            animator.update(delta)
            val d = duration
            if (d <= 0f || (!looping && animator.finished)) {
                // Seek clears any unfinished crossfade so the final pose is the actual last frame.
                animator.seek(d)
                time = d
                playing = false
            } else {
                time = if (looping) animator.time % d else animator.time
            }
        }
        animator.apply()
        mesh.build(animator.skeleton, spine.widths, spine.heights)
        dirty = false
        frame++
    }
}

/** Hidden pages keep their pose and play state without subscribing to every display frame. */
@Composable
fun rememberSpinePlayback(spine: LoadedSpine, active: Boolean = true): SpinePlayback {
    val settings by LocalAmr.current.settings.collectAsState()
    val playback = remember(spine) { SpinePlayback(spine, settings.repeatAnimations) }
    LaunchedEffect(playback, settings.repeatAnimations) { playback.updateLooping(settings.repeatAnimations) }
    LaunchedEffect(playback, active, playback.needsFrame) {
        if (!active) {
            // A neighbouring page can be dragged into view before it becomes current.
            if (playback.frame == 0L) playback.tick(0f)
            return@LaunchedEffect
        }
        var last = 0L
        while (playback.needsFrame) {
            withFrameNanos { now ->
                // Clamped both ways: a clock that steps back would put the pose before the animation.
                val delta = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
                last = now
                playback.tick(delta)
            }
        }
    }
    return playback
}
