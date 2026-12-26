package org.qaqrevival.amr.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.AmrController
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.ui.voiceLabel
import org.qaqrevival.amr.ui.windowSize
import org.qaqrevival.amr.ui.amiyaFormLabel
import org.qaqrevival.amr.ui.previewFrame
import org.qaqrevival.amr.ui.previewLimit
import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.assets.FaceSet
import org.qaqrevival.amr.unity.assets.ImageEntry
import org.qaqrevival.amr.unity.assets.SpineEntry
import org.qaqrevival.amr.unity.assets.changedBy
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.spine.SkeletonBinary
import org.qaqrevival.amr.viewer.BundleViewer
import org.qaqrevival.amr.viewer.LoadedSpine
import org.qaqrevival.amr.viewer.PartContent
import org.qaqrevival.amr.viewer.PartStill
import org.qaqrevival.amr.viewer.animationNames
import org.qaqrevival.amr.viewer.part
import org.qaqrevival.amr.viewer.SoundItem
import org.qaqrevival.amr.viewer.ViewerFile
import org.qaqrevival.amr.viewer.ViewerTarget
import coil3.compose.AsyncImage
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Pause
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.max
import kotlin.math.min

/** What a bundle can be looked at as; each kind is one tab. */
enum class PreviewTab { PICTURES, DYNAMIC, MODELS, ARTWORK, STORY, SOUNDS, TEXTURES, TEXTS }

private val ViewerFile.appliedObjects: Set<Long>
    get() = if (key.startsWith("game/")) changed else emptySet()

private val ANIMATED = setOf(SpineRole.DYNAMIC, SpineRole.ENTRANCE, SpineRole.PORTRAIT)

/** The tabs [viewer] has content for, in the order they are shown. */
fun tabsOf(viewer: BundleViewer): List<PreviewTab> {
    val c = viewer.contents
    // Outfits lead with their artwork, the models after it.
    val artworkFirst = viewer.file.type == ContentTypes.ORIGINAL || viewer.file.type == ContentTypes.SKIN
    val edits = viewer.file.appliedObjects
    return buildList {
        if (artworkFirst && c.images.any { it.primary }) add(PreviewTab.ARTWORK)
        if (c.spines.any { it.role in ANIMATED }) add(PreviewTab.DYNAMIC)
        if (c.spines.any { it.role !in ANIMATED }) add(PreviewTab.MODELS)
        if (!artworkFirst && c.images.any { it.primary }) add(PreviewTab.ARTWORK)
        if (c.faces.isNotEmpty()) add(PreviewTab.STORY)
        if (viewer.sounds.isNotEmpty()) add(PreviewTab.SOUNDS)
        if (c.images.any { !it.primary }) add(PreviewTab.TEXTURES)
        if (c.texts.isNotEmpty()) add(PreviewTab.TEXTS)
    }.sortedByDescending { tab ->
        when (tab) {
            PreviewTab.ARTWORK -> c.images.any { it.primary && it.texture.changedBy(edits) }
            PreviewTab.TEXTURES -> c.images.any { !it.primary && it.texture.changedBy(edits) }
            PreviewTab.STORY -> c.faces.any { it.changedBy(edits) }
            PreviewTab.DYNAMIC -> c.spines.any { it.role in ANIMATED && it.changedBy(edits) }
            PreviewTab.MODELS -> c.spines.any { it.role !in ANIMATED && it.changedBy(edits) }
            PreviewTab.SOUNDS -> c.sounds.any { it.ref.pathId in edits }
            PreviewTab.TEXTS -> c.texts.any { it.ref.pathId in edits }
            PreviewTab.PICTURES -> false
        }
    }
}

@Composable
fun tabLabel(tab: PreviewTab, type: String): String = when (tab) {
    PreviewTab.PICTURES -> stringResource(R.string.viewer_tab_pictures)
    PreviewTab.DYNAMIC -> stringResource(R.string.content_dynamic)
    PreviewTab.MODELS -> stringResource(R.string.viewer_models)
    PreviewTab.ARTWORK -> stringResource(if (type == ContentTypes.ORIGINAL || type == ContentTypes.SKIN) R.string.viewer_illustrations else R.string.viewer_pictures)
    PreviewTab.STORY -> stringResource(R.string.content_story)
    PreviewTab.SOUNDS -> stringResource(if (type == ContentTypes.VOICE) R.string.content_voice else R.string.viewer_audio)
    PreviewTab.TEXTURES -> stringResource(R.string.viewer_textures_short)
    PreviewTab.TEXTS -> stringResource(R.string.viewer_texts)
}

/** One kind of content of [viewer]. */
@Composable
fun TabContent(viewer: BundleViewer, tab: PreviewTab) {
    val c = viewer.contents
    when (tab) {
        PreviewTab.DYNAMIC -> SpinePanel(viewer, c.spines.filter { it.role in ANIMATED })
        PreviewTab.MODELS -> SpinePanel(viewer, c.spines.filter { it.role !in ANIMATED })
        PreviewTab.ARTWORK -> ArtworkPanel(viewer, c.images.filter { it.primary })
        PreviewTab.STORY -> StoryPanel(viewer, c.faces)
        PreviewTab.SOUNDS -> Column(Modifier.padding(vertical = 4.dp)) { viewer.sounds.sortedByDescending { sound -> sound.parts.any { it.ref.pathId in viewer.file.appliedObjects } }.forEach { SoundRow(viewer, it) } }
        PreviewTab.TEXTURES -> TextureGrid(viewer, c.images.filter { !it.primary })
        PreviewTab.TEXTS -> Column(Modifier.padding(vertical = 6.dp)) {
            c.texts.forEach {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)) {
                    Text(it.name, style = MiuixTheme.textStyles.body2, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatBytes(it.size.toLong()), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
        PreviewTab.PICTURES -> Unit
    }
}

// ---- a file as one source has it -----------------------------------------------------------------

/** The pictures that came with a version, as a tab beside what its file shows. */
@Composable
private fun ownPictures(mod: LibraryMod?): List<PreviewPage> {
    val own = remember(mod?.info?.previews) { mod?.info?.previews.orEmpty().filter { !it.startsWith("render") } }
    if (mod == null || own.isEmpty()) return emptyList()
    return listOf(
        PreviewPage("pictures", stringResource(R.string.viewer_tab_pictures)) {
            PreviewChoices(own.indices.map { stringResource(R.string.viewer_image_label, it + 1) }, Modifier.padding(vertical = 6.dp)) {
                OwnPicture(mod, own[it])
            }
        },
    )
}

/**
 * A version's content, played and shown where its page starts: one tab per kind (animated artwork,
 * models, artwork, story portraits, sounds…), turned by tapping or swiping. The pictures that came
 * with it are a tab of their own; until the file is read the saved preview stands in.
 */
@Composable
fun ModPreview(mod: LibraryMod, placeholder: @Composable () -> Unit) {
    val amr = LocalAmr.current
    val files by rememberFiles(ViewerTarget.mod(mod.id), mod.info.file.sha1)
    DisposableEffect(mod.id) { onDispose { amr.media.stop() } }
    val pictures = ownPictures(mod)
    val result = rememberViewerResult(files?.getOrNull()?.firstOrNull())
    val error = files?.exceptionOrNull() ?: result?.exceptionOrNull()
    if (error != null) {
        org.qaqrevival.amr.ui.Section { PreviewReadError(error) }
        placeholder()
        return
    }
    val pages = result?.getOrNull()?.let { rememberPages(it) + pictures }
    if (pages.isNullOrEmpty()) {
        placeholder()
        return
    }
    PagesCard(pages)
}

@Composable
fun PagesCard(pages: List<PreviewPage>) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) { Pages(pages) }
}

