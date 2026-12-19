package org.qaqrevival.amr.ui.pages

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.BuildConfig
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.game.GameInstalls
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.privileged.AccessManager
import org.qaqrevival.amr.privileged.AccessMode
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.ArrowRow
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.InputDialog
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.NavBarSpace
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.SwitchRow
import org.qaqrevival.amr.ui.accessLabel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SettingsPage() {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val settings by graph.settings.settings.collectAsState()
    val access by graph.access.state.collectAsState()
    val catalogDate by graph.catalog.generatedAt.collectAsState()
    val operators by graph.catalog.operators.collectAsState()
    var backupSize by remember { mutableLongStateOf(0L) }
    var clearBackups by remember { mutableStateOf(false) }
    var restoreAll by remember { mutableStateOf(false) }
    var addFolder by remember { mutableStateOf(false) }
    val server = graph.games.selectedServer()
    LaunchedEffect(server, clearBackups) {
        backupSize = withContext(Dispatchers.IO) { graph.backups.totalSize(server) }
    }
    val installed = remember { GameInstalls.find(context).map { it.server } }

    PageScaffold(title = stringResource(R.string.tab_settings), inPager = true, extraBottom = NavBarSpace) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            item("access") {
                Section(stringResource(R.string.settings_access)) {
                    val modes = listOf<AccessMode?>(null, AccessMode.ROOT, AccessMode.SHIZUKU)
                    OverlayDropdownPreference(
                        items = listOf(stringResource(R.string.access_mode_auto), "Root", "Shizuku"),
                        selectedIndex = modes.indexOf(settings.accessMode).coerceAtLeast(0),
                        title = stringResource(R.string.settings_access_title),
                        summary = accessLabel(access),
                        onSelectedIndexChange = { index ->
                            graph.scope.launch {
                                graph.settings.setAccessMode(modes[index])
                                graph.access.disconnect()
                                graph.games.refresh()
                            }
                        },
                    )
                    ArrowRow(title = stringResource(R.string.access_page_title), summary = stringResource(R.string.settings_access_page_summary)) { navigator.push(Route.Access) }
                }
            }
            item("game") {
                Section(stringResource(R.string.settings_game)) {
                    val servers = GameServer.entries
                    OverlayDropdownPreference(
                        items = servers.map { if (it in installed) stringResource(it.label) else stringResource(R.string.server_not_installed, stringResource(it.label)) },
                        selectedIndex = servers.indexOf(server).coerceAtLeast(0),
                        title = stringResource(R.string.settings_server),
                        summary = server.packageName,
                        onSelectedIndexChange = { index ->
                            graph.scope.launch {
                                graph.settings.setServer(servers[index].packageName)
                                graph.games.refresh()
                                graph.operations.checkForUpdates()
                            }
                        },
                    )
                    SwitchRow(
                        title = stringResource(R.string.settings_stop_game),
                        summary = stringResource(R.string.settings_stop_game_summary),
                        checked = settings.stopGameBeforeApply,
                    ) { v -> graph.scope.launch { graph.settings.setStopGame(v) } }
                    ArrowRow(title = stringResource(R.string.applied_title), summary = stringResource(R.string.settings_applied_summary)) { navigator.push(Route.Applied) }
                    ArrowRow(title = stringResource(R.string.op_restore_all), summary = stringResource(R.string.settings_restore_all_summary)) { restoreAll = true }
                }
            }
            item("updates") {
                Section(stringResource(R.string.settings_updates)) {
                    SwitchRow(
                        title = stringResource(R.string.settings_background_check),
                        summary = stringResource(R.string.settings_background_check_summary),
                        checked = settings.backgroundCheck,
                    ) { v -> graph.scope.launch { graph.settings.setBackgroundCheck(v) } }
                    val intervals = listOf(1, 3, 6, 12, 24)
                    OverlayDropdownPreference(
                        items = intervals.map { pluralStringResource(R.plurals.interval_hours, it, it) },
                        selectedIndex = intervals.indexOf(settings.checkIntervalHours).coerceAtLeast(0),
                        title = stringResource(R.string.settings_interval),
                        enabled = settings.backgroundCheck,
                        onSelectedIndexChange = { index -> graph.scope.launch { graph.settings.setCheckInterval(intervals[index]) } },
                    )
                    SwitchRow(
                        title = stringResource(R.string.settings_auto_repair),
                        summary = stringResource(R.string.settings_auto_repair_summary),
                        checked = settings.autoRepair,
                    ) { v -> graph.scope.launch { graph.settings.setAutoRepair(v) } }
                    if (Build.VERSION.SDK_INT >= 36) {
                        ArrowRow(title = stringResource(R.string.settings_live_updates), summary = stringResource(R.string.settings_live_updates_summary)) {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }
                }
            }
            item("appearance") {
                Section(stringResource(R.string.settings_appearance)) {
                    val language = remember { org.qaqrevival.amr.core.AppLanguage.current(context) }
                    OverlayDropdownPreference(
                        items = org.qaqrevival.amr.core.AppLanguage.entries.map { stringResource(it.label) },
                        selectedIndex = language.ordinal,
                        title = stringResource(R.string.settings_language),
                        summary = if (org.qaqrevival.amr.core.AppLanguage.supported) null else stringResource(R.string.settings_language_unsupported),
                        enabled = org.qaqrevival.amr.core.AppLanguage.supported,
                        onSelectedIndexChange = { index -> org.qaqrevival.amr.core.AppLanguage.apply(context, org.qaqrevival.amr.core.AppLanguage.entries[index]) },
                    )
                    OverlayDropdownPreference(
                        items = ThemeMode.entries.map { stringResource(it.label) },
                        selectedIndex = settings.themeMode.ordinal,
                        title = stringResource(R.string.settings_theme),
                        onSelectedIndexChange = { index -> graph.scope.launch { graph.settings.setTheme(ThemeMode.entries[index]) } },
                    )
                    SwitchRow(
                        title = stringResource(R.string.settings_glass),
                        summary = if (Build.VERSION.SDK_INT >= 33) stringResource(R.string.settings_glass_summary) else stringResource(R.string.settings_needs_android13),
                        checked = settings.glassEffects,
                        enabled = Build.VERSION.SDK_INT >= 33,
                    ) { v -> graph.scope.launch { graph.settings.setGlass(v) } }
                    SwitchRow(
                        title = stringResource(R.string.settings_online_images),
                        summary = stringResource(R.string.settings_online_images_summary),
                        checked = settings.onlineImages,
                    ) { v -> graph.scope.launch { graph.settings.setOnlineImages(v) } }
                }
            }
            item("library") {
                Section(stringResource(R.string.settings_data)) {
                    ArrowRow(
                        title = stringResource(R.string.settings_catalog),
                        summary = stringResource(R.string.settings_catalog_summary, operators.size, catalogDate.take(10)),
                    ) {
                        graph.scope.launch {
                            graph.catalog.refresh()
                                .onSuccess { graph.settings.setCatalogUpdated(System.currentTimeMillis()); graph.log.info(resources.getString(R.string.log_catalog_updated, it)) }
                                .onFailure { graph.log.error(resources.getString(R.string.log_catalog_failed), it) }
                        }
                    }
                    ArrowRow(title = stringResource(R.string.settings_backups), summary = stringResource(R.string.settings_backups_summary), end = formatBytes(backupSize)) { clearBackups = true }
                    ArrowRow(title = stringResource(R.string.logs_title)) { navigator.push(Route.Logs) }
                }
            }
            item("scan-title") {
                Section(stringResource(R.string.settings_scan_folders)) {
                    settings.scanFolders.sorted().forEach { folder ->
                        ArrowRow(title = folder, summary = stringResource(R.string.settings_tap_to_remove)) {
                            graph.scope.launch { graph.settings.setScanFolders(settings.scanFolders - folder) }
                        }
                    }
                    ArrowRow(title = stringResource(R.string.settings_add_folder), summary = stringResource(R.string.settings_add_folder_summary)) { addFolder = true }
                }
            }
            item("about") {
                Section(stringResource(R.string.about_title)) {
                    ArrowRow(title = "AMR", summary = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.SOURCE_COMMIT)) { navigator.push(Route.About) }
                    val release by graph.appUpdates.latest.collectAsState()
                    ArrowRow(
                        title = stringResource(R.string.settings_check_app_update),
                        summary = release?.let { r ->
                            if (org.qaqrevival.amr.core.AppUpdates.newer(r.version, BuildConfig.VERSION_NAME)) stringResource(R.string.settings_app_update_available, r.version) else stringResource(R.string.settings_app_up_to_date, r.version)
                        } ?: stringResource(R.string.settings_app_update_source),
                    ) {
                        val r = release
                        if (r != null && org.qaqrevival.amr.core.AppUpdates.newer(r.version, BuildConfig.VERSION_NAME)) {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(r.apkUrl ?: r.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } else {
                            graph.scope.launch { graph.appUpdates.check(force = true).onFailure { graph.log.warn(resources.getString(R.string.log_app_update_failed, it.message ?: "")) } }
                        }
                    }
                }
            }
        }
    }
    ConfirmDialog(
        show = clearBackups,
        title = stringResource(R.string.backups_clear_title),
        message = stringResource(R.string.backups_clear_message),
        confirm = stringResource(R.string.action_clear),
        onDismiss = { clearBackups = false },
        onConfirm = {
            graph.scope.launch(Dispatchers.IO) {
                val referenced = graph.engine.appliedState(server).bundles.values.map { it.originalMd5 }.toSet()
                val freed = graph.backups.prune(server, referenced, 0)
                graph.log.info(resources.getString(R.string.log_backups_cleared, formatBytes(freed)))
                backupSize = graph.backups.totalSize(server)
            }
        },
    )
    ConfirmDialog(
        show = restoreAll,
        title = stringResource(R.string.restore_all_title),
        message = stringResource(R.string.restore_all_message),
        confirm = stringResource(R.string.action_restore),
        danger = true,
        onDismiss = { restoreAll = false },
        onConfirm = { graph.operations.restoreAll() },
    )
    InputDialog(
        show = addFolder,
        title = stringResource(R.string.settings_add_folder),
        label = stringResource(R.string.settings_add_folder_hint),
        onDismiss = { addFolder = false },
        onConfirm = { value ->
            val folder = value.trim().trim('/')
            if (folder.isNotEmpty() && !folder.contains("..")) graph.scope.launch { graph.settings.setScanFolders(settings.scanFolders + folder) }
        },
    )
}

