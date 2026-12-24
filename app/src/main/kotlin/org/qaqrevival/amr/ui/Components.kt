package org.qaqrevival.amr.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clipScrollableContainer
import androidx.compose.foundation.gestures.Orientation
import top.yukonga.miuix.kmp.icon.symbol.Filter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.OperatorImages
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.pages.PartThumbnail
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.window.WindowListPopup
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassScrollableTabRow
import top.yukonga.miuix.kmp.glass.GlassSearchOverlay
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.glass.GlassTabRowDefaults
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassSearchBarAlpha
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.layout.DialogDefaults
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** Backdrop of everything below the dialogs and sheets, or null when glass is off. */
val LocalRootBackdrop = compositionLocalOf<LayerBackdrop?> { null }

/** Backdrop of the page's own content, for glass that a row of the page opens over it. */
val LocalPageBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
fun symbol(symbol: VariableSymbol): ImageVector = remember(symbol) { symbol.toImageVector() }

/** Keeps the last non-null [value], so a dialog can finish closing after its data is cleared. */
@Composable
fun <T : Any> rememberLast(value: T?): T? {
    val holder = remember { arrayOfNulls<Any>(1) }
    if (value != null) holder[0] = value
    @Suppress("UNCHECKED_CAST")
    return holder[0] as T?
}

// ---- page frame ----------------------------------------------------------------------------------

/** A search a page offers from its top bar: [results] lists what matches the typed query. */
class PageSearch(val hint: String, val results: LazyListScope.(query: String) -> Unit)

/**
 * Other views of the page to change to (its [items], the current one selected). The page's title
 * is what changes them: it carries two arrows and opens the list when tapped. [label] says so to
 * a screen reader.
 */
class PageSwitch(val label: String, val items: List<DropdownItem>)

/**
 * Page with a collapsing glass top bar. [body] gets the content padding and the modifier that
 * wires scrolling, overscroll and background sampling; apply both to the page's lazy container.
 *
 * @param main a tab page, which leaves room for the floating navigation bar.
 * @param switch adds a button before the search that lists views of the page to change to.
 * @param search adds a search button that opens the glass search over the whole page.
 * @param menu adds a "more" button after [actions] that opens these entries as a glass menu.
 * @param pinned content kept below the title while the page scrolls.
 * @param floating a bar floating above the bottom of the page; it gets the page backdrop to sample.
 * @param maxWidth how wide the page's content grows on a wide window, where it stands in the middle.
 */
