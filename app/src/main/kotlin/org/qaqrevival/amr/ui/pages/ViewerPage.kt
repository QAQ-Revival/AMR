package org.qaqrevival.amr.ui.pages

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import kotlinx.coroutines.CancellationException
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.resourceName
import org.qaqrevival.amr.ui.resourceStem
import org.qaqrevival.amr.ui.storyBackground
import org.qaqrevival.amr.ui.storyTitle
import org.qaqrevival.amr.ui.viewer.LocalViewerCache
import org.qaqrevival.amr.ui.viewer.PartPreview
import org.qaqrevival.amr.ui.viewer.PreviewChoices
import org.qaqrevival.amr.ui.viewer.ViewerCache
import org.qaqrevival.amr.ui.viewer.numberedLabels
import org.qaqrevival.amr.ui.viewer.marked
import org.qaqrevival.amr.unity.merge.BundleParts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.qaqrevival.amr.R
import org.qaqrevival.amr.ui.AmrButton
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.ui.Route
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrSheet
import org.qaqrevival.amr.ui.pressState
import org.qaqrevival.amr.ui.symbol
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.Wide
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.viewer.FileContent
import org.qaqrevival.amr.ui.viewer.ContentPager
import org.qaqrevival.amr.ui.viewer.FullscreenHost
import org.qaqrevival.amr.ui.partLabel
import org.qaqrevival.amr.ui.viewer.ModdedAction
import org.qaqrevival.amr.ui.viewer.ModdedSheet
import org.qaqrevival.amr.ui.viewer.PreviewPage
import org.qaqrevival.amr.ui.viewer.fileTabLabel
import org.qaqrevival.amr.ui.viewer.PreviewTabs
import org.qaqrevival.amr.ui.viewer.rememberGamePages
import org.qaqrevival.amr.ui.viewer.rememberModded
import org.qaqrevival.amr.viewer.ViewerFile
import org.qaqrevival.amr.viewer.ViewerTarget
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Image

/**
 * Bundles to look inside: the game's own files of an operator, one tab per outfit, voice
 * language and story portrait; or files picked in the system picker, one tab each. [target] is a
 * [ViewerTarget]; a mod's content is shown on its own page.
 */
