package org.qaqrevival.amr.ui.pages

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.ui.LocalStoryActions
import org.qaqrevival.amr.ui.storyIds
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.AmrButton
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.BackHandler
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.ImportBatch
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalMainChrome
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModCard
import org.qaqrevival.amr.ui.ModCardStyle
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageSearch
import org.qaqrevival.amr.ui.PageTabs
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.viewer.ViewerTarget
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.batchTitle
import org.qaqrevival.amr.ui.dateTime
import org.qaqrevival.amr.ui.importBatches
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Prohibit
import top.yukonga.miuix.kmp.icon.symbol.SelectAll
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ModFilter(@StringRes val label: Int) {
    ALL(R.string.filter_all),
    ENABLED(R.string.filter_enabled),
    DISABLED(R.string.filter_disabled),
    ISSUES(R.string.filter_issues),
}

/** A line of the list: the header of an import with several mods, or a mod. */
private sealed interface ModRow {
    class Header(val batch: ImportBatch, val collapsed: Boolean) : ModRow
    class Item(val mod: LibraryMod, val style: ModCardStyle) : ModRow
}

@Composable
fun ModsPage() {
    val storyActions = LocalStoryActions.current
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val chrome = LocalMainChrome.current
    val mods by amr.mods.collectAsState()
    val operators by amr.operators.collectAsState()
    val loaded by amr.libraryLoaded.collectAsState()
    val update by amr.update.collectAsState()
    val applied by amr.applied.collectAsState()
    var filter by rememberSaveable { mutableStateOf(ModFilter.ALL) }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    val selected: SnapshotStateList<String> = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        mutableListOf<String>().toMutableStateList()
    }
    val collapsed: SnapshotStateList<String> = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        mutableListOf<String>().toMutableStateList()
    }
    var confirmDelete by remember { mutableStateOf(false) }

    val statuses = remember(mods, applied, update) { mods.associate { it.id to statusOf(it, applied, update) } }
    val types = remember(mods) { ContentTypes.ALL.filter { t -> mods.any { t in it.info.tags } } }
    val currentType = type?.takeIf { it in types }
    LaunchedEffect(types) { if (type !in types) type = null }
    val visible = remember(mods, filter, currentType, statuses, applied) {
        mods.filter { mod ->
            when (filter) {
                ModFilter.ENABLED -> mod.enabled
                ModFilter.DISABLED -> !mod.enabled
                ModFilter.ISSUES -> statuses[mod.id]?.needsAttention == true || org.qaqrevival.amr.ui.hasConflict(mod, applied) || mod.info.warnings.isNotEmpty()
                ModFilter.ALL -> true
            }
        }.filter { currentType == null || currentType in it.info.tags }
    }
    // Mods of one import share a name, so the list is laid out by import: a header, then who each mod is for.
    val rows = remember(visible, collapsed.toList()) {
        buildList {
            for (batch in importBatches(visible)) {
                if (batch.mods.size == 1) {
                    add(ModRow.Item(batch.mods.single(), ModCardStyle.FULL))
                    continue
                }
                val folded = batch.id in collapsed
                add(ModRow.Header(batch, folded))
                if (!folded) batch.mods.forEach { add(ModRow.Item(it, if (batch.names.size > 1) ModCardStyle.FULL else ModCardStyle.IN_IMPORT)) }
            }
        }
    }
    val enabledCount = remember(mods) { mods.count { it.enabled } }

    fun stopSelecting() {
        selecting = false
        selected.clear()
    }
    // Mods can disappear while they are ticked (deleted from another page, library reload).
    val chosen = remember(selected.toList(), mods) { val ids = mods.mapTo(HashSet()) { it.id }; selected.filter { it in ids } }

    DisposableEffect(selecting) {
        chrome.barHidden = selecting
        onDispose { chrome.barHidden = false }
    }
    BackHandler(enabled = selecting) { stopSelecting() }

    @Composable
    fun Entry(mod: LibraryMod, style: ModCardStyle) {
        val ticked = mod.id in selected
        ModCard(
            mod = mod,
            status = statuses[mod.id],
            conflict = org.qaqrevival.amr.ui.hasConflict(mod, applied),
            style = style,
            onClick = {
                if (!selecting) {
                    navigator.push(Route.Mod(mod.id))
                } else if (ticked) {
                    selected.remove(mod.id)
                } else {
                    selected.add(mod.id)
                }
            },
            onToggle = { storyActions.setEnabled(listOf(mod.id), it) },
            selected = if (selecting) ticked else null,
            onLongPress = {
                if (!selecting) {
                    selecting = true
                    selected.add(mod.id)
                }
            },
        )
    }

    val search = PageSearch(stringResource(R.string.mods_search_hint)) { query ->
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@PageSearch
        val names = operators.filter { it.name.lowercase().contains(q) || it.en.lowercase().contains(q) }.mapTo(HashSet()) { it.id }
        val found = mods.filter { mod ->
            mod.info.name.lowercase().contains(q) || mod.info.author.lowercase().contains(q) ||
                mod.info.characters.any { it in names || it.contains(q) } ||
                mod.info.files.any { it.logical?.contains(q, ignoreCase = true) == true } ||
                amr.resources.storyIds(mod.info).any { amr.resources.titles[it]?.contains(q, ignoreCase = true) == true }
        }
        if (found.isEmpty()) item("empty") { EmptyState(title = stringResource(R.string.mods_empty_filtered), icon = MiuixIcons.Symbol.Backup) }
        items(found, key = { it.id }) { Entry(it, ModCardStyle.FULL) }
    }
    val menu = listOf(
        DropdownItem(text = stringResource(R.string.action_multiselect), enabled = mods.isNotEmpty(), onClick = { selecting = true }),
        DropdownItem(text = stringResource(R.string.imports_title), onClick = { navigator.push(Route.Imports) }),
        DropdownItem(text = stringResource(R.string.viewer_open_files), onClick = { navigator.push(Route.Viewer(ViewerTarget.PICKED)) }),
    )

    PageScaffold(
        title = if (selecting) pluralStringResource(R.plurals.mods_selected, chosen.size, chosen.size) else stringResource(R.string.tab_mods),
        subtitle = if (selecting) "" else stringResource(R.string.mods_subtitle, mods.size, enabledCount),
        main = true,
        scrollKey = filter to currentType,
        search = search.takeIf { !selecting && mods.isNotEmpty() },
        menu = if (selecting) emptyList() else menu,
        actions = {
            if (selecting) {
                TopBarButton(MiuixIcons.Symbol.Close1, stringResource(R.string.action_cancel)) { stopSelecting() }
            } else {
                TopBarButton(MiuixIcons.Symbol.Add, stringResource(R.string.action_import)) { chrome.importChooser = true }
            }
        },
        pinned = {
            if (mods.isNotEmpty()) {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageTabs(ModFilter.entries.map { stringResource(it.label) }, filter.ordinal, { filter = ModFilter.entries[it] })
                    if (types.size > 1) {
                        PageTabs(
                            listOf(stringResource(R.string.filter_all_types)) + types.map { stringResource(ContentTypes.label(it)) },
                            selected = types.indexOf(currentType) + 1,
                            onSelect = { type = types.getOrNull(it - 1) },
                            neutral = true,
                        )
                    }
                }
            }
        },
        floating = { backdrop ->
            if (selecting) {
                GlassFloatingToolbar(backdrop = backdrop) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        val visibleIds = visible.mapTo(HashSet()) { it.id }
                        val chosenIds = chosen.toSet()
                        val all = visibleIds.isNotEmpty() && chosenIds.containsAll(visibleIds)
                        ToolbarAction(MiuixIcons.Symbol.SelectAll, stringResource(if (all) R.string.action_select_none else R.string.action_select_all), enabled = visible.isNotEmpty()) {
                            val next = org.qaqrevival.amr.ui.toggleVisibleSelection(chosenIds, visibleIds)
                            selected.clear()
                            selected.addAll(next)
                        }
                        ToolbarAction(MiuixIcons.Symbol.Ok, stringResource(R.string.action_enable), enabled = chosen.isNotEmpty()) {
                            storyActions.setEnabled(chosen, true)
                            stopSelecting()
                        }
                        ToolbarAction(MiuixIcons.Symbol.Prohibit, stringResource(R.string.action_disable), enabled = chosen.isNotEmpty()) {
                            storyActions.setEnabled(chosen, false)
                            stopSelecting()
                        }
                        ToolbarAction(MiuixIcons.Symbol.Delete, stringResource(R.string.action_delete), enabled = chosen.isNotEmpty(), tint = AmrColors.Danger) {
                            confirmDelete = true
                        }
                    }
                }
            }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (visible.isEmpty() && loaded) {
                item("empty") {
                    if (mods.isEmpty()) {
                        EmptyState(
                            title = stringResource(R.string.mods_empty),
                            summary = stringResource(R.string.mods_empty_hint),
                            icon = MiuixIcons.Symbol.Backup,
                            action = { AmrButton(stringResource(R.string.action_import_mod), { chrome.importChooser = true }, primary = true, icon = MiuixIcons.Symbol.Add) },
                        )
                    } else {
                        EmptyState(title = stringResource(R.string.mods_empty_filtered), icon = MiuixIcons.Symbol.Backup)
                    }
                }
            }
            items(
                rows,
                key = { row -> if (row is ModRow.Item) row.mod.id else "import:" + (row as ModRow.Header).batch.id },
                contentType = { it::class },
            ) { row ->
                when (row) {
                    is ModRow.Header -> ImportHeader(row.batch, row.collapsed) {
                        if (row.collapsed) collapsed.remove(row.batch.id) else collapsed.add(row.batch.id)
                    }
                    is ModRow.Item -> Entry(row.mod, row.style)
                }
            }
        }
    }
    ConfirmDialog(
        show = confirmDelete,
        title = pluralStringResource(R.plurals.mods_delete_title, chosen.size, chosen.size),
        message = stringResource(R.string.mods_delete_message),
        confirm = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { confirmDelete = false },
        onConfirm = {
            amr.delete(chosen)
            stopSelecting()
        },
    )
}

/** Heads the mods of one import: what it was called, when it came, how many of its mods are listed and on. */
@Composable
private fun ImportHeader(batch: ImportBatch, collapsed: Boolean, onToggle: () -> Unit) {
    val turn by animateFloatAsState(if (collapsed) 0f else 90f)
    Row(
        Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onToggle)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(batchTitle(batch), style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(dateTime(batch.importedAt), stringResource(R.string.mods_subtitle, batch.mods.size, batch.enabled)).joinToString(" · "),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            symbol(MiuixIcons.Symbol.ChevronForward),
            contentDescription = null,
            modifier = Modifier.size(16.dp).rotate(turn),
            tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
        )
    }
}

@Composable
private fun ToolbarAction(icon: VariableSymbol, label: String, enabled: Boolean = true, tint: Color = MiuixTheme.colorScheme.onSurface, onClick: () -> Unit) {
    val color = if (enabled) tint else MiuixTheme.colorScheme.disabledOnSurface
    Column(
        Modifier.clip(RoundedCornerShape(18.dp)).clickable(enabled = enabled, onClick = onClick).widthIn(min = 68.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = color)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, lineHeight = 14.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
