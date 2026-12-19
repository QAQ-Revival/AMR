package org.qaqrevival.amr.ui.pages

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.ui.AmrButton
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.BackHandler
import org.qaqrevival.amr.ui.ChipRow
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.FilterChip
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalMainChrome
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModCard
import org.qaqrevival.amr.ui.ModStatus
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.SearchField
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.MultiSelect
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

@Composable
fun ModsPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val chrome = LocalMainChrome.current
    val mods by amr.mods.collectAsState()
    val loaded by amr.libraryLoaded.collectAsState()
    val update by amr.update.collectAsState()
    val applied by amr.applied.collectAsState()
    val search = rememberTextFieldState()
    val query = search.text.toString()
    var filter by rememberSaveable { mutableStateOf(ModFilter.ALL) }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    val selected: SnapshotStateList<String> = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        mutableListOf<String>().toMutableStateList()
    }
    var confirmDelete by remember { mutableStateOf(false) }

    val statuses = remember(mods, applied, update) { mods.associate { it.id to statusOf(it, applied, update) } }
    val visible = remember(mods, query, filter, type, statuses) {
        val q = query.trim().lowercase()
        mods.filter { mod ->
            when (filter) {
                ModFilter.ENABLED -> mod.enabled
                ModFilter.DISABLED -> !mod.enabled
                ModFilter.ISSUES -> statuses[mod.id]?.needsAttention == true || mod.info.warnings.isNotEmpty()
                ModFilter.ALL -> true
            }
        }.filter { type == null || type in it.info.tags }.filter { mod ->
            q.isEmpty() || mod.info.name.lowercase().contains(q) || mod.info.author.lowercase().contains(q) ||
                mod.info.characters.any { id -> id.contains(q) || amr.operator(id)?.let { it.name.lowercase().contains(q) || it.en.lowercase().contains(q) } == true }
        }
    }
    val types = remember(mods) { ContentTypes.ALL.filter { t -> mods.any { t in it.info.tags } } }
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

    PageScaffold(
        title = if (selecting) pluralStringResource(R.plurals.mods_selected, chosen.size, chosen.size) else stringResource(R.string.tab_mods),
        subtitle = if (selecting) "" else stringResource(R.string.mods_subtitle, mods.size, enabledCount),
        main = true,
        actions = {
            if (selecting) {
                TopBarButton(MiuixIcons.Symbol.Close1, stringResource(R.string.action_cancel)) { stopSelecting() }
            } else {
                if (mods.isNotEmpty()) {
                    TopBarButton(MiuixIcons.Symbol.MultiSelect, stringResource(R.string.action_multiselect)) { selecting = true }
                    Spacer(Modifier.width(8.dp))
                }
                TopBarButton(MiuixIcons.Symbol.Add, stringResource(R.string.action_import)) { chrome.importChooser = true }
            }
        },
        pinned = {
            SearchField(search, stringResource(R.string.mods_search_hint), Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = 8.dp))
        },
        floating = { backdrop ->
            if (selecting) {
                GlassFloatingToolbar(backdrop = backdrop) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        val all = visible.isNotEmpty() && chosen.size >= visible.size
                        ToolbarAction(MiuixIcons.Symbol.SelectAll, stringResource(if (all) R.string.action_select_none else R.string.action_select_all), enabled = visible.isNotEmpty()) {
                            selected.clear()
                            if (!all) selected.addAll(visible.map { it.id })
                        }
                        ToolbarAction(MiuixIcons.Symbol.Ok, stringResource(R.string.action_enable), enabled = chosen.isNotEmpty()) {
                            amr.setEnabled(chosen, true)
                            stopSelecting()
                        }
                        ToolbarAction(MiuixIcons.Symbol.Prohibit, stringResource(R.string.action_disable), enabled = chosen.isNotEmpty()) {
                            amr.setEnabled(chosen, false)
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
            if (mods.isNotEmpty()) {
                item("filters") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChipRow {
                            items(ModFilter.entries) { f -> FilterChip(stringResource(f.label), filter == f) { filter = f } }
                        }
                        if (types.size > 1) {
                            ChipRow {
                                item { FilterChip(stringResource(R.string.filter_all_types), type == null) { type = null } }
                                items(types) { t -> FilterChip(stringResource(ContentTypes.label(t)), type == t) { type = if (type == t) null else t } }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                    }
                }
            }
            if (visible.isEmpty() && loaded) {
                item("empty") {
                    if (mods.isEmpty()) {
                        EmptyState(
                            title = stringResource(R.string.mods_empty),
                            summary = stringResource(R.string.mods_empty_hint),
                            icon = MiuixIcons.Symbol.Layers,
                            action = { AmrButton(stringResource(R.string.action_import_mod), { chrome.importChooser = true }, primary = true, icon = MiuixIcons.Symbol.Add) },
                        )
                    } else {
                        EmptyState(title = stringResource(R.string.mods_empty_filtered), icon = MiuixIcons.Symbol.Layers)
                    }
                }
            }
            items(visible, key = { it.id }) { mod ->
                val ticked = mod.id in selected
                ModCard(
                    mod = mod,
                    status = statuses[mod.id],
                    onClick = {
                        if (!selecting) {
                            navigator.push(Route.Mod(mod.id))
                        } else if (ticked) {
                            selected.remove(mod.id)
                        } else {
                            selected.add(mod.id)
                        }
                    },
                    onToggle = { amr.setEnabled(listOf(mod.id), it) },
                    selected = if (selecting) ticked else null,
                    onLongPress = {
                        if (!selecting) {
                            selecting = true
                            selected.add(mod.id)
                        }
                    },
                )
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