@Composable
fun ViewerPage(target: String) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val picked by amr.picked.collectAsState()
    val applied by amr.applied.collectAsState()
    val game by amr.game.collectAsState()
    // A story is not files of its own: its pictures and portraits are parts of albums it shares.
    val story = target.takeIf { it.startsWith(ViewerTarget.STORY) }?.removePrefix(ViewerTarget.STORY)
    val revision = if (target.startsWith(ViewerTarget.GAME) || target.startsWith(ViewerTarget.BUNDLE)) applied.server to applied.bundles else null
    val request = remember(target, picked, revision, game.server, game.versionId) { Any() }
    val files by key(request) {
        produceState<Result<List<ViewerFile>>?>(null) {
            value = if (story != null) Result.success(emptyList()) else runCatching { amr.viewerFiles(target) }
        }
    }
    val list = files?.getOrNull().orEmpty()
    // The game's files of an operator, or a file picked from the game's folder that is the copy
    // this app wrote (same name and size): either way mods are laid over it in the game.
    val sources = remember(list, applied, target) {
        list.associate { file ->
            val logical = when {
                target == ViewerTarget.PICKED -> {
                    val name = file.title.substringAfterLast('/')
                    applied.bundles.values.firstOrNull { it.outputSize == file.size && it.physical.substringAfterLast('/').equals(name, ignoreCase = true) }?.logical
                }
                target.startsWith(ViewerTarget.GAME) || target.startsWith(ViewerTarget.BUNDLE) -> file.title
                else -> null
            }
            file.key to logical
        }
    }
    val pages: List<PreviewPage>? = when {
        story != null -> rememberStoryPages(story)
        target.startsWith(ViewerTarget.GAME) -> rememberGamePages(list)
        else -> list.map { file -> PreviewPage(file.key, fileTabLabel(file), setOfNotNull(sources[file.key]), visual = file.hasVisualPreview) { FileContent(file) } }
    }
    val modded = rememberModded(if (story != null) pages.orEmpty().flatMap { it.sources } else sources.values.filterNotNull())
    val shown = pages.orEmpty().sortedByDescending { page ->
        page.modified ?: page.sources.any { !modded[it.lowercase()].isNullOrEmpty() }
    }
    var moddedShown by remember(target) { mutableStateOf(false) }
    // A picked file may be taken for the game's own; say so as soon as it opens.
    LaunchedEffect(target, modded.isNotEmpty()) { if (target == ViewerTarget.PICKED && modded.isNotEmpty()) moddedShown = true }
    val pager = rememberPagerState(pageCount = { shown.size })
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) { onDispose { amr.media.stop() } }
    LaunchedEffect(pager.currentPage) { amr.media.stop() }

    val title = when {
        story != null -> storyTitle(story)
        target.startsWith(ViewerTarget.GAME) -> target.removePrefix(ViewerTarget.GAME).let { id -> amr.operator(id)?.let { operatorName(it) } ?: id }
        target.startsWith(ViewerTarget.BUNDLE) -> resourceName(target.removePrefix(ViewerTarget.BUNDLE))
        else -> null
    } ?: stringResource(R.string.viewer_picked_title)
    val subtitle = if (story != null || target.startsWith(ViewerTarget.GAME) || target.startsWith(ViewerTarget.BUNDLE)) stringResource(R.string.viewer_game_subtitle) else ""

    // Dynamic outfits and portraits open on demand. Revisit them from the
    // same bounded cache as albums, scoped to this operator's file list.
    val settings by amr.settings.collectAsState()
    val cache = remember(request, applied.server, applied.bundles, settings.quality) { ViewerCache() }
    CompositionLocalProvider(LocalViewerCache provides if (story != null || target.startsWith(ViewerTarget.GAME)) cache else null) {
    FullscreenHost {
        PageScaffold(
            title = title,
            subtitle = subtitle,
            maxWidth = Wide.Column,
            onBack = { navigator.pop() },
            actions = {
                if (story == null && target != ViewerTarget.PICKED) {
                    shown.getOrNull(pager.currentPage)?.let { ViewerQualityMenu(it.sources) }
                }
                if (modded.isNotEmpty()) ModdedAction(modded) { moddedShown = true }
                if (target == ViewerTarget.PICKED) TopBarButton(MiuixIcons.Symbol.Folder, stringResource(R.string.viewer_pick)) { amr.pickViewerFiles() }
            },
            pinned = {
                if (shown.size > 1) {
                    PreviewTabs(
                        pages = shown,
                        modded = modded,
                        selected = pager.currentPage,
                        onSelect = { scope.launch { pager.animateScrollToPage(it) } },
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            },
        ) { padding, modifier ->
            val result = files
            if (result == null || result.isFailure || pages == null || shown.isEmpty()) {
                LazyColumn(modifier, contentPadding = padding) {
                    item("state") {
                        when {
                            result == null || (result.isSuccess && pages == null) -> Footnote(stringResource(R.string.viewer_loading), Modifier.padding(top = 12.dp))
                            result.isFailure -> EmptyState(stringResource(R.string.viewer_failed), summary = result.exceptionOrNull()?.message, icon = MiuixIcons.Symbol.Image)
                            target == ViewerTarget.PICKED -> EmptyState(
                                stringResource(R.string.viewer_pick_title),
                                summary = stringResource(R.string.viewer_pick_hint),
                                icon = MiuixIcons.Symbol.Folder,
                                action = { AmrButton(stringResource(R.string.viewer_pick), { amr.pickViewerFiles() }, primary = true) },
                            )
                            else -> EmptyState(stringResource(R.string.viewer_no_files), icon = MiuixIcons.Symbol.Image)
                        }
                    }
                }
            } else {
                ContentPager(state = pager, modifier = modifier, key = { shown[it].key }, matchContentHeight = false, visual = shown.map { it.visual }, labels = shown.map { it.label },
                    marked = shown.marked { page -> page.modified ?: page.sources.any { !modded[it.lowercase()].isNullOrEmpty() } }) { page ->
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                        item(shown[page].key) { shown[page].content() }
                    }
                }
            }
        }
        ModdedSheet(moddedShown, modded) { moddedShown = false }
    }
    }
}

