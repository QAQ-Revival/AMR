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
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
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
import org.qaqrevival.amr.library.partFile
import org.qaqrevival.amr.ui.LocalStoryActions
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModCard
import org.qaqrevival.amr.ui.ModCardStyle
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageTabs
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.viewer.ViewerTarget
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.operatorSecondaryName
import org.qaqrevival.amr.ui.professionLabel
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.ui.typeIcon
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun OperatorPage(id: String) {
    val storyActions = LocalStoryActions.current
    val showMenu = rememberModMenu()
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val operators by amr.operators.collectAsState()
    val operator = remember(id, operators) { amr.operator(id) }
    val operatorId = operator?.id ?: id
    val mods by amr.mods.collectAsState()
    val settings by amr.settings.collectAsState()
    val update by amr.update.collectAsState()
    val applied by amr.applied.collectAsState()
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    val own = remember(mods, operatorId) { mods.filter { operatorId in it.info.characters } }
    // The client keeps one kind of content per bundle, so an operator's mods fall into types:
    // default outfit, outfits, each animated artwork, each voice language.
    val groups = remember(own) {
        ContentTypes.ALL.mapNotNull { t -> own.filter { t in it.info.tags }.takeIf { it.isNotEmpty() }?.let { t to it } }
    }
    // Whole mods or single parts are two lists of this one page: turning between them keeps the
    // page and its bar. By part, what cannot be taken apart (voices, mods of several files) is
    // still listed whole under the parts, so either list shows everything the operator has.
    // By part the game's own parts are listed too, mod or no mod, to show what is left to do.
    val supportsParts = operator != null || own.any { it.partFile() != null }
    val inParts = settings.byPart && supportsParts
    val parts = if (inParts) rememberParts(own, game = ViewerTarget.game(operatorId)) else null
    val listed = remember(groups, parts, inParts) {
        if (!inParts) groups
        else parts?.let { model -> groups.mapNotNull { (t, list) -> list.filter { it.id !in model.covered }.takeIf { it.isNotEmpty() }?.let { t to it } } }.orEmpty()
    }
    val types = remember(listed, parts) { ContentTypes.ALL.filter { t -> parts?.types?.contains(t) == true || listed.any { it.first == t } } }
    val currentType = type?.takeIf { it in types }
    val shown = remember(listed, currentType) { listed.filter { currentType == null || it.first == currentType } }
    val favorite = operatorId in settings.favoriteCharacters
    val hidden = operatorId in settings.hiddenCharacters

    PageScaffold(
        title = operator?.let { operatorName(it) } ?: id,
        scrollKey = inParts to currentType,
        onBack = { navigator.pop() },
        actions = {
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
        pinned = {
            PartModeRow(
                tabs = listOf(stringResource(R.string.filter_all)) + types.map { t ->
                    val label = stringResource(ContentTypes.label(t))
                    // Whole mods are counted; parts are not mods, and a count of them would read as one.
                    if (inParts) label else stringResource(R.string.group_count, label, listed.firstOrNull { it.first == t }?.second?.size ?: 0)
                }.takeIf { types.size > 1 }.orEmpty(),
                selected = types.indexOf(currentType) + 1,
                onSelect = { type = types.getOrNull(it - 1) },
                parts = if (supportsParts) inParts else null,
                onMode = { on ->
                    // The outfit being looked at stays the one shown; animated artwork is listed with its outfit.
                    if (on && currentType == ContentTypes.DYNAMIC) type = ContentTypes.SKIN
                    amr.setByPart(on)
                },
            )
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (operator != null) {
                item("header") { OperatorHeader(operator, own.size, hidden, settings.onlineImages) }
            }
            item("game-files") {
                Section {
                    val scope = QualityScope(operators = operator?.resourceIds ?: setOf(operatorId))
                    val busy by amr.progress.collectAsState()
                    SwitchPreference(
                        title = stringResource(R.string.quality_operator),
                        summary = stringResource(if (settings.quality.enabled) R.string.quality_operator_hint else R.string.quality_master_off),
                        checked = settings.quality.active(scope), enabled = settings.quality.enabled && busy == null,
                        onCheckedChange = { amr.setTextureQuality(scope, it) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.viewer_game_open),
                        summary = stringResource(R.string.viewer_game_open_summary),
                        onClick = { navigator.push(Route.Viewer(ViewerTarget.game(operatorId))) },
                    )
                }
            }
            if (inParts) {
                if (parts == null) item("parts-loading") { Footnote(stringResource(R.string.viewer_loading), Modifier.padding(top = 8.dp)) }
                else partSections(parts, currentType)
            }
            if (own.isEmpty() && (!inParts || parts?.sections?.isEmpty() == true)) {
                item("empty") {
                    EmptyState(
                        title = stringResource(R.string.operator_mods_empty),
                        summary = stringResource(R.string.operator_mods_empty_hint),
                        icon = MiuixIcons.Symbol.Backup,
                    )
                }
            }
            for ((group, list) in shown) {
                item("type:$group") {
                    Row(Modifier.padding(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(symbol(typeIcon(group)), contentDescription = null, modifier = Modifier.size(16.dp), tint = MiuixTheme.colorScheme.onBackgroundVariant)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.group_count, stringResource(ContentTypes.label(group)), list.size),
                            style = MiuixTheme.textStyles.subtitle,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                }
                // A mod with several bundles (imported by an older version) is listed under each of its types.
                items(list, key = { "$group:${it.id}" }) { mod ->
                    ModCard(
                        mod = mod,
                        status = statusOf(mod, applied, update),
                        conflict = org.qaqrevival.amr.ui.hasConflict(mod, applied),
                        style = ModCardStyle.IN_TYPE,
                        onClick = { navigator.push(Route.Mod(mod.id)) },
                        onLongPress = { showMenu(mod.id) },
                        onToggle = { storyActions.setEnabled(listOf(mod.id), it) },
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OperatorHeader(operator: Operator, mods: Int, hidden: Boolean, online: Boolean) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
        Row(Modifier.padding(AmrDimens.Card), verticalAlignment = Alignment.CenterVertically) {
            OperatorAvatar(operator.id, operator.name, 64.dp, online)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                // The page title already carries the name; this line gives the other language's.
                Text(
                    operatorSecondaryName(operator).ifEmpty { operator.id },
                    style = MiuixTheme.textStyles.headline1,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (operator.rarity > 0) Tag("★".repeat(operator.rarity.coerceAtMost(6)), color = AmrColors.rarity(operator.rarity))
                    Tag(stringResource(professionLabel(operator.profession)))
                    Tag(pluralStringResource(R.plurals.operator_mods, mods, mods))
                    if (hidden) Tag(stringResource(R.string.filter_hidden), color = AmrColors.Warning)
                }
            }
        }
    }
}
