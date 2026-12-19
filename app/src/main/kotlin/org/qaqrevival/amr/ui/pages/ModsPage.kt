package org.qaqrevival.amr.ui.pages

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModRow
import org.qaqrevival.amr.ui.ModStatus
import org.qaqrevival.amr.ui.NavBarSpace
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.SelectChip
import org.qaqrevival.amr.ui.rememberAppliedState
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.MultiSelect
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Prohibit
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SelectAll
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ModFilter(@androidx.annotation.StringRes val label: Int) {
    ALL(R.string.filter_all), ENABLED(R.string.filter_enabled), DISABLED(R.string.filter_disabled), ISSUES(R.string.filter_issues)
}

@Composable
fun ModsPage(importLauncher: () -> Unit) {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val mods by graph.library.mods.collectAsState()
    val update by graph.operations.update.collectAsState()
    val applied by rememberAppliedState()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(ModFilter.ALL) }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    val selected = remember { mutableListOf<String>().toMutableStateList() }
    var confirmDelete by remember { mutableStateOf(false) }

    val catalog = graph.catalog
    val statuses = remember(mods, applied, update) { mods.associate { it.id to statusOf(it, applied, update) } }
    val visible = remember(mods, query, filter, type, statuses) {
        val q = query.trim().lowercase()
        mods.filter { mod ->
            when (filter) {
                ModFilter.ENABLED -> mod.enabled
                ModFilter.DISABLED -> !mod.enabled
                ModFilter.ISSUES -> statuses[mod.id].let { it == ModStatus.BROKEN || it == ModStatus.UNRESOLVED || it == ModStatus.PENDING } || mod.info.warnings.isNotEmpty()
                else -> true
            }
        }.filter { type == null || type in it.info.tags }
            .filter { mod ->
                q.isEmpty() || mod.info.name.lowercase().contains(q) || mod.info.author.lowercase().contains(q) ||
                    mod.info.characters.any { id -> id.contains(q) || catalog.operator(id)?.let { it.name.contains(q) || it.en.lowercase().contains(q) } == true }
            }
    }
    val presentTypes = remember(mods) { ContentTypes.ALL.filter { t -> mods.any { t in it.info.tags } } }

    PageScaffold(
        title = stringResource(R.string.tab_mods),
        subtitle = stringResource(R.string.mods_subtitle, mods.size, mods.count { it.enabled }),
        inPager = true,
        extraBottom = NavBarSpace + if (selecting) 72.dp else 0.dp,
        actions = {
            GlassIconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                Icon(symbol(MiuixIcons.Symbol.Search), contentDescription = stringResource(R.string.action_search), tint = MiuixTheme.colorScheme.onBackground)
            }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(onClick = { selecting = !selecting; selected.clear() }) {
                Icon(symbol(if (selecting) MiuixIcons.Symbol.Close1 else MiuixIcons.Symbol.MultiSelect), contentDescription = stringResource(R.string.action_multiselect), tint = MiuixTheme.colorScheme.onBackground)
            }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(onClick = importLauncher) {
                Icon(symbol(MiuixIcons.Symbol.Add), contentDescription = stringResource(R.string.action_import), tint = MiuixTheme.colorScheme.onBackground)
            }
        },
        floating = {
            if (selecting) {
                GlassFloatingToolbar(modifier = Modifier.padding(bottom = NavBarSpace)) {
                    Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ToolbarAction(symbol(MiuixIcons.Symbol.SelectAll), stringResource(R.string.action_select_all)) {
                            if (selected.size == visible.size) selected.clear() else { selected.clear(); selected.addAll(visible.map { it.id }) }
                        }
                        ToolbarAction(symbol(MiuixIcons.Symbol.Ok), stringResource(R.string.action_enable)) { graph.operations.setEnabled(selected.toList(), true); selecting = false }
                        ToolbarAction(symbol(MiuixIcons.Symbol.Prohibit), stringResource(R.string.action_disable)) { graph.operations.setEnabled(selected.toList(), false); selecting = false }
                        ToolbarAction(symbol(MiuixIcons.Symbol.Delete), stringResource(R.string.action_delete)) { if (selected.isNotEmpty()) confirmDelete = true }
                    }
                }
            }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (searching) {
                item("search") {
                    InputField(
                        query = query,
                        onQueryChange = { query = it },
                        onSearch = {},
                        expanded = false,
                        onExpandedChange = {},
                        label = stringResource(R.string.mods_search_hint),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            item("filters") {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ModFilter.entries) { f -> SelectChip(stringResource(f.label), filter == f) { filter = f } }
                }
            }
            if (presentTypes.size > 1) {
                item("types") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { SelectChip(stringResource(R.string.filter_all_types), type == null) { type = null } }
                        items(presentTypes) { t -> SelectChip(stringResource(ContentTypes.label(t)), type == t) { type = t } }
                    }
                }
            }
            if (visible.isEmpty()) {
                item("empty") {
                    EmptyState(
                        stringResource(if (mods.isEmpty()) R.string.mods_empty else R.string.mods_empty_filtered),
                        if (mods.isEmpty()) stringResource(R.string.mods_empty_hint) else null,
                    )
                }
            } else {
                item("list") {
                    Card(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()) {
                        visible.forEach { mod -> ModListRow(mod, statuses[mod.id], selecting, mod.id in selected, onOpen = { navigator.push(Route.Mod(mod.id)) }, onSelect = {
                            if (mod.id in selected) selected.remove(mod.id) else selected.add(mod.id)
                        }) }
                    }
                }
            }
        }
    }
    ConfirmDialog(
        show = confirmDelete,
        title = pluralStringResource(R.plurals.mods_delete_title, selected.size, selected.size),
        message = stringResource(R.string.mods_delete_message),
        confirm = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { confirmDelete = false },
        onConfirm = { graph.operations.delete(selected.toList()); selected.clear(); selecting = false },
    )
}

@Composable
private fun ModListRow(mod: LibraryMod, status: ModStatus?, selecting: Boolean, isSelected: Boolean, onOpen: () -> Unit, onSelect: () -> Unit) {
    val graph = AmrApplication.graph
    ModRow(
        mod = mod,
        onClick = onOpen,
        onToggle = { graph.operations.setEnabled(listOf(mod.id), it) },
        status = status,
        selection = if (selecting) isSelected else null,
        onSelect = onSelect,
    )
}

@Composable
private fun ToolbarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    top.yukonga.miuix.kmp.basic.IconButton(onClick = onClick) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
            Icon(icon, contentDescription = label, tint = MiuixTheme.colorScheme.onBackground)
            Text(label, fontSize = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp))
        }
    }
}