@Composable
fun PageScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    onBack: (() -> Unit)? = null,
    main: Boolean = false,
    startAlignedTitle: Boolean = false,
    scrollKey: Any? = null,
    extraBottom: Dp = 0.dp,
    maxWidth: Dp = Wide.Grid,
    switch: PageSwitch? = null,
    search: PageSearch? = null,
    menu: List<DropdownItem> = emptyList(),
    actions: @Composable RowScope.() -> Unit = {},
    pinned: @Composable () -> Unit = {},
    floating: @Composable (LayerBackdrop?) -> Unit = {},
    body: @Composable (PaddingValues, Modifier) -> Unit,
) {
    val backdrop = rememberPageBackdrop()
    val scrollBehavior = key(scrollKey) { MiuixScrollBehavior() }
    var searching by rememberSaveable { mutableStateOf(false) }
    val barAlpha = rememberGlassSearchBarAlpha(searching)
    var menuOpen by remember { mutableStateOf(false) }
    val menuAnchor = rememberGlassPopupAnchor()
    val moreIcon = symbol(MiuixIcons.Symbol.More)
    val moreLabel = stringResource(R.string.action_more)
    val margin = pageMargin(maxWidth)
    val bar = main && !hasRail()
    if (main) {
        // The search covers the whole page, the tabs included.
        val chrome = LocalMainChrome.current
        DisposableEffect(searching) {
            chrome.searching = searching
            onDispose { chrome.searching = false }
        }
    }
    Box(modifier) {
        Scaffold(
            topBar = {
                GlassTopAppBar(
                    title = title,
                    // With views to change to, the large title is drawn by [TitleSwitch] in the same place.
                    largeTitle = if (switch != null) "" else title,
                    subtitle = subtitle,
                    backdrop = backdrop,
                    scrollBehavior = scrollBehavior,
                    // Suppress compact-title centering, while the bar still accounts for
                    // the actual action widths when measuring its available title space.
                    centerObstructionStart = if (startAlignedTitle) with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } else Dp.Unspecified,
                    modifier = Modifier.glassSearchBarTransition(searching, blurEnabled = backdrop != null) { barAlpha.value },
                    // The title, the buttons and the filters keep to the width of what is below them.
                    contentModifier = Modifier.padding(horizontal = margin),
                    navigationIcon = {
                        if (onBack != null) TopBarButton(MiuixIcons.Symbol.ChevronBackward, stringResource(R.string.action_back), onClick = onBack)
                    },
                    actions = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (search != null) TopBarButton(MiuixIcons.Symbol.Search, stringResource(R.string.action_search)) { searching = true }
                            actions()
                            if (menu.isNotEmpty()) {
                                GlassIconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier.glassPopupAnchor(menuAnchor, GlassTopAppBarDefaults.ButtonSize / 2),
                                ) {
                                    Icon(moreIcon, contentDescription = moreLabel, tint = MiuixTheme.colorScheme.onBackground, modifier = Modifier.glassPopupAnchorContent(menuAnchor))
                                }
                            }
                        }
                    },
                    bottomContent = {
                        CompositionLocalProvider(LocalPageBackdrop provides backdrop) { pinned() }
                    },
                )
            },
            floatingToolbar = { floating(backdrop) },
        ) { padding ->
            val direction = LocalLayoutDirection.current
            val content = PaddingValues(
                start = padding.calculateStartPadding(direction) + margin,
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(direction) + margin,
                bottom = padding.calculateBottomPadding() + (if (bar) AmrDimens.NavBar else 0.dp) + extraBottom + 16.dp,
            )
            val scrolling = Modifier
                .fillMaxSize()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .background(MiuixTheme.colorScheme.surface)
            CompositionLocalProvider(LocalPageBackdrop provides backdrop) { key(scrollKey) { body(content, scrolling) } }
        }
        if (switch != null) {
            TitleSwitch(
                title, switch, scrollBehavior, startAlignedTitle, subtitle.isNotEmpty(),
                Modifier.padding(horizontal = margin).glassSearchBarTransition(searching, blurEnabled = backdrop != null) { barAlpha.value },
            )
        }
        if (menu.isNotEmpty()) {
            GlassIconDropdownMenu(
                show = menuOpen,
                onDismissRequest = { menuOpen = false },
                anchor = menuAnchor,
                anchorContent = { Icon(moreIcon, contentDescription = null, tint = MiuixTheme.colorScheme.onBackground) },
                entries = listOf(DropdownEntry(menu)),
                backdrop = backdrop,
                collapseOnSelection = true,
            )
        }
        if (search != null) {
            val results = rememberLazyListState()
            // One column of results under a field of the same width.
            val sides = pageMargin(Wide.Column)
            GlassSearchOverlay(
                expanded = searching,
                onDismissRequest = { searching = false },
                label = search.hint,
                horizontalInsetsModifier = Modifier.padding(horizontal = sides),
                scrollOffset = { if (results.firstVisibleItemIndex > 0) Float.MAX_VALUE else results.firstVisibleItemScrollOffset.toFloat() },
                blurEnabled = backdrop != null,
            ) { query ->
                // The overlay lays its input over the top of this column.
                val field = GlassSearchOverlayDefaults.BarHeight + GlassSearchOverlayDefaults.VerticalPadding * 2
                LazyColumn(
                    state = results,
                    modifier = Modifier.fillMaxSize().overScrollVertical(),
                    contentPadding = PaddingValues(
                        start = sides, end = sides,
                        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + field + 8.dp,
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    search.results(this, query)
                }
            }
        }
    }
}

/**
 * The large title of a page whose views can be changed, with two arrows after it: the whole of it
 * is the button that lists them. It lies where the bar has its large title, moves and fades with
 * it as the page scrolls, and leaves the collapsed bar a strip in the middle to tap instead.
 */