@Composable
fun AccessPage() {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val access by graph.access.state.collectAsState()
    val settings by graph.settings.settings.collectAsState()
    var shizuku by remember { mutableStateOf(graph.access.shizukuStatus()) }
    val rootHint = remember { AccessManager.rootLikelyAvailable() }
    LaunchedEffect(access) { shizuku = graph.access.shizukuStatus() }

    PageScaffold(title = stringResource(R.string.access_page_title), onBack = { navigator.pop() }) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            item("state") {
                Section(stringResource(R.string.access_current)) {
                    Text(
                        accessLabel(access),
                        modifier = Modifier.padding(16.dp),
                        color = if (access is AccessState.Ready) AmrColors.Success else MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
            item("root") {
                Section("Root") {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            stringResource(if (rootHint) R.string.access_root_found else R.string.access_root_not_found),
                            fontSize = 14.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Button(
                            onClick = {
                                graph.scope.launch {
                                    graph.settings.setAccessMode(AccessMode.ROOT)
                                    runCatching { graph.access.connect(AccessMode.ROOT) }
                                    graph.settings.setOnboarded()
                                    graph.games.refresh()
                                }
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            colors = if (settings.accessMode == AccessMode.ROOT) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
                        ) { Text(stringResource(R.string.access_use_root), color = if (settings.accessMode == AccessMode.ROOT) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface) }
                    }
                }
            }
            item("shizuku") {
                Section("Shizuku") {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            when {
                                !shizuku.installed -> stringResource(R.string.access_shizuku_missing_hint)
                                !shizuku.running -> stringResource(R.string.access_shizuku_stopped_hint)
                                !shizuku.granted -> stringResource(R.string.access_shizuku_ungranted_hint, shizuku.version)
                                else -> stringResource(R.string.access_shizuku_ready_hint, shizuku.version)
                            },
                            fontSize = 14.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Button(
                            onClick = {
                                graph.scope.launch {
                                    graph.settings.setAccessMode(AccessMode.SHIZUKU)
                                    runCatching { graph.access.connect(AccessMode.SHIZUKU) }
                                    graph.settings.setOnboarded()
                                    shizuku = graph.access.shizukuStatus()
                                    graph.games.refresh()
                                }
                            },
                            enabled = shizuku.running,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            colors = if (settings.accessMode == AccessMode.SHIZUKU) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
                        ) { Text(stringResource(if (shizuku.granted) R.string.access_use_shizuku else R.string.access_grant_shizuku), color = if (settings.accessMode == AccessMode.SHIZUKU) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface) }
                    }
                }
            }
            item("note") {
                Text(
                    stringResource(R.string.access_note),
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
fun AppliedPage() {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val mods by graph.library.mods.collectAsState()
    val update by graph.operations.update.collectAsState()
    val applied by org.qaqrevival.amr.ui.rememberAppliedState()
    val names = remember(mods) { mods.associate { it.id to it.info.name } }
    val records = applied.bundles.values.sortedBy { it.logical }
    val overwritten = update?.overwritten?.map { it.lowercase() }?.toSet().orEmpty()

    PageScaffold(title = stringResource(R.string.applied_title), subtitle = stringResource(R.string.applied_subtitle, applied.versionId.ifEmpty { "—" }), onBack = { navigator.pop() }) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (records.isEmpty()) {
                item { org.qaqrevival.amr.ui.EmptyState(stringResource(R.string.applied_empty), stringResource(R.string.applied_empty_hint)) }
            }
            items(records, key = { it.logical }) { record ->
                Section {
                    Column(Modifier.padding(16.dp)) {
                        Text(record.logical, fontSize = 15.sp)
                        val deletedName = stringResource(R.string.applied_deleted_mod)
                        val layers = record.layers.map { names[it.substringBefore(':')] ?: deletedName }
                        Text(
                            layers.joinToString(" + "),
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Text(
                            stringResource(R.string.applied_sizes, formatBytes(record.originalSize), formatBytes(record.outputSize), record.versionId) +
                                if (record.originalLocation == org.qaqrevival.amr.engine.OriginalLocation.APK) stringResource(R.string.applied_original_in_apk) else "",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        if (record.logical.lowercase() in overwritten) {
                            Text(stringResource(R.string.applied_overwritten), fontSize = 12.sp, color = AmrColors.Danger, modifier = Modifier.padding(top = 4.dp))
                        }
                        record.conflicts.forEach { Text(it, fontSize = 12.sp, color = AmrColors.Warning, modifier = Modifier.padding(top = 2.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
fun LogsPage() {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val entries by graph.log.entries.collectAsState()
    val format = remember { java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT) }
    PageScaffold(
        title = stringResource(R.string.logs_title),
        onBack = { navigator.pop() },
        actions = {
            top.yukonga.miuix.kmp.glass.GlassIconButton(onClick = { graph.log.clear() }) {
                top.yukonga.miuix.kmp.basic.Icon(
                    org.qaqrevival.amr.ui.symbol(MiuixIcons.Symbol.Delete),
                    contentDescription = stringResource(R.string.action_clear),
                    tint = MiuixTheme.colorScheme.onBackground,
                )
            }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (entries.isEmpty()) item { org.qaqrevival.amr.ui.EmptyState(stringResource(R.string.logs_empty)) }
            items(entries.asReversed()) { entry ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(format.format(java.util.Date(entry.time)), fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Text(
                        entry.message,
                        fontSize = 13.sp,
                        color = when (entry.level) {
                            "E" -> AmrColors.Danger
                            "W" -> AmrColors.Warning
                            else -> MiuixTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun AboutPage() {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    PageScaffold(title = stringResource(R.string.about_title), onBack = { navigator.pop() }) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            item {
                Section {
                    org.qaqrevival.amr.ui.InfoRow(stringResource(R.string.about_app), stringResource(R.string.about_app_value))
                    org.qaqrevival.amr.ui.InfoRow(stringResource(R.string.about_version), stringResource(R.string.version_with_code, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong()))
                    org.qaqrevival.amr.ui.InfoRow(stringResource(R.string.about_commit), BuildConfig.SOURCE_COMMIT)
                    org.qaqrevival.amr.ui.InfoRow(stringResource(R.string.about_system), stringResource(R.string.about_system_value, Build.VERSION.RELEASE, Build.VERSION.SDK_INT))
                }
            }
            item {
                Section {
                    ArrowRow(title = stringResource(R.string.about_source), summary = "github.com/${BuildConfig.REPOSITORY}") {
                        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/${BuildConfig.REPOSITORY}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.about_disclaimer),
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
        }
    }
}
