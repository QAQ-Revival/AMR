package org.qaqrevival.amr.ui.pages

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import kotlinx.coroutines.CancellationException
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.resourceName
import org.qaqrevival.amr.ui.storyBackground
import org.qaqrevival.amr.ui.storyTitle
import org.qaqrevival.amr.ui.viewer.LocalViewerCache
import org.qaqrevival.amr.ui.viewer.PartPreview
import org.qaqrevival.amr.ui.viewer.PreviewChoices
import org.qaqrevival.amr.ui.viewer.ViewerCache
import org.qaqrevival.amr.ui.viewer.numberedLabels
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
import org.qaqrevival.amr.ui.ConfirmDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.TopBarButton
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.viewer.FileContent
import org.qaqrevival.amr.ui.viewer.ContentPager
import org.qaqrevival.amr.ui.viewer.FullscreenHost
import org.qaqrevival.amr.ui.viewer.hasVisualPreview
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
    // A story is not files of its own: its pictures and portraits are parts of albums it shares.
    val story = target.takeIf { it.startsWith(ViewerTarget.STORY) }?.removePrefix(ViewerTarget.STORY)
    val revision = if (target.startsWith(ViewerTarget.GAME) || target.startsWith(ViewerTarget.BUNDLE)) applied.server to applied.bundles else null
    val files by produceState<Result<List<ViewerFile>>?>(null, target, picked, revision) {
        value = null
        value = if (story != null) Result.success(emptyList()) else runCatching { amr.viewerFiles(target) }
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
    val shown = pages.orEmpty()
    val modded = rememberModded(if (story != null) shown.flatMap { it.sources } else sources.values.filterNotNull())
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

    // Pictures of one album are read once while the page is open, and again after a switch.
    val cache = remember(applied.bundles) { ViewerCache() }
    CompositionLocalProvider(LocalViewerCache provides if (story != null) cache else null) {
    FullscreenHost {
        PageScaffold(
            title = title,
            subtitle = subtitle,
            onBack = { navigator.pop() },
            actions = {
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
                ContentPager(state = pager, modifier = modifier, key = { shown[it].key }, matchContentHeight = false, visual = shown.map { it.visual }, labels = shown.map { it.label }) { page ->
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                        item(shown[page].key) { shown[page].content() }
                        if (story == null && target != ViewerTarget.PICKED) {
                            for (logical in shown[page].sources) {
                                item("quality:$logical") { TextureQualityAction(logical) }
                            }
                        }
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
    return groups.map { (kind, list) ->
        val title = when (kind) {
            0 -> stringResource(ContentTypes.label(ContentTypes.CG))
            1 -> stringResource(R.string.content_scene)
            else -> stringResource(ContentTypes.label(ContentTypes.STORY))
        }
        val labels = numberedLabels(list.map { partLabel(it.key, it.logical) })
        PreviewPage("story:$kind", title, list.mapTo(linkedSetOf()) { it.logical }) {
            Section {
                PreviewChoices(labels, Modifier.padding(vertical = 8.dp)) { index ->
                    val part = list[index]
                    val applied by amr.applied.collectAsState()
                    // What the game has of the picture now: read again once a mod over it is switched.
                    key(applied.bundles[part.logical.lowercase()]) { PartPreview(ViewerTarget.bundle(part.logical), setOf(part.key)) }
                    TextureQualityAction(part.logical)
                }
            }
        }
    }
}

private val natural = Regex("""\d+""")

@Composable
internal fun TextureQualityAction(logical: String) {
    if (ContentTypes.classify(logical) !in setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC,
            ContentTypes.CG, ContentTypes.STORY, ContentTypes.CHIBI, ContentTypes.ENEMY)) return
    val amr = LocalAmr.current
    val applied by amr.applied.collectAsState()
    val pages = applied.bundles[logical.lowercase()]?.enhancedPages ?: 0
    val enable = pages == 0
    var confirm by remember(logical, pages) { mutableStateOf(false) }
    val title = stringResource(if (enable) R.string.quality_on else R.string.quality_off)
    Section {
        ArrowPreference(
            title = title,
            summary = if (enable) logical else stringResource(R.string.quality_count, logical, pages),
            onClick = { confirm = true },
        )
    }
    ConfirmDialog(
        show = confirm, title = title,
        message = stringResource(if (enable) R.string.quality_explain else R.string.quality_restore, logical),
        onDismiss = { confirm = false },
        onConfirm = { amr.setTextureQuality(logical, enable) },
    )
}
