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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.qaqrevival.amr.work.OperationProgress
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.AppRelease
import org.qaqrevival.amr.core.isNewerVersion
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.game.GameStatus
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.ui.ActionTone
import org.qaqrevival.amr.ui.AmrButton
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.CardLine
import org.qaqrevival.amr.ui.ImportBatch
import org.qaqrevival.amr.ui.InlineAction
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalMainChrome
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.MainTab
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.SectionTitle
import org.qaqrevival.amr.ui.StatusDot
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.batchTitle
import org.qaqrevival.amr.ui.cardColumns
import org.qaqrevival.amr.ui.cards
import org.qaqrevival.amr.ui.dateTime
import org.qaqrevival.amr.ui.importBatches
import org.qaqrevival.amr.ui.pageWidth
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Import
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.Notifications
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Repair2
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.icon.symbol.Waiting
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
    val held by amr.held.collectAsState()
    val redundant by amr.redundant.collectAsState()
    val absent by amr.absent.collectAsState()
    val usable by amr.usable.collectAsState()
    val stopped by amr.upgradeStopped.collectAsState()
    val busy = progress != null
    val used = remember(mods) { mods.count { it.inUse } }
    // As many tiles to a line as fit, in full lines, where they are not one row to swipe through.
    val tiles = cardColumns(card = 176.dp, max = 6)
    val recent = remember(mods) { importBatches(mods).take(12) }

    PageScaffold(
        title = stringResource(R.string.app_name),
        subtitle = stringResource(R.string.app_description),
        main = true,
        actions = {
            val check by amr.checking.collectAsState()
            val pending = held != null || usable != null || redundant.isNotEmpty() || absent.isNotEmpty()
            val running = progress ?: check
            if (running != null) {
                if (check != null || chrome.progressHidden) {
                    HomeProgress(running, pending, checking = progress == null)
                }
            } else {
                if (pending && !chrome.asking) {
                    val label = stringResource(R.string.action_pending)
                    GlassIconButton(onClick = { chrome.asking = true }, modifier = Modifier.semantics { contentDescription = label }) {
                        ProgressRing(1f, pending = true)
                    }
                }
                TopBarButton(MiuixIcons.Symbol.Refresh, stringResource(R.string.action_refresh)) { amr.refresh() }
            }
        },
    ) { padding, modifier ->
        val gameCard: @Composable (Modifier) -> Unit = { size ->
            GameCard(
                game = game,
                access = access,
                used = used,
                replaced = applied.bundles.size,
                total = mods.size,
                busy = busy,
                onLaunch = { amr.launchGame() },
                onRepair = { amr.repair() },
                onEnabled = { chrome.select(MainTab.MODS) },
                onReplaced = { navigator.push(Route.Applied) },
                onAccess = { navigator.push(Route.Access) },
                modifier = size,
            )
        }
        val shortcuts: List<@Composable RowScope.() -> Unit> = listOf(
            { Shortcut(MiuixIcons.Symbol.Import, stringResource(R.string.action_import)) { chrome.importChooser = true } },
            { Shortcut(MiuixIcons.Symbol.Search, stringResource(R.string.home_scan), enabled = !busy) { amr.scanDownloads() } },
            { Shortcut(MiuixIcons.Symbol.Waiting, stringResource(R.string.imports_title)) { navigator.push(Route.Imports) } },
            { Shortcut(MiuixIcons.Symbol.Notes, stringResource(R.string.logs_title)) { navigator.push(Route.Logs) } },
        )
        val notices = homeNotices(stopped, access, update.takeIf { !busy }, release, notifications, busy)
        // What a phone has one under another stands side by side where there is the width for it.
        val wide = pageWidth() >= TWO_COLUMNS
        LazyColumn(modifier = modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(AmrDimens.Gap)) {
            if (wide) {
                item("game") {
                    CardLine(even = true) {
                        gameCard(Modifier.weight(1.6f).fillMaxHeight())
                        Card(Modifier.weight(1f).padding(horizontal = AmrDimens.Page).fillMaxHeight()) {
                            Column(Modifier.fillMaxHeight().padding(4.dp)) {
                                for (line in shortcuts.chunked(2)) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { line.forEach { it() } }
                            }
                        }
                    }
                }
            } else {
                item("game") { gameCard(Modifier) }
            }

            cards(notices, if (wide) notices.size.coerceIn(1, 2) else 1, key = { it.key }) { it.content() }

            if (!wide) item("shortcuts") {
                Card(Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) { shortcuts.forEach { it() } }
                }
            }

            if (recent.isNotEmpty()) {
                val open = { batch: ImportBatch ->
                    // One version opens; several are found under their header in the list.
                    val only = batch.mods.singleOrNull()
                    if (only != null) navigator.push(Route.Mod(only.id)) else chrome.select(MainTab.MODS)
                }
                item("recent") {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle(stringResource(R.string.home_recent), modifier = Modifier.weight(1f))
                            Row(
                                Modifier.padding(end = 20.dp).clip(CircleShape).clickable { chrome.select(MainTab.MODS) }.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.home_all_mods), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, modifier = Modifier.size(14.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
                            }
                        }
                        if (wide) {
                            Column(verticalArrangement = Arrangement.spacedBy(AmrDimens.Gap)) {
                                for (line in recent.take(recent.size.coerceAtLeast(tiles) / tiles * tiles).chunked(tiles)) CardLine(line, tiles, key = { it.id }) { batch ->
                                    RecentImport(batch, Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth()) { open(batch) }
                                }
                            }
                        } else {
                            LazyRow(contentPadding = PaddingValues(horizontal = AmrDimens.Page), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(recent.take(8), key = { it.id }) { batch -> RecentImport(batch, Modifier.width(188.dp)) { open(batch) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Page width from which the game and the shortcuts stand beside each other. */
private val TWO_COLUMNS = 680.dp

private class HomeNotice(val key: String, val content: @Composable () -> Unit)

/** What wants the user's attention now, the most pressing first. */
@Composable
private fun homeNotices(
    stopped: String?, access: AccessState, update: UpdateReport?, release: AppRelease?, notifications: Boolean, busy: Boolean,
): List<HomeNotice> {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    return buildList {
        stopped?.let { reason ->
            add(HomeNotice("upgrade") {
                Notice(
                    icon = MiuixIcons.Symbol.Backup,
                    tint = AmrColors.Warning,
                    title = stringResource(R.string.upgrade_unfinished),
                    text = reason,
                    action = stringResource(R.string.action_retry),
                    actionEnabled = !busy,
                    primary = true,
                    onAction = { amr.upgradeLibrary() },
                )
            })
        }

        if (access !is AccessState.Ready && access !is AccessState.Connecting) {
            add(HomeNotice("access") {
                Notice(
                    icon = MiuixIcons.Symbol.Lock,
                    tint = AmrColors.Warning,
                    title = stringResource(R.string.home_access_needed),
                    text = (access as? AccessState.Unavailable)?.reason ?: stringResource(R.string.setup_needed),
                    action = stringResource(R.string.home_access_action),
                    primary = true,
                    onAction = { navigator.push(Route.Access) },
                )
            })
        }

        update?.takeIf { it.needsRepair }?.let { report ->
            add(HomeNotice("repair") {
                val lines = buildList {
                    if (report.versionChanged) add(stringResource(R.string.home_version_change, report.oldVersion, report.newVersion))
                    if (report.overwritten.isNotEmpty()) add(pluralStringResource(R.plurals.home_overwritten, report.overwritten.size, report.overwritten.size))
                    if (report.selectionChanges.isNotEmpty()) add(stringResource(R.string.home_selection_changes, report.selectionChanges.size))
                    if (report.affectedMods.isNotEmpty()) add(pluralStringResource(R.plurals.home_affected, report.affectedMods.size, report.affectedMods.size))
                }
                Notice(
                    icon = MiuixIcons.Symbol.Repair2,
                    tint = AmrColors.Warning,
                    title = stringResource(if (report.versionChanged) R.string.home_game_updated else R.string.home_mods_pending),
                    text = lines.joinToString("\n"),
                    action = stringResource(R.string.home_repair_button),
                    actionEnabled = !busy,
                    primary = true,
                    onAction = { amr.repair() },
                )
            })
        }

        release?.takeIf { isNewerVersion(it.version, amr.info.versionName) }?.let { r ->
            add(HomeNotice("app-update") {
                Notice(
                    icon = MiuixIcons.Symbol.Update,
                    tint = MiuixTheme.colorScheme.primary,
                    title = stringResource(R.string.home_app_update, r.version),
                    text = r.notes.lines().firstOrNull { it.isNotBlank() }?.trim() ?: stringResource(R.string.home_app_update_hint),
                    action = stringResource(R.string.action_download),
                    onAction = { amr.openUrl(r.apkUrl ?: r.pageUrl) },
                )
            })
        }

        if (!notifications) {
            add(HomeNotice("notify") {
                Notice(
                    icon = MiuixIcons.Symbol.Notifications,
                    tint = MiuixTheme.colorScheme.primary,
                    title = stringResource(R.string.home_enable_notifications),
                    text = stringResource(R.string.home_enable_notifications_summary),
                    action = stringResource(R.string.action_allow),
                    onAction = { amr.requestNotifications() },
                )
            })
        }
    }
}

/** The selected client at a glance: what it is, how it is reached, what is in it from this app, and the two things done most. */
@Composable
private fun GameCard(
    game: GameStatus,
    access: AccessState,
    used: Int,
    replaced: Int,
    total: Int,
    busy: Boolean,
    onLaunch: () -> Unit,
    onRepair: () -> Unit,
    onEnabled: () -> Unit,
    onReplaced: () -> Unit,
    onAccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    val installed = game.game
    Card(modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.padding(AmrDimens.Card)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            game.server?.let { stringResource(it.label) } ?: stringResource(R.string.game_name),
                            style = MiuixTheme.textStyles.title3,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        when {
                            installed == null -> Tag(stringResource(R.string.not_installed), color = AmrColors.Danger)
                            game.running -> Tag(stringResource(R.string.home_running), color = AmrColors.Warning)
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (installed == null) {
                            stringResource(R.string.home_not_installed_hint)
                        } else {
                            stringResource(R.string.home_versions, installed.versionName, game.versionId ?: "—")
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = scheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.width(10.dp))
                AccessChip(access, onAccess)
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stat(used.toString(), stringResource(R.string.home_stat_enabled), onEnabled)
                StatDivider()
                Stat(replaced.toString(), stringResource(R.string.home_stat_replaced), onReplaced)
                StatDivider()
                Stat(total.toString(), stringResource(R.string.home_stat_total), onEnabled)
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AmrButton(stringResource(R.string.home_launch), onLaunch, Modifier.weight(1f), primary = true, enabled = installed != null && !busy, icon = MiuixIcons.Symbol.Play)
                AmrButton(stringResource(R.string.home_repair), onRepair, Modifier.weight(1f), enabled = installed != null && !busy, icon = MiuixIcons.Symbol.Repair2)
            }
            if (access is AccessState.Ready && game.error != null) {
                Spacer(Modifier.height(10.dp))
                Text(game.error, style = MiuixTheme.textStyles.footnote1, color = AmrColors.Danger)
            }
        }
    }
}

/** How the game's files are reached, as a pill that opens the access page. */
@Composable
private fun AccessChip(access: AccessState, onClick: () -> Unit) {
    val color = when (access) {
        is AccessState.Ready -> AmrColors.Success
        is AccessState.Connecting -> MiuixTheme.colorScheme.onSurfaceVariantSummary
        else -> AmrColors.Warning
    }
    Row(
        Modifier.clip(CircleShape).background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(color, size = 7.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            when (access) {
                is AccessState.Ready -> access.mode.label
                is AccessState.Connecting -> "…"
                else -> stringResource(R.string.access_idle)
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun RowScope.Stat(value: String, label: String, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatDivider() {
    Box(Modifier.width(1.dp).height(28.dp).background(MiuixTheme.colorScheme.dividerLine))
}

/** Something that wants the user's attention, with the one action that settles it beside it. */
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
        Row(Modifier.padding(start = AmrDimens.Card, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
                if (text.isNotEmpty()) {
                    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            Spacer(Modifier.width(8.dp))
            InlineAction(action, onAction, enabled = actionEnabled, tone = if (primary) ActionTone.Primary else ActionTone.Neutral)
        }
    }
}

/** One of the things reached from the home page in a tap: a line icon over its name. */
@Composable
private fun RowScope.Shortcut(icon: VariableSymbol, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val tint = if (enabled) scheme.onSurface else scheme.disabledOnSecondaryVariant
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(symbol(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            style = MiuixTheme.textStyles.footnote1,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** An import as a tile: a few of its pictures, what it was called, how many versions it brought and when. */
@Composable
private fun RecentImport(batch: ImportBatch, modifier: Modifier, onClick: () -> Unit) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Card(modifier = modifier, pressFeedbackType = PressFeedbackType.Sink, onClick = onClick, insideMargin = PaddingValues(0.dp)) {
        Column {
            // The same strip whatever the import holds, so the tiles line up.
            Row(Modifier.padding(6.dp).height(84.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                batch.mods.take(3).forEach { mod -> ModThumbnail(mod, Modifier.weight(1f).fillMaxHeight(), corner = 12.dp) }
            }
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 2.dp)) {
                Text(batchTitle(batch), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.mods_subtitle, batch.mods.size, batch.used), style = MiuixTheme.textStyles.footnote1, color = summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(dateTime(batch.importedAt), style = MiuixTheme.textStyles.footnote1, color = summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The refresh action becomes the running task. A check is read-only, so it
 * stays out of the foreground service and the global busy state. */
@Composable
private fun HomeProgress(progress: OperationProgress, pending: Boolean, checking: Boolean) {
    val chrome = LocalMainChrome.current
    var open by remember(progress.title, checking) { mutableStateOf(false) }
    val fraction = progress.fraction.takeIf { progress.total > 0 }
    val label = stringResource(R.string.action_show_progress) + " · " + progress.title +
        if (fraction == null) "" else " ${progress.done}/${progress.total}"
    GlassIconButton(
        onClick = { if (checking) open = true else chrome.progressHidden = false },
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        ProgressRing(fraction, pending, progress.percent.takeIf { fraction != null })
    }
    if (open) ProgressDialog(show = true, progress = progress, onHide = { open = false }, checking = checking)
}

@Composable
private fun ProgressRing(fraction: Float?, pending: Boolean, percent: Int? = null) {
    Box(contentAlignment = Alignment.Center) {
        CircularProgressIndicator(progress = fraction, size = 32.dp, strokeWidth = 3.dp)
        if (percent != null) Text("$percent%", fontSize = 9.sp, lineHeight = 11.sp,
            fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.primary, maxLines = 1)
        if (pending) Box(
            Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp).size(11.dp)
                .clip(CircleShape).background(MiuixTheme.colorScheme.surface).padding(1.5.dp)
                .clip(CircleShape).background(AmrColors.Pending),
        )
    }
}
