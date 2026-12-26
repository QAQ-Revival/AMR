package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withPermit
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.PartSlot
import org.qaqrevival.amr.library.WHOLE_FILE
import org.qaqrevival.amr.library.partOutfit
import org.qaqrevival.amr.library.partSlots
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.engine.OriginalLocation
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.LocalPageWidth
import org.qaqrevival.amr.ui.LocalStoryActions
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageTabs
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.StatusTag
import org.qaqrevival.amr.ui.Subject
import org.qaqrevival.amr.ui.UNASSIGNED
import org.qaqrevival.amr.ui.Wide
import org.qaqrevival.amr.ui.cardColumns
import org.qaqrevival.amr.ui.cardSegment
import org.qaqrevival.amr.ui.cards
import org.qaqrevival.amr.ui.dateTime
import org.qaqrevival.amr.ui.keyStories
import org.qaqrevival.amr.ui.listSeparator
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.pageWidth
import org.qaqrevival.amr.ui.partLabel
import org.qaqrevival.amr.ui.pressState
import org.qaqrevival.amr.ui.resourceStem
import org.qaqrevival.amr.ui.touchTarget
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.storyBackground
import org.qaqrevival.amr.ui.storyTitle
import org.qaqrevival.amr.ui.subjectSection
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.ui.typeIcon
import org.qaqrevival.amr.ui.viewer.FilePreview
import org.qaqrevival.amr.ui.viewer.FullscreenHost
import org.qaqrevival.amr.ui.viewer.LocalViewerCache
import org.qaqrevival.amr.ui.viewer.PartPreview
import org.qaqrevival.amr.ui.viewer.ViewerCache
import org.qaqrevival.amr.ui.viewer.outfitKey
import org.qaqrevival.amr.ui.viewer.outfitName
import org.qaqrevival.amr.ui.viewer.outfitOrder
import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.merge.BundleParts
import org.qaqrevival.amr.viewer.PartStill
import org.qaqrevival.amr.viewer.ViewerTarget
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

/** A page's type tabs; nothing for a page with one type. */
@Composable
internal fun TypeTabs(types: List<String>, current: String?, onSelect: (String?) -> Unit) {
    if (types.size < 2) return
    PageTabs(
        listOf(stringResource(R.string.filter_all)) + types.map { stringResource(ContentTypes.label(it)) },
        types.indexOf(current) + 1, { onSelect(types.getOrNull(it - 1)) }, Modifier.padding(bottom = 8.dp),
    )
}

// ---- what the parts are --------------------------------------------------------------------------

private val numbers = Regex("""\d+""")
private fun sortPart(name: String) = numbers.replace(name) { it.value.padStart(8, '0') }
private val outfitKinds = listOf(BundleParts.ART, BundleParts.BATTLE, BundleParts.BASE, BundleParts.DYNAMIC)
private val outfitTypes = listOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC)

/** An operator's looks, then a story's pictures, then the portraits both have, then what has no parts. */
private val categories = listOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.CG, ContentTypes.STORY).let { it + (ContentTypes.ALL - it.toSet()) }

private val PartSlot.whole: Boolean get() = key == WHOLE_FILE

private fun category(slot: PartSlot): String = when (slot.ref.kind) {
    BundleParts.CG -> ContentTypes.CG
    BundleParts.STORY -> ContentTypes.STORY
    "" -> ContentTypes.classify(slot.logical)
    else -> slot.ref.subject.let { if ('#' in it || '@' in it) ContentTypes.SKIN else ContentTypes.ORIGINAL }
}

/** Story backgrounds are pictures too, listed apart from the scenes that are drawn for a story. */
private const val SCENES = "scenes"

private fun PartSlot.isBackground(): Boolean = ref.kind == BundleParts.CG && storyBackground(ref.subject, logical) != null

@Composable
private fun sectionLabel(section: PartSection): String = when (section.key) {
    SCENES -> stringResource(R.string.content_scene)
    in categories -> stringResource(ContentTypes.label(section.key))
    else -> outfitName(section.key)
}

