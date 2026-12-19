package org.qaqrevival.amr.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.catalog.CharacterCatalog
import org.qaqrevival.amr.library.LibraryMod
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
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
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.io.File

@Composable
fun symbol(symbol: VariableSymbol): ImageVector = remember(symbol) { symbol.toImageVector() }

/**
 * Page with a collapsing glass top bar. [body] gets the content padding and the modifier that
 * wires scrolling, overscroll and background sampling; apply it to the page's lazy container.
 */
@Composable
fun PageScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    onBack: (() -> Unit)? = null,
    extraBottom: Dp = 0.dp,
    inPager: Boolean = false,
    actions: @Composable RowScope.(LayerBackdrop?) -> Unit = {},
    bottomContent: @Composable () -> Unit = {},
    floating: @Composable () -> Unit = {},
    body: @Composable (PaddingValues, Modifier) -> Unit,
) {
    val backdrop = rememberPageBackdrop()
    val scrollBehavior: ScrollBehavior = MiuixScrollBehavior()
    Scaffold(
        modifier = modifier,
        contentWindowInsets = if (inPager) WindowInsets(0) else WindowInsets.systemBars.union(WindowInsets.displayCutout),
        topBar = {
            GlassTopAppBar(
                title = title,
                subtitle = subtitle,
                backdrop = backdrop,
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    if (onBack != null) {
                        GlassIconButton(onClick = onBack) {
                            Icon(symbol(MiuixIcons.Symbol.ChevronBackward), contentDescription = stringResource(R.string.action_back), tint = MiuixTheme.colorScheme.onBackground)
                        }
                    }
                },
                actions = { actions(backdrop) },
                bottomContent = bottomContent,
            )
        },
        floatingToolbar = floating,
    ) { padding ->
        val navInset = if (inPager) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
        val content = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + navInset + extraBottom + 16.dp,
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

/** Grouped card with an optional small title, the standard settings look. */
@Composable
fun Section(title: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier) {
        if (title != null) SmallTitle(text = title)
        Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp).fillMaxWidth()) {
            content()
        }
    }
}

@Composable
fun TagChip(text: String, color: Color = MiuixTheme.colorScheme.secondaryContainer, textColor: Color = MiuixTheme.colorScheme.onSecondaryContainer, onClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, fontSize = 12.sp, color = textColor, maxLines = 1)
    }
}

@Composable
fun SelectChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(text, fontSize = 14.sp, color = if (selected) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface)
    }
}

