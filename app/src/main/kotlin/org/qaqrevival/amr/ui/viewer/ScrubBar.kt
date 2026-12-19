package org.qaqrevival.amr.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * A thin progress bar to scrub with: touch or drag anywhere on it. [onScrub] gets 0..1;
 * [onStart] is called when the finger lands.
 */
@Composable
fun ScrubBar(
    fraction: Float,
    onScrub: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onStart: () -> Unit = {},
) {
    val track = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.1f)
    val fill = MiuixTheme.colorScheme.primary
    val start by rememberUpdatedState(onStart)
    val scrub by rememberUpdatedState(onScrub)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(24.dp).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                // Ours alone: a row it sits in must not take the touch as a tap.
                down.consume()
                start()
                scrub((down.position.x / size.width).coerceIn(0f, 1f))
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if (change.positionChange().x != 0f) {
                        change.consume()
                        scrub((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                }
            }
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        val f = fraction.coerceIn(0f, 1f)
        Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(track))
        Box(Modifier.width(maxWidth * f).height(3.dp).clip(CircleShape).background(fill))
        Box(Modifier.offset(x = (maxWidth - 10.dp) * f).size(10.dp).clip(CircleShape).background(fill))
    }
}
