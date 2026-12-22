package org.qaqrevival.amr.ui.pages

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withPermit
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.partSlots
import org.qaqrevival.amr.viewer.ViewerTarget
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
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
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageSearch
import org.qaqrevival.amr.ui.PageFilters
import org.qaqrevival.amr.ui.PageSwitch
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.modsByOperator
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.operatorSecondaryName
import org.qaqrevival.amr.ui.professionLabel
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Contacts
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

// Read originals only for visible cards, after a fast scroll settles.
// The detail page uses the same game part cache and the same slot union.
private val countReads = kotlinx.coroutines.sync.Semaphore(2)

@Composable
private fun operatorCounts(op: Operator, offers: List<LibraryMod>): Pair<Int,Int> {
    val amr = LocalAmr.current
    val access by amr.access.collectAsState()
    val status by amr.game.collectAsState()
    val originals by produceState(emptyList<PartRef>(), op.id, access, status.versionId) {
        delay(250)
        countReads.withPermit {
            value = try {
                amr.gameParts(ViewerTarget.game(op.id))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
    return remember(offers, originals) {
        val slots = partSlots(offers, originals)
        slots.count { it.chosen != null } to slots.size
    }
}

private enum class OperatorFilter(@StringRes val label: Int) {
    WITH_MODS(R.string.filter_with_mods),
    ALL(R.string.filter_all),
    USED(R.string.filter_enabled),
    FAVORITES(R.string.filter_favorites),
    HIDDEN(R.string.filter_hidden),
}

/** @param switch the top bar button to change to another category. */
@Composable
fun OperatorsPage(switch: PageSwitch? = null) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val operators by amr.operators.collectAsState()
    val mods by amr.mods.collectAsState()
    val settings by amr.settings.collectAsState()
    val byOperator = remember(mods) { modsByOperator(mods) }
    val recent = remember(navigator) { navigator.recent() }
    var chosenFilter by rememberSaveable { mutableStateOf<OperatorFilter?>(null) }
    val hasMods = remember(operators, byOperator, settings.hiddenCharacters) {
        operators.any { it.id !in settings.hiddenCharacters && !byOperator[it.id].isNullOrEmpty() }
    }
    val filter = chosenFilter ?: if (hasMods) OperatorFilter.WITH_MODS else OperatorFilter.ALL
    var profession by rememberSaveable { mutableStateOf<String?>(null) }

    val visible = remember(operators, byOperator, settings.favoriteCharacters, settings.hiddenCharacters, filter, profession) {
        operators.asSequence()
            .filter { op -> (op.id in settings.hiddenCharacters) == (filter == OperatorFilter.HIDDEN) }
            .filter { op ->
                when (filter) {
                    OperatorFilter.WITH_MODS -> !byOperator[op.id].isNullOrEmpty()
                    OperatorFilter.USED -> byOperator[op.id].orEmpty().any { it.inUse }
                    OperatorFilter.FAVORITES -> op.id in settings.favoriteCharacters
                    else -> true
                }
            }
            .filter { profession == null || it.profession == profession }
            .sortedWith(
                compareByDescending<Operator> { !byOperator[it.id].isNullOrEmpty() }
                    .thenByDescending { it.id in settings.favoriteCharacters }
                    .thenByDescending { recent[it.id] ?: 0 }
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
        startAlignedTitle = true,
        scrollKey = filter to profession,
        switch = switch,
        search = PageSearch(stringResource(R.string.operators_search_hint)) { query ->
            val q = query.trim().lowercase()
            if (q.isEmpty()) return@PageSearch
            val found = operators.filter { op -> op.name.lowercase().contains(q) || op.en.lowercase().contains(q) || op.id.contains(q) }
                .sortedByDescending { byOperator[it.id]?.size ?: 0 }
            if (found.isEmpty()) item("empty") { EmptyState(title = stringResource(R.string.operators_empty), icon = MiuixIcons.Symbol.Contacts) }
            items(found, key = { it.id }) { op ->
                val (used,total) = operatorCounts(op, byOperator[op.id].orEmpty())
                OperatorRow(op, used, total, settings.onlineImages) { navigator.push(Route.Operator(op.id)) }
            }
        },
        pinned = {
            // One row: the filters, then the profession as a menu at its end.
            PageFilters(
                OperatorFilter.entries.map { stringResource(it.label) }, filter.ordinal, { chosenFilter = OperatorFilter.entries[it] },
                options = listOf(stringResource(R.string.filter_all_professions)) + Operator.PROFESSIONS.map { stringResource(professionLabel(it)) },
                picked = Operator.PROFESSIONS.indexOf(profession) + 1,
                onPick = { profession = Operator.PROFESSIONS.getOrNull(it - 1) },
                defaultLabel = stringResource(R.string.filter_profession),
            )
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
            if (visible.isEmpty()) {
                item("empty", span = { GridItemSpan(maxLineSpan) }) {
                    val nothingYet = filter == OperatorFilter.WITH_MODS && withMods == 0 && profession == null
                    EmptyState(
                        title = stringResource(if (nothingYet) R.string.operators_empty_with_mods else R.string.operators_empty),
                        summary = if (nothingYet) stringResource(R.string.operators_empty_hint) else null,
                        icon = MiuixIcons.Symbol.Contacts,
                        action = if (filter != OperatorFilter.ALL) {
                            { AmrButton(stringResource(R.string.operators_show_all), { chosenFilter = OperatorFilter.ALL; profession = null }) }
                        } else {
                            null
                        },
                    )
                }
            }
            items(visible, key = { it.id }) { op ->
                val list = byOperator[op.id].orEmpty()
                val (used,total) = operatorCounts(op, list)
                OperatorTile(op, total, used, op.id in settings.favoriteCharacters, settings.onlineImages) {
                    navigator.push(Route.Operator(op.id))
                }
            }
        }
    }
}

/** An operator in the search results. */
@Composable
private fun OperatorRow(op: Operator, used: Int, total: Int, online: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OperatorAvatar(op.id, op.name, 44.dp, online)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(operatorName(op), style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(operatorSecondaryName(op), stringResource(professionLabel(op.profession))).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (total > 0) Tag("$used/$total")
        }
    }
}

@Composable
private fun OperatorTile(op: Operator, total: Int, used: Int, favorite: Boolean, online: Boolean, onClick: () -> Unit) {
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
                        .background(if (used > 0) AmrColors.Success else scheme.onSurfaceContainerHigh)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text("$used/$total", fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
                }
            }
            if (favorite) {
                Box(
                    Modifier.align(Alignment.BottomStart).offset(x = (-4).dp, y = 4.dp).size(20.dp).clip(CircleShape).background(scheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(symbol(MiuixIcons.Symbol.Favorites), contentDescription = stringResource(R.string.action_favorite), modifier = Modifier.size(13.dp), tint = AmrColors.Favorite)
                }
            }
        }
    }
}
