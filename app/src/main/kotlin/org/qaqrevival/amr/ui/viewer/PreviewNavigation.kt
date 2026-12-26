package org.qaqrevival.amr.ui.viewer

import androidx.compose.foundation.interaction.MutableInteractionSource
import org.qaqrevival.amr.ui.pressState
import org.qaqrevival.amr.ui.touchTarget
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.qaqrevival.amr.R
import org.qaqrevival.amr.ui.ActionTone
import org.qaqrevival.amr.ui.InlineAction
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The full-screen view follows the same selection as the card, including its running
 * animation. Only composed pages contribute a renderer. Neighbouring pages never
 * take over the screen just because the pager preloaded them.
 */
internal class PreviewSlot(val parent: PreviewLevel? = null, val index: Int = 0) {
    var children by mutableStateOf<PreviewLevel?>(null)
    var renderer by mutableStateOf<FullscreenContent?>(null)

    val selected: PreviewSlot get() = children?.current?.selected ?: this

    /** The slot of the whole preview this one belongs to. */
    val root: PreviewSlot get() = parent?.owner?.root ?: this

    /** A preloaded page may be selected inside a hidden outer pager. */
    fun active(fullscreen: PreviewSlot?): Boolean =
        if (fullscreen != null) fullscreen.selected === this
        else parent == null || (parent.current === this && parent.owner.active(null))

    fun focus(): PreviewSlot {
        val level = parent ?: return this
        level.select(index)
        return level.owner.focus()
    }
}

/**
 * One row of choices of a preview and the page each leads to.
 *
 * @param labels what the choices are called, for the full-screen view to offer them too; null
 * for pages that are not picked by name (a grid of textures).
 * @param below the choices sit under the picture (expressions) rather than over it.
 */
internal class PreviewLevel(
    val owner: PreviewSlot,
    count: Int,
    private val pager: PagerState?,
    private val visual: List<Boolean>?,
    val labels: List<String>? = null,
    val below: Boolean = false,
    val marked: Set<Int> = emptySet(),
) {
    val slots = List(count) { PreviewSlot(this, it) }
    private var picked by mutableIntStateOf(0)
    val index get() = (pager?.currentPage ?: picked).coerceIn(slots.indices)
    val current get() = slots[index]

    fun select(i: Int) {
        if (index == i) return
        if (pager == null) picked = i else pager.requestScrollToPage(i)
    }

    /** Exhaust the current branch before moving to the next visual sibling. */
    fun step(direction: Int): Boolean {
        if (current.children?.step(direction) == true) return true
        val next = sibling(direction) ?: return false
        select(next)
        slots[next].children?.enter(direction)
        return true
    }

    /** The slot [step] would show, without going there; null at the end. */
    fun peek(direction: Int): PreviewSlot? {
        current.children?.peek(direction)?.let { return it }
        val next = sibling(direction) ?: return null
        return slots[next].children?.edge(direction) ?: slots[next]
    }

    private fun sibling(direction: Int): Int? {
        var next = index + direction
        while (next in slots.indices && visual?.getOrNull(next) == false) next += direction
        return next.takeIf { it in slots.indices }
    }

    private fun edgeIndex(direction: Int): Int? =
        if (direction > 0) slots.indices.firstOrNull { visual?.getOrNull(it) != false }
        else slots.indices.lastOrNull { visual?.getOrNull(it) != false }

    private fun edge(direction: Int): PreviewSlot {
        val slot = slots[edgeIndex(direction) ?: return current]
        return slot.children?.edge(direction) ?: slot
    }

    private fun enter(direction: Int) {
        val edge = edgeIndex(direction) ?: return
        select(edge)
        slots[edge].children?.enter(direction)
    }
}

private val LocalSlot = compositionLocalOf<PreviewSlot?> { null }

@Composable
internal fun rememberPreviewSlot(): PreviewSlot = LocalSlot.current ?: remember { PreviewSlot() }

