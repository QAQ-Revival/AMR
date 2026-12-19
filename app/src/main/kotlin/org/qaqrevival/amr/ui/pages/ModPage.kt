package org.qaqrevival.amr.ui.pages

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.ArrowRow
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.InfoRow
import org.qaqrevival.amr.ui.InputDialog
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModStatus
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PreviewImage
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.SwitchRow
import org.qaqrevival.amr.ui.TagChip
import org.qaqrevival.amr.ui.rememberAppliedState
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Rename
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date

@Composable
fun ModPage(id: String) {
    val graph = AmrApplication.graph
    val navigator = LocalNavigator.current
    val mods by graph.library.mods.collectAsState()
    val update by graph.operations.update.collectAsState()
    val applied by rememberAppliedState()
    val mod = mods.firstOrNull { it.id == id }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }

    if (mod == null) {
        PageScaffold(title = "MOD", onBack = { navigator.pop() }) { padding, modifier ->
            LazyColumn(modifier, contentPadding = padding) { item { EmptyState(stringResource(R.string.mod_deleted)) } }
        }
        return
    }
    val info = mod.info
    val status = statusOf(mod, applied, update)

    PageScaffold(
        title = info.name,
        subtitle = status?.let { stringResource(it.label) } ?: stringResource(if (mod.enabled) R.string.state_enabled else R.string.state_disabled),
        onBack = { navigator.pop() },
        actions = {
            GlassIconButton(onClick = { rename = true }) {
                Icon(symbol(MiuixIcons.Symbol.Rename), contentDescription = stringResource(R.string.action_rename), tint = MiuixTheme.colorScheme.onBackground)
            }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(onClick = { delete = true }) {
                Icon(symbol(MiuixIcons.Symbol.Delete), contentDescription = stringResource(R.string.action_delete), tint = AmrColors.Danger)
            }
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            item("previews") {
                val pager = rememberPagerState(pageCount = { info.previews.size.coerceAtLeast(1) })
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    HorizontalPager(state = pager, pageSpacing = 10.dp, modifier = Modifier.fillMaxWidth().aspectRatio(1.25f).clip(RoundedCornerShape(16.dp))) { page ->
                        PreviewImage(info.previews.getOrNull(page)?.let { graph.library.previewOf(id, it) }, Modifier.fillMaxWidth().aspectRatio(1.25f))
                    }
                    if (info.previews.size > 1) {
                        Text(
                            "${pager.currentPage + 1} / ${info.previews.size}",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp),
                        )
                    }
                }
            }
            item("switch") {
                Section {
                    SwitchRow(
                        title = stringResource(R.string.action_enable),
                        summary = stringResource(
                            when (status) {
                                ModStatus.ACTIVE -> R.string.mod_status_active
                                ModStatus.PENDING -> R.string.mod_status_pending
                                ModStatus.BROKEN -> R.string.mod_status_broken
                                ModStatus.UNRESOLVED -> R.string.mod_status_unresolved
                                null -> R.string.mod_status_off
                            },
                        ),
                        checked = mod.enabled,
                        enabled = status != ModStatus.UNRESOLVED || mod.enabled,
                    ) { graph.operations.setEnabled(listOf(id), it) }
                    ArrowRow(title = stringResource(R.string.mod_priority), summary = stringResource(R.string.mod_priority_summary)) { graph.operations.bringToFront(id) }
                }
            }
            item("info") {
                Section(stringResource(R.string.mod_info)) {
                    if (info.author.isNotEmpty()) InfoRow(stringResource(R.string.mod_author), info.author)
                    InfoRow(stringResource(R.string.mod_source), info.source.ifEmpty { "—" })
                    InfoRow(stringResource(R.string.mod_imported), DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(info.importedAt)))
                    InfoRow(stringResource(R.string.mod_size), formatBytes(info.totalSize))
                    if (info.tags.isNotEmpty()) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(stringResource(R.string.mod_type), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.width(88.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                info.tags.forEach { TagChip(stringResource(org.qaqrevival.amr.library.ContentTypes.label(it))) }
                            }
                        }
                    }
                }
            }
            if (info.characters.isNotEmpty()) {
                item("characters") {
                    Section(stringResource(R.string.tab_operators)) {
                        val separator = org.qaqrevival.amr.ui.listSeparator()
                        info.characters.forEach { charId ->
                            val op = graph.catalog.operator(charId)
                            val skins = info.skins.mapNotNull { graph.catalog.skin(it)?.second }.filter { it.id.startsWith(charId) }
                            ArrowRow(
                                title = op?.let { org.qaqrevival.amr.ui.operatorName(it) } ?: charId,
                                summary = skins.joinToString(separator) { it.name }.ifEmpty { null },
                            ) { navigator.push(Route.Character(charId)) }
                        }
                    }
                }
            }
            item("files") {
                Section(stringResource(R.string.mod_files, info.files.size)) {
                    info.files.forEach { file ->
                        val record = file.logical?.lowercase()?.let { applied.bundles[it] }
                        val active = record?.layers?.any { it.startsWith("$id:") } == true
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(file.logical ?: file.origin, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val detail = buildList {
                                add(formatBytes(file.size))
                                if (file.delta != null) add(stringResource(R.string.mod_file_delta, file.delta.size, file.added)) else add(stringResource(R.string.mod_file_delta_unknown))
                                if (mod.enabled) add(stringResource(if (active) R.string.mod_file_active else R.string.mod_file_inactive))
                                if (record != null && record.layers.size > 1) add(pluralStringResource(R.plurals.mod_file_stacked, record.layers.size - 1, record.layers.size - 1))
                            }
                            Text(detail.joinToString(" · "), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            record?.conflicts?.takeIf { it.isNotEmpty() && active }?.let { conflicts ->
                                Spacer(Modifier.height(4.dp))
                                conflicts.take(3).forEach { Text(it, fontSize = 12.sp, color = AmrColors.Warning) }
                            }
                        }
                    }
                }
            }
            if (info.warnings.isNotEmpty()) {
                item("warnings") {
                    Section(stringResource(R.string.tag_attention)) {
                        info.warnings.forEach { warning ->
                            Text(org.qaqrevival.amr.ui.warningText(warning), fontSize = 14.sp, color = AmrColors.Warning, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                }
            }
            if (info.description.isNotBlank()) {
                item("description") {
                    Section(stringResource(R.string.mod_description)) {
                        Text(info.description, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }
        }
    }
    InputDialog(
        show = rename,
        title = stringResource(R.string.action_rename),
        label = stringResource(R.string.mod_name),
        initial = info.name,
        onDismiss = { rename = false },
        onConfirm = { name -> if (name.isNotBlank()) graph.scope.launch { graph.library.update(id) { it.copy(name = name.trim()) } } },
    )
    ConfirmDialog(
        show = delete,
        title = stringResource(R.string.mod_delete_title, info.name),
        message = stringResource(if (mod.enabled) R.string.mod_delete_enabled else R.string.mod_delete_disabled),
        confirm = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { delete = false },
        onConfirm = {
            graph.operations.delete(listOf(id))
            navigator.pop()
        },
    )
}
