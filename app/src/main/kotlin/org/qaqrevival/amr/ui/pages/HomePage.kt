package org.qaqrevival.amr.ui.pages

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.library.ImportSource
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.LocalMainTabs
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.NavBarSpace
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.StatusDot
import org.qaqrevival.amr.ui.rememberAppliedState
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.ui.accessLabel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Layers
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Repair1
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Reset
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Opens the system picker for archives or bundles and imports the result. */
@Composable
fun rememberImportLauncher(): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            AmrApplication.graph.operations.import(uris.map { ImportSource.Document(it, it.lastPathSegment ?: "mod") })
        }
    }
    return remember(launcher) { { launcher.launch(arrayOf("*/*")) } }
}

@Composable
fun HomePage(importLauncher: () -> Unit) {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val tabs = LocalMainTabs.current
    val context = LocalContext.current
    val game by graph.games.status.collectAsState()
    val access by graph.access.state.collectAsState()
    val progress by graph.operations.progress.collectAsState()
    val update by graph.operations.update.collectAsState()
    val mods by graph.library.mods.collectAsState()
    val settings by graph.settings.settings.collectAsState()
    val applied by rememberAppliedState()
    val release by graph.appUpdates.latest.collectAsState()
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val notificationsGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

    val server = game.server
    val installed = game.game
    PageScaffold(
        title = "AMR",
        subtitle = server?.let { s ->
            val short = stringResource(s.shortLabel)
            installed?.let { "$short · ${it.versionName}" } ?: stringResource(R.string.home_not_installed_subtitle, short)
        } ?: stringResource(R.string.app_description),
        inPager = true,
        extraBottom = NavBarSpace,
        actions = {
            GlassIconButton(onClick = { graph.scope.launch { graph.games.refresh(); graph.operations.checkForUpdates() } }) {
                Icon(symbol(MiuixIcons.Symbol.Refresh), contentDescription = stringResource(R.string.action_refresh), tint = MiuixTheme.colorScheme.onBackground)
            }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(onClick = importLauncher) {
                Icon(symbol(MiuixIcons.Symbol.Add), contentDescription = stringResource(R.string.action_import), tint = MiuixTheme.colorScheme.onBackground)
            }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            progress?.let { p ->
                item("progress") {
                    Card(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(p.title, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(p.step.ifEmpty { stringResource(R.string.progress_working) }, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(progress = if (p.total > 0) p.fraction else null, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            if (!settings.onboarded || access !is AccessState.Ready) {
                item("setup") {
                    SetupCard(access, onOpen = { navigator.push(Route.Access) })
                }
            }

            item("status") {
                Card(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(if (installed != null) AmrColors.Success else AmrColors.Danger)
                            Spacer(Modifier.width(8.dp))
                            Text(server?.let { stringResource(it.label) } ?: stringResource(R.string.game_name), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            Spacer(Modifier.weight(1f))
                            if (game.running) Text(stringResource(R.string.home_running), fontSize = 13.sp, color = AmrColors.Warning)
                        }
                        Spacer(Modifier.height(10.dp))
                        StatLine(stringResource(R.string.home_client_version), installed?.let { stringResource(R.string.version_with_code, it.versionName, it.versionCode) } ?: stringResource(R.string.not_installed))
                        StatLine(stringResource(R.string.home_resource_version), game.versionId ?: "—")
                        StatLine(stringResource(R.string.home_access), accessLabel(access))
                        StatLine(stringResource(R.string.home_enabled), stringResource(R.string.home_enabled_value, mods.count { it.enabled }, applied.bundles.size))
                        game.error?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, fontSize = 13.sp, color = AmrColors.Danger)
                        }
                    }
                }
            }

            val report = update
            if (report != null && report.needsRepair) {
                item("update") {
                    Card(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(stringResource(if (report.versionChanged) R.string.home_game_updated else R.string.home_mods_pending), fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = AmrColors.Warning)
                            Spacer(Modifier.height(6.dp))
                            val lines = buildList {
                                if (report.versionChanged) add(stringResource(R.string.home_version_change, report.oldVersion, report.newVersion))
                                if (report.overwritten.isNotEmpty()) add(pluralStringResource(R.plurals.home_overwritten, report.overwritten.size, report.overwritten.size))
                                if (report.affectedMods.isNotEmpty()) add(pluralStringResource(R.plurals.home_affected, report.affectedMods.size, report.affectedMods.size))
                            }
                            Text(lines.joinToString("\n"), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { graph.operations.repair() },
                                enabled = progress == null,
                                colors = ButtonDefaults.buttonColorsPrimary(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.home_repair_button), color = MiuixTheme.colorScheme.onPrimary) }
                        }
                    }
                }
            }

            release?.takeIf { org.qaqrevival.amr.core.AppUpdates.newer(it.version, org.qaqrevival.amr.BuildConfig.VERSION_NAME) }?.let { r ->
                item("app-update") {
                    Card(
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth(),
                        onClick = {
                            context.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(r.apkUrl ?: r.pageUrl))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        },
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(stringResource(R.string.home_app_update, r.version), fontWeight = FontWeight.SemiBold)
                            Text(r.notes.lines().firstOrNull { it.isNotBlank() } ?: stringResource(R.string.home_app_update_hint), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            item("actions-title") { SmallTitle(stringResource(R.string.home_actions)) }
            item("actions") {
                Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTile(stringResource(R.string.action_import_mod), stringResource(R.string.home_import_hint), symbol(MiuixIcons.Symbol.Add), Modifier.weight(1f), onClick = importLauncher)
                        ActionTile(stringResource(R.string.home_scan), stringResource(R.string.home_scan_hint), symbol(MiuixIcons.Symbol.Scan), Modifier.weight(1f)) { graph.operations.scanDownloads() }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTile(stringResource(R.string.home_launch), stringResource(R.string.home_launch_hint), symbol(MiuixIcons.Symbol.Rocket), Modifier.weight(1f)) { graph.operations.launchGame() }
                        ActionTile(stringResource(R.string.home_repair), stringResource(R.string.home_repair_hint), symbol(MiuixIcons.Symbol.Repair1), Modifier.weight(1f)) { graph.operations.repair() }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ActionTile(stringResource(R.string.home_applied), pluralStringResource(R.plurals.count_items, applied.bundles.size, applied.bundles.size), symbol(MiuixIcons.Symbol.Reset), Modifier.weight(1f)) { navigator.push(Route.Applied) }
                        ActionTile(stringResource(R.string.home_all_mods), pluralStringResource(R.plurals.count_items, mods.size, mods.size), symbol(MiuixIcons.Symbol.Layers), Modifier.weight(1f)) { tabs.select(2) }
                    }
                }
            }

            if (!notificationsGranted && Build.VERSION.SDK_INT >= 33) {
                item("notify") {
                    Spacer(Modifier.height(12.dp))
                    Section {
                        org.qaqrevival.amr.ui.ArrowRow(
                            title = stringResource(R.string.home_enable_notifications),
                            summary = stringResource(R.string.home_enable_notifications_summary),
                        ) { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    }
                }
            }

            val recent = mods.take(10)
            if (recent.isNotEmpty()) {
                item("recent-title") { SmallTitle(stringResource(R.string.home_recent)) }
                item("recent") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(recent, key = { it.id }) { mod ->
                            Column(Modifier.width(132.dp).clickable { navigator.push(Route.Mod(mod.id)) }) {
                                ModThumbnail(mod, Modifier.fillMaxWidth().aspectRatio(0.8f))
                                Spacer(Modifier.height(6.dp))
                                Text(mod.info.name, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatLine(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(title, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.width(86.dp))
        Text(value, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SetupCard(access: AccessState, onOpen: () -> Unit) {
    Card(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth(), onClick = onOpen) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.setup_title), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (access is AccessState.Ready) R.string.setup_ready else R.string.setup_needed),
                fontSize = 14.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun ActionTile(title: String, summary: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Card(modifier = modifier, onClick = onClick, pressFeedbackType = top.yukonga.miuix.kmp.utils.PressFeedbackType.Sink) {
        Column(Modifier.padding(14.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp), tint = MiuixTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            Text(title, fontWeight = FontWeight.Medium)
            Text(summary, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