/** Whose part it is: the operator and outfit, or the story. */
@Composable
internal fun partOwner(logical: String, key: String): String {
    val amr = LocalAmr.current
    val operator = LogicalPath.characterIds(logical).firstNotNullOfOrNull { amr.operator(it) }
    return when (key.substringBefore(':')) {
        BundleParts.CG -> keyStories(amr, logical, key).singleOrNull()?.let { storyTitle(it) } ?: stringResource(ContentTypes.label(ContentTypes.CG))
        BundleParts.STORY -> stringResource(ContentTypes.label(ContentTypes.STORY))
        WHOLE_FILE -> operator?.let { operatorName(it) } ?: stringResource(subjectSection(Subject(logical, logical, ContentTypes.classify(logical), emptyList())))
        else -> listOfNotNull(operator?.let { operatorName(it) }, outfitName(outfitKey(amr, partOutfit(key)))).distinct().joinToString(" · ")
    }
}

/** A version is told from another of the same name by its author, else by when it was imported. */
@Composable
internal fun versionName(mod: LibraryMod, others: List<LibraryMod>): String {
    val name = mod.info.name
    if (others.count { it.info.name == name } < 2) return name
    return "$name · " + mod.info.author.ifEmpty { dateTime(mod.info.importedAt) }
}

internal class PartSection(val key: String, val category: String, val slots: List<PartSlot>)

/** The parts a page manages, by outfit, or by kind for what belongs to no outfit. */
internal class PartsModel(val sections: List<PartSection>, val loading: Boolean = false) {
    val types: List<String> = sections.map { it.category }.distinct()
    fun shown(type: String?): List<PartSection> = if (type == null) sections else sections.filter { it.category == type }
}

private val inventoryReads = kotlinx.coroutines.sync.Semaphore(2)

/** Share the game inventory across search, tiles and details. The initial
 * composition uses the cached list, even after a lazy grid recycled the item. */
