package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.isNewerVersion
import org.qaqrevival.amr.game.GameStatus
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.ui.AmrButton
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalMainChrome
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.MainTab
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.StatusDot
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Import
import top.yukonga.miuix.kmp.icon.symbol.Key
import top.yukonga.miuix.kmp.icon.symbol.Notifications
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Repair1
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Composable
fun HomePage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val chrome = LocalMainChrome.current
    val game by amr.game.collectAsState()
    val access by amr.access.collectAsState()
    val progress by amr.progress.collectAsState()
    val update by amr.update.collectAsState()
    val mods by amr.mods.collectAsState()
    val applied by amr.applied.collectAsState()
    val release by amr.release.collectAsState()
    val notifications by amr.notificationsGranted.collectAsState()
    val busy = progress != null
    val enabledCount = remember(mods) { mods.count { it.enabled } }

    PageScaffold(
        title = stringResource(R.string.app_name),
        subtitle = stringResource(R.string.app_description),
        main = true,
        actions = { TopBarButton(MiuixIcons.Symbol.Refresh, stringResource(R.string.action_refresh)) { amr.refresh() } },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(AmrDimens.Gap)) {
            item("game") {
                GameCard(
                    game = game,
                    access = access,
                    enabled = enabledCount,
                    replaced = applied.bundles.size,
                    busy = busy,
                    onLaunch = { amr.launchGame() },
                    onRepair = { amr.repair() },
                    onEnabled = { chrome.select(MainTab.MODS) },
                    onReplaced = { navigator.push(Route.Applied) },
                    onAccess = { navigator.push(Route.Access) },
                )
            }

            if (access !is AccessState.Ready && access !is AccessState.Connecting) {
                item("access") {
                    Notice(
                        icon = MiuixIcons.Symbol.Key,
                        tint = AmrColors.Warning,
                        title = stringResource(R.string.home_access_needed),
                        text = (access as? AccessState.Unavailable)?.reason ?: stringResource(R.string.setup_needed),
                        action = stringResource(R.string.home_access_action),
                        primary = true,
                        onAction = { navigator.push(Route.Access) },
                    )
                }
            }

            update?.takeIf { it.needsRepair }?.let { report ->
                item("repair") {
                    val lines = buildList {
                        if (report.versionChanged) add(stringResource(R.string.home_version_change, report.oldVersion, report.newVersion))
                        if (report.overwritten.isNotEmpty()) add(pluralStringResource(R.plurals.home_overwritten, report.overwritten.size, report.overwritten.size))
                        if (report.affectedMods.isNotEmpty()) add(pluralStringResource(R.plurals.home_affected, report.affectedMods.size, report.affectedMods.size))
                    }
                    Notice(
                        icon = MiuixIcons.Symbol.Repair1,
                        tint = AmrColors.Warning,
                        title = stringResource(if (report.versionChanged) R.string.home_game_updated else R.string.home_mods_pending),
                        text = lines.joinToString("\n"),
                        action = stringResource(R.string.home_repair_button),
                        actionEnabled = !busy,
                        primary = true,
                        onAction = { amr.repair() },
                    )
                }
            }

            release?.takeIf { isNewerVersion(it.version, amr.info.versionName) }?.let { r ->
                item("app-update") {
                    Notice(
                        icon = MiuixIcons.Symbol.Update,
                        tint = MiuixTheme.colorScheme.primary,
                        title = stringResource(R.string.home_app_update, r.version),
                        text = r.notes.lines().firstOrNull { it.isNotBlank() }?.trim() ?: stringResource(R.string.home_app_update_hint),
                        action = stringResource(R.string.action_download),
                        onAction = { amr.openUrl(r.apkUrl ?: r.pageUrl) },
                    )
                }
            }

            if (!notifications) {
                item("notify") {
                    Notice(
                        icon = MiuixIcons.Symbol.Notifications,
                        tint = MiuixTheme.colorScheme.primary,
                        title = stringResource(R.string.home_enable_notifications),
                        text = stringResource(R.string.home_enable_notifications_summary),
                        action = stringResource(R.string.action_allow),
                        onAction = { amr.requestNotifications() },
                    )
                }
            }

            item("add") {
                Column {
                    SmallTitle(stringResource(R.string.home_add_mods))
                    Row(Modifier.padding(horizontal = AmrDimens.Page), horizontalArrangement = Arrangement.spacedBy(AmrDimens.Gap)) {
                        ActionTile(MiuixIcons.Symbol.Import, stringResource(R.string.home_import), stringResource(R.string.home_import_hint)) { chrome.importChooser = true }
                        ActionTile(MiuixIcons.Symbol.Scan, stringResource(R.string.home_scan), stringResource(R.string.home_scan_hint), enabled = !busy) { amr.scanDownloads() }
                    }
                }
            }

            val recent = mods.take(12)
            if (recent.isNotEmpty()) {
                item("recent") {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmallTitle(stringResource(R.string.home_recent), modifier = Modifier.weight(1f))
                            Row(
                                Modifier.padding(end = 20.dp).clip(CircleShape).clickable { chrome.select(MainTab.MODS) }.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.home_all_mods), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, modifier = Modifier.size(14.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
                            }
                        }
                        LazyRow(contentPadding = PaddingValues(horizontal = AmrDimens.Page), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(recent, key = { it.id }) { mod -> RecentMod(mod) { navigator.push(Route.Mod(mod.id)) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameCard(
    game: GameStatus,
    access: AccessState,
    enabled: Int,
    replaced: Int,
    busy: Boolean,
    onLaunch: () -> Unit,
    onRepair: () -> Unit,
    onEnabled: () -> Unit,
    onReplaced: () -> Unit,
    onAccess: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val installed = game.game
    Card(Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth()) {
        Column(Modifier.padding(AmrDimens.Card)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    game.server?.let { stringResource(it.label) } ?: stringResource(R.string.game_name),
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when {
                    installed == null -> Tag(stringResource(R.string.not_installed), color = AmrColors.Danger)
                    game.running -> Tag(stringResource(R.string.home_running), color = AmrColors.Warning)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (installed == null) {
                    stringResource(R.string.home_not_installed_hint)
                } else {
                    stringResource(R.string.home_versions, installed.versionName, game.versionId ?: "—")
                },
                style = MiuixTheme.textStyles.footnote1,
                color = scheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat(enabled.toString(), stringResource(R.string.home_stat_enabled), onClick = onEnabled)
                Stat(replaced.toString(), stringResource(R.string.home_stat_replaced), onClick = onReplaced)
                Stat(
                    value = when (access) {
                        is AccessState.Ready -> access.mode.label
                        is AccessState.Connecting -> "…"
                        else -> stringResource(R.string.access_idle)
                    },
                    label = stringResource(R.string.home_access),
                    color = if (access is AccessState.Ready) AmrColors.Success else if (access is AccessState.Connecting) scheme.onSurface else AmrColors.Warning,
                    onClick = onAccess,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AmrButton(stringResource(R.string.home_launch), onLaunch, Modifier.weight(1f), primary = true, enabled = installed != null, icon = MiuixIcons.Symbol.Play)
                AmrButton(stringResource(R.string.home_repair), onRepair, Modifier.weight(1f), enabled = installed != null && !busy, icon = MiuixIcons.Symbol.Repair1)
            }
            if (access is AccessState.Ready && game.error != null) {
                Spacer(Modifier.height(10.dp))
                Text(game.error, style = MiuixTheme.textStyles.footnote1, color = AmrColors.Danger)
            }
        }
    }
}

@Composable
private fun RowScope.Stat(value: String, label: String, color: Color = MiuixTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(MiuixTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Something that wants the user's attention, with the one action that settles it. */
@Composable
private fun Notice(
    icon: VariableSymbol,
    tint: Color,
    title: String,
    text: String,
    action: String,
    actionEnabled: Boolean = true,
    primary: Boolean = false,
    onAction: () -> Unit,
) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth()) {
        Column(Modifier.padding(AmrDimens.Card)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            Spacer(Modifier.height(12.dp))
            AmrButton(action, onAction, Modifier.fillMaxWidth(), primary = primary, enabled = actionEnabled)
        }
    }
}

@Composable
private fun RowScope.ActionTile(icon: VariableSymbol, title: String, hint: String, enabled: Boolean = true, onClick: () -> Unit) {
    Card(
        modifier = Modifier.weight(1f),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = { if (enabled) onClick() },
    ) {
        Column(Modifier.padding(AmrDimens.Card)) {
            Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(26.dp), tint = MiuixTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            Text(title, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(hint, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RecentMod(mod: LibraryMod, onClick: () -> Unit) {
    Column(Modifier.width(112.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)) {
        Box {
            ModThumbnail(mod, Modifier.fillMaxWidth().aspectRatio(0.8f), corner = 14.dp)
            if (mod.enabled) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).padding(4.dp),
                ) { StatusDot(AmrColors.Success) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(mod.info.name, style = MiuixTheme.textStyles.footnote1, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp))
    }
}
