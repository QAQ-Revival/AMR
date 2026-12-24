package org.qaqrevival.amr.ui.pages

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.takeOrElse
import coil3.compose.AsyncImage
import org.qaqrevival.amr.R
import org.qaqrevival.amr.ui.LocalStoryActions
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.ui.viewer.FullscreenHost
import org.qaqrevival.amr.ui.viewer.ContentPager
import org.qaqrevival.amr.ui.viewer.ZoomState
import org.qaqrevival.amr.ui.viewer.rememberOpenPreview
import org.qaqrevival.amr.ui.viewer.zoomable
import org.qaqrevival.amr.ui.viewer.zoomed
import org.qaqrevival.amr.ui.viewer.ModPreview
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.partSlots
import org.qaqrevival.amr.ui.ActionTone
import org.qaqrevival.amr.ui.InlineAction
import org.qaqrevival.amr.ui.partLabel
import org.qaqrevival.amr.ui.previewLimit
import org.qaqrevival.amr.viewer.ViewerTarget
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.InfoRow
import org.qaqrevival.amr.ui.copyOnHold
import org.qaqrevival.amr.ui.hasPanes
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModStatus
import org.qaqrevival.amr.ui.OperatorAvatar
import org.qaqrevival.amr.ui.PageColumns
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.StatusTag
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.Wide
import org.qaqrevival.amr.ui.listSeparator
import org.qaqrevival.amr.ui.modKind
import org.qaqrevival.amr.ui.modSubject
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.storyIds
import org.qaqrevival.amr.ui.storyTitle
import org.qaqrevival.amr.ui.warningText
import org.qaqrevival.amr.ui.windowSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date

@Composable
fun ModPage(id: String) {
    val actions = LocalStoryActions.current
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val settings by amr.settings.collectAsState()
    val update by amr.update.collectAsState()
    val applied by amr.applied.collectAsState()
    val mod = mods.firstOrNull { it.id == id }
    var editing by rememberSaveable(id) { mutableStateOf(false) }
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
    val stories = remember(info, amr.resources) { amr.resources.storyIds(info) }
    val status = statusOf(mod, applied, update)
    val busy by amr.progress.collectAsState()

    FullscreenHost {
        PageScaffold(
            title = info.name,
            // Versions of one import share the name; this says which of them this is.
            subtitle = listOf(modSubject(info), modKind(info)).filter { it.isNotEmpty() && it != info.name }.joinToString(" · "),
            onBack = { navigator.pop() },
            maxWidth = if (hasPanes()) Wide.Grid else Wide.Column,
            actions = {
                TopBarButton(MiuixIcons.Symbol.Edit, stringResource(R.string.action_edit)) { editing = true }
                TopBarButton(MiuixIcons.Symbol.Delete, stringResource(R.string.action_delete), tint = AmrColors.Danger) { delete = true }
            },
        ) { padding, modifier ->
            val preview: LazyListScope.() -> Unit = {
                if (info.file.kind == FileKind.BUNDLE) {
                    // The bundle itself, played and shown; the saved pictures stand in while it is read.
                    item("preview") { ModPreview(mod) { if (info.previews.isNotEmpty()) Previews(mod) } }
                } else if (info.previews.isNotEmpty()) {
                    item("previews") { Previews(mod) }
                }
            }
            val about: LazyListScope.() -> Unit = {
                item("use") {
                    Section {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(if (mod.inUse) R.string.parts_in_use else R.string.parts_not_in_use), style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium)
                                Text(stringResource(status?.detail ?: R.string.mod_status_off), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            }
                            if (mod.inUse) InlineAction(stringResource(R.string.parts_disable), { actions.choose(emptyList(), listOf(id)) }, enabled = busy == null)
                            else InlineAction(stringResource(R.string.parts_use), { actions.choose(listOf(id)) }, enabled = busy == null && !info.unresolved && !info.awaitingSplit, tone = ActionTone.Primary)
                        }
                    }
                }
                info.file.logical?.let { logical ->
                    item("quality") { TextureQualityAction(logical, info.parts.singleOrNull(), ViewerTarget.mod(id), active = mod.inUse) }
                    // Where it goes: the page of each part compares it with the other versions.
                    item("parts") { VersionParts(mod) }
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
                if (stories.isNotEmpty()) {
                    item("stories") { StoryLinks(id, stories) }
                }
                item("info") {
                    Section(stringResource(R.string.mod_info)) {
                        Column(Modifier.padding(vertical = 5.dp)) {
                            if (status != null || info.tags.isNotEmpty()) {
                                val types = listOfNotNull(status?.let { stringResource(it.label) }) + info.tags.map { stringResource(ContentTypes.label(it)) }
                                Row(Modifier.fillMaxWidth().copyOnHold(types.joinToString(" · ")).padding(horizontal = 16.dp, vertical = 11.dp)) {
                                    Text(stringResource(R.string.mod_type), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.width(96.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (status != null) StatusTag(status)
                                        info.tags.forEach { Tag(stringResource(ContentTypes.label(it))) }
                                    }
                                }
                            }
                            if (info.author.isNotEmpty()) InfoRow(stringResource(R.string.mod_author), info.author)
                            if (info.source.isNotEmpty()) InfoRow(stringResource(R.string.mod_source), info.source)
                            info.archiveKeys.forEach { key ->
                                if (key.archive != info.source) InfoRow(stringResource(R.string.logs_archive), key.archive)
                                InfoRow(stringResource(R.string.password_label), key.password)
                            }
                            InfoRow(stringResource(R.string.mod_imported), remember(info.importedAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(info.importedAt)) })
                            InfoRow(stringResource(R.string.mod_size), formatBytes(info.file.size))
                        }
                    }
                }
                item("files") {
                    Section(stringResource(R.string.mod_file)) {
                        Column(Modifier.padding(vertical = 5.dp)) {
                            FileRow(mod, status)
                            info.file.logical?.let { path ->
                                ArrowPreference(
                                    title = stringResource(R.string.viewer_game_open),
                                    onClick = { navigator.push(Route.Viewer(ViewerTarget.bundle(path))) },
                                )
                            }
                        }
                    }
                }
                if (info.description.isNotBlank()) {
                    item("description") {
                        Section(stringResource(R.string.mod_description)) {
                            Text(info.description.trim(), style = MiuixTheme.textStyles.body2, modifier = Modifier.fillMaxWidth().copyOnHold(info.description).padding(AmrDimens.Card))
                        }
                    }
                }
            }
            val pictured = info.file.kind == FileKind.BUNDLE || info.previews.isNotEmpty()
            // Its preview stays in view beside what there is to read about it and to do with it.
            if (hasPanes() && pictured) PageColumns(padding, modifier, preview, about)
            else LazyColumn(modifier = modifier, contentPadding = padding) {
                preview()
                about()
            }
        }
    }
    EditSheet(editing, info) { editing = false }
    DeleteModDialog(delete, mod, onDismiss = { delete = false }, onDeleted = { navigator.pop() })
}