@Composable
internal fun rememberGameParts(target: String?): List<PartRef>? {
    if (target == null) return emptyList()
    val amr = LocalAmr.current
    val access by amr.access.collectAsState()
    val status by amr.game.collectAsState()
    val cached = amr.cachedGameParts(target)
    if (cached != null) return cached
    return androidx.compose.runtime.key(amr, target, status.server, status.versionId, access) {
        val parts by produceState<List<PartRef>?>(null, target) {
            inventoryReads.withPermit {
                value = try {
                    amr.gameParts(target)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
        parts
    }
}

/**
 * The parts [mods] are versions of, each with every version the library has of it.
 *
 * @param game also lists what the game has for this [ViewerTarget] and no version was made for
 * yet, so the page shows what is still left to do. They join the list once the game has been read.
 */
@Composable
internal fun rememberParts(mods: List<LibraryMod>, storyId: String? = null, game: String? = null): PartsModel {
    val amr = LocalAmr.current
    val library by amr.mods.collectAsState()
    val own = rememberGameParts(game) ?: return PartsModel(emptyList(), loading = true)
    return remember(library, own, mods, storyId, amr.resources) {
        val ids = mods.mapTo(hashSetOf()) { it.id }
        val known = own.toHashSet()
        val files = mods.mapNotNullTo(hashSetOf()) { it.info.file.logical?.lowercase() }.apply { own.mapTo(this) { it.logical } }
        val slots = partSlots(library.filter { it.info.file.logical?.lowercase() in files }, own).filter { slot ->
            slot.ref in known || slot.offers.any { it.id in ids } && (storyId == null || storyId == UNASSIGNED ||
                keyStories(amr, slot.logical, slot.key).let { it.isEmpty() || storyId in it })
        }
        val grouped = slots.groupBy {
            val type = category(it)
            when {
                it.whole && type in outfitTypes -> outfitKey(amr, resourceStem(it.logical))
                it.ref.kind in outfitKinds -> outfitKey(amr, partOutfit(it.key))
                it.isBackground() -> SCENES
                else -> type
            }
        }
        val kinds = categories.flatMap { if (it == ContentTypes.CG) listOf(it, SCENES) else listOf(it) }
        val outfits = outfitOrder(amr, grouped.keys.filter { it !in kinds })
        PartsModel((outfits + kinds.filter { it in grouped }).map { key ->
            val list = grouped.getValue(key).sortedWith(compareBy({ outfitKinds.indexOf(it.ref.kind) }, { sortPart(it.ref.subject) }, { it.logical }))
            PartSection(key, category(list.first()), list)
        }.sortedBy { categories.indexOf(it.category) })
    }
}

// ---- thumbnails ----------------------------------------------------------------------------------

private val drawn = java.util.concurrent.ConcurrentHashMap<String, File>()

/** A still of the part itself, as [modId] has it or as the game does; its kind's icon until it is drawn. */
@Composable
internal fun PartThumbnail(modId: String?, logical: String, part: String, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    val amr = LocalAmr.current
    val key = if (part == WHOLE_FILE) PartStill.FILE else part
    val id = "$modId|$logical|$key"
    // A row scrolled back into view shows its picture at once; where it is kept is asked again all the same.
    val picture by produceState(drawn[id], id) {
        value = drawn[id]
        val file = try {
            amr.partThumbnail(modId, logical, key)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (file != null) drawn[id] = file else drawn.remove(id)
        value = file
    }
    val kind = key.substringBefore(':')
    // A file shown as a whole is known by its kind: a model or an enemy is small and shown whole too.
    val whole = if (kind == PartStill.FILE) ContentTypes.classify(logical) else null
    val model = kind == BundleParts.BATTLE || kind == BundleParts.BASE || whole == ContentTypes.CHIBI || whole == ContentTypes.ENEMY
    Box(modifier.clip(RoundedCornerShape(corner)).background(MiuixTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        val file = picture
        if (file == null) {
            val type = whole ?: when (kind) {
                BundleParts.BATTLE, BundleParts.BASE -> ContentTypes.CHIBI
                BundleParts.DYNAMIC -> ContentTypes.DYNAMIC
                BundleParts.CG -> ContentTypes.CG
                BundleParts.STORY -> ContentTypes.STORY
                else -> ContentTypes.ORIGINAL
            }
            Icon(symbol(typeIcon(type)), contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceContainerHigh, modifier = Modifier.size(22.dp))
        } else {
            // Models are small and shown whole; artwork fills the tile from its head down.
            AsyncImage(
                model = file,
                contentDescription = null,
                contentScale = if (model) ContentScale.Fit else ContentScale.Crop,
                alignment = if (kind == BundleParts.ART || kind == BundleParts.STORY) Alignment.TopCenter else Alignment.Center,
                modifier = Modifier.fillMaxSize().padding(if (model) 3.dp else 0.dp),
            )
        }
    }
}

// ---- the list of parts ---------------------------------------------------------------------------

@Composable
internal fun ResourceTitle(title: String, logical: String?, opens: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (logical != null) ApkTag(logical.lowercase())
        Text(title, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (opens) Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(start = 2.dp).size(14.dp))
    }
}

/** Only the original game resource has an origin tag, never a MOD version or a whole story. */
@Composable
private fun ApkTag(path: String) {
    val amr = LocalAmr.current
    val applied by amr.applied.collectAsState()
    val game by amr.game.collectAsState()
    val origin = applied.takeIf { it.server == game.server?.packageName }?.bundles?.get(path)?.originalLocation
    // An applied MOD can be in Bundles even if its original is packaged.
    val apk = if (origin != null) origin == OriginalLocation.APK else key(amr, path, game.server, game.versionId) {
        val packaged by remember(amr, path) { amr.apkOnly(path) }.collectAsState(initial = false)
        packaged
    }
    if (apk) Tag(stringResource(R.string.parts_in_apk), Modifier.padding(end = 6.dp), color = AmrColors.rarity(5))
}

@Composable
private fun PartLine(title: String, summary: String, accent: Boolean, modifier: Modifier = Modifier, opens: Boolean = false, logical: String? = null, tags: @Composable () -> Unit = {}) {
    Column(modifier) {
        ResourceTitle(title, logical, opens)
        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                summary, style = MiuixTheme.textStyles.footnote1, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (accent) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f, fill = false),
            )
            tags()
        }
    }
}

@Composable
private fun Chevron() {
    Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(start = 6.dp).size(16.dp))
}

