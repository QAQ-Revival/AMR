package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.ModStatus
import org.qaqrevival.amr.ui.VersionRow
import org.qaqrevival.amr.ui.cardColumns
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.SectionTitle
import org.qaqrevival.amr.viewer.ViewerTarget
import top.yukonga.miuix.kmp.preference.ArrowPreference
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.operatorSecondaryName
import org.qaqrevival.amr.ui.professionLabel
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** An operator's parts, as the game has them and as the library can replace them, outfit by outfit. */
@Composable
fun OperatorPage(id: String) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val operators by amr.operators.collectAsState()
    val operator = remember(id, operators) { amr.operator(id) }
    val operatorId = operator?.id ?: id
    val mods by amr.mods.collectAsState()
    val settings by amr.settings.collectAsState()
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    val own = remember(mods, operatorId) { mods.filter { operatorId in it.info.characters } }
    // The game's own parts are listed too, with or without a version for them, to show what is left to do.
    val parts = rememberParts(own, game = ViewerTarget.game(operatorId))
    val currentType = type?.takeIf { it in parts.types }
    // What fits no file of the game cannot take a part's place, and is still the operator's.
    val unmatched = remember(own) { own.filter { it.info.unresolved } }
    val favorite = operatorId in settings.favoriteCharacters
    val hidden = operatorId in settings.hiddenCharacters

    PartsPanes(Route.Operator(id), parts, currentType) { PageScaffold(
        title = operator?.let { operatorName(it) } ?: id,
        scrollKey = currentType,
        onBack = { navigator.pop() },
        actions = {
            if (operator == null) QualityToggle(QualityScope(operators = setOf(operatorId)), stringResource(R.string.quality_operator))
            TopBarButton(
                if (hidden) MiuixIcons.Symbol.Show else MiuixIcons.Symbol.Hide,
                stringResource(if (hidden) R.string.action_unhide else R.string.action_hide),
            ) { amr.toggleHidden(operatorId) }
            TopBarButton(
                MiuixIcons.Symbol.Favorites,
                stringResource(R.string.action_favorite),
                tint = if (favorite) AmrColors.Favorite else MiuixTheme.colorScheme.onBackground,
            ) { amr.toggleFavorite(operatorId) }
        },
        pinned = { TypeTabs(parts.types, currentType) { type = it } },
    ) { padding, modifier ->
        val columns = cardColumns(max = 2)
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (operator != null) {
                item("header") {
                    val slots = parts.sections.flatMap { it.slots }
                    OperatorHeader(operator, slots.count { it.chosen != null }, slots.size.takeUnless { parts.loading }, hidden, settings.onlineImages)
                }
            }
            item("game-files") {
                Section {
                    ArrowPreference(
                        title = stringResource(R.string.viewer_game_open),
                        summary = stringResource(R.string.viewer_game_open_summary),
                        onClick = { navigator.push(Route.Viewer(ViewerTarget.game(operatorId))) },
                    )
                }
            }
            partSections(parts, currentType, columns)
            if (parts.loading) {
                item("loading") { org.qaqrevival.amr.ui.Footnote(stringResource(R.string.viewer_loading)) }
            } else if (parts.sections.isEmpty() && unmatched.isEmpty()) {
                item("empty") {
                    EmptyState(
                        title = stringResource(R.string.operator_mods_empty),
                        summary = stringResource(R.string.operator_mods_empty_hint),
                        icon = MiuixIcons.Symbol.Backup,
                    )
                }
            }
            if (currentType == null) unmatchedVersions(unmatched)
        }
    } }
}

/** Versions whose game file is not known: nothing to compare them with, so each opens its own page. */
internal fun LazyListScope.unmatchedVersions(mods: List<LibraryMod>) {
    if (mods.isEmpty()) return
    item("unmatched") { SectionTitle(stringResource(R.string.status_unresolved)) }
    items(mods, key = { it.id }) { mod ->
        val navigator = LocalNavigator.current
        VersionRow(mod, ModStatus.UNRESOLVED, onClick = { navigator.push(Route.Mod(mod.id)) }, modifier = Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun OperatorHeader(operator: Operator, used: Int, total: Int?, hidden: Boolean, online: Boolean) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
        Row(Modifier.padding(AmrDimens.Card), verticalAlignment = Alignment.CenterVertically) {
            OperatorAvatar(operator.id, operator.name, 64.dp, online)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        operatorSecondaryName(operator).ifEmpty { operator.id }, modifier = Modifier.weight(1f),
                        style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.Medium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    QualityToggle(QualityScope(operators = operator.resourceIds), stringResource(R.string.quality_operator))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (operator.rarity > 0) Tag("★".repeat(operator.rarity.coerceAtMost(6)), color = AmrColors.rarity(operator.rarity))
                    Tag(stringResource(professionLabel(operator.profession)))
                    if (total != null) Tag("$used/$total")
                    if (hidden) Tag(stringResource(R.string.filter_hidden), color = AmrColors.Warning)
                }
            }
        }
    }
}
