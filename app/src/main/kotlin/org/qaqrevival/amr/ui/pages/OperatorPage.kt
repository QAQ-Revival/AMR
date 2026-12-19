package org.qaqrevival.amr.ui.pages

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.OperatorImages
import org.qaqrevival.amr.catalog.Skin
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModCard
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.operatorSecondaryName
import org.qaqrevival.amr.ui.professionLabel
import org.qaqrevival.amr.ui.statusOf
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.FavoritesFill
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Key of the "default outfit" filter: mods that name no outfit of this operator. */
private const val DEFAULT_OUTFIT = ""

@Composable
fun OperatorPage(id: String) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val operators by amr.operators.collectAsState()
    val operator = remember(id, operators) { amr.operator(id) }
    val mods by amr.mods.collectAsState()
    val settings by amr.settings.collectAsState()
    val update by amr.update.collectAsState()
    val applied by amr.applied.collectAsState()
    var outfit by rememberSaveable { mutableStateOf<String?>(null) }
    val own = remember(mods, id) { mods.filter { id in it.info.characters } }
    val shown = remember(own, outfit) { own.filter { it.wears(id, outfit) } }
    val favorite = id in settings.favoriteCharacters
    val hidden = id in settings.hiddenCharacters

    PageScaffold(
        title = operator?.let { operatorName(it) } ?: id,
        onBack = { navigator.pop() },
        actions = {
            TopBarButton(
                if (hidden) MiuixIcons.Symbol.Show else MiuixIcons.Symbol.Hide,
                stringResource(if (hidden) R.string.action_unhide else R.string.action_hide),
            ) { amr.toggleHidden(id) }
            Spacer(Modifier.width(8.dp))
            TopBarButton(
                if (favorite) MiuixIcons.Symbol.FavoritesFill else MiuixIcons.Symbol.Favorites,
                stringResource(R.string.action_favorite),
                tint = if (favorite) AmrColors.Favorite else MiuixTheme.colorScheme.onBackground,
            ) { amr.toggleFavorite(id) }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (operator != null) {
                item("header") { OperatorHeader(operator, own.size, hidden, settings.onlineImages) }
                val outfits = operator.skins.filter { !it.isDefault }
                if (outfits.isNotEmpty()) {
                    item("outfits") {
                        Column {
                            SmallTitle(stringResource(R.string.operator_outfits))
                            LazyRow(contentPadding = PaddingValues(horizontal = AmrDimens.Page), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                // The elite 2 portrait stands for the default outfit when there is one.
                                val default = operator.skins.lastOrNull { it.isDefault && !it.id.endsWith('+') }
                                item("default") {
                                    OutfitCard(
                                        stringResource(R.string.skin_default),
                                        default?.let(OperatorImages::skinPortraitUrl),
                                        own.count { it.wears(id, DEFAULT_OUTFIT) },
                                        outfit == DEFAULT_OUTFIT,
                                        settings.onlineImages,
                                    ) { outfit = if (outfit == DEFAULT_OUTFIT) null else DEFAULT_OUTFIT }
                                }
                                items(outfits, key = { it.id }) { skin ->
                                    OutfitCard(skin.name, OperatorImages.skinPortraitUrl(skin), own.count { skin.id in it.info.skins }, outfit == skin.id, settings.onlineImages) {
                                        outfit = if (outfit == skin.id) null else skin.id
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }
            }
            item("mods-title") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallTitle(
                        if (shown.isEmpty()) stringResource(R.string.tab_mods) else stringResource(R.string.mods_count_title, shown.size),
                        modifier = Modifier.weight(1f),
                    )
                    if (outfit != null) {
                        Text(
                            stringResource(R.string.operator_show_all_outfits),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 20.dp).clip(CircleShape).clickable { outfit = null }.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (shown.isEmpty()) {
                item("empty") {
                    EmptyState(
                        title = stringResource(R.string.operator_mods_empty),
                        summary = stringResource(if (own.isEmpty()) R.string.operator_mods_empty_hint else R.string.operator_mods_empty_outfit),
                        icon = MiuixIcons.Symbol.Layers,
                    )
                }
            }
            items(shown, key = { it.id }) { mod ->
                ModCard(
                    mod = mod,
                    status = statusOf(mod, applied, update),
                    onClick = { navigator.push(Route.Mod(mod.id)) },
                    onToggle = { amr.setEnabled(listOf(mod.id), it) },
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
    }
}

/** Whether the mod belongs to [outfit] of operator [id]; null matches every mod. */
private fun LibraryMod.wears(id: String, outfit: String?): Boolean = when (outfit) {
    null -> true
    DEFAULT_OUTFIT -> info.skins.none { it.startsWith(id) }
    else -> outfit in info.skins
}

@Composable
private fun OperatorHeader(operator: Operator, mods: Int, hidden: Boolean, online: Boolean) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth()) {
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

@Composable
private fun OutfitCard(name: String, image: String?, count: Int, selected: Boolean, online: Boolean, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.5f)
                .clip(shape)
                .background(scheme.surfaceContainer)
                .then(if (selected) Modifier.border(2.dp, scheme.primary, shape) else Modifier)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(name.take(2), style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.Bold, color = scheme.onSurfaceContainerHigh)
            if (online && image != null) {
                AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            if (count > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape)
                        .background(if (selected) scheme.primary else scheme.surfaceContainer)
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                ) {
                    Text(count.toString(), fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = if (selected) scheme.onPrimary else scheme.onSurface)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            name,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) scheme.primary else scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
