package org.qaqrevival.amr.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Keeps each page's natural height while the visible frame follows the swipe between pages.
 * Full-screen pages with their own scrolling set [matchContentHeight] to false.
 */
@Composable
fun ContentPager(
    state: PagerState,
    modifier: Modifier = Modifier,
    key: (Int) -> Any = { it },
    pageSpacing: Dp = 0.dp,
    matchContentHeight: Boolean = true,
    preload: Boolean = matchContentHeight,
    visual: List<Boolean>? = null,
    labels: List<String>? = null,
    labelsBelow: Boolean = false,
    marked: Set<Int> = emptySet(),
    content: @Composable (Int) -> Unit,
) {
    val level = rememberPreviewLevel(state.pageCount, state, visual, labels, labelsBelow, marked)
    // Over the whole screen a swipe brings the next page in beside this one, so it is there already.
    val showing = LocalFullscreen.current.shown?.let { it === level.owner.root } == true
    val heights = remember { mutableStateMapOf<Any, Int>() }
    val frame = if (!matchContentHeight) modifier else modifier.clipToBounds().layout { measurable, constraints ->
        // Measuring against the interpolated height would shrink the pages themselves and
        // feed that smaller height back into the next frame. Always measure natural content.
        val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        val height = if (state.pageCount == 0) 0 else {
            val position = (state.currentPage + state.currentPageOffsetFraction).coerceIn(0f, (state.pageCount - 1).toFloat())
            val first = floor(position).toInt()
            val second = (first + 1).coerceAtMost(state.pageCount - 1)
            val from = heights[key(first)] ?: heights[key(second)] ?: placeable.height
            val to = heights[key(second)] ?: from
            (from + (to - from) * (position - first)).roundToInt()
        }
        layout(placeable.width, constraints.constrainHeight(height)) { placeable.placeRelative(0, 0) }
    }
    HorizontalPager(
        state = state,
        key = key,
        pageSpacing = pageSpacing,
        beyondViewportPageCount = if (preload || showing) 1 else 0,
        verticalAlignment = Alignment.Top,
        modifier = frame,
    ) { page ->
        if (!matchContentHeight) {
            level.Page(page) { content(page) }
            return@HorizontalPager
        }
        val pageKey = key(page)
        Box(Modifier.fillMaxWidth().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            if (heights[pageKey] != placeable.height) heights[pageKey] = placeable.height
            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }) {
            level.Page(page) { content(page) }
        }
    }
}
