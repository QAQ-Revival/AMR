package org.qaqrevival.amr.ui.pages

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.catalog.CharacterCatalog
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModRow
import org.qaqrevival.amr.ui.NavBarSpace
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.RarityStars
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.SelectChip
import org.qaqrevival.amr.ui.TagChip
import org.qaqrevival.amr.ui.rememberAppliedState
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.operatorSecondaryName
import org.qaqrevival.amr.ui.professionLabel
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.FavoritesFill
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class CharacterFilter(@androidx.annotation.StringRes val label: Int) {
    ALL(R.string.filter_all), WITH_MODS(R.string.filter_with_mods), ENABLED(R.string.filter_enabled), FAVORITES(R.string.filter_favorites), HIDDEN(R.string.filter_hidden)
}

/** Mods grouped by operator id. */
@Composable
private fun rememberModsByOperator(mods: List<LibraryMod>): Map<String, List<LibraryMod>> = remember(mods) {
    val map = HashMap<String, MutableList<LibraryMod>>()
    for (mod in mods) for (id in mod.info.characters) map.getOrPut(id) { ArrayList() } += mod
    map
}

@Composable
fun CharactersPage() {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val operators by graph.catalog.operators.collectAsState()
    val mods by graph.library.mods.collectAsState()
    val settings by graph.settings.settings.collectAsState()
    val byOperator = rememberModsByOperator(mods)
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(CharacterFilter.WITH_MODS) }
    var profession by rememberSaveable { mutableStateOf<String?>(null) }

    val visible = remember(operators, byOperator, settings.favoriteCharacters, settings.hiddenCharacters, query, filter, profession) {
        val q = query.trim().lowercase()
        operators.asSequence()
            .filter { op -> if (filter == CharacterFilter.HIDDEN) op.id in settings.hiddenCharacters else op.id !in settings.hiddenCharacters }
            .filter { op ->
                when (filter) {
                    CharacterFilter.WITH_MODS -> byOperator[op.id].orEmpty().isNotEmpty()
                    CharacterFilter.ENABLED -> byOperator[op.id].orEmpty().any { it.enabled }
                    CharacterFilter.FAVORITES -> op.id in settings.favoriteCharacters
                    else -> true
                }
            }
            .filter { profession == null || it.profession == profession }
            .filter { op -> q.isEmpty() || op.name.lowercase().contains(q) || op.en.lowercase().contains(q) || op.id.contains(q) }
            .sortedWith(compareByDescending<Operator> { it.id in settings.favoriteCharacters }.thenByDescending { byOperator[it.id]?.size ?: 0 }.thenByDescending { it.rarity })
            .toList()
    }

    PageScaffold(
        title = stringResource(R.string.tab_operators),
        subtitle = stringResource(R.string.operators_subtitle, operators.size, byOperator.size),
        inPager = true,
        extraBottom = NavBarSpace,
        actions = {
            GlassIconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                Icon(symbol(MiuixIcons.Symbol.Search), contentDescription = stringResource(R.string.action_search), tint = MiuixTheme.colorScheme.onBackground)
            }
        },
    ) { padding, modifier ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(96.dp),
            modifier = modifier,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (searching) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    InputField(
                        query = query,
                        onQueryChange = { query = it },
                        onSearch = {},
                        expanded = false,
                        onExpandedChange = {},
                        label = stringResource(R.string.operators_search_hint),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    )
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(CharacterFilter.entries) { f -> SelectChip(stringResource(f.label), filter == f) { filter = f } }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { SelectChip(stringResource(R.string.filter_all_professions), profession == null) { profession = null } }
                    items(Operator.PROFESSIONS) { key -> SelectChip(stringResource(professionLabel(key)), profession == key) { profession = key } }
                }
            }
            if (visible.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyState(
                        stringResource(if (filter == CharacterFilter.WITH_MODS) R.string.operators_empty_with_mods else R.string.operators_empty),
                        if (filter == CharacterFilter.WITH_MODS) stringResource(R.string.operators_empty_hint) else null,
                    )
                }
            }
            items(visible, key = { it.id }) { op ->
                val list = byOperator[op.id].orEmpty()
                OperatorTile(op, list.size, list.count { it.enabled }, op.id in settings.favoriteCharacters, settings.onlineImages) {
                    navigator.push(Route.Character(op.id))
                }
            }
        }
    }
}