/** Preview of a mod: first stored picture, or a placeholder with the initials. */
@Composable
fun ModThumbnail(mod: LibraryMod, modifier: Modifier = Modifier, index: Int = 0) {
    val file = mod.info.previews.getOrNull(index)?.let { AmrApplication.graph.library.previewOf(mod.id, it) }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (file != null && file.isFile) {
            AsyncImage(model = file, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(mod.info.name.take(1), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
fun PreviewImage(file: File?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Fit) {
    Box(modifier.background(MiuixTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (file != null && file.isFile) {
            AsyncImage(model = file, contentDescription = null, contentScale = contentScale, modifier = Modifier.fillMaxSize())
        } else {
            Text(stringResource(R.string.preview_none), color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
fun OperatorAvatar(id: String, name: String, size: Dp, online: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size / 4)).background(MiuixTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.take(1), fontSize = (size.value / 2.6f).sp, fontWeight = FontWeight.Bold, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (online) {
            AsyncImage(model = CharacterCatalog.avatarUrl(id), contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
fun RarityStars(rarity: Int) {
    if (rarity <= 0) return
    Text("★".repeat(rarity.coerceAtMost(6)), fontSize = 10.sp, color = AmrColors.Rarity.getOrElse(rarity) { AmrColors.Rarity.last() }, maxLines = 1)
}

@Composable
fun StatusDot(color: Color) {
    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
}

/** One mod in a list: picture, name, labels and its switch. */
@Composable
fun ModRow(
    mod: LibraryMod,
    onClick: () -> Unit,
    onToggle: ((Boolean) -> Unit)?,
    status: ModStatus? = null,
    selection: Boolean? = null,
    onSelect: (() -> Unit)? = null,
) {
    val catalog = AmrApplication.graph.catalog
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { if (selection != null) onSelect?.invoke() else onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selection != null) {
            top.yukonga.miuix.kmp.basic.Checkbox(
                state = androidx.compose.ui.state.ToggleableState(selection),
                onClick = onSelect,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
        ModThumbnail(mod, Modifier.size(64.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(mod.info.name, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val operators = mod.info.characters.mapNotNull { catalog.operator(it) }.take(3).map { operatorName(it) }
            val line = buildList {
                if (operators.isNotEmpty()) add(operators.joinToString(listSeparator()))
                if (mod.info.author.isNotEmpty()) add(mod.info.author)
            }.joinToString(" · ")
            if (line.isNotEmpty()) {
                Text(line, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                status?.let { s -> TagChip(stringResource(s.label), s.color.copy(alpha = 0.16f), s.color) }
                mod.info.tags.take(3).forEach { TagChip(stringResource(org.qaqrevival.amr.library.ContentTypes.label(it))) }
                if (mod.info.warnings.isNotEmpty()) TagChip(stringResource(R.string.tag_attention), AmrColors.Warning.copy(alpha = 0.16f), AmrColors.Warning)
            }
        }
        if (onToggle != null && selection == null) {
            Spacer(Modifier.width(8.dp))
            Switch(checked = mod.enabled, onCheckedChange = onToggle)
        }
    }
}

enum class ModStatus(@androidx.annotation.StringRes val label: Int, val color: Color) {
    ACTIVE(R.string.status_active, AmrColors.Success),
    PENDING(R.string.status_pending, AmrColors.Warning),
    BROKEN(R.string.status_broken, AmrColors.Danger),
    UNRESOLVED(R.string.status_unresolved, AmrColors.Warning),
}

@Composable
fun EmptyState(title: String, summary: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (summary != null) {
            Spacer(Modifier.height(6.dp))
            Text(summary, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
fun ConfirmDialog(
    show: Boolean,
    title: String,
    message: String,
    confirm: String = stringResource(R.string.action_ok),
    danger: Boolean = false,
    backdrop: LayerBackdrop? = null,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    GlassDialog(onDismissRequest = onDismiss, show = show, backdrop = backdrop, title = title, summary = message) {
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
    password: Boolean = false,
    backdrop: LayerBackdrop? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val state = rememberTextFieldState(initial)
    LaunchedEffect(show, initial) {
        if (show) state.edit { replace(0, length, initial) }
    }
    GlassDialog(onDismissRequest = onDismiss, show = show, backdrop = backdrop, title = title, summary = summary) {
        Column {
            TextField(state = state, label = label, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_cancel)) }
                GlassDialogButton(
                    onClick = { onConfirm(state.text.toString()); onDismiss() },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) { Text(stringResource(R.string.action_ok)) }
            }
        }
    }
}

@Composable
fun SwitchRow(title: String, summary: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    top.yukonga.miuix.kmp.preference.SwitchPreference(
        checked = checked,
        onCheckedChange = onChange,
        title = title,
        summary = summary,
        enabled = enabled,
    )
}

@Composable
fun ArrowRow(title: String, summary: String? = null, enabled: Boolean = true, end: String? = null, onClick: () -> Unit) {
    top.yukonga.miuix.kmp.preference.ArrowPreference(
        title = title,
        summary = summary,
        enabled = enabled,
        onClick = onClick,
        endActions = {
            if (end != null) Text(end, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantActions, modifier = Modifier.padding(end = 4.dp))
        },
    )
}

@Composable
fun InfoRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Text(title, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp, modifier = Modifier.width(88.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
fun Gap(height: Dp = 8.dp) = Spacer(Modifier.height(height))
