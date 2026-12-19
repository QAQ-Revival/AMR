package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.AppSettings
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.engine.OriginalLocation
import org.qaqrevival.amr.ui.AmrButton
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.AmrIcons
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.InfoRow
import org.qaqrevival.amr.ui.InputDialog
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.cardSegment
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.Replace
import top.yukonga.miuix.kmp.icon.symbol.Reset
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppliedPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val update by amr.update.collectAsState()
    val applied by amr.applied.collectAsState()
    val names = remember(mods) { mods.associate { it.id to it.info.name } }
    val records = remember(applied) { applied.bundles.values.sortedBy { it.logical } }
    val overwritten = remember(update) { update?.overwritten?.map { it.lowercase() }?.toSet().orEmpty() }

    PageScaffold(
        title = stringResource(R.string.applied_title),
        subtitle = if (records.isEmpty()) "" else stringResource(R.string.applied_subtitle, applied.versionId.ifEmpty { "—" }),
        onBack = { navigator.pop() },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (records.isEmpty()) {
                item("empty") {
                    EmptyState(stringResource(R.string.applied_empty), summary = stringResource(R.string.applied_empty_hint), icon = MiuixIcons.Symbol.Replace)
                }
            }
            items(records, key = { it.logical }) { record ->
                Card(Modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth()) {
                    Column(Modifier.padding(AmrDimens.Card)) {
                        Text(record.logical, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        val deleted = stringResource(R.string.applied_deleted_mod)
                        record.layers.forEachIndexed { index, layer ->
                            val modId = layer.substringBefore(':')
                            val name = names[modId]
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .then(if (name != null) Modifier.clickable { navigator.push(org.qaqrevival.amr.ui.Route.Mod(modId)) } else Modifier)
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (record.layers.size > 1) {
                                    Text("${index + 1}", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantActions, modifier = Modifier.width(18.dp))
                                }
                                Text(
                                    name ?: deleted,
                                    style = MiuixTheme.textStyles.body2,
                                    color = if (name != null) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.applied_sizes, formatBytes(record.originalSize), formatBytes(record.outputSize), record.versionId) +
                                if (record.originalLocation == OriginalLocation.APK) stringResource(R.string.applied_original_in_apk) else "",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        if (record.logical.lowercase() in overwritten) {
                            Spacer(Modifier.height(6.dp))
                            Tag(stringResource(R.string.applied_overwritten), color = AmrColors.Danger)
                        }
                        record.conflicts.forEach {
                            Text(it, style = MiuixTheme.textStyles.footnote1, color = AmrColors.Warning, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LogsPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val entries by amr.logs.collectAsState()
    val shown = remember(entries) { entries.asReversed() }
    val format = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT) }
    var clear by remember { mutableStateOf(false) }

    PageScaffold(
        title = stringResource(R.string.logs_title),
        onBack = { navigator.pop() },
        actions = {
            if (entries.isNotEmpty()) TopBarButton(MiuixIcons.Symbol.Delete, stringResource(R.string.action_clear)) { clear = true }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (shown.isEmpty()) {
                item("empty") { EmptyState(stringResource(R.string.logs_empty), icon = MiuixIcons.Symbol.Notes) }
            }
            itemsIndexed(shown) { index, entry ->
                Row(Modifier.cardSegment(index, shown.size).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(
                            when (entry.level) {
                                "E" -> AmrColors.Danger
                                "W" -> AmrColors.Warning
                                else -> MiuixTheme.colorScheme.outline
                            },
                        ),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(entry.message, style = MiuixTheme.textStyles.body2, color = if (entry.level == "E") AmrColors.Danger else MiuixTheme.colorScheme.onSurface)
                        Text(format.format(Date(entry.time)), fontSize = 11.sp, lineHeight = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantActions)
                    }
                }
            }
        }
    }
    ConfirmDialog(
        show = clear,
        title = stringResource(R.string.logs_clear_title),
        message = stringResource(R.string.logs_clear_message),
        confirm = stringResource(R.string.action_clear),
        danger = true,
        onDismiss = { clear = false },
        onConfirm = { amr.clearLogs() },
    )
}

@Composable
fun ScanFoldersPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val settings by amr.settings.collectAsState()
    val folders = remember(settings.scanFolders) { settings.scanFolders.sorted() }
    var add by remember { mutableStateOf(false) }
    val isDefault = settings.scanFolders == AppSettings.DEFAULT_SCAN_FOLDERS

    PageScaffold(
        title = stringResource(R.string.settings_scan_folders),
        onBack = { navigator.pop() },
        actions = {
            if (!isDefault) {
                TopBarButton(MiuixIcons.Symbol.Reset, stringResource(R.string.scan_folders_reset)) { amr.setScanFolders(AppSettings.DEFAULT_SCAN_FOLDERS) }
            }
            TopBarButton(MiuixIcons.Symbol.Add, stringResource(R.string.settings_add_folder)) { add = true }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            item("hint") { Footnote(stringResource(R.string.scan_folders_hint)) }
            if (folders.isEmpty()) {
                item("empty") {
                    EmptyState(
                        stringResource(R.string.scan_folders_empty),
                        icon = MiuixIcons.Symbol.Folder,
                        action = { AmrButton(stringResource(R.string.settings_add_folder), { add = true }, primary = true, icon = MiuixIcons.Symbol.Add) },
                    )
                }
            }
            itemsIndexed(folders, key = { _, folder -> folder }) { index, folder ->
                Row(Modifier.cardSegment(index, folders.size).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(symbol(MiuixIcons.Symbol.Folder), contentDescription = null, modifier = Modifier.size(22.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Spacer(Modifier.width(12.dp))
                    Text(folder, style = MiuixTheme.textStyles.body2, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).clickable { amr.setScanFolders(settings.scanFolders - folder) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(symbol(MiuixIcons.Symbol.Delete), contentDescription = stringResource(R.string.action_remove), modifier = Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
                    }
                }
            }
        }
    }
    InputDialog(
        show = add,
        title = stringResource(R.string.settings_add_folder),
        label = stringResource(R.string.settings_add_folder_hint),
        summary = stringResource(R.string.settings_add_folder_summary),
        onDismiss = { add = false },
        onConfirm = { value ->
            val folder = value.trim().replace('\\', '/').trim('/')
            if (folder.isNotEmpty() && ".." !in folder) amr.setScanFolders(settings.scanFolders + folder)
            add = false
        },
    )
}

@Composable
fun AboutPage() {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val info = amr.info
    val repository = "github.com/${info.repository}"

    PageScaffold(title = stringResource(R.string.about_title), onBack = { navigator.pop() }) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            item("app") {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(76.dp).clip(RoundedCornerShape(22.dp)).background(MiuixTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                        Icon(AmrIcons.Logo, contentDescription = null, modifier = Modifier.size(44.dp), tint = MiuixTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.app_name), style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.app_description), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            item("build") {
                Section {
                    Column(Modifier.padding(vertical = 5.dp)) {
                        InfoRow(stringResource(R.string.about_version), stringResource(R.string.version_with_code, info.versionName, info.versionCode))
                        InfoRow(stringResource(R.string.about_commit), info.commit)
                        InfoRow(stringResource(R.string.about_system), stringResource(R.string.about_system_value, info.androidRelease, info.sdk))
                    }
                }
            }
            item("links") {
                Section {
                    ArrowPreference(title = stringResource(R.string.about_source), summary = repository, onClick = { amr.openUrl("https://$repository") })
                    ArrowPreference(title = stringResource(R.string.about_releases), summary = "$repository/releases", onClick = { amr.openUrl("https://$repository/releases") })
                }
            }
            item("disclaimer") { Footnote(stringResource(R.string.about_disclaimer)) }
        }
    }
}