/** Where the parts of a list open: in the pane beside it, which shows [picked] now, or as a page over it. */
private class PartOpener(val picked: PartRef?, val open: (PartSlot) -> Unit)

private val LocalPartOpener = compositionLocalOf<PartOpener?> { null }

/**
 * [page], a list of the parts of [parts], and beside it the page of the one picked where the window
 * has room for both: going through an operator's parts then takes a tap for each, and no way back.
 * Until one is picked it is the first of the list.
 *
 * @param route the page of the list, which the part belongs to on the way back.
 * @param type the only kind of part the list shows now.
 */
@Composable
internal fun PartsPanes(route: Route, parts: PartsModel, type: String?, page: @Composable () -> Unit) {
    val navigator = LocalNavigator.current
    val beside = navigator.panes && (parts.loading || parts.sections.isNotEmpty())
    val picked = navigator.partBeside(route)?.let { PartRef(it.logical, it.key) } ?: parts.shown(type).firstOrNull()?.slots?.firstOrNull()?.ref
    val opener = PartOpener(picked.takeIf { beside }) { navigator.openPart(route, Route.Part(it.logical, it.key)) }
    val width = pageWidth()
    val list = if (beside) (width * 0.36f).coerceIn(340.dp, 420.dp) else width
    // Outside both panes, for a preview of the second to open over the whole window.
    FullscreenHost {
        Row(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
            Box(Modifier.width(list)) {
                CompositionLocalProvider(LocalPageWidth provides list, LocalPartOpener provides opener) { page() }
            }
            if (beside) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(MiuixTheme.colorScheme.dividerLine))
                Box(Modifier.weight(1f)) {
                    if (picked != null) {
                        // Several outfits and model parts can belong to one pack. Keep the
                        // pack across selections, but start the selected page with fresh UI state.
                        val cache = rememberPartCache(route)
                        CompositionLocalProvider(LocalPageWidth provides width - list - 1.dp, LocalViewerCache provides cache) {
                            key(picked) { PartPage(picked.logical, picked.key, pane = true) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The parts of [parts] as rows under their outfits. A row shows the part as it is in use now and
 * opens its page, where the versions are compared and picked.
 *
 * @param columns how many rows stand beside each other in the card of an outfit.
 */
internal fun LazyListScope.partSections(parts: PartsModel, type: String?, columns: Int = 1) {
    for (section in parts.shown(type)) {
        item("part-header:${section.key}") { PartHeader(section) }
        val lines = section.slots.chunked(columns)
        items(lines.size, key = { "part:${lines[it].first().logical}|${lines[it].first().key}" }) { i ->
            val opener = LocalPartOpener.current
            val navigator = LocalNavigator.current
            Row(Modifier.cardSegment(i, lines.size)) {
                for (slot in lines[i]) key(slot.ref) {
                    PartRow(slot, Modifier.weight(1f), partLabel(slot.key, slot.logical), picked = opener?.picked == slot.ref) {
                        if (opener != null) opener.open(slot) else navigator.push(Route.Part(slot.logical, slot.key))
                    }
                }
                repeat(columns - lines[i].size) { Spacer(Modifier.weight(1f)) }
            }
        }
        item("part-gap:${section.key}") { Spacer(Modifier.size(AmrDimens.Gap)) }
    }
}

/**
 * A part with the version it has now, or the game's own.
 *
 * @param picked it is the one shown in the pane beside the list.
 */
@Composable
internal fun PartRow(slot: PartSlot, modifier: Modifier, title: String, picked: Boolean = false, onClick: () -> Unit) {
    val amr = LocalAmr.current
    val applied by amr.applied.collectAsState()
    val update by amr.update.collectAsState()
    val current = slot.chosen
    Row(
        modifier.then(if (picked) Modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)).semantics { selected = true } else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PartThumbnail(current?.id, slot.logical, slot.key, Modifier.size(56.dp))
        Spacer(Modifier.width(12.dp))
        PartLine(
            title,
            if (slot.active.size > 1) stringResource(R.string.parts_active_count, slot.active.size)
            else current?.let { versionName(it, slot.offers) } ?: stringResource(if (slot.offers.isEmpty()) R.string.parts_none else R.string.parts_original),
            accent = current != null, modifier = Modifier.weight(1f), logical = slot.logical,
        ) {
            val status = current?.let { statusOf(it, applied, update) }
            if (status?.needsAttention == true) StatusTag(status)
        }
        if (slot.offers.isNotEmpty()) Text(
            pluralStringResource(R.plurals.operator_mods, slot.offers.size, slot.offers.size),
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1,
            modifier = Modifier.padding(start = 8.dp),
        )
        Chevron()
    }
}

@Composable
private fun PartHeader(section: PartSection) {
    val amr = LocalAmr.current
    val actions = LocalStoryActions.current
    val busy by amr.progress.collectAsState()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = AmrDimens.Page + 16.dp, end = AmrDimens.Page), verticalAlignment = Alignment.CenterVertically) {
        Text(sectionLabel(section), style = MiuixTheme.textStyles.subtitle, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onBackgroundVariant, modifier = Modifier.weight(1f))
        val used = section.slots.flatMap { it.active }.map { it.id }.distinct()
        if (section.slots.any { it.offers.isNotEmpty() }) PartAction(
            CardIcon.Restore, enabled = used.isNotEmpty() && busy == null,
            onClick = { actions.choose(emptyList(), used) },
        )
    }
}

// ---- one part and its versions -------------------------------------------------------------------

@Composable
private fun rememberPartCache(owner: Any): ViewerCache {
    val amr = LocalAmr.current
    val applied by amr.applied.collectAsState()
    val game by amr.game.collectAsState()
    return remember(owner, applied.server, game.server, game.versionId) { ViewerCache() }
}

/**
 * One part of the game and what can stand in it: the game's own and every version of it, each with
 * the full preview, the one in use first. Picking one takes effect at once.
 *
 * @param title the page's own name for a file that has no parts.
 * @param pane it stands beside the list it was picked from, which is what is left on the way back.
 */
@Composable
fun PartPage(logical: String, key: String, title: String? = null, subtitle: String? = null, pane: Boolean = false) {
    val amr = LocalAmr.current
    val actions = LocalStoryActions.current
    val navigator = LocalNavigator.current
    val showMenu = rememberModMenu(PartRef(logical.lowercase(), key))
    val library by amr.mods.collectAsState()
    val ready by amr.libraryLoaded.collectAsState()
    val applied by amr.applied.collectAsState()
    val update by amr.update.collectAsState()
    val busy by amr.progress.collectAsState()
    val path = logical.lowercase()
    val whole = key == WHOLE_FILE
    // A part without a version still has the game's own to look at.
    val slot = remember(library, path, key) {
        val ref = PartRef(path, key)
        partSlots(library.filter { it.info.file.logical?.lowercase() == path }, listOf(ref)).firstOrNull { it.ref == ref } ?: PartSlot(ref, emptyList())
    }
    val absent = slot.offers.firstOrNull()?.absent == true
    // The order is the one the page opened with: a pick moves the mark, not the cards under the finger.
    val first = remember(ready, path, key) { slot.active.mapTo(hashSetOf()) { it.id } }
    val settings by amr.settings.collectAsState()
    val cache = LocalViewerCache.current ?: rememberPartCache(path)

    FullscreenHost {
        CompositionLocalProvider(LocalViewerCache provides cache) {
            val part = key.takeUnless { whole }
            val quality = QualityScope(logical = path, part = part)
            // What is in use leads; the game's own (null) comes before the candidates not in use.
            val versions: List<LibraryMod?> = if (absent) slot.offers else
                slot.offers.filter { it.id in first } + null + slot.offers.filter { it.id !in first }
            // Beside each other they can be compared at a glance; one alone keeps to a width it can be seen at.
            val columns = minOf(cardColumns(), versions.size)
            PageScaffold(
                title = title ?: partLabel(key, path), subtitle = subtitle ?: partOwner(path, key),
                onBack = { navigator.pop() }.takeUnless { pane },
                maxWidth = if (columns == 1) Wide.Column else Wide.Grid,
                actions = {
                    if (ready && !absent && ArtworkQuality.supportsMod(path)) {
                        QualityToggle(quality, stringResource(if (whole) R.string.quality_bundle else R.string.quality_part))
                    }
                },
            ) { padding, modifier ->
                LazyColumn(modifier = modifier, contentPadding = padding) {
                    if (!ready) {
                        item { Footnote(stringResource(R.string.viewer_loading)) }
                        return@LazyColumn
                    }
                    val chosen = slot.chosen
                    val current = chosen?.let { ViewerTarget.mod(it.id) } ?: ViewerTarget.original(path)
                    if (whole && !absent) item("game-files") {
                        Section {
                            ArrowPreference(
                                title = stringResource(R.string.viewer_game_open),
                                summary = stringResource(R.string.viewer_file_open_summary),
                                onClick = { navigator.push(Route.Viewer(ViewerTarget.bundle(path))) },
                            )
                        }
                    }
                    val enhanced = settings.quality.active(quality)
                    val comparisons: @Composable (String) -> Unit = { target ->
                        if (!absent && ArtworkQuality.supportsMod(path)) {
                            val active = if (chosen == null) target == current else slot.active.any { target == ViewerTarget.mod(it.id) }
                            if (!active) CompareAction(hd = false, enabled = busy == null) {
                                navigator.push(Route.Compare(path, part, current, target))
                            }
                            CompareAction(hd = true, enabled = busy == null, enhanced = enhanced) {
                                navigator.push(Route.Compare(path, part, target, active = active && !whole && slot.active.size <= 1))
                            }
                        }
                    }
                    val preview: @Composable (String, LibraryMod?) -> Unit = { target, mod ->
                        // A card shows its own layer. Only the game viewer opens the merged bundle.
                        if (whole) FilePreview(target, path, mod)
                        else PartPreview(target, setOf(key), revision = mod?.info?.file?.sha1)
                    }
                    cards(versions, columns, key = { it?.id ?: "original" }, even = false) { mod ->
                        if (mod == null) {
                            VersionCard(
                                title = stringResource(R.string.parts_original),
                                summary = stringResource(R.string.parts_original_summary),
                                used = chosen == null,
                                comparisons = { comparisons(ViewerTarget.original(path)) },
                                enabled = busy == null,
                                // Going back to the game's own takes along what the version in use shares with other parts.
                                note = chosen?.let { linkedNote(it.info, key) },
                                onUse = { actions.choose(emptyList(), slot.active.map { it.id }) },
                            ) { preview(ViewerTarget.original(path), null) }
                        } else {
                            val used = mod.inUse
                            val status = statusOf(mod, applied, update)
                            VersionCard(
                                title = versionName(mod, slot.offers),
                                summary = listOfNotNull(mod.info.author.takeIf { it.isNotBlank() }, dateTime(mod.info.importedAt)).joinToString(" · "),
                                used = used,
                                comparisons = { comparisons(ViewerTarget.mod(mod.id)) },
                                enabled = busy == null && (used || mod.canUse),
                                note = linkedNote(mod.info, key),
                                onUse = { if (used) actions.choose(emptyList(), listOf(mod.id)) else actions.choose(listOf(mod.id)) },
                                onOpen = { navigator.push(Route.Mod(mod.id)) },
                                onMenu = { showMenu(mod.id) },
                                tags = { if (status?.needsAttention == true) StatusTag(status) },
                            ) { preview(ViewerTarget.mod(mod.id), mod) }
                        }
                    }
                    if (slot.offers.isEmpty()) item("none") { Footnote(stringResource(R.string.parts_none), Modifier.padding(top = 4.dp)) }
                }
            }
        }
    }
}

/** The parts besides [key] that a version is tied to, and switches along with. */
@Composable
internal fun linkedNote(info: org.qaqrevival.amr.library.ModInfo, key: String): String? {
    if (info.awaitingSplit) return stringResource(R.string.parts_pending)
    val others = info.parts.filter { it != key }
    if (others.isEmpty() || key == WHOLE_FILE) return null
    val separator = listSeparator()
    return stringResource(R.string.parts_linked_with, others.map { partLabel(it, info.file.logical) }.distinct().joinToString(separator))
}

private enum class CardIcon(val label: Int, val path: String) {
    Compare(R.string.compare_active, "M12 2v20M8.5 5H5a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h3.5M15.5 5H19a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-3.5M8.5 10l-2 2 2 2m7-4 2 2-2 2"),
    Hd(R.string.quality_compare, "M4 4.5h16a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2ZM6.5 9v6M10.5 9v6M6.5 12h4M14 9v6h1a3 3 0 0 0 0-6Z"),
    Restore(R.string.parts_restore_all, "M3.5 4v6h6M4 10a8.5 8.5 0 1 1 .7 6.2M12 7.5V12l3 1.8"),
    Use(R.string.parts_use, ""),
    Current(R.string.parts_in_use, "M7.5 12.2l3.1 3.1 6-6.5"),
}

@Composable
internal fun CompareAction(hd: Boolean, enabled: Boolean, enhanced: Boolean = false, onClick: () -> Unit) =
    PartAction(if (hd) CardIcon.Hd else CardIcon.Compare, enabled, onClick, enhanced)

@Composable
private fun PartAction(icon: CardIcon, enabled: Boolean, onClick: () -> Unit, enhanced: Boolean = false, canDrop: Boolean = false) {
    val description = stringResource(when {
        canDrop -> R.string.parts_disable
        icon != CardIcon.Hd -> icon.label
        enhanced -> R.string.compare_hd_on
        else -> R.string.compare_hd_off
    })
    val scheme = MiuixTheme.colorScheme
    val current = icon == CardIcon.Current
    val accent = when (icon) {
        CardIcon.Current -> AmrColors.Success
        CardIcon.Use -> scheme.primary
        CardIcon.Hd -> if (enhanced) AmrColors.Success else scheme.onSurface
        else -> scheme.onSurface
    }
    val tint = if (enabled || current) accent else accent.copy(alpha = 0.38f)
    val source = remember { MutableInteractionSource() }
    val path = remember(icon) { icon.path.takeIf { it.isNotEmpty() }?.let { PathParser().parsePathString(it).toPath() } }
    val target = Modifier.then(if (current) Modifier.semantics { selected = true } else Modifier)
        .then(if (!current || canDrop) Modifier.touchTarget(source, enabled, onClick) else Modifier)
    Box(Modifier.size(48.dp).semantics { contentDescription = description }.then(target), contentAlignment = Alignment.Center) {
        val alpha = if (current || enhanced || icon == CardIcon.Use) 0.12f else 0.06f
        Canvas(Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = alpha))
            .pressState(source).padding(7.dp)) {
            scale(size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                if (current) drawCircle(tint, radius = 10.5f, center = androidx.compose.ui.geometry.Offset(12f,12f))
                if (icon == CardIcon.Use) drawCircle(tint, radius = 9.5f, center = androidx.compose.ui.geometry.Offset(12f,12f), style = Stroke(2f))
                if (path != null) drawPath(path, if (current) androidx.compose.ui.graphics.Color.White else tint,
                    style = Stroke(width = if (current) 2.3f else 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** One version: what it is, whether it is the one in use, and its preview. */
@Composable
private fun VersionCard(
    title: String,
    summary: String,
    used: Boolean,
    enabled: Boolean,
    note: String?,
    onUse: () -> Unit,
    comparisons: @Composable () -> Unit,
    onOpen: (() -> Unit)? = null,
    onMenu: (() -> Unit)? = null,
    tags: @Composable () -> Unit = {},
    preview: @Composable () -> Unit,
) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PartLine(
                title, summary, accent = false, opens = onOpen != null, tags = tags,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .combinedClickable(enabled = onOpen != null, onLongClick = onMenu) { onOpen?.invoke() }.padding(vertical = 6.dp),
            )
            Spacer(Modifier.width(8.dp))
            comparisons()
            PartAction(if (used) CardIcon.Current else CardIcon.Use, enabled, onUse, canDrop = used && onOpen != null)
        }
        preview()
        if (note != null) {
            Text(
                note, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 2.dp),
            )
        }
    }
}