/**
 * A story as the game has it now, mods included: its pictures, its backgrounds and its portraits,
 * each kind a tab and each picture a choice in it. Null until the game's list of them is read.
 */
@Composable
private fun rememberStoryPages(id: String): List<PreviewPage>? {
    val amr = LocalAmr.current
    val access by amr.access.collectAsState()
    val status by amr.game.collectAsState()
    val parts by produceState<List<PartRef>?>(null, id, access, status.versionId) {
        value = try {
            amr.gameParts(ViewerTarget.story(id))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    val groups = remember(parts) {
        parts?.groupBy { part ->
            when {
                part.key.startsWith(BundleParts.STORY + ":") -> 2
                storyBackground(part.key.substringAfter(':'), part.logical) != null -> 1
                else -> 0
            }
        }?.toSortedMap()?.mapValues { (_, list) ->
            list.sortedWith(compareBy({ natural.replace(it.key.substringAfter(':')) { n -> n.value.padStart(8, '0') } }, { it.logical }))
        }
    } ?: return null
    val modded = rememberModded(parts.orEmpty().map { it.logical }.distinct())
    return groups.map { (kind, list) ->
        val title = when (kind) {
            0 -> stringResource(ContentTypes.label(ContentTypes.CG))
            1 -> stringResource(R.string.content_scene)
            else -> stringResource(ContentTypes.label(ContentTypes.STORY))
        }
        val labels = numberedLabels(list.map { partLabel(it.key, it.logical) })
        val changed = list.marked { part ->
            modded[part.logical].orEmpty().any { mod ->
                if (mod.info.parts.isNotEmpty()) part.key in mod.info.parts
                else {
                    val objects = amr.resources.textures[resourceStem(part.logical)]
                    if (objects == null) part.key.startsWith("story:") || list.count { it.logical == part.logical } == 1
                    else mod.info.file.delta.orEmpty().any { objects[it] == part.subject }
                }
            }
        }
        PreviewPage("story:$kind", title, list.mapTo(linkedSetOf()) { it.logical }, modified = changed.isNotEmpty()) {
            Section {
                PreviewChoices(labels, Modifier.padding(vertical = 8.dp), changed = changed) { index ->
                    val part = list[index]
                    val applied by amr.applied.collectAsState()
                    // What the game has of the picture now: read again once a mod over it is switched.
                    Column {
                        key(applied.bundles[part.logical.lowercase()]) { PartPreview(ViewerTarget.bundle(part.logical), setOf(part.key)) }
                        TextureQualityAction(part.logical, part.key)
                    }
                }
            }
        }
    }
}

private val natural = Regex("""\d+""")

@Composable
internal fun TextureQualityAction(
    logical: String, part: String? = null, source: String = ViewerTarget.bundle(logical), active: Boolean = true,
) {
    if (!ArtworkQuality.supportsMod(logical)) return
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val settings by amr.settings.collectAsState()
    val busy by amr.progress.collectAsState()
    val applied by amr.applied.collectAsState()
    val scope = QualityScope(logical = logical, part = part)
    val policy = settings.quality
    val parent = policy.parentEnabled(scope)
    val record = applied.bundles[logical.lowercase()]
    Section {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (part == null) R.string.quality_bundle else R.string.quality_part), style = MiuixTheme.textStyles.body1)
                val hint = when {
                    !active -> stringResource(R.string.quality_preview_only)
                    !policy.enabled -> stringResource(R.string.quality_master_off)
                    !parent -> stringResource(R.string.quality_parent_off)
                    part == null -> stringResource(ContentTypes.label(ContentTypes.classify(logical)))
                    else -> stringResource(R.string.quality_shared)
                }
                Text(hint, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            CompareAction(hd = true, enabled = busy == null, enhanced = policy.active(scope)) {
                val target = if (active && record != null) ViewerTarget.bundle(logical) else source
                navigator.push(Route.Compare(logical, part, target, active = active))
            }
            if (active) QualityToggle(scope, stringResource(if (part == null) R.string.quality_bundle else R.string.quality_part))
        }
    }
}

