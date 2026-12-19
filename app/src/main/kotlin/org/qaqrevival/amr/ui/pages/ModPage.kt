package org.qaqrevival.amr.ui.pages

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.ui.viewer.FullscreenHost
import org.qaqrevival.amr.ui.viewer.ContentPager
import org.qaqrevival.amr.ui.viewer.ModPreview
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.ui.AmrButton
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.ConfirmDialog
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.InfoRow
import org.qaqrevival.amr.ui.AmrSheet
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModStatus
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.StatusTag
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.listSeparator
import org.qaqrevival.amr.ui.modKind
import org.qaqrevival.amr.ui.modSubject
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.warningText
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date

@Composable
fun ModPage(id: String) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val settings by amr.settings.collectAsState()
    val update by amr.update.collectAsState()
    val applied by amr.applied.collectAsState()
    val mod = mods.firstOrNull { it.id == id }
    var editing by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }

    if (mod == null) {
        PageScaffold(title = stringResource(R.string.tab_mods), onBack = { navigator.pop() }) { padding, modifier ->
            LazyColumn(modifier, contentPadding = padding) {
                item { EmptyState(stringResource(R.string.mod_deleted), icon = MiuixIcons.Symbol.Backup) }
            }
        }
        return
    }
    val info = mod.info
    val status = statusOf(mod, applied, update)
    val stacked = remember(applied, id) {
        info.files.any { file -> file.logical?.lowercase()?.let { applied.bundles[it] }?.layers?.let { it.size > 1 } == true }
    }

    FullscreenHost {
        PageScaffold(
            title = info.name,
            // Mods of one import share the name; this says which of them this is.
            subtitle = listOf(modSubject(info), modKind(info)).filter { it.isNotEmpty() && it != info.name }.joinToString(" · "),
            onBack = { navigator.pop() },
            actions = {
                TopBarButton(MiuixIcons.Symbol.Edit, stringResource(R.string.action_edit)) { editing = true }
                TopBarButton(MiuixIcons.Symbol.Delete, stringResource(R.string.action_delete), tint = AmrColors.Danger) { delete = true }
            },
        ) { padding, modifier ->
            LazyColumn(modifier = modifier, contentPadding = padding) {
                if (info.files.any { it.kind == FileKind.BUNDLE }) {
                    // The bundle itself, played and shown; the saved pictures stand in while it is read.
                    item("preview") { ModPreview(mod) { if (info.previews.isNotEmpty()) Previews(mod) } }
                } else if (info.previews.isNotEmpty()) {
                    item("previews") { Previews(mod) }
                }
                item("switch") {
                    Section {
                        SwitchPreference(
                            checked = mod.enabled,
                            onCheckedChange = { amr.setEnabled(listOf(id), it) },
                            title = stringResource(R.string.action_enable),
                            summary = stringResource(status?.detail ?: R.string.mod_status_off),
                            enabled = status != ModStatus.UNRESOLVED || mod.enabled,
                        )
                        if (mod.enabled && stacked) {
                            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(R.string.mod_priority_summary),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(12.dp))
                                AmrButton(stringResource(R.string.mod_priority), { amr.bringToFront(id) })
                            }
                        }
                    }
                }
                if (info.warnings.isNotEmpty()) {
                    item("warnings") {
                        Section(stringResource(R.string.tag_attention)) {
                            Column(Modifier.padding(AmrDimens.Card), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                info.warnings.forEach { warning ->
                                    Text(warningText(warning), style = MiuixTheme.textStyles.body2, color = AmrColors.Warning)
                                }
                            }
                        }
                    }
                }
                if (info.characters.isNotEmpty()) {
                    item("operators") {
                        Section(stringResource(R.string.tab_operators)) {
                            val separator = listSeparator()
                            info.characters.forEach { operatorId ->
                                val op = amr.operator(operatorId)
                                val ids = op?.resourceIds ?: setOf(operatorId)
                                val outfits = info.skins.filter { skin -> org.qaqrevival.amr.unity.ark.LogicalPath.characterIds(skin).any { it in ids } }
                                    .mapNotNull { amr.skin(it)?.name?.takeIf(String::isNotEmpty) }
                                ArrowPreference(
                                    title = op?.let { operatorName(it) } ?: operatorId,
                                    summary = outfits.joinToString(separator).ifEmpty { null },
                                    startAction = {
                                        OperatorAvatar(op?.id ?: operatorId, op?.name ?: operatorId.substringAfterLast('_'), 40.dp, settings.onlineImages, Modifier.padding(end = 12.dp))
                                    },
                                    onClick = { navigator.push(Route.Operator(op?.id ?: operatorId)) },
                                )
                            }
                        }
                    }
                }
                item("info") {
                    Section(stringResource(R.string.mod_info)) {
                        Column(Modifier.padding(vertical = 5.dp)) {
                            if (status != null || info.tags.isNotEmpty()) {
                                Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
                                    Text(stringResource(R.string.mod_type), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.width(96.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (status != null) StatusTag(status)
                                        info.tags.forEach { Tag(stringResource(ContentTypes.label(it))) }
                                    }
                                }
                            }
                            if (info.author.isNotEmpty()) InfoRow(stringResource(R.string.mod_author), info.author)
                            if (info.source.isNotEmpty()) InfoRow(stringResource(R.string.mod_source), info.source)
                            InfoRow(stringResource(R.string.mod_imported), remember(info.importedAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(info.importedAt)) })
                            InfoRow(stringResource(R.string.mod_size), formatBytes(info.totalSize))
                        }
                    }
                }
                item("files") {
                    Section(stringResource(R.string.mod_files, info.files.size)) {
                        Column(Modifier.padding(vertical = 5.dp)) {
                            info.files.forEach { file -> FileRow(mod, file, applied) }
                        }
                    }
                }
                if (info.description.isNotBlank()) {
                    item("description") {
                        Section(stringResource(R.string.mod_description)) {
                            Text(info.description.trim(), style = MiuixTheme.textStyles.body2, modifier = Modifier.padding(AmrDimens.Card))
                        }
                    }
                }
            }
        }
    }
    EditSheet(
        show = editing,
        info = info,
        onDismiss = { editing = false },
        onSave = { name, description ->
            amr.edit(id, name, description)
            editing = false
        },
    )
    ConfirmDialog(
        show = delete,
        title = stringResource(R.string.mod_delete_title, info.name),
        message = stringResource(if (mod.enabled) R.string.mod_delete_enabled else R.string.mod_delete_disabled),
        confirm = stringResource(R.string.action_delete),
        danger = true,
        onDismiss = { delete = false },
        onConfirm = {
            navigator.pop()
            amr.delete(listOf(id))
        },
    )
}

