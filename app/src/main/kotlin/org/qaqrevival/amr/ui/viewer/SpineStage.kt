package org.qaqrevival.amr.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.unity.spine.SpineMesh
import org.qaqrevival.amr.viewer.ViewerMedia
import org.qaqrevival.amr.viewer.drawSpine
import org.qaqrevival.amr.viewer.startAnimation
import kotlin.math.min

/**
 * Draws [playback] in the space it is given. Animated artwork is framed as the game's camera
 * frames it; anything else by the area its starting animation covers, so switching to a wider one
 * (an attack) keeps the size and lets it run past the edge.
 */
@Composable
fun SpineStage(
    playback: SpinePlayback,
    media: ViewerMedia,
    modifier: Modifier = Modifier,
    /** Share of the space the framed area fills; less leaves room for motion past the frame. */
    fill: Float = 0.94f,
) {
    val spine = playback.spine
    val path = remember { Path() }
    var bounds by remember(spine) { mutableStateOf(spine.entry.view) }
    LaunchedEffect(spine) {
        if (bounds == null) bounds = withContext(Dispatchers.Default) { SpineMesh.bounds(spine.data, null, startAnimation(spine)) }
    }

    Canvas(modifier.clipToBounds()) {
        @Suppress("UNUSED_VARIABLE") val tick = playback.frame
        val b = bounds ?: return@Canvas
        val bw = (b[2] - b[0]).coerceAtLeast(1f)
        val bh = (b[3] - b[1]).coerceAtLeast(1f)
        val scale = min(size.width / bw, size.height / bh) * fill
        drawIntoCanvas { canvas ->
            canvas.save()
            canvas.translate(size.width / 2, size.height / 2)
            canvas.scale(scale, scale)
            canvas.translate(-(b[0] + b[2]) / 2, -(b[1] + b[3]) / 2)
            drawSpine(canvas, playback.mesh, spine.pages, media, path)
            canvas.restore()
        }
    }
}