/** A scope switch changes the setting. The round HD action always opens a comparison. */
@Composable
internal fun QualityToggle(scope: QualityScope, label: String) {
    val amr = LocalAmr.current
    val settings by amr.settings.collectAsState()
    val busy by amr.progress.collectAsState()
    val policy = settings.quality
    val allowed = policy.parentEnabled(scope)
    val checked = policy.active(scope)
    val scheme = MiuixTheme.colorScheme
    val tint = when {
        !allowed -> scheme.disabledOnSurface
        checked -> AmrColors.Success
        else -> scheme.onSurfaceVariantSummary
    }
    val state = when {
        !policy.enabled -> stringResource(R.string.quality_master_off)
        !allowed -> stringResource(R.string.quality_parent_off)
        scope.operators.isNotEmpty() -> stringResource(R.string.quality_operator_hint)
        scope.part != null -> stringResource(R.string.quality_shared)
        else -> ""
    }
    val description = listOf(label, state).filter { it.isNotBlank() }.joinToString(" · ")
    val interaction = remember { MutableInteractionSource() }
    val progress by animateFloatAsState(if (checked) 1f else 0f, label = "HD")
    Box(Modifier.heightIn(min = 48.dp).semantics { contentDescription = description }
        .toggleable(checked, interactionSource = interaction, indication = null, enabled = busy == null && allowed,
            role = Role.Switch, onValueChange = { amr.setTextureQuality(scope, it) }),
        contentAlignment = Alignment.Center) {
        Row(Modifier.clip(CircleShape).background(tint.copy(alpha = if (checked) .11f else .08f))
            .pressState(interaction).padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.quality_short), style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Medium, color = tint, maxLines = 1)
            Canvas(Modifier.size(30.dp,18.dp)) {
                val r = size.height/2
                drawRoundRect(if (checked) tint else tint.copy(alpha = .38f), cornerRadius = CornerRadius(r))
                drawCircle(Color.White, r - 2.dp.toPx(), Offset(r + progress * (size.width - size.height), r))
            }
        }
    }
}

/** One entry point for this outfit, even when it spans multiple game bundles. */
@Composable
private fun ViewerQualityMenu(sources: Set<String>) {
    val bundles = sources.filter(ArtworkQuality::supportsMod)
    if (bundles.isEmpty()) return
    val amr = LocalAmr.current
    val settings by amr.settings.collectAsState()
    val navigator = LocalNavigator.current
    val busy by amr.progress.collectAsState()
    var open by remember(sources) { mutableStateOf(false) }
    val count = bundles.count { settings.quality.active(QualityScope(logical = it)) }
    val title = stringResource(R.string.quality_group)
    val tint = if (count > 0) AmrColors.Success else MiuixTheme.colorScheme.onSurfaceVariantSummary
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = title) { open = true },
        contentAlignment = Alignment.Center) {
        Row(Modifier.clip(CircleShape).background(tint.copy(alpha = .11f)).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.quality_short) + "  $count/${bundles.size}", color = tint,
                fontWeight = FontWeight.Medium, style = MiuixTheme.textStyles.footnote1, maxLines = 1)
            Icon(symbol(MiuixIcons.Symbol.ChevronForward), null, tint = tint, modifier = Modifier.size(14.dp).rotate(90f))
        }
    }
    AmrSheet(show = open, title = title, onDismissRequest = { open = false }) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(bundles, key = { it }) { logical ->
                val scope = QualityScope(logical = logical)
                val policy = settings.quality
                val type = ContentTypes.classify(logical)
                val kind = stringResource(ContentTypes.label(type))
                val name = if (bundles.count { ContentTypes.classify(it) == type } > 1)
                    "$kind · ${resourceName(logical)}" else kind
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MiuixTheme.textStyles.body1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (!policy.parentEnabled(scope)) {
                            Text(stringResource(if (policy.enabled) R.string.quality_parent_off else R.string.quality_master_off),
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, style = MiuixTheme.textStyles.footnote1)
                        }
                    }
                    CompareAction(hd = true, enabled = busy == null, enhanced = policy.active(scope)) {
                        open = false
                        navigator.push(Route.Compare(logical, null, ViewerTarget.bundle(logical), active = true))
                    }
                    QualityToggle(scope, name)
                }
            }
        }
    }
}