@Composable
internal fun rememberPreviewLevel(
    count: Int, pager: PagerState? = null, visual: List<Boolean>? = null, labels: List<String>? = null, below: Boolean = false, marked: Set<Int> = emptySet(),
): PreviewLevel {
    val owner = LocalSlot.current ?: remember { PreviewSlot() }
    val level = remember(owner, count, pager, visual, labels, below, marked) { PreviewLevel(owner, count, pager, visual, labels, below, marked) }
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
    slot: PreviewSlot = rememberPreviewSlot(),
    content: @Composable (Modifier) -> Unit,
): () -> Unit {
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
    /** The choice shown first, where that is not the first one. */
    initial: Int = 0,
    changed: Set<Int> = emptySet(),
    showSingle: Boolean = false,
    content: @Composable (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val order = remember(labels.size, changed) { labels.indices.sortedByDescending { it in changed } }
    val sorted = order.map { labels[it] }
    val marks = order.indices.filterTo(hashSetOf()) { order[it] in changed }
    val owner = LocalSlot.current
    val fromRight = owner?.parent?.let { owner.index < it.current.index } == true
    val pager = rememberPagerState(initialPage = if (fromRight) labels.lastIndex else initial.coerceIn(labels.indices)) { labels.size }
    val scope = rememberCoroutineScope()
    val tabs: @Composable () -> Unit = {
        if (showSingle || labels.size > 1) ChoiceStrip(sorted, pager.currentPage, marked = marks) { i ->
            scope.launch { pager.animateScrollToPage(i) }
        }
    }
    Column(modifier.fillMaxWidth()) {
        if (!tabsBelow) tabs()
        if (labels.size == 1) content(0)
        else ContentPager(pager, preload = false, labels = sorted, labelsBelow = tabsBelow, marked = marks) { content(order[it]) }
        if (tabsBelow) tabs()
    }
}

/**
 * A list that could scroll when the finger came down keeps the whole gesture to itself: reaching
 * its end does not go on to turn the page or scroll the list around it. Only a drag that starts
 * where the list has nowhere left to go is passed on.
 */
private class EdgeHold(private val horizontal: Boolean, private val forward: () -> Boolean, private val backward: () -> Boolean) : NestedScrollConnection {
    private var decided = false
    private var held = false

    fun begin() {
        decided = false
        held = false
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val delta = if (horizontal) available.x else available.y
        if (!decided && delta != 0f && source == NestedScrollSource.UserInput) {
            decided = true
            held = if (delta < 0) forward() else backward()
        }
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (!held) Offset.Zero else if (horizontal) Offset(available.x, 0f) else Offset(0f, available.y)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (!held) Velocity.Zero else if (horizontal) Velocity(available.x, 0f) else Velocity(0f, available.y)
}

private fun Modifier.holdEdges(hold: EdgeHold): Modifier = this
    .pointerInput(hold) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            hold.begin()
        }
    }
    .nestedScroll(hold)

/** Counts the strips opened to show all their choices, for a host that lays them over its content. */
internal class StripHost {
    var expanded by mutableIntStateOf(0)
}

internal val LocalStripHost = compositionLocalOf<StripHost?> { null }

/**
 * Choices in one line that scrolls sideways and keeps the picked one in view, however many there
 * are: a model's thirty animations take the room of three. When they do not fit, a button at the
 * end opens them all at once, and picking one closes them again.
 */
@Composable
internal fun ChoiceStrip(labels: List<String>, selected: Int, modifier: Modifier = Modifier, marked: Set<Int> = emptySet(), onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    // Starts at the picked one, with the one before it showing that there is more that way.
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 1).coerceAtLeast(0))
    val host = LocalStripHost.current
    DisposableEffect(expanded, host) {
        if (expanded) host?.let { it.expanded++ }
        onDispose { if (expanded) host?.let { it.expanded-- } }
    }
    // Also when it was picked elsewhere: by a swipe, or in the full-screen view.
    LaunchedEffect(selected, expanded) {
        if (expanded || selected !in labels.indices) return@LaunchedEffect
        val viewport = state.layoutInfo.viewportSize.width
        val shown = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == selected }
        if (viewport > 0 && (shown == null || shown.offset < 0 || shown.offset + shown.size > viewport)) {
            state.animateScrollToItem(selected, -viewport / 3)
        }
    }
    val tone = { index: Int -> if (index == selected) ActionTone.Primary else ActionTone.Neutral }
    val all = rememberScrollState()
    val sideways = remember(state) { EdgeHold(true, { state.canScrollForward }, { state.canScrollBackward }) }
    val upright = remember(all) { EdgeHold(false, { all.canScrollForward }, { all.canScrollBackward }) }
    // The whole row is the strip: a drag that starts on the button at its end scrolls it as well,
    // and none of it turns the page around while the choices have somewhere to go.
    val row = if (expanded) Modifier else Modifier.holdEdges(sideways).scrollable(
        state, Orientation.Horizontal,
        reverseDirection = ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, Orientation.Horizontal, reverseScrolling = false),
    )
    Row(modifier.fillMaxWidth().then(row), verticalAlignment = Alignment.Top) {
        if (expanded) {
            val limit = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.42f
            FlowRow(
                Modifier.weight(1f).heightIn(max = limit).holdEdges(upright).verticalScroll(all).padding(start = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                labels.forEachIndexed { index, label ->
                    InlineAction(label, { expanded = false; onSelect(index) }, tone = tone(index), marked = index in marked)
                }
            }
        } else {
            LazyRow(
                Modifier.weight(1f), state = state,
                contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(labels.size) { index -> InlineAction(labels[index], { onSelect(index) }, tone = tone(index), marked = index in marked) }
            }
        }
        if (expanded || state.canScrollForward || state.canScrollBackward) {
            val source = remember { MutableInteractionSource() }
            Box(
                Modifier.padding(end = 12.dp).size(48.dp).touchTarget(source) { expanded = !expanded },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)).pressState(source), contentAlignment = Alignment.Center) {
                    Icon(
                        symbol(MiuixIcons.Symbol.ChevronForward),
                        contentDescription = stringResource(if (expanded) R.string.story_collapse else R.string.viewer_show_all),
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(14.dp).rotate(if (expanded) -90f else 90f),
                    )
                }
            }
        }
    }
}