@Composable
private fun OperatorTile(op: Operator, total: Int, enabled: Int, favorite: Boolean, online: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            OperatorAvatar(op.id, op.name, 72.dp, online)
            if (total > 0) {
                Box(Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                    TagChip(
                        if (enabled > 0) "$enabled/$total" else "$total",
                        if (enabled > 0) AmrColors.Success else MiuixTheme.colorScheme.surfaceContainerHighest,
                        if (enabled > 0) androidx.compose.ui.graphics.Color.White else MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text((if (favorite) "♥ " else "") + operatorName(op), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        RarityStars(op.rarity)
    }
}

@Composable
fun CharacterPage(id: String) {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val operator = remember(id) { graph.catalog.operator(id) }
    val mods by graph.library.mods.collectAsState()
    val settings by graph.settings.settings.collectAsState()
    val update by graph.operations.update.collectAsState()
    val applied by rememberAppliedState()
    var skinFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val own = remember(mods, id) { mods.filter { id in it.info.characters } }
    val shown = remember(own, skinFilter) {
        when (val skin = skinFilter) {
            null -> own
            "" -> own.filter { it.info.skins.none { s -> s.startsWith(id) } }
            else -> own.filter { skin in it.info.skins }
        }
    }
    val favorite = id in settings.favoriteCharacters
    val hidden = id in settings.hiddenCharacters

    PageScaffold(
        title = operator?.let { operatorName(it) } ?: id,
        subtitle = operator?.let { stringResource(R.string.operator_subtitle, stringResource(professionLabel(it.profession)), "★".repeat(it.rarity), own.size) } ?: "",
        onBack = { navigator.pop() },
        actions = {
            GlassIconButton(onClick = { graph.scope.launch { graph.settings.toggleHidden(id) } }) {
                Icon(symbol(if (hidden) MiuixIcons.Symbol.Show else MiuixIcons.Symbol.Hide), contentDescription = stringResource(if (hidden) R.string.action_unhide else R.string.action_hide), tint = MiuixTheme.colorScheme.onBackground)
            }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(onClick = { graph.scope.launch { graph.settings.toggleFavorite(id) } }) {
                Icon(
                    symbol(if (favorite) MiuixIcons.Symbol.FavoritesFill else MiuixIcons.Symbol.Favorites),
                    contentDescription = stringResource(R.string.action_favorite),
                    tint = if (favorite) AmrColors.Danger else MiuixTheme.colorScheme.onBackground,
                )
            }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (operator != null) {
                item("header") {
                    Card(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            OperatorAvatar(operator.id, operator.name, 72.dp, settings.onlineImages)
                            Spacer(Modifier.width(16.dp))
                            Column {
                                Text(operatorName(operator), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text(operatorSecondaryName(operator), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                Spacer(Modifier.height(4.dp))
                                Text("${stringResource(professionLabel(operator.profession))} · ${operator.id}", fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            }
                        }
                    }
                }
                if (operator.skins.isNotEmpty()) {
                    item("skins-title") { SmallTitle(stringResource(R.string.operator_outfits)) }
                    item("skins") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            item {
                                SkinCard(stringResource(R.string.filter_all), null, own.size, skinFilter == null, settings.onlineImages) { skinFilter = null }
                            }
                            items(operator.skins.filter { !it.isDefault || it.id.endsWith("#1") }) { skin ->
                                val key = if (skin.isDefault) "" else skin.id
                                val count = if (skin.isDefault) own.count { it.info.skins.none { s -> s.startsWith(id) } } else own.count { skin.id in it.info.skins }
                                SkinCard(
                                    if (skin.isDefault) stringResource(R.string.skin_default) else skin.name,
                                    CharacterCatalog.skinPortraitUrl(skin),
                                    count,
                                    skinFilter == key,
                                    settings.onlineImages,
                                ) { skinFilter = key }
                            }
                        }
                    }
                }
            }
            item("mods-title") { SmallTitle(if (shown.isEmpty()) stringResource(R.string.tab_mods) else stringResource(R.string.mods_count_title, shown.size)) }
            if (shown.isEmpty()) {
                item("empty") { EmptyState(stringResource(R.string.operator_mods_empty), stringResource(R.string.operator_mods_empty_hint)) }
            } else {
                item("mods") {
                    Card(Modifier.padding(horizontal = 12.dp).fillMaxWidth()) {
                        shown.forEach { mod ->
                            ModRow(
                                mod = mod,
                                onClick = { navigator.push(Route.Mod(mod.id)) },
                                onToggle = { graph.operations.setEnabled(listOf(mod.id), it) },
                                status = statusOf(mod, applied, update),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkinCard(name: String, image: String?, count: Int, selected: Boolean, online: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(92.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.5f).clip(RoundedCornerShape(12.dp))
                .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                .then(if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.primary, RoundedCornerShape(12.dp)) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (online && image != null) {
                AsyncImage(model = image, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(name.take(2), color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        Text(pluralStringResource(R.plurals.count_items, count, count), fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