/** Short lists are fully visible. Longer ones expand inline without leaving this mod. */
@Composable
private fun StoryLinks(modId: String, stories: List<String>) {
    val navigator = LocalNavigator.current
    var expanded by rememberSaveable(modId) { mutableStateOf(false) }
    val folded = stories.size > 3 && !expanded
    val surface = MiuixTheme.colorScheme.surfaceContainer
    val title = if (stories.size == 1) stringResource(R.string.category_story)
        else stringResource(R.string.group_count, stringResource(R.string.category_story), stories.size)
    Section(title) {
        Box(Modifier.fillMaxWidth()) {
            Column {
                for (id in if (folded) stories.take(3) else stories) {
                    ArrowPreference(title = storyTitle(id), onClick = { navigator.push(Route.Story(id)) })
                }
            }
            if (folded) {
                Spacer(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(40.dp)
                        .background(Brush.verticalGradient(listOf(surface.copy(alpha = 0f), surface))),
                )
            }
        }
        if (stories.size > 3) {
            Box(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.height(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (folded) stringResource(R.string.story_expand, stories.size) else stringResource(R.string.story_collapse),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.primary,
                )
            }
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
        val limit = previewLimit().takeOrElse { windowSize().height * 0.5f }
        val width = maxWidth
        ContentPager(state = pager, pageSpacing = 10.dp, modifier = Modifier.fillMaxWidth().clip(shape), key = { previews[it] }) { page ->
            val name = previews[page]
            val height by animateDpAsState(minOf(width / (ratios[name] ?: 1.2f), limit), tween(180), label = "previewImageHeight")
            val model = remember(mod.id, name) { amr.preview(mod.id, name) }
            val zoom = remember(name) { ZoomState() }
            val open = rememberOpenPreview { m -> AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Fit, modifier = m) }
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { state ->
                    val size = state.painter.intrinsicSize
                    if (size.isSpecified && size.height > 0f) ratios[name] = (size.width / size.height).coerceIn(0.8f, 1.78f)
                },
                modifier = Modifier.fillMaxWidth().height(height).background(MiuixTheme.colorScheme.surfaceContainer).zoomable(zoom, open).zoomed(zoom),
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

/** The parts of the game this version is for. */
@Composable
private fun VersionParts(mod: LibraryMod) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val library by amr.mods.collectAsState()
    val logical = mod.info.file.logical?.lowercase() ?: return
    val slots = remember(library, mod.info) { partSlots(library.filter { it.info.file.logical?.lowercase() == logical }).filter { slot -> slot.offers.any { it.id == mod.id } } }
    Section(stringResource(R.string.parts_section)) {
        for (slot in slots) {
            val label = partLabel(slot.key, slot.logical)
            val owner = partOwner(slot.logical, slot.key)
            PartRow(slot, Modifier.fillMaxWidth(), listOf(owner, label).distinct().joinToString(" · ")) { navigator.push(Route.Part(slot.logical, slot.key)) }
        }
        if (mod.info.parts.size > 1) Text(
            stringResource(if (mod.info.pending) R.string.parts_pending else R.string.parts_linked), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun FileRow(mod: LibraryMod, status: ModStatus?) {
    val file = mod.info.file
    val path = file.logical ?: file.origin.ifEmpty { file.path }
    Column(Modifier.fillMaxWidth().copyOnHold(path).padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(path, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
        val detail = buildList {
            add(formatBytes(file.size))
            when {
                file.logical == null -> add(stringResource(R.string.status_unresolved))
                file.delta != null -> add(stringResource(R.string.mod_file_delta, file.delta.size))
                else -> add(stringResource(R.string.mod_file_delta_unknown))
            }
            if (mod.info.cut) add(stringResource(R.string.mod_file_cut))
            if (mod.inUse) add(stringResource(if (status == ModStatus.ACTIVE) R.string.mod_file_active else R.string.mod_file_inactive))
        }
        Text(detail.joinToString(" · "), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