@Composable
private fun BoxScope.TitleSwitch(
    title: String, switch: PageSwitch, behavior: ScrollBehavior, startAligned: Boolean, subtitled: Boolean, modifier: Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val state = behavior.state
    val large by remember(state) { derivedStateOf { state.collapsedFraction * 3f < 1f } }
    val list: @Composable () -> Unit = {
        WindowListPopup(show = open, alignment = PopupPositionProvider.Align.Start, onDismissRequest = { open = false }) {
            ListPopupColumn {
                switch.items.forEachIndexed { index, item ->
                    DropdownImpl(item = item, optionSize = switch.items.size, isSelected = item.selected, index = index, onSelectedIndexChange = {
                        open = false
                        item.onClick?.invoke()
                    })
                }
            }
        }
    }
    val insets = Modifier.windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top))
    Box(
        modifier.align(Alignment.TopStart).then(insets)
            // Where the bar puts its large title, and how it lets it go.
            .padding(top = 52.dp, start = 26.dp, end = 26.dp)
            .offset { IntOffset(0, state.heightOffset.roundToInt()) }
            .graphicsLayer { alpha = 1f - (state.collapsedFraction * 3f).coerceIn(0f, 1f) },
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = large, onClickLabel = switch.label, role = Role.Button) { open = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = MiuixTheme.colorScheme.onSurface, fontSize = MiuixTheme.textStyles.title1.fontSize, fontWeight = FontWeight.Normal, maxLines = 1)
            Icon(AmrIcons.Swap, contentDescription = switch.label, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, end = 4.dp).size(26.dp))
        }
        if (large) list()
    }
    if (!large) {
        // The bar draws its small title itself: at the start on a tab page, else in the middle.
        val small = MiuixTheme.textStyles.title3.copy(fontWeight = FontWeight.Medium)
        val measurer = rememberTextMeasurer()
        val width = with(LocalDensity.current) { remember(title, small) { measurer.measure(title, small, maxLines = 1).size.width }.toDp() }
        Row(
            modifier.align(if (startAligned) Alignment.TopStart else Alignment.TopCenter).then(insets)
                .padding(start = if (startAligned) 12.dp else 0.dp).height(52.dp)
                .clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = switch.label, role = Role.Button) { open = true },
            verticalAlignment = if (subtitled) Alignment.Top else Alignment.CenterVertically,
        ) {
            // Room for the title, then the arrows where it ends.
            Spacer(Modifier.width(width + if (startAligned) 14.dp + 6.dp else 0.dp))
            if (startAligned) Icon(AmrIcons.Swap, contentDescription = switch.label, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.padding(top = if (subtitled) 9.dp else 0.dp, end = 6.dp).size(20.dp))
            list()
        }
    }
}

@Composable
fun TopBarButton(
    icon: VariableSymbol,
    label: String,
    tint: Color = MiuixTheme.colorScheme.onBackground,
    onClick: () -> Unit,
) {
    GlassIconButton(onClick = onClick) {
        Icon(symbol(icon), contentDescription = label, tint = tint)
    }
}

private val TabHeight = 34.dp
private val TabHeightNeutral = 32.dp

/**
 * A filter of its own after a row of tabs, set apart by a rule and drawn as a button rather than
 * a tab: its icon, the current one of [options] and an arrow; tapping lists them all. It turns
 * accented once something other than the first (which should mean "all") is picked.
 */
@Composable
fun PageChoice(options: List<String>, selected: Int, onSelect: (Int) -> Unit, icon: VariableSymbol, modifier: Modifier = Modifier, defaultLabel: String? = null) {
    var open by remember { mutableStateOf(false) }
    val scheme = MiuixTheme.colorScheme
    val active = selected > 0
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(end = 6.dp).width(1.dp).height(18.dp).background(scheme.dividerLine))
        Box {
            val color = if (active) scheme.primary else scheme.onSurfaceVariantSummary
            Row(
                Modifier.height(TabHeightNeutral).clip(RoundedCornerShape(10.dp))
                    .background(if (active) scheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable { open = true }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(symbol(icon), contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (!active && defaultLabel != null) defaultLabel else options.getOrElse(selected) { "" }, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = color, maxLines = 1)
                Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, tint = color, modifier = Modifier.padding(start = 2.dp).size(12.dp).rotate(90f))
            }
            WindowListPopup(show = open, alignment = PopupPositionProvider.Align.End, onDismissRequest = { open = false }) {
                MenuColumn {
                    options.forEachIndexed { i, option ->
                        DropdownImpl(text = option, optionSize = options.size, isSelected = i == selected, index = i, onSelectedIndexChange = {
                            onSelect(it)
                            open = false
                        })
                    }
                }
            }
        }
    }
}