/** [pages] as tabs to tap above, swiped through below. */
@Composable
private fun Pages(pages: List<PreviewPage>) {
    val amr = LocalAmr.current
    val pager = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    // Another card may be playing when this one scrolls into view; only turning a page stops it.
    var last by remember { mutableIntStateOf(pager.currentPage) }
    LaunchedEffect(pager.currentPage) {
        if (pager.currentPage != last) amr.media.stop()
        last = pager.currentPage
    }
    val labels = pages.map { it.label }
    if (pages.size > 1) {
        Spacer(Modifier.height(6.dp))
        ChoiceStrip(labels, pager.currentPage) { index -> scope.launch { pager.animateScrollToPage(index) } }
    }
    ContentPager(state = pager, modifier = Modifier.fillMaxWidth(), key = { pages[it].key }, preload = false, visual = pages.map { it.visual }, labels = labels) { page ->
        pages[page].content()
    }
}

/**
 * A whole file as one source has it, for the game's files that have no parts: [target] is the file
 * of version [mod], or the game's own of [logical]. It has no card of its own.
 */
@Composable
internal fun FilePreview(target: String, logical: String, mod: LibraryMod?) {
    val amr = LocalAmr.current
    DisposableEffect(target) { onDispose { amr.media.stop() } }
    val applied by amr.applied.collectAsState()
    val files by rememberFiles(target, mod?.info?.file?.sha1)
    val file = files?.getOrNull()?.firstOrNull()
    val result = rememberViewerResult(file)
    val error = files?.exceptionOrNull() ?: result?.exceptionOrNull()
    // The pictures a theme is chosen by are in a file all themes share, which no version of one theme changes.
    val theme = if (mod == null) PartStill.themeId(logical) else null
    val gallery = if (theme != null) {
        val shared = PartStill.THEME_GALLERY
        val source by produceState<ViewerFile?>(null, applied.bundles[shared]) {
            value = runCatching { amr.viewerFiles(ViewerTarget.bundle(shared)).firstOrNull() }.getOrNull()
        }
        rememberViewer(source)
    } else null
    val pictures = ownPictures(mod)
    when {
        error != null -> PartNote(stringResource(R.string.viewer_failed), error.message)
        files == null || file != null && result == null -> PartNote(stringResource(R.string.viewer_loading))
        else -> {
            val viewer = result?.getOrNull()
            val pages = buildList {
                val shown = if (theme != null && gallery != null) PartStill.themePictures(gallery.contents.images, theme) else emptyList()
                if (shown.isNotEmpty()) add(PreviewPage("theme", stringResource(R.string.viewer_tab_pictures)) { ArtworkPanel(gallery!!, shown) })
                if (viewer != null) addAll(rememberPages(viewer))
                addAll(pictures)
            }
            if (viewer?.contents?.effectOnly == true) Text(stringResource(R.string.viewer_particle_texture), modifier = Modifier.padding(16.dp))
            if (pages.isEmpty()) PartNote(stringResource(if (file == null) R.string.parts_original_missing else R.string.viewer_nothing)) else Pages(pages)
        }
    }
}

/**
 * One part as one source has it, with everything a mod's own preview offers: [target] is a mod's
 * file or the game's original. The parts of a bundle that were not asked for stay out.
 */
@Composable
internal fun PartPreview(target: String, keys: Set<String>, revision: String? = null) {
    val amr = LocalAmr.current
    val cache = LocalViewerCache.current
    val settings by amr.settings.collectAsState()
    val applied by amr.applied.collectAsState()
    val quality = settings.quality
    // Resolve, open and prepare the only visible model in one coroutine. Publishing
    // each intermediate state used to cost a frame before the next read could start.
    val result by key(target, revision, keys, quality, applied.server, applied.bundles, cache) {
        produceState<Result<PartView?>?>(null) {
            value = runCatching {
                val file = amr.viewerFiles(target).singleOrNull() ?: return@runCatching null
                val viewer = ViewerRequest(file, quality, applied, cache).open(amr).getOrThrow()
                val part = viewer.contents.part(keys)
                val single = if (part.images.isEmpty()) part.spines.singleOrNull() else null
                val model = single?.let { viewer.loadSpine(it) }
                PartView(viewer, part, model)
            }
        }
    }
    val error = result?.exceptionOrNull()
    val ready = result?.getOrNull()
    when {
        error != null -> PartNote(stringResource(R.string.viewer_failed), error.message)
        result == null -> PartNote(stringResource(R.string.viewer_loading))
        ready == null || ready.part.isEmpty ->
            PartNote(stringResource(if (ready == null && target.startsWith(ViewerTarget.ORIGINAL)) R.string.parts_original_missing else R.string.viewer_nothing))
        ready.part.images.isNotEmpty() -> ArtworkPanel(ready.viewer, ready.part.images)
        ready.part.spines.isNotEmpty() -> SpinePanel(ready.viewer, ready.part.spines, ready.model)
        else -> StoryPanel(ready.viewer, ready.part.faces)
    }
}

private class PartView(val viewer: BundleViewer, val part: PartContent, val model: Result<LoadedSpine>?)

