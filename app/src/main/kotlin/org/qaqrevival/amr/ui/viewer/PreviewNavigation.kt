package org.qaqrevival.amr.ui.viewer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/**
 * The full-screen view follows the same selection as the card, including its running
 * animation. Only composed pages contribute a renderer. Neighbouring pages never
 * take over the screen just because the pager preloaded them.
 */
internal class PreviewSlot(val parent: PreviewLevel? = null, val index: Int = 0) {
    var children by mutableStateOf<PreviewLevel?>(null)
    var renderer by mutableStateOf<FullscreenContent?>(null)

    val selected: PreviewSlot get() = children?.current?.selected ?: this

    fun focus(): PreviewSlot {
        val level = parent ?: return this
        level.select(index)
        return level.owner.focus()
    }
}

internal class PreviewLevel(
    val owner: PreviewSlot,
    count: Int,
    private val pager: PagerState?,
    private val visual: List<Boolean>?,
) {
    val slots = List(count) { PreviewSlot(this, it) }
    private var picked by mutableIntStateOf(0)
    private val index get() = (pager?.currentPage ?: picked).coerceIn(slots.indices)
    val current get() = slots[index]

    fun select(i: Int) {
        if (index == i) return
        if (pager == null) picked = i else pager.requestScrollToPage(i)
    }

    /** Exhaust the current branch before moving to the next visual sibling. */
    fun step(direction: Int): Boolean {
        if (current.children?.step(direction) == true) return true
        var next = index + direction
        while (next in slots.indices && visual?.getOrNull(next) == false) next += direction
        if (next !in slots.indices) return false
        select(next)
        slots[next].children?.enter(direction)
        return true
    }

    private fun enter(direction: Int) {
        val edge = if (direction > 0) slots.indices.firstOrNull { visual?.getOrNull(it) != false }
            else slots.indices.lastOrNull { visual?.getOrNull(it) != false }
        if (edge != null) {
            select(edge)
            slots[edge].children?.enter(direction)
        }
    }
}

private val LocalSlot = compositionLocalOf<PreviewSlot?> { null }

@Composable
internal fun rememberPreviewLevel(count: Int, pager: PagerState? = null, visual: List<Boolean>? = null): PreviewLevel {
    val owner = LocalSlot.current ?: remember { PreviewSlot() }
    val level = remember(owner, count, pager, visual) { PreviewLevel(owner, count, pager, visual) }
    DisposableEffect(level) {
        owner.children = level
        onDispose { if (owner.children === level) owner.children = null }
    }
    return level
}

@Composable
internal fun PreviewLevel.Page(index: Int, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSlot provides slots[index], content = content)
}

/** Register the live picture/controls of this slot, also when reached by a full-screen swipe. */
@Composable
internal fun rememberOpenPreview(
    controls: (@Composable () -> Unit)? = null,
    content: @Composable (Modifier) -> Unit,
): () -> Unit {
    val slot = LocalSlot.current ?: remember { PreviewSlot() }
    val fullscreen = LocalFullscreen.current
    val latest by rememberUpdatedState(content)
    val buttons by rememberUpdatedState(controls)
    DisposableEffect(slot) {
        slot.renderer = FullscreenContent({ latest(it) }, { buttons?.invoke() })
        onDispose { slot.renderer = null }
    }
    return remember(slot, fullscreen) { { fullscreen.show(slot.focus()) } }
}

/** Real nested pagers let a drag pass to the enclosing pager only at an edge. */
@Composable
internal fun PreviewChoices(
    labels: List<String>,
    modifier: Modifier = Modifier,
    tabsBelow: Boolean = false,
    content: @Composable (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val owner = LocalSlot.current
    val fromRight = owner?.parent?.let { owner.index < it.current.index } == true
    val pager = rememberPagerState(initialPage = if (fromRight) labels.lastIndex else 0) { labels.size }
    val scope = rememberCoroutineScope()
    val tabs: @Composable () -> Unit = {
        if (labels.size > 1) ChipRow(labels.indices.toList(), pager.currentPage, { labels[it] }) { i ->
            scope.launch { pager.animateScrollToPage(i) }
        }
    }
    Column(modifier.fillMaxWidth()) {
        if (!tabsBelow) tabs()
        if (labels.size == 1) content(0)
        else ContentPager(pager, preload = false, content = content)
        if (tabsBelow) tabs()
    }
}