/**
 * A menu's items, all of them. miuix's own column stops at eight and scrolls for the rest, which
 * hides the last of the nine a profession menu has; this one is as tall as its items and scrolls
 * only where the window cannot hold them.
 */
@Composable
private fun MenuColumn(content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.verticalScroll(rememberScrollState())) { measurables, constraints ->
        val widest = measurables.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val upper = maxOf(288.dp.roundToPx(), constraints.minWidth).coerceAtMost(constraints.maxWidth)
        val lower = maxOf(200.dp.roundToPx(), constraints.minWidth).coerceAtMost(upper)
        val width = widest.coerceIn(lower, upper)
        val items = measurables.map { it.measure(Constraints.fixedWidth(width)) }
        layout(width, items.sumOf { it.height }) {
            var y = 0
            for (item in items) {
                item.placeRelative(0, y)
                y += item.height
            }
        }
    }
}

/**
 * A page's filters in one row: its tabs, and at their end a filter of another kind as a menu (an
 * operator's class, a story's kind, a file's type). The menu is left out while it would have
 * nothing to choose between.
 *
 * @param options the menu's choices, the first of which means all of them.
 * @param defaultLabel what the menu is called while all are shown.
 */
@Composable
fun PageFilters(
    tabs: List<String>, selected: Int, onSelect: (Int) -> Unit,
    options: List<String>, picked: Int, onPick: (Int) -> Unit, defaultLabel: String,
    modifier: Modifier = Modifier,
) {
    val menu = options.size > 2
    Row(modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        PageTabs(tabs, selected, onSelect, Modifier.weight(1f).then(if (menu) Modifier.clipScrollableContainer(Orientation.Horizontal) else Modifier))
        if (menu) PageChoice(options, picked, onPick, icon = MiuixIcons.Symbol.Filter, modifier = Modifier.padding(start = 2.dp, end = 12.dp), defaultLabel = defaultLabel)
    }
}

/**
 * Glass pill tabs across the page, for the filters a page pins under its title.
 *
 * @param neutral the quieter set, for a second row under an accented one.
 */
@Composable
fun PageTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, neutral: Boolean = false) {
    GlassScrollableTabRow(
        tabs = tabs,
        selectedIndex = selected.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)),
        onSelect = onSelect,
        // Inside the top bar the bar's own backdrop is used.
        backdrop = null,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = AmrDimens.Page),
        height = if (neutral) TabHeightNeutral else TabHeight,
        tabGap = 6.dp,
        minTabWidth = 56.dp,
        colors = if (neutral) GlassTabRowDefaults.neutralColors() else GlassTabRowDefaults.primaryColors(),
    )
}

// ---- cards and rows ------------------------------------------------------------------------------

/** Grouped card with an optional small title, the standard settings look. */
@Composable
fun Section(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier) {
        if (title != null) SectionTitle(title)
        Card(
            modifier = Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth(),
            content = content,
        )
    }
}

/** The small title over a card or a list, in line with the text inside it. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    SmallTitle(text = text, modifier = modifier, insideMargin = PaddingValues(horizontal = AmrDimens.Page + 16.dp, vertical = 8.dp))
}

/** A line of small print below a card. */
@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(horizontal = AmrDimens.Page + 16.dp).padding(bottom = AmrDimens.Gap),
    )
}

@Composable
fun Modifier.copyOnHold(value: String): Modifier {
    val amr = LocalAmr.current
    return combinedClickable(
        onClick = {},
        onLongClickLabel = stringResource(R.string.logs_copy),
        onLongClick = { amr.copyText(value) },
    )
}