/** A mod's name and description, as the user wants them shown; a sheet, since the description runs to many lines. */
@Composable
private fun EditSheet(show: Boolean, info: ModInfo, onDismiss: () -> Unit, onSave: (name: String, description: String) -> Unit) {
    val name = rememberTextFieldState(info.name)
    val description = rememberTextFieldState(info.description)
    LaunchedEffect(show) {
        if (show) {
            name.edit { replace(0, length, info.name) }
            description.edit { replace(0, length, info.description) }
        }
    }
    AmrSheet(
        show = show,
        title = stringResource(R.string.mod_edit_title),
        onDismissRequest = onDismiss,
        confirm = stringResource(R.string.action_save),
        confirmEnabled = name.text.isNotBlank(),
        onConfirm = { onSave(name.text.toString(), description.text.toString()) },
    ) {
        Column(Modifier.padding(horizontal = AmrDimens.Page), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassTextField(state = name, label = stringResource(R.string.mod_name), lineLimits = TextFieldLineLimits.SingleLine, modifier = Modifier.fillMaxWidth())
            GlassTextField(
                state = description,
                label = stringResource(R.string.mod_description),
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 10),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Previews(mod: LibraryMod) {
    val amr = LocalAmr.current
    val previews = mod.info.previews
    val pager = rememberPagerState(pageCount = { previews.size })
    val shape = RoundedCornerShape(16.dp)
    val ratios = remember(mod.id, previews) { mutableStateMapOf<String, Float>() }
    BoxWithConstraints(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap)) {
        // Tall artwork may not push the switch off the first screen.
        val limit = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.5f
        val width = maxWidth
        ContentPager(state = pager, pageSpacing = 10.dp, modifier = Modifier.fillMaxWidth().clip(shape), key = { previews[it] }) { page ->
            val name = previews[page]
            val height by animateDpAsState(minOf(width / (ratios[name] ?: 1.2f), limit), tween(180), label = "previewImageHeight")
            AsyncImage(
                model = remember(mod.id, previews[page]) { amr.preview(mod.id, previews[page]) },
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { state ->
                    val size = state.painter.intrinsicSize
                    if (size.isSpecified && size.height > 0f) ratios[name] = (size.width / size.height).coerceIn(0.8f, 1.78f)
                },
                modifier = Modifier.fillMaxWidth().height(height).background(MiuixTheme.colorScheme.surfaceContainer),
            )
        }
        if (previews.size > 1) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                    .clip(CircleShape).background(Color.Black.copy(alpha = 0.32f)).padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                repeat(previews.size.coerceAtMost(12)) { index ->
                    val current = index == pager.currentPage.coerceAtMost(11)
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White.copy(alpha = if (current) 1f else 0.45f)))
                }
            }
        }
    }
}

@Composable
private fun FileRow(mod: LibraryMod, file: org.qaqrevival.amr.library.ModFile, applied: AppliedState) {
    val record = file.logical?.lowercase()?.let { applied.bundles[it] }
    val active = record?.layers?.any { it.startsWith("${mod.id}:") } == true
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(file.logical ?: file.origin.ifEmpty { file.path }, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
        val detail = buildList {
            add(formatBytes(file.size))
            when {
                file.logical == null -> add(stringResource(R.string.status_unresolved))
                file.delta != null -> add(stringResource(R.string.mod_file_delta, file.delta.size, file.added))
                else -> add(stringResource(R.string.mod_file_delta_unknown))
            }
            if (mod.enabled && file.logical != null) add(stringResource(if (active) R.string.mod_file_active else R.string.mod_file_inactive))
            if (record != null && active && record.layers.size > 1) add(pluralStringResource(R.plurals.mod_file_stacked, record.layers.size - 1, record.layers.size - 1))
        }
        Text(detail.joinToString(" · "), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (active) {
            record.conflicts.take(3).forEach {
                Text(it, style = MiuixTheme.textStyles.footnote1, color = AmrColors.Warning, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
