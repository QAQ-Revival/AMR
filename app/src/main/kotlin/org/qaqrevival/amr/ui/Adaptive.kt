package org.qaqrevival.amr.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.takeOrElse
import kotlin.math.roundToInt

/** Where the layout changes with the room there is, and how wide content may grow. */
object Wide {
    /** Window width from which the tabs stand in a rail at the side instead of a bar at the bottom. */
    val Rail = 600.dp

    /** Page width from which a page shows two panes side by side. */
    val Panes = 840.dp

    /** A window lower than this is a phone on its side, which has room for one pane only. */
    val PanesHeight = 480.dp

    /** The narrowest a card gets before a list has one column less. */
    val Card = 320.dp

    /** The most a page of several columns takes up; it is centred in anything wider. */
    val Grid = 1200.dp

    /** The most a page of a single column takes up. */
    val Column = 840.dp
}

/** The width of the page being laid out: the window's, less the rail, or that of the pane it is in. */
val LocalPageWidth = compositionLocalOf { Dp.Unspecified }

/** What cards keep free at either side; halved between the columns of a list, so gaps stay even. */
val LocalPageInset = compositionLocalOf { 12.dp }

@Composable
@ReadOnlyComposable
fun windowSize(): DpSize = LocalWindowInfo.current.containerDpSize

@Composable
@ReadOnlyComposable
fun pageWidth(): Dp = LocalPageWidth.current.takeOrElse { windowSize().width }

/** Whether the tabs stand in a rail, which leaves the bottom of the page free. */
@Composable
@ReadOnlyComposable
fun hasRail(): Boolean = windowSize().width >= Wide.Rail

@Composable
@ReadOnlyComposable
fun hasPanes(): Boolean = pageWidth() >= Wide.Panes && windowSize().height >= Wide.PanesHeight

/** What a page whose content is at most [maxWidth] wide leaves free at either side to centre it. */
@Composable
@ReadOnlyComposable
fun pageMargin(maxWidth: Dp): Dp = ((pageWidth() - maxWidth) / 2).coerceAtLeast(0.dp)

/** How many cards of at least [card] fit beside each other on this page. */
@Composable
@ReadOnlyComposable
fun cardColumns(card: Dp = Wide.Card, max: Int = 3): Int =
    ((min(pageWidth(), Wide.Grid) - 12.dp) / (card + 12.dp)).toInt().coerceIn(1, max)

/**
 * Cards beside each other. Each keeps its own margin, which is halved here so that the gap between
 * two of them is the same as the one at the edge of the page.
 *
 * @param even makes them all as high as the highest; not for cards with a pager or a list inside.
 */
@Composable
fun CardLine(modifier: Modifier = Modifier, even: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val inset = AmrDimens.Page / 2
    Row(modifier.padding(horizontal = inset).then(if (even) Modifier.height(IntrinsicSize.Min) else Modifier)) {
        CompositionLocalProvider(LocalPageInset provides inset) { content() }
    }
}

/** [items] as cards in [columns], a line at a time, so that a long list stays lazy; one column is the plain list. */
fun <T> LazyListScope.cards(items: List<T>, columns: Int, key: (T) -> Any, even: Boolean = true, card: @Composable (T) -> Unit) {
    if (columns <= 1) {
        items(items, key = key) { card(it) }
        return
    }
    items(items.chunked(columns), key = { key(it.first()) }) { line -> CardLine(line, columns, key, even = even, card = card) }
}

/** One line of [columns] equal cards, the last places left free when there are fewer in [line]. */
@Composable
fun <T> CardLine(line: List<T>, columns: Int, key: (T) -> Any, even: Boolean = true, card: @Composable (T) -> Unit) {
    CardLine(even = even) {
        for (item in line) key(key(item)) {
            Box(Modifier.weight(1f).then(if (even) Modifier.fillMaxHeight() else Modifier), propagateMinConstraints = true) { card(item) }
        }
        repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** Two lists beside each other that scroll on their own under one top bar. */
@Composable
fun PageColumns(padding: PaddingValues, modifier: Modifier, start: LazyListScope.() -> Unit, end: LazyListScope.() -> Unit) {
    val direction = LocalLayoutDirection.current
    val inset = AmrDimens.Page / 2
    val top = padding.calculateTopPadding()
    val bottom = padding.calculateBottomPadding()
    Row(modifier) {
        CompositionLocalProvider(LocalPageInset provides inset) {
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight(),
                contentPadding = PaddingValues(start = padding.calculateStartPadding(direction) + inset, top = top, bottom = bottom), content = start,
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight(),
                contentPadding = PaddingValues(end = padding.calculateEndPadding(direction) + inset, top = top, bottom = bottom), content = end,
            )
        }
    }
}

/**
 * How high a preview may get. A phone shows a picture as wide as its card, whatever height that
 * takes; on a tablet that would not fit the screen, so it is kept to [part] of the window.
 */
@Composable
@ReadOnlyComposable
fun previewLimit(part: Float = 0.62f): Dp = if (windowSize().width >= Wide.Rail) windowSize().height * part else Dp.Unspecified

/** As wide as there is room for and as high as [ratio] asks for then, but no higher than [limit]. */
fun Modifier.previewFrame(ratio: Float, limit: Dp): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = (width / ratio).roundToInt().coerceAtMost(if (limit.isSpecified) limit.roundToPx() else Int.MAX_VALUE)
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placeable.placeRelative(0, 0) }
}