/** What stands where a part's preview would be while it is read, or when there is none. */
@Composable
private fun PartNote(title: String, detail: String? = null) {
    Column(
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center)
        if (!detail.isNullOrBlank()) {
            Text(detail, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** A picture that came with the mod. */
@Composable
private fun OwnPicture(mod: LibraryMod, name: String) {
    val amr = LocalAmr.current
    val zoom = remember(name) { ZoomState() }
    val model = remember(mod.id, name) { amr.preview(mod.id, name) }
    val open = rememberOpenPreview { m -> AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Fit, modifier = m) }
    val limit = previewLimit()
    Box(
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer)
            .zoomable(zoom, open),
    ) {
        AsyncImage(
            model = model, contentDescription = null, contentScale = if (limit.isSpecified) ContentScale.Fit else ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().heightIn(max = limit.takeOrElse { Dp.Infinity }).zoomed(zoom),
        )
    }
}

// ---- labels --------------------------------------------------------------------------------------

/** The outfit a bundle or skeleton name (`char_2014_nian_nian#4`) stands for, from the catalog. */
@Composable
fun outfitLabel(name: String): String {
    val amr = LocalAmr.current
    val lower = name.lowercase()
    if (lower.startsWith("token_") && '#' in lower) {
        val owner = lower.split('_').getOrNull(2)
        val suffix = lower.substringAfterLast('_')
        val operators by amr.operators.collectAsState()
        val outfit = operators.firstOrNull { it.id.substringAfterLast('_') == owner }
            ?.skins?.firstOrNull { skin -> skin.aliases.any { it.replace('@', '#').endsWith("_$suffix") } }
        outfit?.name?.takeIf { it.isNotBlank() }?.let { return it }
    }
    amr.resources.memberName(lower)?.let { return it }
    val operatorId = Regex("char_\\d+_[a-z0-9]+").find(lower)?.value
    val skin = amr.skin(lower) ?: operatorId?.let { amr.operator(it) }?.skins?.firstOrNull { lower in it.aliases }
    return when {
        skin != null && skin.name.isNotEmpty() -> skin.name
        skin != null || lower == operatorId -> defaultOutfitLabel(operatorId)
        operatorId != null -> lower.removePrefix(operatorId).trimStart('_').ifEmpty { stringResource(R.string.content_original) }
        else -> name
    }
}

@Composable
private fun defaultOutfitLabel(id: String?): String = stringResource(amiyaFormLabel(id) ?: R.string.content_original)

/** Short resource names; voice tabs use the language, with Amiya's form where needed. */
@Composable
fun fileTabLabel(file: ViewerFile): String {
    val stem = LogicalPath.of(file.title).substringAfterLast('/').substringBeforeLast('.')
    val operatorId = LogicalPath.characterIds(stem).firstOrNull()
    return when (file.type) {
        ContentTypes.ORIGINAL -> defaultOutfitLabel(operatorId)
        ContentTypes.SKIN -> stringResource(R.string.content_skin)
        ContentTypes.DYNAMIC -> stringResource(R.string.viewer_dynamic_short) + " · " + outfitLabel(stem)
        ContentTypes.VOICE -> {
            val language = when {
                "topolect" in stem.lowercase() -> stringResource(R.string.viewer_voice_dialect)
                else -> ContentTypes.voiceFolder(file.title)?.let { stringResource(voiceLabel(it)) } ?: stem
            }
            val form = amiyaFormLabel(operatorId)?.let { stringResource(it) }
            // An outfit that speaks its own lines is named; the default set is just its language.
            val skin = LocalAmr.current.skin(stem)?.takeUnless { it.isDefault }?.name?.takeIf { it.isNotEmpty() }
            listOfNotNull(skin ?: form, language).joinToString(" ")
        }
        ContentTypes.STORY, ContentTypes.CG -> org.qaqrevival.amr.ui.resourceName(file.title)
        ContentTypes.OTHER -> stem
        else -> stringResource(ContentTypes.label(file.type)) + " · " + org.qaqrevival.amr.ui.resourceName(file.title)
    }
}

@Composable
private fun roleLabel(role: SpineRole): String = stringResource(
    when (role) {
        SpineRole.FRONT -> R.string.viewer_role_front
        SpineRole.BACK -> R.string.viewer_role_back
        SpineRole.BATTLE -> R.string.viewer_role_battle
        SpineRole.BASE -> R.string.viewer_role_base
        SpineRole.DYNAMIC -> R.string.content_dynamic
        SpineRole.ENTRANCE -> R.string.viewer_role_entrance
        SpineRole.PORTRAIT -> R.string.viewer_role_portrait
        SpineRole.OTHER -> R.string.viewer_role_other
    },
)

// ---- Spine ---------------------------------------------------------------------------------------

internal inline fun <T> List<T>.marked(test: (T) -> Boolean): Set<Int> =
    indices.filterTo(linkedSetOf()) { test(this[it]) }

/** Keep variants of the same outfit distinguishable without exposing their asset suffixes. */
internal fun numberedLabels(labels: List<String>): List<String> {
    if (labels.size <= 1) return labels
    val totals = labels.groupingBy { it }.eachCount()
    if (totals.size == labels.size) return labels
    val seen = hashMapOf<String, Int>()
    return labels.map { label ->
        if (totals.getValue(label) == 1) label
        else {
            val number = (seen[label] ?: 0) + 1
            seen[label] = number
            "$label $number"
        }
    }
}

@Composable
private fun SpinePanel(viewer: BundleViewer, entries: List<SpineEntry>, prepared: Result<LoadedSpine>? = null) {
    val subjects = remember(entries) { entries.map { it.subject }.distinct().sortedBy { it.endsWith("_sp", true) } }
    val labels = numberedLabels(subjects.map { outfitLabel(it) })
    val edits = viewer.file.appliedObjects
    val changed = entries.filter { it.changedBy(edits) }.mapTo(hashSetOf()) { it.subject }
    val namedMember = viewer.file.type in setOf(ContentTypes.OTHER, ContentTypes.CHIBI, ContentTypes.ENEMY) ||
        subjects.any { it.startsWith("token_") || it.startsWith("trap_") }
    PreviewChoices(labels, Modifier.padding(vertical = 8.dp), changed = subjects.marked { it in changed }, showSingle = namedMember) { subject ->
        val roles = remember(entries, subject) { entries.filter { it.subject == subjects[subject] }.sortedBy { it.role.ordinal } }
        PreviewChoices(roles.map { roleLabel(it.role) }, changed = roles.marked { it.changedBy(edits) }) { role ->
            SpineView(viewer, roles[role], prepared)
        }
    }
}

/** One skeleton playing, with a pause button, a progress bar and its animations to pick from. */
@Composable
fun SpineView(viewer: BundleViewer, entry: SpineEntry, prepared: Result<LoadedSpine>? = null) {
    val amr = LocalAmr.current
    val loaded by key(viewer, entry) {
        val kept = remember { prepared ?: viewer.cachedSpine(entry)?.let { Result.success(it) } }
        produceState(kept) {
            if (kept == null) value = viewer.loadSpine(entry)
        }
    }
    val slot = rememberPreviewSlot()
    val fullscreen = LocalFullscreen.current.shown
    var visible by remember { mutableStateOf(false) }
    val playback = loaded?.getOrNull()?.let {
        rememberSpinePlayback(it, active = (visible || fullscreen != null) && slot.active(fullscreen))
    }
    val zoom = remember(entry) { ZoomState() }
    Column {
        val ratio = entry.view?.let { v -> ((v[2] - v[0]) / (v[3] - v[1])).coerceIn(0.6f, 1.8f) } ?: if (entry.role == SpineRole.DYNAMIC) 0.85f else 1.1f
        Box(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp).previewFrame(ratio, windowSize().height * 0.5f)
                .onVisibilityChanged(minFractionVisible = 0f) { visible = it }
                .clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            val result = loaded
            when {
                result == null -> Text(stringResource(R.string.viewer_loading), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                playback == null -> {
                    val error = result.exceptionOrNull()
                    val message = if (error is SkeletonBinary.UnsupportedVersion) stringResource(R.string.viewer_spine_version, error.version)
                    else stringResource(R.string.viewer_spine_failed, error?.message ?: "")
                    rememberOpenPreview { Text(message, color = Color.White, modifier = Modifier.padding(16.dp)) }
                    Text(message, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(16.dp))
                }
                else -> {
                    val open = rememberOpenPreview({ SpineControls(playback, overlay = true) }, slot) { m ->
                        SpineStage(playback, amr.media, m, fill = 0.85f)
                    }
                    Box(Modifier.fillMaxSize().zoomable(zoom, open)) {
                        if (fullscreen == null) SpineStage(playback, amr.media, Modifier.fillMaxSize().zoomed(zoom))
                    }
                }
            }
        }
        if (playback != null) SpineControls(playback, overlay = false)
    }
}

@Composable
private fun PlayButton(playback: SpinePlayback, modifier: Modifier = Modifier) {
    Box(
        modifier.size(36.dp).clip(CircleShape).background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)).clickable { playback.toggle() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            symbol(if (playback.playing) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play),
            contentDescription = stringResource(if (playback.playing) R.string.viewer_pause else R.string.viewer_play),
            tint = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Where the animation is, to drag through (which holds it there), and the animations to switch to.
 * The play button belongs to this row both on the page and in the fullscreen panel.
 * Static poses have no timed controls.
 */
@Composable
private fun SpineControls(playback: SpinePlayback, overlay: Boolean) {
    // Over the whole screen the host draws what lies behind the controls.
    Column(if (overlay) Modifier.padding(top = 8.dp) else Modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val duration = playback.duration
        if (duration > 0f) {
            Row(Modifier.padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayButton(playback)
                Spacer(Modifier.width(10.dp))
                SpineProgress(playback, duration, overlay || LocalFullscreen.current.shown == null, Modifier.weight(1f))
            }
        }
        val names = remember(playback.spine) { animationNames(playback.spine) }
        if (names.size > 1) ChoiceStrip(names, names.indexOf(playback.animation)) { playback.play(names[it]) }
    }
}

/** Only this part of the controls observes the animation clock. */
@Composable
private fun SpineProgress(playback: SpinePlayback, duration: Float, active: Boolean, modifier: Modifier) {
    val time = if (active) playback.time else 0f
    ScrubBar(
        fraction = time / duration,
        onScrub = { playback.seek(it * duration) },
        onStart = { playback.pause() },
        modifier = modifier,
    )
    Spacer(Modifier.width(10.dp))
    val format = remember { java.text.DecimalFormat("0.00") }
    val end = remember(duration) { " / ${format.format(duration.toDouble())}s" }
    Text(
        format.format(time.toDouble()) + end,
        style = MiuixTheme.textStyles.footnote1.copy(fontFeatureSettings = "tnum"),
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

// ---- pictures ------------------------------------------------------------------------------------

@Composable
private fun rememberImage(viewer: BundleViewer, entry: ImageEntry, maxSide: Int = 4096): ImageBitmap? {
    val image by key(viewer, entry, maxSide) {
        val kept = remember { viewer.cachedImage(entry, maxSide) }
        produceState(kept) {
            if (kept == null) value = viewer.loadImage(entry, maxSide)
        }
    }
    return image
}

@Composable
private fun ImageRow(viewer: BundleViewer, entry: ImageEntry) {
    val image = rememberImage(viewer, entry)
    val open = rememberOpenPreview { m ->
        if (image == null) Text(stringResource(R.string.viewer_loading), color = Color.White)
        else Image(image, null, contentScale = ContentScale.Fit, modifier = m)
    }
    val zoom = remember(entry) { ZoomState() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        val ratio = if (entry.height > 0) (entry.width.toFloat() / entry.height).coerceIn(0.5f, 2.5f) else 1f
        Box(
            Modifier.previewFrame(ratio, previewLimit()).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.surfaceContainer)
                .zoomable(zoom, open),
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) Image(image, contentDescription = entry.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().zoomed(zoom))
        }
        Text(
            "${entry.name} · ${entry.width}×${entry.height}",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val numbers = Regex("""\d+""")

/** Which of a name card's pictures [name] is: the card itself, its long or short strip, the panel beside a profile, or something else. */
private fun cardPart(name: String): Int {
    val n = name.lowercase()
    return when {
        n == "bg" -> 0
        "long" in n -> 1
        "short" in n -> 2
        n.startsWith("sdk") -> 3
        else -> 4
    }
}

/** The stage an operator's default artwork is for, from its name: `_1` default, `_1+` elite 1, `_2` elite 2. */
private val STAGE = Regex("^(?:illust_)?char_\\d+_[a-z0-9]+_(1\\+|1|2)$")

private fun stageOf(name: String): Int? = when (STAGE.find(name.lowercase())?.groupValues?.get(1)) {
    "1" -> 0
    "1+" -> 1
    "2" -> 2
    else -> null
}

/** 默认 / 精一 / 精二 for default artwork, the outfit's name for an outfit's. */
@Composable
private fun artworkLabel(name: String): String = when (stageOf(name)) {
    0 -> stringResource(R.string.viewer_stage_default)
    1 -> stringResource(R.string.viewer_stage_elite1)
    2 -> stringResource(R.string.viewer_stage_elite2)
    else -> outfitLabel(name.removePrefix("illust_"))
}

/**
 * Artwork one picture at a time, picked by stage or outfit, so a bundle of several does not
 * stretch the page; a sheet of many sprites is shown as a grid instead.
 */
@Composable
private fun ArtworkPanel(viewer: BundleViewer, images: List<ImageEntry>) {
    if (images.size == 1) {
        Column(Modifier.padding(vertical = 6.dp)) { ImageRow(viewer, images.single()) }
        return
    }
    if (images.size > 12 && images.all { it.crop != null } && viewer.file.type !in setOf(ContentTypes.CG, ContentTypes.STORY)) {
        TextureGrid(viewer, images)
        return
    }
    if (viewer.file.type == ContentTypes.NAMECARD) {
        // A name card is one picture and the strips cut from it for each place it is shown. The
        // place is picked above the picture and which of its strips below, as a portrait's
        // expressions are: five strips of three kinds in one row say little.
        val groups = remember(images) {
            images.sortedBy { numbers.replace(it.name.lowercase()) { n -> n.value.padStart(4, '0') } }.groupBy { cardPart(it.name) }.toSortedMap().values.toList()
        }
        val titles = groups.map { group ->
            when (cardPart(group.first().name)) {
                0 -> stringResource(R.string.viewer_card_main)
                1 -> stringResource(R.string.viewer_card_long)
                2 -> stringResource(R.string.viewer_card_short)
                3 -> stringResource(R.string.viewer_card_side)
                else -> stringResource(R.string.viewer_image_label, 0).substringBefore('0').trim()
            }
        }
        fun edited(entry: ImageEntry) = entry.texture.changedBy(viewer.file.appliedObjects)
        PreviewChoices(titles, Modifier.padding(vertical = 8.dp), changed = groups.marked { it.any(::edited) }) { kind ->
            val group = groups[kind]
            PreviewChoices(group.indices.map { "${titles[kind]} ${it + 1}" }, tabsBelow = true, changed = group.marked(::edited)) { ImageRow(viewer, group[it]) }
        }
        return
    }
    // 默认 / 精一 / 精二 only mean something in a default-look pack; story bundles use the same names.
    val catalog = LocalAmr.current.resources
    val stages = viewer.file.type == ContentTypes.ORIGINAL
    val ordered = remember(images) { images.sortedWith(compareBy({ (if (stages) stageOf(it.name) else null) ?: 3 }, { it.name.lowercase() })) }
    val labels = ordered.mapIndexed { i, image ->
        when {
            stages -> artworkLabel(image.name)
            viewer.file.type == ContentTypes.SKIN -> outfitLabel(image.name)
            viewer.file.type == ContentTypes.CG -> stringResource(R.string.viewer_scene_label, i + 1)
            else -> catalog.memberName(image.name) ?: stringResource(R.string.viewer_image_label, i + 1)
        }
    }
    // Two pictures of one outfit get numbered rather than sharing a name.
    val shown = numberedLabels(labels)
    PreviewChoices(shown, Modifier.padding(vertical = 8.dp), changed = ordered.marked { it.texture.changedBy(viewer.file.appliedObjects) },
        showSingle = ordered.singleOrNull()?.let { catalog.memberName(it.name) } != null) {
        ImageRow(viewer, ordered[it])
    }
}

@Composable
private fun TextureGrid(viewer: BundleViewer, entries: List<ImageEntry>) {
    val level = rememberPreviewLevel(entries.size)
    FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        entries.forEachIndexed { index, entry -> level.Page(index) {
            // FlowRow composes the whole sheet. A hidden tile keeps its slot for
            // full-screen swipes, but does not hold a bitmap or queue a decode.
            var visible by remember { mutableStateOf(false) }
            val image = if (visible) rememberImage(viewer, entry, 512) else null
            val open = rememberOpenPreview { m ->
                val shown = image ?: rememberImage(viewer, entry, 512)
                if (shown != null) Image(shown, null, contentScale = ContentScale.Fit, modifier = m)
            }
            Column(Modifier.width(96.dp).onVisibilityChanged(minFractionVisible = 0f) { visible = it }) {
                Box(
                    Modifier.size(96.dp).clip(RoundedCornerShape(10.dp)).background(MiuixTheme.colorScheme.surfaceContainer)
                        .clickable(enabled = image != null, onClick = open),
                    contentAlignment = Alignment.Center,
                ) {
                    if (image != null) Image(image, contentDescription = entry.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
                }
                Text(entry.name, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
        } }
    }
}

/** A story portrait: the body with [face] laid over it, or a whole-body picture instead. */
@Composable
private fun Portrait(set: FaceSet, body: ImageBitmap?, face: ImageBitmap?, wholeBody: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val b = (if (wholeBody) face else body) ?: return@Canvas
        val scale = min(size.width / set.body.width, size.height / set.body.height)
        val w = set.body.width * scale
        val h = set.body.height * scale
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        drawImage(b, srcOffset = IntOffset.Zero, srcSize = IntSize(b.width, b.height), dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize(w.toInt(), h.toInt()))
        if (!wholeBody && face != null && set.width > 0 && set.height > 0) {
            drawImage(
                face,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(face.width, face.height),
                dstOffset = IntOffset((left + set.x * scale).toInt(), (top + set.y * scale).toInt()),
                dstSize = IntSize((set.width * scale).toInt().coerceAtLeast(1), (set.height * scale).toInt().coerceAtLeast(1)),
            )
        }
    }
}

/** A bundle's story portraits: which one (`1`, `2`) when there are several, then its expressions. */
@Composable
private fun StoryPanel(viewer: BundleViewer, sets: List<FaceSet>) {
    val labels = sets.indices.map { stringResource(R.string.viewer_portrait_label, it + 1) }
    PreviewChoices(labels, Modifier.padding(vertical = 8.dp), changed = sets.marked { it.changedBy(viewer.file.appliedObjects) }) { index ->
        val set = sets[index]
        val body = rememberImage(viewer, set.body)
        val faces = set.faces.map {
            if (it.label.toIntOrNull() != null) stringResource(R.string.viewer_expression_label, it.label) else it.label
        }
        PreviewChoices(faces.ifEmpty { listOf("") }, tabsBelow = true, changed = set.faces.marked { it.image.texture.changedBy(viewer.file.appliedObjects) }) { faceIndex ->
            val selected = set.faces.getOrNull(faceIndex)
            val face = selected?.let { rememberImage(viewer, it.image, if (it.wholeBody) 2048 else 1024) }
            val wholeBody = selected?.wholeBody == true
            val open = rememberOpenPreview { m -> Portrait(set, body, face, wholeBody, m) }
            val zoom = remember(set, selected) { ZoomState() }
            Box(
                // Room for the whole figure, which in a narrow column takes less than half the window.
                Modifier.padding(horizontal = 12.dp).previewFrame(0.7f, windowSize().height * 0.55f).clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainer).zoomable(zoom, open),
            ) {
                Portrait(set, body, face, wholeBody, Modifier.fillMaxSize().zoomed(zoom))
            }
        }
    }
}

// ---- sounds --------------------------------------------------------------------------------------

/**
 * One sound: its name, its length and a play button; while it plays the length shows how far it
 * got, with a bar under it to drag through.
 */
@Composable
private fun SoundRow(viewer: BundleViewer, item: SoundItem) {
    val amr = LocalAmr.current
    val playing by amr.media.playing.collectAsState()
    val paused by amr.media.paused.collectAsState()
    val key = viewer.file.key + "/" + item.key
    val active = playing == key
    val scope = rememberCoroutineScope()
    var failed by remember(item) { mutableStateOf(false) }
    var position by remember(item) { mutableFloatStateOf(0f) }
    if (active) {
        LaunchedEffect(key) {
            while (true) {
                position = amr.media.position()
                delay(100)
            }
        }
    }
    val title = voiceLineTitle(item.name)?.takeIf { viewer.file.type == ContentTypes.VOICE }?.let { stringResource(it) }
    val toggle = {
        when {
            !active -> {
                position = 0f
                scope.launch {
                    val parts = viewer.decode(item)
                    if (parts == null) failed = true else amr.media.play(key, parts, item.loops)
                }
            }
            paused -> amr.media.resume()
            else -> amr.media.pause()
        }
        Unit
    }
    val running = active && !paused
    Column(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    title ?: item.name,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = buildList {
                    // Clips are named by line (CN_001) whatever the language; the number is what tells them apart.
                    if (title != null) add("#" + item.name.substringAfterLast('_'))
                    if (item.parts.size > 1) add(stringResource(R.string.viewer_intro_loop)) else if (item.loops) add(stringResource(R.string.viewer_loop))
                    if (failed) add(stringResource(R.string.viewer_sound_unsupported))
                }
                if (detail.isNotEmpty()) {
                    Text(detail.joinToString(" · "), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(
                if (active) clock(min(position, item.seconds)) + "/" + clock(item.seconds) else clock(item.seconds),
                style = MiuixTheme.textStyles.footnote1.copy(fontFeatureSettings = "tnum"),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)).clickable(onClick = toggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    symbol(if (running) MiuixIcons.Symbol.Pause else MiuixIcons.Symbol.Play),
                    contentDescription = stringResource(if (running) R.string.viewer_pause else R.string.viewer_play),
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (active && item.seconds > 0f) {
            ScrubBar(
                fraction = min(position / item.seconds, 1f),
                onScrub = {
                    position = it * item.seconds
                    amr.media.seek(position)
                },
                modifier = Modifier.padding(end = 4.dp),
            )
        }
    }
}

/** 0:07 as 00:07, the way players show it. */
private fun clock(seconds: Float): String {
    val total = max(0, seconds.toInt())
    return "%02d:%02d".format(total / 60, total % 60)
}

// ---- pages ---------------------------------------------------------------------------------------

/** One tab of a preview: what it is called and what it shows. */
class PreviewPage(
    val key: String, val label: String, val sources: Set<String> = emptySet(),
    val visual: Boolean = true, val modified: Boolean? = null, val content: @Composable () -> Unit,
)

private val OPERATOR = Regex("char_\\d+_[a-z0-9]+")

/**
 * The outfit a picture, skeleton or bundle name belongs to: the operator's id for the default
 * look (any stage), the outfit's id otherwise; the name itself when the catalog does not know it.
 */
fun outfitKey(amr: AmrController, name: String): String {
    val lower = name.lowercase().removePrefix("illust_").removePrefix("build_")
        .removePrefix("dyn_illust_").removePrefix("dyn_entrance_").removePrefix("dyn_portrait_")
    val operatorId = OPERATOR.find(lower)?.value ?: return lower
    if (lower == operatorId || stageOf(lower) != null) return operatorId
    val skin = amr.skin(lower) ?: amr.operator(operatorId)?.skins?.firstOrNull { lower in it.aliases }
    return when {
        skin == null -> lower
        skin.isDefault -> operatorId
        else -> skin.id.lowercase()
    }
}

/** 原皮 for an operator's default look, else the outfit's name. */
@Composable
fun outfitName(key: String): String {
    val amr = LocalAmr.current
    if (OPERATOR.matches(key)) return defaultOutfitLabel(key)
    return amr.skin(key)?.name?.takeIf { it.isNotEmpty() } ?: outfitLabel(key)
}

/** Default look first, then outfits in the catalog's order. */
internal fun outfitOrder(amr: AmrController, keys: Collection<String>): List<String> {
    fun rank(key: String): Int {
        if (OPERATOR.matches(key)) return -1
        val operator = OPERATOR.find(key)?.value?.let { amr.operator(it) } ?: return Int.MAX_VALUE
        return operator.skins.indexOfFirst { it.id.lowercase() == key }.takeIf { it >= 0 } ?: Int.MAX_VALUE
    }
    return keys.sortedWith(compareBy({ rank(it) }, { it }))
}

private class Choice(val label: String, val modified: Boolean, val content: @Composable () -> Unit)

/** One outfit: its artwork and each of its models (and animated artwork), one at a time. */
@Composable
private fun OutfitPanel(key: String, choices: List<Choice>) {
    key(key) {
        PreviewChoices(choices.map { it.label }, Modifier.padding(vertical = 8.dp), changed = choices.marked { it.modified }) { choices[it].content() }
    }
}

/** 立绘, then 战斗·正面 / 战斗·背面 / 基建, then the animated artwork of [dynamic] bundles. */
@Composable
private fun outfitChoices(art: BundleViewer?, images: List<ImageEntry>, models: BundleViewer?, spines: List<SpineEntry>, dynamic: List<ViewerFile>): List<Choice> {
    val list = ArrayList<Choice>()
    if (art != null && images.isNotEmpty()) list += Choice(stringResource(R.string.viewer_illustrations), images.any { it.texture.changedBy(art.file.appliedObjects) }) { ArtworkPanel(art, images) }
    if (models != null) {
        for (entry in spines.sortedBy { it.role.ordinal }) list += Choice(roleLabel(entry.role), entry.changedBy(models.file.appliedObjects)) { SpineView(models, entry) }
    }
    dynamic.forEachIndexed { i, file ->
        val label = stringResource(R.string.content_dynamic) + if (dynamic.size > 1) " ${i + 1}" else ""
        list += Choice(label, file.changed.isNotEmpty()) { DynamicFile(file) }
    }
    return list
}

/** Animated artwork in a bundle of its own, read when it is picked. */
@Composable
private fun DynamicFile(file: ViewerFile) {
    val result = rememberViewerResult(file)
    val viewer = result?.getOrNull()
    when {
        result?.isFailure == true -> PreviewReadError(result.exceptionOrNull()!!)
        viewer == null -> Text(stringResource(R.string.viewer_loading), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(16.dp))
        else -> {
            val entries = viewer.contents.spines.filter { it.role in ANIMATED }
            if (entries.isEmpty()) Text(stringResource(R.string.viewer_nothing), style = MiuixTheme.textStyles.body2, modifier = Modifier.padding(16.dp))
            else SpinePanel(viewer, entries)
        }
    }
}

internal val LocalViewerCache = androidx.compose.runtime.compositionLocalOf<ViewerCache?> { null }

/** Replacing the target must immediately detach the previous file and its decoded pages. */
@Composable
private fun rememberFiles(target: String, revision: String? = null) = key(target, revision, LocalViewerCache.current) {
    val amr = LocalAmr.current
    produceState<Result<List<ViewerFile>>?>(null) { value = runCatching { amr.viewerFiles(target) } }
}

private class ViewerRequest(
    private val file: ViewerFile, quality: ArtworkQuality, applied: AppliedState, available: ViewerCache?,
) {
    private val cache = available?.takeIf { file.hasVisualPreview }
    private val record = if (file.key.startsWith("game/")) applied.bundles[file.title.lowercase()] else null
    private val exclusions = if (quality.permits(file.title) && (record?.enhancedPages ?: 0) == 0) quality.excluded(file.title) else null
    private val identity = ViewerCache.Key(file, exclusions, record?.outputMd5)

    fun cached() = cache?.get(identity)

    suspend fun open(amr: AmrController): Result<BundleViewer> {
        suspend fun read() = BundleViewer.open(file, amr.media, exclusions)
        return cache?.open(identity, ::read) ?: runCatching { read() }
    }
}

/** Opens [file] once it is shown; null while it is read. */
@Composable
fun rememberViewerResult(file: ViewerFile?): Result<BundleViewer>? {
    if (file == null) return null
    val amr = LocalAmr.current
    // Keep voice banks out of the cache reserved for revisiting visual pages.
    val cache = if (file.hasVisualPreview) LocalViewerCache.current else null
    val settings by amr.settings.collectAsState()
    val applied by amr.applied.collectAsState()
    val record = file.takeIf { it.key.startsWith("game/") }?.let { applied.bundles[it.title.lowercase()] }
    val viewer by key(file, settings.quality, record, cache) {
        val request = remember { ViewerRequest(file, settings.quality, applied, cache) }
        val kept = remember { request.cached() }
        produceState(kept?.let { Result.success(it) }) {
            if (kept == null) value = request.open(amr)
        }
    }
    return viewer
}

/** Opens [file] once it is shown; callers that display loading/errors use [rememberViewerResult]. */
@Composable
fun rememberViewer(file: ViewerFile?): BundleViewer? = rememberViewerResult(file)?.getOrNull()

@Composable
private fun PreviewReadError(error: Throwable) {
    rememberOpenPreview { Text(stringResource(R.string.viewer_failed), color = Color.White) }
    org.qaqrevival.amr.ui.EmptyState(stringResource(R.string.viewer_failed), summary = error.message)
}

/**
 * The tabs of one bundle, by what it is: an outfit pack gets one tab per outfit, animated artwork
 * one per skeleton (the artwork, its entrance, its portrait), a default look its artwork and models;
 * sounds, story portraits and other textures follow as tabs of their own.
 */
@Composable
fun rememberPages(viewer: BundleViewer): List<PreviewPage> {
    val amr = LocalAmr.current
    val c = viewer.contents
    val type = viewer.file.type
    val artwork = c.images.filter { it.primary }
    val models = c.spines.filter { it.role !in ANIMATED }
    val animated = c.spines.filter { it.role in ANIMATED }
    val pages = ArrayList<PreviewPage>()
    val rest = tabsOf(viewer).filter { it != PreviewTab.ARTWORK && it != PreviewTab.MODELS && it != PreviewTab.DYNAMIC }
    when {
        type == ContentTypes.SKIN && (artwork.isNotEmpty() || models.isNotEmpty()) -> {
            val imageKeys = artwork.associateWith { outfitKey(amr, it.name) }
            val spineKeys = models.associateWith { outfitKey(amr, it.subject) }
            for (key in outfitOrder(amr, (imageKeys.values + spineKeys.values).toSet())) {
                val images = artwork.filter { imageKeys[it] == key }
                val spines = models.filter { spineKeys[it] == key }
                val choices = outfitChoices(viewer, images, viewer, spines, emptyList())
                pages += PreviewPage("outfit:$key", outfitName(key)) { OutfitPanel(viewer.file.key + key, choices) }
            }
            if (animated.isNotEmpty()) pages += PreviewPage("dynamic", tabLabel(PreviewTab.DYNAMIC, type)) { SpinePanel(viewer, animated) }
        }
        animated.isNotEmpty() && artwork.isEmpty() && models.isEmpty() -> {
            // Animated artwork is one outfit: its tabs are the artwork, its entrance and its portrait.
            for (role in animated.map { it.role }.distinct().sortedBy { it.ordinal }.sortedByDescending { role -> animated.any { it.role == role && it.changedBy(viewer.file.appliedObjects) } }) {
                val entries = animated.filter { it.role == role }
                pages += PreviewPage("role:$role", roleLabel(role)) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        if (entries.size == 1) SpineView(viewer, entries.single()) else SpinePanel(viewer, entries)
                    }
                }
            }
        }
        else -> for (tab in tabsOf(viewer).filter { it == PreviewTab.ARTWORK || it == PreviewTab.MODELS || it == PreviewTab.DYNAMIC }) {
            pages += PreviewPage(tab.name, tabLabel(tab, type)) { TabContent(viewer, tab) }
        }
    }
    for (tab in rest) {
        val visual = tab != PreviewTab.SOUNDS && tab != PreviewTab.TEXTS
        pages += PreviewPage(tab.name, tabLabel(tab, type), visual = visual) { TabContent(viewer, tab) }
    }
    return pages
}

/**
 * The game's files of one operator as tabs: one per outfit, gathering its artwork and models from
 * the default-look and outfit packs and its animated artwork; then each voice language and story
 * portrait on its own. Null until the packs that name the outfits are read.
 */
@Composable
fun rememberGamePages(files: List<ViewerFile>): List<PreviewPage>? {
    val amr = LocalAmr.current
    val packs = files.filter { it.type == ContentTypes.ORIGINAL || it.type == ContentTypes.SKIN }
    val dynamics = files.filter { it.type == ContentTypes.DYNAMIC }
    val results = packs.map { file -> file to key(file.key) { rememberViewerResult(file) } }
    if (results.any { it.second == null }) return null

    class Outfit(
        val art: MutableMap<BundleViewer, MutableList<ImageEntry>> = LinkedHashMap(),
        val models: MutableMap<BundleViewer, MutableList<SpineEntry>> = LinkedHashMap(),
        val dynamic: MutableList<ViewerFile> = ArrayList(),
    )
    val byKey = LinkedHashMap<String, Outfit>()
    for (viewer in results.mapNotNull { it.second?.getOrNull() }) {
        for (image in viewer.contents.images.filter { it.primary }) {
            val outfit = byKey.getOrPut(outfitKey(amr, image.name)) { Outfit() }
            outfit.art.getOrPut(viewer) { ArrayList() } += image
        }
        for (spine in viewer.contents.spines.filter { it.role !in ANIMATED }) {
            val outfit = byKey.getOrPut(outfitKey(amr, spine.subject)) { Outfit() }
            outfit.models.getOrPut(viewer) { ArrayList() } += spine
        }
    }
    for (file in dynamics) byKey.getOrPut(outfitKey(amr, file.title.substringAfterLast('/').substringBeforeLast('.'))) { Outfit() }.dynamic += file
    val pages = ArrayList<PreviewPage>()
    val ordered = outfitOrder(amr, byKey.keys)
    for (key in ordered) {
        val outfit = byKey.getValue(key)
        val choices = outfit.art.flatMap { (viewer, images) -> outfitChoices(viewer, images, null, emptyList(), emptyList()) } +
            outfit.models.flatMap { (viewer, spines) -> outfitChoices(null, emptyList(), viewer, spines, emptyList()) } +
            outfitChoices(null, emptyList(), null, emptyList(), outfit.dynamic)
        if (choices.isEmpty()) continue
        val label = outfitName(key)
        val sources = (outfit.art.keys.map { it.file.title } + outfit.models.keys.map { it.file.title } + outfit.dynamic.map { it.title }).toSet()
        pages += PreviewPage("outfit:$key", label, sources, modified = choices.any { it.modified }) { org.qaqrevival.amr.ui.Section { OutfitPanel("game:$key", choices) } }
    }
    for ((file, result) in results) {
        val error = result?.exceptionOrNull() ?: continue
        pages += PreviewPage(file.key, fileTabLabel(file), setOf(file.title), visual = false) { PreviewReadError(error) }
    }
    for (file in files.filter { it.type != ContentTypes.ORIGINAL && it.type != ContentTypes.SKIN && it.type != ContentTypes.DYNAMIC }) {
        pages += PreviewPage(file.key, fileTabLabel(file), setOf(file.title), visual = file.hasVisualPreview, modified = file.changed.isNotEmpty()) { FileContent(file) }
    }
    return pages
}

/** Everything a bundle holds, its tabs as sections one under another. */
@Composable
fun FileContent(file: ViewerFile) {
    val result = rememberViewerResult(file)
    if (result?.isFailure == true) {
        PreviewReadError(result.exceptionOrNull()!!)
        return
    }
    val viewer = result?.getOrNull()
    if (viewer == null) {
        Text(stringResource(R.string.viewer_loading), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(horizontal = AmrDimens.Page + 16.dp, vertical = 12.dp))
        return
    }
    val pages = rememberPages(viewer)
    if (pages.isEmpty()) {
        Text(stringResource(R.string.viewer_nothing), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(horizontal = AmrDimens.Page + 16.dp, vertical = 12.dp))
        return
    }
    val level = rememberPreviewLevel(pages.size, visual = pages.map { it.visual })
    Column {
        pages.forEachIndexed { index, page ->
            org.qaqrevival.amr.ui.Section(page.label) { level.Page(index) { page.content() } }
        }
    }
}

// ---- game files with versions in them ------------------------------------------------------------

/** The versions laid over each of [logicals] in the game now, by game path; files in their original state are left out. */
@Composable
fun rememberModded(logicals: List<String>): Map<String, List<LibraryMod>> {
    val amr = LocalAmr.current
    val applied by amr.applied.collectAsState()
    val mods by amr.mods.collectAsState()
    return remember(applied, mods, logicals) {
        val byId = mods.associateBy { it.id }
        logicals.mapNotNull { logical ->
            val record = applied.bundles[logical.lowercase()] ?: return@mapNotNull null
            val list = record.layers.mapNotNull { key -> byId[key.substringBefore(':')]?.takeIf {
                    it.inUse && it.layerKey == key && !it.info.changesNothing
                } }.distinctBy { it.id }
            if (list.isEmpty()) null else logical to list
        }.toMap()
    }
}

/** How many versions are in the files a page shows, and the way to them. */
@Composable
fun ModdedAction(modded: Map<String, List<LibraryMod>>, onManage: () -> Unit) {
    val count = modded.values.flatten().distinctBy { it.id }.size
    val label = stringResource(R.string.modded_notice, count)
    val tint = MiuixTheme.colorScheme.onBackground
    GlassIconButton(onClick = onManage, modifier = Modifier.semantics { contentDescription = label }) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            Icon(org.qaqrevival.amr.ui.AmrIcons.Logo, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            Text(
                count.toString(),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = tint,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp)
                    .defaultMinSize(minWidth = 14.dp, minHeight = 14.dp).clip(CircleShape)
                    .background(MiuixTheme.colorScheme.surface).padding(horizontal = 2.dp).clearAndSetSemantics {},
            )
        }
    }
}

/** The versions the game's copy of these files is made of, by file. A row opens the part it is for, where another is picked. */
@Composable
fun ModdedSheet(show: Boolean, modded: Map<String, List<LibraryMod>>, onDismiss: () -> Unit) {
    val navigator = org.qaqrevival.amr.ui.LocalNavigator.current
    org.qaqrevival.amr.ui.AmrSheet(show = show, title = stringResource(R.string.modded_title), onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(modded.entries.toList(), key = { it.key }) { (logical, list) ->
                org.qaqrevival.amr.ui.Footnote(org.qaqrevival.amr.ui.pages.partOwner(logical.lowercase(), list.first().info.slots.first().key), Modifier.padding(top = 6.dp))
                Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
                    for (mod in list) for (slot in mod.info.slots.take(1)) {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                onDismiss()
                                navigator.push(org.qaqrevival.amr.ui.Route.Part(slot.logical, slot.key))
                            }.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            org.qaqrevival.amr.ui.ModThumbnail(mod, Modifier.size(44.dp), corner = 10.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(org.qaqrevival.amr.ui.partLabel(slot.key, slot.logical), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(mod.info.name, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