@Composable
fun InfoRow(title: String, value: String, valueColor: Color = MiuixTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().copyOnHold(value).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.Top) {
        Text(title, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.width(96.dp))
        Text(value, style = MiuixTheme.textStyles.body2, color = valueColor, modifier = Modifier.weight(1f))
    }
}

@Composable
fun AmrButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: VariableSymbol? = null,
    tint: Color = Color.Unspecified,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = if (primary) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (icon != null) {
            Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = if (tint.isSpecified) tint else LocalContentColor.current)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tint)
    }
}

// ---- tags ------------------------------------------------------------------------------------------

@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, fontSize = 11.sp, lineHeight = 14.sp, color = color, maxLines = 1)
    }
}

@Composable
fun StatusTag(status: ModStatus, modifier: Modifier = Modifier) = Tag(stringResource(status.label), modifier, status.color)

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Box(modifier.size(size).clip(CircleShape).background(color))
}

// ---- pictures ------------------------------------------------------------------------------------

/**
 * What a version is known by: a picture that came with it, else its own part as it draws it.
 * Voices and sounds have neither and show their operator, over an icon of their type.
 */
@Composable
fun ModThumbnail(mod: LibraryMod, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    val amr = LocalAmr.current
    val info = mod.info
    val logical = info.file.logical
    val part = info.parts.firstOrNull()
    val supplied = info.previews.firstOrNull { !it.startsWith("render") }
    if (supplied == null && logical != null && (part != null || logical.startsWith("skinpack/token_"))) {
        PartThumbnail(mod.id, logical.lowercase(), part ?: org.qaqrevival.amr.viewer.PartStill.FILE, modifier, corner)
        return
    }
    val preview = supplied ?: info.previews.firstOrNull()
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MiuixTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(symbol(typeIcon(info.tags.firstOrNull())), contentDescription = null, modifier = Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurfaceContainerHigh)
        if (preview != null) {
            AsyncImage(
                model = remember(mod.id, preview) { amr.preview(mod.id, preview) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val operator = info.characters.singleOrNull()
            if (operator != null && amr.settings.collectAsState().value.onlineImages) {
                AsyncImage(model = remember(operator) { OperatorImages.avatarUrl(operator) }, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
fun OperatorAvatar(id: String, name: String, size: Dp, online: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.24f)).background(MiuixTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.take(1), fontSize = (size.value / 2.6f).sp, fontWeight = FontWeight.Bold, color = MiuixTheme.colorScheme.onSurfaceContainerHigh)
        if (online) {
            AsyncImage(
                model = remember(id) { OperatorImages.avatarUrl(id) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

// ---- states --------------------------------------------------------------------------------------

@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    icon: VariableSymbol? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(44.dp), tint = MiuixTheme.colorScheme.onSurfaceContainerHigh)
            Spacer(Modifier.height(14.dp))
        }
        Text(title, style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceSecondary, textAlign = TextAlign.Center)
        if (summary != null) {
            Spacer(Modifier.height(6.dp))
            Text(summary, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center)
        }
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            action()
        }
    }
}

// ---- actions -------------------------------------------------------------------------------------

/**
 * A button drawn smaller than the 48 dp it is touched by takes the tap on all of it and shows
 * being pressed only on what is drawn: the touch area gets [touchTarget], the visible shape
 * [pressState] after its clip, both with one source. A pressed state on the whole touch area
 * stands out around the button like a shadow that has left it.
 */
fun Modifier.touchTarget(source: MutableInteractionSource, enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)

@Composable
fun Modifier.pressState(source: MutableInteractionSource): Modifier = indication(source, LocalIndication.current)

enum class ActionTone { Neutral, Primary, Danger }

/**
 * An action that sits next to what it acts on: a small pill, so a list of them does not outweigh
 * the content, with a 48 dp touch target. Big buttons are kept for a page's main action and the
 * buttons of dialogs.
 */
@Composable
fun InlineAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: VariableSymbol? = null,
    enabled: Boolean = true,
    tone: ActionTone = ActionTone.Neutral,
    marked: Boolean = false,
) {
    val scheme = MiuixTheme.colorScheme
    val accent = when (tone) {
        ActionTone.Neutral -> scheme.onSurface
        ActionTone.Primary -> scheme.primary
        ActionTone.Danger -> AmrColors.Danger
    }
    val content = if (enabled) accent else accent.copy(alpha = 0.38f)
    val container = when (tone) {
        ActionTone.Neutral -> scheme.onSurface.copy(alpha = 0.06f)
        else -> accent.copy(alpha = if (enabled) 0.12f else 0.06f)
    }
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.heightIn(min = 48.dp).touchTarget(source, enabled, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 32.dp).clip(CircleShape).background(container).pressState(source).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (marked) StatusDot(AmrColors.Success, size = 5.dp)
            if (icon != null) Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(16.dp), tint = content)
            Text(text, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---- dialogs and sheets ----------------------------------------------------------------------------

/**
 * A dialog for a question or a short form. It never scrolls: what is too long for it belongs in a
 * sheet, or in a short preview such as [PreviewLines].
 *
 * @param dismiss the label of the quiet button; null for none.
 * @param confirm the label of the button that stands out; null for none.
 * @param maxWidth for a dialog that shows something wider than text, where the window has the room.
 * @param height one it takes up whatever is in it. Left out, it is as high as its content, and in
 *   a large window at most two thirds of that, which is little for a picture.
 */
@Composable
fun AmrDialog(
    show: Boolean,
    title: String?,
    onDismissRequest: () -> Unit,
    summary: String? = null,
    dismiss: String? = null,
    confirm: String? = null,
    danger: Boolean = false,
    confirmEnabled: Boolean = true,
    onDismissAction: () -> Unit = onDismissRequest,
    onConfirm: () -> Unit = {},
    alternate: String? = null,
    alternateEnabled: Boolean = true,
    onAlternate: () -> Unit = {},
    maxWidth: Dp = DialogDefaults.MaxWidth,
    height: Dp = Dp.Unspecified,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    GlassDialog(onDismissRequest = onDismissRequest, show = show, backdrop = LocalRootBackdrop.current, title = title, summary = summary, maxWidth = maxWidth,
        modifier = if (height.isSpecified) Modifier.height(height) else Modifier) {
        Column(Modifier.fillMaxWidth()) {
            content()
            if (alternate != null && dismiss != null && confirm != null) {
                val style = MiuixTheme.textStyles.button
                val measurer = rememberTextMeasurer()
                val width = with(LocalDensity.current) {
                    remember(measurer, style, dismiss, alternate, confirm, fontScale) {
                        listOf(dismiss, alternate, confirm).maxOf { measurer.measure(it, style, maxLines = 1).size.width }.toDp()
                    }
                }
                @Composable
                fun choice(text: String, modifier: Modifier, enabled: Boolean, primary: Boolean, click: () -> Unit) {
                    GlassDialogButton(onClick = click, enabled = enabled, modifier = modifier, minWidth = 0.dp,
                        role = if (primary) GlassDialogButtonRole.Primary else GlassDialogButtonRole.Normal,
                        insideMargin = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                        Text(text, style = style, textAlign = TextAlign.Center)
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    val stacked = (width + 10.dp) * 3 + 12.dp > maxWidth
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            choice(dismiss, Modifier.weight(1f), true, false, onDismissAction)
                            choice(alternate, Modifier.weight(1f), alternateEnabled, false, onAlternate)
                            if (!stacked) choice(confirm, Modifier.weight(1f), confirmEnabled, true, onConfirm)
                        }
                        if (stacked) choice(confirm, Modifier.fillMaxWidth(), confirmEnabled, true, onConfirm)
                    }
                }
            } else if (dismiss != null || confirm != null) {
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (dismiss != null) {
                        GlassDialogButton(onClick = onDismissAction, modifier = Modifier.weight(1f)) { DialogLabel(dismiss) }
                    }
                    if (confirm != null) {
                        GlassDialogButton(
                            onClick = onConfirm,
                            enabled = confirmEnabled,
                            modifier = Modifier.weight(1f),
                            role = if (danger) GlassDialogButtonRole.Destructive else GlassDialogButtonRole.Primary,
                        ) { DialogLabel(confirm) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogLabel(text: String) {
    Text(text, style = MiuixTheme.textStyles.button, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun ConfirmDialog(
    show: Boolean,
    title: String,
    message: String,
    confirm: String = stringResource(R.string.action_ok),
    danger: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AmrDialog(
        show = show,
        title = title,
        summary = message,
        onDismissRequest = onDismiss,
        dismiss = stringResource(R.string.action_cancel),
        confirm = confirm,
        danger = danger,
        onConfirm = { onDismiss(); onConfirm() },
    )
}

@Composable
fun InputDialog(
    show: Boolean,
    title: String,
    label: String,
    initial: String = "",
    summary: String? = null,
    confirm: String = stringResource(R.string.action_ok),
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val state = rememberTextFieldState(initial)
    LaunchedEffect(show, initial) {
        if (show) state.edit { replace(0, length, initial) }
    }
    AmrDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
        dismiss = stringResource(R.string.action_cancel),
        confirm = confirm,
        onConfirm = { onConfirm(state.text.toString()) },
    ) {
        GlassTextField(state = state, label = label, lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * The first few of [lines] as small print, and how many more there are: what a dialog shows of a
 * list, so it stays short and never scrolls.
 *
 * @param count how many there are in all, when [lines] are only the first of them.
 */
@Composable
fun PreviewLines(lines: List<String>, modifier: Modifier = Modifier, max: Int = 3, count: Int = lines.size) {
    if (lines.isEmpty()) return
    val scheme = MiuixTheme.colorScheme
    val shown = if (lines.size > max) lines.take(max - 1) else lines
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(scheme.onSurface.copy(alpha = 0.05f)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        shown.forEach { line ->
            Text(line, style = MiuixTheme.textStyles.footnote1, color = scheme.onSurfaceVariantSummary,
                maxLines = if (shown.size == 1) 3 else 1, overflow = TextOverflow.Ellipsis)
        }
        if (count > shown.size) {
            Text(stringResource(R.string.list_more, count - shown.size), style = MiuixTheme.textStyles.footnote1, color = scheme.onSurfaceVariantSummary)
        }
    }
}

/**
 * A sheet for lists and longer forms, which need more room than a dialog. Closing and confirming
 * sit beside the title, so the list keeps the height.
 *
 * @param confirm what the tick beside the title does, for its description; null for no tick.
 */
@Composable
fun AmrSheet(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    confirm: String? = null,
    confirmEnabled: Boolean = true,
    onConfirm: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    GlassBottomSheet(
        onDismissRequest = onDismissRequest,
        show = show,
        backdrop = LocalRootBackdrop.current,
        title = title,
        startAction = {
            IconButton(onClick = onDismissRequest) {
                Icon(symbol(MiuixIcons.Symbol.Close1), contentDescription = stringResource(R.string.action_cancel), tint = scheme.onSurface)
            }
        },
        endAction = confirm?.let { label ->
            {
                IconButton(onClick = onConfirm, enabled = confirmEnabled) {
                    Icon(symbol(MiuixIcons.Symbol.Ok), contentDescription = label, tint = if (confirmEnabled) scheme.primary else scheme.onSurface.copy(alpha = 0.38f))
                }
            }
        },
    ) { _ ->
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp), content = content)
    }
}

// ---- lazy cards ----------------------------------------------------------------------------------

/**
 * Draws item [index] of [count] as its slice of one card, so a long list can look like a single
 * card while its rows stay lazy.
 */
@Composable
fun Modifier.cardSegment(index: Int, count: Int): Modifier {
    val radius = 16.dp
    val shape = when {
        count <= 1 -> RoundedCornerShape(radius)
        index == 0 -> RoundedCornerShape(topStart = radius, topEnd = radius)
        index == count - 1 -> RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
        else -> RoundedCornerShape(0.dp)
    }
    return padding(horizontal = AmrDimens.Page).fillMaxWidth().clip(shape).background(MiuixTheme.colorScheme.surfaceContainer)
}
