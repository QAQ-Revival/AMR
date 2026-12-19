package org.qaqrevival.amr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.OperatorImages
import org.qaqrevival.amr.library.LibraryMod
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SearchBoxClear
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** Backdrop of everything below the dialogs and sheets, or null when glass is off. */
val LocalRootBackdrop = compositionLocalOf<LayerBackdrop?> { null }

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

/**
 * Page with a collapsing glass top bar. [body] gets the content padding and the modifier that
 * wires scrolling, overscroll and background sampling; apply both to the page's lazy container.
 *
 * @param main a tab page, which leaves room for the floating navigation bar.
 * @param pinned content kept below the title while the page scrolls.
 * @param floating a bar floating above the bottom of the page; it gets the page backdrop to sample.
 */
@Composable
fun PageScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    onBack: (() -> Unit)? = null,
    main: Boolean = false,
    extraBottom: Dp = 0.dp,
    actions: @Composable RowScope.() -> Unit = {},
    pinned: @Composable () -> Unit = {},
    floating: @Composable (LayerBackdrop?) -> Unit = {},
    body: @Composable (PaddingValues, Modifier) -> Unit,
) {
    val backdrop = rememberPageBackdrop()
    val scrollBehavior = MiuixScrollBehavior()
    Scaffold(
        modifier = modifier,
        topBar = {
            GlassTopAppBar(
                title = title,
                subtitle = subtitle,
                backdrop = backdrop,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    if (onBack != null) TopBarButton(MiuixIcons.Symbol.ChevronBackward, stringResource(R.string.action_back), onClick = onBack)
                },
                actions = actions,
                bottomContent = pinned,
            )
        },
        floatingToolbar = { floating(backdrop) },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        val content = PaddingValues(
            start = padding.calculateStartPadding(direction),
            top = padding.calculateTopPadding(),
            end = padding.calculateEndPadding(direction),
            bottom = padding.calculateBottomPadding() + (if (main) AmrDimens.NavBar else 0.dp) + extraBottom + 16.dp,
        )
        val scrolling = Modifier
            .fillMaxSize()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
            .background(MiuixTheme.colorScheme.surface)
        body(content, scrolling)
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

// ---- cards and rows ------------------------------------------------------------------------------

/** Grouped card with an optional small title, the standard settings look. */
@Composable
fun Section(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier) {
        if (title != null) SmallTitle(text = title)
        Card(
            modifier = Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth(),
            content = content,
        )
    }
}

/** A line of small print below a card. */
@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(horizontal = 28.dp).padding(bottom = AmrDimens.Gap),
    )
}

@Composable
fun InfoRow(title: String, value: String, valueColor: Color = MiuixTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.Top) {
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
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = if (primary) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (icon != null) {
            Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- chips and tags ------------------------------------------------------------------------------

@Composable
fun FilterChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) scheme.primary else scheme.surfaceContainer)
            .clickable(onClick = onClick)
            .heightIn(min = 34.dp)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) scheme.onPrimary else scheme.onSurfaceSecondary,
            maxLines = 1,
        )
    }
}

/** A horizontally scrolling row of chips aligned with the page's cards. */
@Composable
fun ChipRow(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = AmrDimens.Page),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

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

/** First stored picture of a mod over a neutral placeholder. */
@Composable
fun ModThumbnail(mod: LibraryMod, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    val amr = LocalAmr.current
    val preview = mod.info.previews.firstOrNull()
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MiuixTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(symbol(MiuixIcons.Symbol.Image), contentDescription = null, modifier = Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurfaceContainerHigh)
        if (preview != null) {
            AsyncImage(
                model = remember(mod.id, preview) { amr.preview(mod.id, preview) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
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

// ---- input ---------------------------------------------------------------------------------------

/** Capsule search field; the page filters by [state]'s text as the user types. */
@Composable
fun SearchField(state: TextFieldState, hint: String, modifier: Modifier = Modifier) {
    val scheme = MiuixTheme.colorScheme
    val focus = LocalFocusManager.current
    BasicTextField(
        state = state,
        modifier = modifier.fillMaxWidth(),
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = MiuixTheme.textStyles.body1.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { focus.clearFocus() },
        decorator = { field ->
            Row(
                Modifier.clip(CircleShape).background(scheme.surfaceContainer).height(44.dp).padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(symbol(MiuixIcons.Symbol.Search), contentDescription = null, modifier = Modifier.size(20.dp), tint = scheme.onSurfaceVariantActions)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (state.text.isEmpty()) {
                        Text(hint, style = MiuixTheme.textStyles.body1, color = scheme.onSurfaceVariantActions, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    field()
                }
                if (state.text.isNotEmpty()) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).clickable { state.clearText() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(symbol(MiuixIcons.Symbol.SearchBoxClear), contentDescription = stringResource(R.string.action_clear_search), modifier = Modifier.size(20.dp), tint = scheme.onSurfaceVariantActions)
                    }
                } else {
                    Spacer(Modifier.width(8.dp))
                }
            }
        },
    )
}

// ---- dialogs -------------------------------------------------------------------------------------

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
    GlassDialog(onDismissRequest = onDismiss, show = show, backdrop = LocalRootBackdrop.current, title = title, summary = message) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_cancel)) }
            GlassDialogButton(
                onClick = { onDismiss(); onConfirm() },
                modifier = Modifier.weight(1f),
                role = if (danger) GlassDialogButtonRole.Destructive else GlassDialogButtonRole.Primary,
            ) { Text(confirm) }
        }
    }
}

@Composable
fun InputDialog(
    show: Boolean,
    title: String,
    label: String,
    initial: String = "",
    summary: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val state = rememberTextFieldState(initial)
    LaunchedEffect(show, initial) {
        if (show) state.edit { replace(0, length, initial) }
    }
    GlassDialog(onDismissRequest = onDismiss, show = show, backdrop = LocalRootBackdrop.current, title = title, summary = summary) {
        Column {
            TextField(state = state, label = label, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_cancel)) }
                GlassDialogButton(
                    onClick = { onConfirm(state.text.toString()) },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) { Text(stringResource(R.string.action_ok)) }
            }
        }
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
