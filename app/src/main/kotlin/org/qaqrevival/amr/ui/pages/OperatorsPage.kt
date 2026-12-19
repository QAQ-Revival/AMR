package org.qaqrevival.amr.ui.pages

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.ui.AmrButton
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.FilterChip
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.SearchField
import org.qaqrevival.amr.ui.modsByOperator
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.professionLabel
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Contacts
import top.yukonga.miuix.kmp.icon.symbol.FavoritesFill
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class OperatorFilter(@StringRes val label: Int) {
    WITH_MODS(R.string.filter_with_mods),
    ALL(R.string.filter_all),
    ENABLED(R.string.filter_enabled),
    FAVORITES(R.string.filter_favorites),
    HIDDEN(R.string.filter_hidden),
}

@Composable
fun OperatorsPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val operators by amr.operators.collectAsState()
    val mods by amr.mods.collectAsState()
    val settings by amr.settings.collectAsState()
    val byOperator = remember(mods) { modsByOperator(mods) }
    val search = rememberTextFieldState()
    val query = search.text.toString()
    var filter by rememberSaveable { mutableStateOf(OperatorFilter.WITH_MODS) }
    var profession by rememberSaveable { mutableStateOf<String?>(null) }

    val visible = remember(operators, byOperator, settings.favoriteCharacters, settings.hiddenCharacters, query, filter, profession) {
        val q = query.trim().lowercase()
        operators.asSequence()
            .filter { op -> (op.id in settings.hiddenCharacters) == (filter == OperatorFilter.HIDDEN) }
            .filter { op ->
                when (filter) {
                    OperatorFilter.WITH_MODS -> !byOperator[op.id].isNullOrEmpty()
                    OperatorFilter.ENABLED -> byOperator[op.id].orEmpty().any { it.enabled }
                    OperatorFilter.FAVORITES -> op.id in settings.favoriteCharacters
                    else -> true
                }
            }
            .filter { profession == null || it.profession == profession }
            .filter { op -> q.isEmpty() || op.name.lowercase().contains(q) || op.en.lowercase().contains(q) || op.id.contains(q) }
            .sortedWith(
                compareByDescending<Operator> { it.id in settings.favoriteCharacters }
                    .thenByDescending { byOperator[it.id]?.size ?: 0 }
                    .thenByDescending { it.rarity },
            )
            .toList()
    }
    val withMods = remember(operators, byOperator) { operators.count { !byOperator[it.id].isNullOrEmpty() } }

    PageScaffold(
        title = stringResource(R.string.tab_operators),
        subtitle = stringResource(R.string.operators_subtitle, operators.size, withMods),
        main = true,
        pinned = {
            SearchField(search, stringResource(R.string.operators_search_hint), Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = 8.dp))
        },
    ) { padding, modifier ->
        val direction = LocalLayoutDirection.current
        LazyVerticalGrid(
            columns = GridCells.Adaptive(80.dp),
            modifier = modifier,
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + AmrDimens.Page,
                end = padding.calculateEndPadding(direction) + AmrDimens.Page,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("filters", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(OperatorFilter.entries) { f -> FilterChip(stringResource(f.label), filter == f) { filter = f } }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(stringResource(R.string.filter_all_professions), profession == null) { profession = null } }
                        items(Operator.PROFESSIONS) { key ->
                            FilterChip(stringResource(professionLabel(key)), profession == key) { profession = if (profession == key) null else key }
                        }
                    }
                }
            }
            if (visible.isEmpty()) {
                item("empty", span = { GridItemSpan(maxLineSpan) }) {
                    val nothingYet = filter == OperatorFilter.WITH_MODS && withMods == 0 && query.isBlank() && profession == null
                    EmptyState(
                        title = stringResource(if (nothingYet) R.string.operators_empty_with_mods else R.string.operators_empty),
                        summary = if (nothingYet) stringResource(R.string.operators_empty_hint) else null,
                        icon = MiuixIcons.Symbol.Contacts,
                        action = if (filter != OperatorFilter.ALL) {
                            { AmrButton(stringResource(R.string.operators_show_all), { filter = OperatorFilter.ALL; profession = null }) }
                        } else {
                            null
                        },
                    )
                }
            }
            items(visible, key = { it.id }) { op ->
                val list = byOperator[op.id].orEmpty()
                OperatorTile(op, list.size, list.count { it.enabled }, op.id in settings.favoriteCharacters, settings.onlineImages) {
                    navigator.push(Route.Operator(op.id))
                }
            }
        }
    }
}

@Composable
private fun OperatorTile(op: Operator, total: Int, enabled: Int, favorite: Boolean, online: Boolean, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val size = 72.dp
    Box(contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.24f))) {
                OperatorAvatar(op.id, op.name, size, online)
                // The game marks rarity with a coloured edge under the portrait.
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(AmrColors.rarity(op.rarity)))
            }
            Spacer(Modifier.height(6.dp))
            Text(operatorName(op), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 2.dp))
        }
        // Badges hang over the portrait's corners, outside the clipped press area.
        Box(Modifier.padding(top = 6.dp).size(size)) {
            if (total > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp)
                        .clip(CircleShape)
                        .background(scheme.surface)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(if (enabled > 0) AmrColors.Success else scheme.onSurfaceContainerHigh)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(if (enabled > 0) "$enabled/$total" else "$total", fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
                }
            }
            if (favorite) {
                Box(
                    Modifier.align(Alignment.BottomStart).offset(x = (-4).dp, y = 4.dp).size(20.dp).clip(CircleShape).background(scheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(symbol(MiuixIcons.Symbol.FavoritesFill), contentDescription = stringResource(R.string.action_favorite), modifier = Modifier.size(13.dp), tint = AmrColors.Favorite)
                }
            }
        }
    }
}
