package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.AppLanguage
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.core.isNewerVersion
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDialog
import org.qaqrevival.amr.ui.CardLine
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.LocalPageBackdrop
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.accessLabel
import org.qaqrevival.amr.ui.cardColumns
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SettingsPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings by amr.settings.collectAsState()
    val access by amr.access.collectAsState()
    val game by amr.game.collectAsState()
    val applied by amr.applied.collectAsState()
    val progress by amr.progress.collectAsState()
    val catalogDate by amr.catalogDate.collectAsState()
    val operators by amr.operators.collectAsState()
    val release by amr.release.collectAsState()
    val language by amr.language.collectAsState()
    var backupSize by remember { mutableLongStateOf(-1L) }
    var clearBackups by remember { mutableStateOf(false) }
    var librarySize by remember { mutableLongStateOf(0L) }
    var libraryBackup by remember { mutableStateOf(false) }
    var libraryRestore by remember { mutableStateOf(false) }
    var libraryDelete by remember { mutableStateOf(false) }
    var restoreAll by remember { mutableStateOf(false) }
    var qualityAll by remember { mutableStateOf(false) }
    var catalogNote by remember { mutableStateOf<String?>(null) }
    var catalogBusy by remember { mutableStateOf(false) }
    var updateNote by remember { mutableStateOf<String?>(null) }
    var updateBusy by remember { mutableStateOf(false) }
    val busy = progress != null
    // Backups change with every operation, so the figure is re-read whenever one ends.
    LaunchedEffect(game.server, busy) {
        if (!busy) {
            backupSize = amr.backupSize()
            librarySize = amr.libraryBackupSize()
        }
    }

    val current = amr.info.versionName
    val newer = release?.takeIf { isNewerVersion(it.version, current) }

    PageScaffold(title = stringResource(R.string.tab_settings), main = true) { padding, modifier ->
        // In the order a phone has them, one under another.
        val sections: Map<String, @Composable () -> Unit> = mapOf(
            "game" to {
                Section(stringResource(R.string.settings_game)) {
                    val servers = GameServer.entries
                    val installed = game.installed.map { it.server }
                    val selected = game.server ?: settings.server?.let(GameServer::of) ?: GameServer.OFFICIAL
                    Dropdown(
                        title = stringResource(R.string.settings_server),
                        items = servers.map { if (it in installed) stringResource(it.label) else stringResource(R.string.server_not_installed, stringResource(it.label)) },
                        selected = servers.indexOf(selected).coerceAtLeast(0),
                    ) { amr.setServer(servers[it]) }
                    ArrowPreference(
                        title = stringResource(R.string.access_page_title),
                        endActions = { EndText(accessLabel(access)) },
                        onClick = { navigator.push(Route.Access) },
                    )
                    SwitchPreference(
                        checked = settings.stopGameBeforeApply,
                        onCheckedChange = { amr.setStopGame(it) },
                        title = stringResource(R.string.settings_stop_game),
                    )
                }
            },
            "quality" to {
                Section(stringResource(R.string.quality_group)) {
                    SwitchPreference(
                        title = stringResource(R.string.quality_master),
                        summary = stringResource(R.string.quality_master_hint),
                        checked = settings.quality.enabled, enabled = !busy,
                        onCheckedChange = { amr.setTextureQuality(org.qaqrevival.amr.core.QualityScope(), it) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.quality_all),
                        summary = stringResource(R.string.quality_all_summary),
                        enabled = settings.quality.enabled && !busy, onClick = { qualityAll = true },
                    )
                }
            },
            "updates" to {
                Section(stringResource(R.string.settings_updates)) {
                    SwitchPreference(
                        checked = settings.autoRepair,
                        onCheckedChange = { amr.setAutoRepair(it) },
                        title = stringResource(R.string.settings_auto_repair),
                        summary = stringResource(R.string.settings_auto_repair_summary),
                    )
                    SwitchPreference(
                        checked = settings.backgroundCheck,
                        onCheckedChange = { amr.setBackgroundCheck(it) },
                        title = stringResource(R.string.settings_background_check),
                        summary = stringResource(R.string.settings_background_check_summary),
                    )
                    val intervals = listOf(1, 3, 6, 12, 24)
                    Dropdown(
                        title = stringResource(R.string.settings_interval),
                        items = intervals.map { pluralStringResource(R.plurals.interval_hours, it, it) },
                        selected = intervals.indexOf(settings.checkIntervalHours).coerceAtLeast(0),
                        enabled = settings.backgroundCheck,
                    ) { amr.setCheckInterval(intervals[it]) }
                    if (amr.info.sdk >= 36) {
                        ArrowPreference(
                            title = stringResource(R.string.settings_live_updates),
                            summary = stringResource(R.string.settings_live_updates_summary),
                            onClick = { amr.openNotificationSettings() },
                        )
                    }
                }
            },
            "library" to {
                Section(stringResource(R.string.settings_library)) {
                    ArrowPreference(
                        title = stringResource(R.string.settings_scan_folders),
                        endActions = { EndText(settings.scanFolders.size.toString()) },
                        onClick = { navigator.push(Route.ScanFolders) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.imports_title),
                        onClick = { navigator.push(Route.Imports) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.applied_title),
                        endActions = { EndText(applied.bundles.size.toString()) },
                        onClick = { navigator.push(Route.Applied) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.settings_backups),
                        summary = stringResource(R.string.settings_backups_summary),
                        endActions = { if (backupSize >= 0) EndText(formatBytes(backupSize)) },
                        enabled = !busy,
                        onClick = { clearBackups = true },
                    )
                    // Only there after an older library was converted, until it is deleted.
                    if (librarySize > 0) ArrowPreference(
                        title = stringResource(R.string.library_backup),
                        summary = stringResource(R.string.library_backup_summary),
                        endActions = { EndText(formatBytes(librarySize)) },
                        enabled = !busy,
                        onClick = { libraryBackup = true },
                    )
                }
            },
            "preview" to {
                Section(stringResource(R.string.settings_preview)) {
                    SwitchPreference(
                        checked = settings.repeatAnimations,
                        onCheckedChange = { amr.setRepeatAnimations(it) },
                        title = stringResource(R.string.settings_repeat_animations),
                        summary = stringResource(R.string.settings_repeat_animations_summary),
                    )
                }
            },
            "appearance" to {
                Section(stringResource(R.string.settings_appearance)) {
                    Dropdown(
                        title = stringResource(R.string.settings_language),
                        items = AppLanguage.entries.map { stringResource(it.label) },
                        selected = language.ordinal,
                        summary = if (amr.languageSupported) null else stringResource(R.string.settings_language_unsupported),
                        enabled = amr.languageSupported,
                    ) { amr.setLanguage(AppLanguage.entries[it]) }
                    Dropdown(
                        title = stringResource(R.string.settings_theme),
                        items = ThemeMode.entries.map { stringResource(it.label) },
                        selected = settings.themeMode.ordinal,
                    ) { amr.setTheme(ThemeMode.entries[it]) }
                    val glassSupported = amr.info.sdk >= 33
                    SwitchPreference(
                        checked = settings.glassEffects && glassSupported,
                        onCheckedChange = { amr.setGlass(it) },
                        title = stringResource(R.string.settings_glass),
                        summary = if (glassSupported) null else stringResource(R.string.settings_needs_android13),
                        enabled = glassSupported,
                    )
                    SwitchPreference(
                        checked = settings.onlineImages,
                        onCheckedChange = { amr.setOnlineImages(it) },
                        title = stringResource(R.string.settings_online_images),
                        summary = stringResource(R.string.settings_online_images_summary),
                    )
                }
            },
            "app" to {
                Section(stringResource(R.string.app_name)) {
                    val working = stringResource(R.string.progress_working)
                    val updateFailed = stringResource(R.string.settings_app_update_failed)
                    ArrowPreference(
                        title = stringResource(R.string.settings_check_app_update),
                        summary = when {
                            updateBusy -> working
                            newer != null -> stringResource(R.string.settings_app_update_available, newer.version)
                            updateNote != null -> updateNote
                            release != null -> stringResource(R.string.settings_app_up_to_date, current)
                            else -> null
                        },
                        titleColor = if (newer != null) BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.primary) else BasicComponentDefaults.titleColor(),
                        enabled = !updateBusy,
                        onClick = {
                            if (newer != null) {
                                amr.openUrl(newer.apkUrl ?: newer.pageUrl)
                            } else {
                                updateBusy = true
                                scope.launch {
                                    updateNote = amr.checkAppUpdate().fold(onSuccess = { null }, onFailure = { updateFailed })
                                    updateBusy = false
                                }
                            }
                        },
                    )
                    val catalogFailed = stringResource(R.string.log_catalog_failed)
                    ArrowPreference(
                        title = stringResource(R.string.settings_catalog),
                        summary = when {
                            catalogBusy -> working
                            else -> catalogNote ?: stringResource(
                                if (amr.resources.gameVersion == null) R.string.settings_catalog_fallback else R.string.settings_catalog_summary,
                                operators.size, amr.resources.titles.size, catalogDate.take(10),
                            )
                        },
                        enabled = !catalogBusy,
                        onClick = {
                            catalogBusy = true
                            scope.launch {
                                catalogNote = amr.refreshCatalog().fold(onSuccess = { null }, onFailure = { "$catalogFailed: ${it.message.orEmpty()}" })
                                catalogBusy = false
                            }
                        },
                    )
                    Dropdown(
                        title = stringResource(R.string.logs_retention),
                        items = org.qaqrevival.amr.core.LOG_RETENTION_DAYS.map { retentionLabel(it) },
                        selected = org.qaqrevival.amr.core.LOG_RETENTION_DAYS.indexOf(settings.logDays),
                        onSelect = { amr.setLogDays(org.qaqrevival.amr.core.LOG_RETENTION_DAYS[it]) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.logs_title),
                        onClick = { navigator.push(Route.Logs) },
                    )
                    ArrowPreference(
                        title = stringResource(R.string.about_title),
                        endActions = { EndText(current) },
                        onClick = { navigator.push(Route.About) },
                    )
                }
            },
            // Apart from the rest: the one thing here that undoes everything.
            "restore" to {
                Section {
                    ArrowPreference(
                        title = stringResource(R.string.op_restore_all),
                        titleColor = BasicComponentDefaults.titleColor(color = AmrColors.Danger),
                        summary = stringResource(R.string.settings_restore_all_summary),
                        enabled = !busy,
                        onClick = { restoreAll = true },
                    )
                }
            },
        )
        if (cardColumns(max = 2) == 1) {
            LazyColumn(modifier = modifier, contentPadding = padding) {
                items(sections.keys.toList(), key = { it }) { sections.getValue(it)() }
            }
        } else {
            LazyColumn(modifier = modifier, contentPadding = padding) {
                item("columns") {
                    CardLine {
                        val second = listOf("library", "preview", "appearance", "restore")
                        Column(Modifier.weight(1f)) { for ((name, section) in sections) if (name !in second) section() }
                        Column(Modifier.weight(1f)) { for (name in second) sections.getValue(name)() }
                    }
                }
            }
        }
    }
    ConfirmDialog(
        show = qualityAll, title = stringResource(R.string.quality_all),
        message = stringResource(R.string.quality_all_confirm),
        onDismiss = { qualityAll = false }, onConfirm = { amr.applyAllArtwork() },
    )
    ConfirmDialog(
        show = clearBackups,
        title = stringResource(R.string.backups_clear_title),
        message = stringResource(R.string.backups_clear_message),
        confirm = stringResource(R.string.action_clear),
        onDismiss = { clearBackups = false },
        onConfirm = {
            scope.launch {
                amr.clearBackups()
                backupSize = amr.backupSize()
            }
        },
    )
    // Restoring and deleting are each asked once more: neither can be taken back.
    AmrDialog(
        show = libraryBackup,
        title = stringResource(R.string.library_backup),
        summary = stringResource(R.string.library_backup_message, formatBytes(librarySize)),
        onDismissRequest = { libraryBackup = false },
        dismiss = stringResource(R.string.library_backup_restore),
        onDismissAction = {
            libraryBackup = false
            libraryRestore = true
        },
        confirm = stringResource(R.string.library_backup_delete),
        danger = true,
        onConfirm = {
            libraryBackup = false
            libraryDelete = true
        },
    )
    ConfirmDialog(
        show = libraryRestore,
        title = stringResource(R.string.library_backup_restore_title),
        message = stringResource(R.string.library_backup_restore_message),
        confirm = stringResource(R.string.action_restore),
        danger = true,
        onDismiss = { libraryRestore = false },
        onConfirm = { amr.restoreLibrary() },
    )
    ConfirmDialog(
        show = libraryDelete,
        title = stringResource(R.string.library_backup_delete_title),
        message = stringResource(R.string.library_backup_delete_message, formatBytes(librarySize)),
        confirm = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { libraryDelete = false },
        onConfirm = {
            scope.launch {
                amr.deleteLibraryBackup()
                librarySize = amr.libraryBackupSize()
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
        onConfirm = { amr.restoreAll() },
    )
}

/** A dropdown row whose menu opens as glass over the page. */
@Composable
private fun Dropdown(
    title: String,
    items: List<String>,
    selected: Int,
    summary: String? = null,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    GlassDropdownPreference(
        onSelectedIndexChange = onSelect,
        items = items,
        selectedIndex = selected,
        title = title,
        backdrop = LocalPageBackdrop.current,
        enabled = enabled,
        summary = summary,
    )
}

@Composable
private fun EndText(text: String) {
    Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantActions, maxLines = 1, modifier = Modifier.padding(end = 6.dp))
}
