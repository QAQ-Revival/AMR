package org.qaqrevival.amr.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.clipScrollableContainer
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartChange
import org.qaqrevival.amr.library.PartOption
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.PartSlot
import org.qaqrevival.amr.library.PartVersion
import org.qaqrevival.amr.library.keepChanges
import org.qaqrevival.amr.library.partChanges
import org.qaqrevival.amr.library.partFile
import org.qaqrevival.amr.library.partOutfit
import org.qaqrevival.amr.library.partSlots
import org.qaqrevival.amr.library.restoreChanges
import org.qaqrevival.amr.ui.ActionTone
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrController
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.AmrSheet
import org.qaqrevival.amr.ui.ConflictTags
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.InlineAction
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.LocalStoryActions
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageTabs
import org.qaqrevival.amr.ui.PageToggle
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.StatusTag
import org.qaqrevival.amr.ui.StoryActions
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.UNASSIGNED
import org.qaqrevival.amr.ui.storyBackground
import org.qaqrevival.amr.ui.cardSegment
import org.qaqrevival.amr.ui.conflictHighlight
import org.qaqrevival.amr.ui.dateTime
import org.qaqrevival.amr.ui.listSeparator
import org.qaqrevival.amr.ui.operatorName
import org.qaqrevival.amr.ui.resourceName
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.storyIds
import org.qaqrevival.amr.ui.storyTitle
import org.qaqrevival.amr.ui.symbol
import org.qaqrevival.amr.ui.typeIcon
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
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

/**
 * A page's type tabs and, at their end, the switch between whole mods and single parts. Both are
 * lists of the one page, so turning between them rebuilds nothing else.
 *
 * @param parts which list is shown; null on a page that has nothing to take apart.
 */
@Composable
internal fun PartModeRow(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, parts: Boolean?, onMode: (Boolean) -> Unit) {
    if (tabs.size < 2 && parts == null) return
    Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tabs.size > 1) PageTabs(tabs, selected, onSelect, Modifier.weight(1f).clipScrollableContainer(Orientation.Horizontal))
        else Spacer(Modifier.weight(1f))
        if (parts != null) PageToggle(
            stringResource(if (parts) R.string.parts_by else R.string.parts_whole), { onMode(!parts) },
            modifier = Modifier.padding(start = 2.dp, end = 12.dp), rule = tabs.size > 1,
        )
    }
}

// ---- what the parts are --------------------------------------------------------------------------

private val numbers = Regex("""\d+""")
private fun sortPart(name: String) = numbers.replace(name) { it.value.padStart(8, '0') }
private val outfitKinds = listOf(BundleParts.ART, BundleParts.BATTLE, BundleParts.BASE, BundleParts.DYNAMIC)
/** An operator's looks, then a story's pictures, then the portraits both have. */
private val categories = listOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.CG, ContentTypes.STORY)

private fun category(key: String): String = when (key.substringBefore(':')) {
    BundleParts.CG -> ContentTypes.CG
    BundleParts.STORY -> ContentTypes.STORY
    else -> key.substringAfter(':').let { if ('#' in it || '@' in it) ContentTypes.SKIN else ContentTypes.ORIGINAL }
}

/** The stories that show a part; a picture several stories share changes in all of them. */
internal fun keyStories(amr: AmrController, logical: String, key: String): List<String> = when (key.substringBefore(':')) {
    BundleParts.CG -> amr.resources.pictureStories(key.substringAfter(':')).ifEmpty { amr.resources.storyIds(logical) }
    BundleParts.STORY -> amr.resources.storyIds(logical)
    else -> emptyList()
}

/** Story backgrounds are pictures too, listed apart from the scenes that are drawn for a story. */
private const val SCENES = "scenes"

private fun PartSlot.isBackground(): Boolean = kind == BundleParts.CG && storyBackground(subject, logical) != null

@Composable
private fun sectionLabel(section: PartSection): String = when (section.key) {
    SCENES -> stringResource(R.string.content_scene)
    in categories -> stringResource(ContentTypes.label(section.key))
    else -> outfitName(section.key)
}

/** @param logical the bundle the part is in, where a picture's folder says what it is. */
@Composable
internal fun partLabel(key: String, logical: String? = null): String {
    val id = key.substringAfter(':')
    return when (key.substringBefore(':')) {
        BundleParts.BATTLE -> stringResource(R.string.parts_battle)
        BundleParts.BASE -> stringResource(R.string.parts_base)
        BundleParts.DYNAMIC -> stringResource(R.string.content_dynamic)
        BundleParts.STORY -> resourceName("avg/characters/$id.ab")
        BundleParts.CG -> resourceName((logical?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() } ?: "avg/images") + "/$id.ab")
        else -> {
            val stage = when (id.substringAfterLast('_')) {
                "1" -> R.string.viewer_stage_default
                "1+" -> R.string.viewer_stage_elite1
                "2" -> R.string.viewer_stage_elite2
                else -> null
            }
            listOfNotNull(stage?.let { stringResource(it) }, stringResource(R.string.parts_art)).joinToString(" · ")
        }
    }
}

/** Whose part it is: the operator and outfit, or the story. */
@Composable
private fun partOwner(logical: String, key: String): String {
    val amr = LocalAmr.current
    return when (key.substringBefore(':')) {
        BundleParts.CG -> keyStories(amr, logical, key).singleOrNull()?.let { storyTitle(it) } ?: stringResource(ContentTypes.label(ContentTypes.CG))
        BundleParts.STORY -> stringResource(ContentTypes.label(ContentTypes.STORY))
        else -> {
            val operator = LogicalPath.characterIds(logical).firstNotNullOfOrNull { amr.operator(it) }
            listOfNotNull(operator?.let { operatorName(it) }, outfitName(outfitKey(amr, partOutfit(key)))).distinct().joinToString(" · ")
        }
    }
}

/** A mod is told from another of the same name by its author, else by when it was imported. */
@Composable
internal fun versionName(mod: LibraryMod, others: List<PartVersion>): String {
    val name = mod.info.name
    if (others.count { it.mod.info.name == name } < 2) return name
    return "$name · " + mod.info.author.ifEmpty { dateTime(mod.info.importedAt) }
}

internal class PartSection(val key: String, val category: String, val slots: List<PartSlot>)

/**
 * The parts a page manages, by outfit (or by kind for story pictures and portraits).
 *
 * @param versions every version of every bundle involved, also from mods the page does not list:
 * switching one part must let the others of that bundle be.
 * @param covered the page's mods that are listed here part by part; the rest are managed whole.
 */
internal class PartsModel(val versions: List<PartVersion>, val sections: List<PartSection>, val covered: Set<String>) {
    val types: Set<String> = sections.mapTo(hashSetOf()) { it.category }
    /** Parts with several versions in use at once. */
    val conflicts: List<PartSlot> = sections.flatMap { section -> section.slots.filter { it.conflicting } }
    fun shown(type: String?): List<PartSection> = if (type == null) sections else sections.filter { it.category == type }
}

internal class LoadedParts(val versions: List<PartVersion>)

/** Every mod's versions for the bundles at [paths]. Reading is cached, so only a first visit waits. */
@Composable
internal fun rememberVersions(paths: Set<String>): LoadedParts? {
    val amr = LocalAmr.current
    val library by amr.mods.collectAsState()
    val relevant = remember(library, paths) { library.filter { it.partFile()?.logical?.lowercase() in paths } }
    val inputs = remember(relevant) { relevant.map { it.id to it.info.files.single() } }
    var options by remember { mutableStateOf<Map<String, List<PartOption>>?>(null) }
    LaunchedEffect(inputs) {
        options = withContext(Dispatchers.IO) {
            relevant.associate { mod ->
                mod.id to try {
                    amr.modParts(mod)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
    }
    return remember(relevant, options) {
        val loaded = options ?: return@remember null
        val versions = relevant.flatMap { mod ->
            val entries = loaded[mod.id].orEmpty()
            val all = entries.flatMapTo(linkedSetOf()) { it.linked }
            entries.map { PartVersion(mod, it, all) }
        }
        LoadedParts(versions)
    }
}

/**
 * The parts of [mods]; null while their bundles are read for the first time.
 *
 * @param game also lists what the game has for this [ViewerTarget] and no mod changes yet, so
 * the page shows what is still left to do. They join the list once the game has been read.
 */
@Composable
internal fun rememberParts(mods: List<LibraryMod>, storyId: String? = null, game: String? = null): PartsModel? {
    val amr = LocalAmr.current
    val ids = remember(mods) { mods.mapTo(hashSetOf()) { it.id } }
    val paths = remember(mods) { mods.mapNotNullTo(hashSetOf()) { it.partFile()?.logical?.lowercase() } }
    val loaded = rememberVersions(paths)
    val access by amr.access.collectAsState()
    val status by amr.game.collectAsState()
    val own by produceState(emptyList<PartRef>(), game, access, status.versionId) {
        if (game != null) value = try {
            amr.gameParts(game)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    return remember(loaded, own, ids, storyId, amr.resources) {
        loaded ?: return@remember null
        val offered = partSlots(loaded.versions).filter { slot ->
            slot.offers.any { it.mod.id in ids } && (storyId == null || storyId == UNASSIGNED ||
                keyStories(amr, slot.logical, slot.key).let { it.isEmpty() || storyId in it })
        }
        val known = offered.mapTo(hashSetOf()) { PartRef(it.logical, it.key) }
        val slots = offered + own.filter { it !in known }.map { PartSlot(it.logical, it.key, emptyList()) }
        val grouped = slots.groupBy {
            when {
                it.kind in outfitKinds -> outfitKey(amr, partOutfit(it.key))
                it.isBackground() -> SCENES
                else -> category(it.key)
            }
        }
        val kinds = categories.flatMap { if (it == ContentTypes.CG) listOf(it, SCENES) else listOf(it) }
        val outfits = outfitOrder(amr, grouped.keys.filter { it !in kinds })
        val sections = (outfits + kinds.filter { it in grouped }).map { key ->
            val list = grouped.getValue(key).sortedWith(compareBy({ outfitKinds.indexOf(it.kind) }, { sortPart(it.subject) }, { it.logical }))
            PartSection(key, category(list.first().key), list)
        }.sortedBy { categories.indexOf(it.category) }
        PartsModel(loaded.versions, sections, offered.flatMapTo(hashSetOf()) { slot -> slot.offers.map { it.mod.id } }.apply { retainAll(ids) })
    }
}

private fun apply(amr: AmrController, actions: StoryActions, slots: Collection<PartSlot>, changes: Map<String, PartChange>) {
    if (changes.isEmpty()) return
    val shared = slots.flatMapTo(linkedSetOf()) { slot -> keyStories(amr, slot.logical, slot.key).takeIf { it.size > 1 }.orEmpty() }
    actions.applyParts(changes, shared) {}
}

// ---- thumbnails ----------------------------------------------------------------------------------

private val drawn = java.util.concurrent.ConcurrentHashMap<String, File>()

/** A still of the part itself, as [modId] has it or as the game does; its kind's icon until it is drawn. */
@Composable
internal fun PartThumbnail(modId: String?, logical: String, key: String, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    val amr = LocalAmr.current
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
private fun PartLine(title: String, summary: String, accent: Boolean, modifier: Modifier = Modifier, opens: Boolean = false, tags: @Composable () -> Unit = {}) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            // A name that leads somewhere carries its arrow, wherever the line ends.
            if (opens) Icon(symbol(MiuixIcons.Symbol.ChevronForward), contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(start = 2.dp).size(14.dp))
        }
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

/**
 * The parts of [parts] as rows under their outfits. A row shows the part as it is in use now and
 * opens its page, where the versions are compared and picked.
 */
internal fun LazyListScope.partSections(parts: PartsModel, type: String?) {
    val sections = parts.shown(type)
    if (parts.conflicts.isNotEmpty()) item("part-conflicts") { ConflictNotice(parts) }
    for (section in sections) {
        item("part-header:${section.key}") { PartHeader(parts, section) }
        items(section.slots.size, key = { "part:${section.slots[it].logical}|${section.slots[it].key}" }) { i ->
            val slot = section.slots[i]
            val navigator = LocalNavigator.current
            val amr = LocalAmr.current
            val applied by amr.applied.collectAsState()
            val update by amr.update.collectAsState()
            val current = slot.effective
            Row(
                Modifier.cardSegment(i, section.slots.size).conflictHighlight(slot.conflicting)
                    .clickable { navigator.push(Route.Part(slot.logical, slot.key)) }
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PartThumbnail(current?.mod?.id, slot.logical, slot.key, Modifier.size(56.dp))
                Spacer(Modifier.width(12.dp))
                PartLine(
                    partLabel(slot.key, slot.logical),
                    current?.let { versionName(it.mod, slot.offers) }
                        ?: stringResource(if (slot.offers.isEmpty()) R.string.parts_none else R.string.parts_original),
                    accent = current != null, modifier = Modifier.weight(1f),
                ) {
                    val status = current?.let { statusOf(it.mod, applied, update) }
                    if (slot.conflicting) Tag(stringResource(R.string.mod_conflict_tag), color = AmrColors.Danger)
                    else if (status?.needsAttention == true) StatusTag(status)
                }
                if (slot.offers.isNotEmpty()) Text(
                    stringResource(R.string.parts_versions, slot.offers.size + 1),
                    style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp),
                )
                Chevron()
            }
        }
        item("part-gap:${section.key}") { Spacer(Modifier.size(AmrDimens.Gap)) }
    }
}

@Composable
private fun PartHeader(parts: PartsModel, section: PartSection) {
    val amr = LocalAmr.current
    val actions = LocalStoryActions.current
    val busy by amr.progress.collectAsState()
    val label = sectionLabel(section)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 28.dp, end = AmrDimens.Page), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MiuixTheme.textStyles.subtitle, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onBackgroundVariant, modifier = Modifier.weight(1f))
        val changed = section.slots.filter { it.selected.isNotEmpty() }
        if (section.slots.any { it.offers.isNotEmpty() }) InlineAction(
            stringResource(R.string.parts_restore),
            { apply(amr, actions, changed, restoreChanges(parts.versions, changed)) },
            enabled = changed.isNotEmpty() && busy == null,
        )
    }
}

// ---- parts several mods are on for ---------------------------------------------------------------

/** Says how many parts have several mods on at once, and opens the sheet that settles them. */
@Composable
private fun ConflictNotice(parts: PartsModel) {
    var resolving by remember { mutableStateOf(false) }
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().conflictHighlight(true).padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.parts_conflict_count, parts.conflicts.size),
                style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
            )
            InlineAction(stringResource(R.string.parts_resolve), { resolving = true }, tone = ActionTone.Danger)
        }
    }
    PartConflictSheet(resolving, parts.versions, parts.conflicts) { resolving = false }
}

/** The versions of the bundles at [files], and of them the parts several mods are on for; null while read. */
@Composable
internal fun rememberPartConflicts(files: Collection<String>): Pair<List<PartVersion>, List<PartSlot>>? {
    val paths = remember(files) { files.mapTo(hashSetOf()) { it.lowercase() } }
    val loaded = rememberVersions(paths)
    return remember(loaded) { loaded?.let { parts -> parts.versions to partSlots(parts.versions).filter { it.conflicting } } }
}

/**
 * The parts several mods are on for, each with those mods to pick one from. Unlike the sheet for
 * whole mods, the ones not picked stay on for their other parts and only give this one up.
 * Nothing changes until it is saved.
 */
@Composable
internal fun PartConflictSheet(show: Boolean, versions: List<PartVersion>, slots: List<PartSlot>, onDismiss: () -> Unit) {
    val amr = LocalAmr.current
    val actions = LocalStoryActions.current
    val busy by amr.progress.collectAsState()
    // One keeper a part: to begin with, the one that shows now.
    val keep = remember(show, slots.map { it.logical to it.key }) {
        androidx.compose.runtime.mutableStateMapOf<String, String>().apply {
            for (slot in slots) slot.effective?.let { put("${slot.logical}|${slot.key}", it.mod.id) }
        }
    }
    AmrSheet(
        show = show,
        title = stringResource(R.string.parts_conflict),
        onDismissRequest = onDismiss,
        confirm = stringResource(R.string.action_save),
        // What is being written now may be one of these mods; the choice is made from where that leaves them.
        confirmEnabled = busy == null,
        onConfirm = {
            val chosen = slots.mapNotNull { slot -> slot.selected.firstOrNull { it.mod.id == keep["${slot.logical}|${slot.key}"] } }
            apply(amr, actions, slots, keepChanges(versions, chosen))
            onDismiss()
        },
    ) {
        LazyColumn(Modifier.fillMaxWidth()) {
            item("summary") {
                Text(
                    stringResource(R.string.parts_conflict_summary),
                    style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = 8.dp),
                )
            }
            items(slots, key = { "${it.logical}|${it.key}" }) { slot ->
                val id = "${slot.logical}|${slot.key}"
                Footnote(listOf(partOwner(slot.logical, slot.key), partLabel(slot.key, slot.logical)).filter { it.isNotEmpty() }.distinct().joinToString(" · "), Modifier.padding(top = 6.dp))
                Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
                    for (version in slot.selected) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            PartThumbnail(version.mod.id, slot.logical, slot.key, Modifier.size(44.dp), corner = 10.dp)
                            Spacer(Modifier.width(10.dp))
                            PartLine(
                                versionName(version.mod, slot.selected),
                                listOfNotNull(version.mod.info.author.takeIf { it.isNotBlank() }, dateTime(version.mod.info.importedAt)).joinToString(" · "),
                                accent = false, modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Switch(checked = keep[id] == version.mod.id, onCheckedChange = { on -> if (on) keep[id] = version.mod.id })
                        }
                    }
                }
            }
        }
    }
}

// ---- a mod's own parts ---------------------------------------------------------------------------

/**
 * What [mod] changes, part by part, under its main switch: each row shows the mod's version of
 * the part and opens the page that compares it with the others. A mod of several parts gets a
 * switch per part, to use some of it only.
 */
@Composable
internal fun ModParts(mod: LibraryMod) {
    val amr = LocalAmr.current
    val actions = LocalStoryActions.current
    val navigator = LocalNavigator.current
    val busy by amr.progress.collectAsState()
    val parts = rememberParts(remember(mod.id, mod.info.files) { listOf(mod) }) ?: return
    val count = parts.sections.sumOf { it.slots.size }
    if (count == 0) return
    for (section in parts.sections) {
        val heading = stringResource(R.string.parts_section)
        val label = sectionLabel(section)
        Section(if (parts.sections.size == 1) heading else "$heading · $label") {
            for (slot in section.slots) {
                val mine = slot.offers.firstOrNull { it.mod.id == mod.id } ?: continue
                val used = mine.selected(emptyMap())
                val other = slot.selected.lastOrNull { it.mod.id != mod.id }
                Row(
                    Modifier.fillMaxWidth().clickable { navigator.push(Route.Part(slot.logical, slot.key)) }
                        .padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PartThumbnail(mod.id, slot.logical, slot.key, Modifier.size(56.dp))
                    Spacer(Modifier.width(12.dp))
                    PartLine(
                        partLabel(slot.key, slot.logical),
                        if (used) stringResource(R.string.parts_in_use)
                        else stringResource(R.string.parts_current, other?.let { versionName(it.mod, slot.offers) } ?: stringResource(R.string.parts_original)),
                        accent = used, modifier = Modifier.weight(1f),
                    )
                    if (count > 1) {
                        Switch(
                            checked = used,
                            onCheckedChange = { on -> apply(amr, actions, listOf(slot), partChanges(parts.versions, mine, on)) },
                            enabled = busy == null,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    } else {
                        Chevron()
                    }
                }
            }
        }
    }
}

// ---- one part and its versions -------------------------------------------------------------------

/**
 * One part of the game and what can stand in it: the game's own and every mod's version, each
 * with the full preview, the one in use first. Picking one takes effect at once.
 */
@Composable
fun PartPage(logical: String, key: String) {
    val amr = LocalAmr.current
    val actions = LocalStoryActions.current
    val navigator = LocalNavigator.current
    val applied by amr.applied.collectAsState()
    val update by amr.update.collectAsState()
    val busy by amr.progress.collectAsState()
    val path = logical.lowercase()
    val loaded = rememberVersions(remember(path) { setOf(path) })
    // A part no mod changes still has the game's own to look at.
    val slot = remember(loaded, path, key) {
        loaded?.let { partSlots(it.versions).firstOrNull { slot -> slot.logical == path && slot.key == key } ?: PartSlot(path, key, emptyList()) }
    }
    // The order is the one the page opened with: a pick moves the mark, not the cards under the finger.
    val first = remember(slot != null) { slot?.selected?.mapTo(hashSetOf()) { it.mod.id }.orEmpty() }
    val settings by amr.settings.collectAsState()
    val record = applied.bundles[path]
    val cache = remember(settings.quality, record) { ViewerCache() }

    FullscreenHost {
        CompositionLocalProvider(LocalViewerCache provides cache) {
            PageScaffold(title = partLabel(key, path), subtitle = partOwner(path, key), onBack = { navigator.pop() }) { padding, modifier ->
                LazyColumn(modifier = modifier, contentPadding = padding) {
                    if (loaded == null || slot == null) {
                        item { Footnote(stringResource(R.string.viewer_loading)) }
                        return@LazyColumn
                    }
                    val selected = slot.selected
                    val versions = loaded.versions
                    val conflict = slot.conflicting
                    val showing = slot.effective
                    val current = showing?.let { ViewerTarget.mod(it.mod.id) } ?: ViewerTarget.original(path)
                    val game = ViewerTarget.bundle(path)
                    val displayed = if ((record?.enhancedPages ?: 0) > 0) game else current
                    item("quality") { TextureQualityAction(path, key, current) }
                    val compare: @Composable (String) -> Unit = { target ->
                        if (target != current) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                InlineAction(stringResource(R.string.compare_active), {
                                    navigator.push(Route.Compare(path, key, current, target))
                                }, Modifier.weight(1f, fill = false), enabled = busy == null, tone = ActionTone.Primary)
                                InlineAction(stringResource(R.string.quality_compare), {
                                    navigator.push(Route.Compare(path, key, target))
                                }, enabled = busy == null)
                            }
                        }
                    }
                    if (conflict) item("conflict") {
                        Text(
                            stringResource(R.string.parts_conflict_hint, selected.size),
                            style = MiuixTheme.textStyles.footnote1, color = AmrColors.Danger,
                            modifier = Modifier.padding(horizontal = 28.dp).padding(bottom = AmrDimens.Gap),
                        )
                    }
                    val original: LazyListScope.() -> Unit = {
                        item("original") {
                            // Going back to the game's own takes along what the version in use shares with other parts.
                            val linked = selected.flatMapTo(linkedSetOf()) { it.part.linked } - key
                            VersionCard(
                                title = stringResource(R.string.parts_original),
                                summary = stringResource(R.string.parts_original_summary),
                                used = selected.isEmpty(),
                                enabled = busy == null,
                                note = linkedNote(linked),
                                onUse = { apply(amr, actions, listOf(slot), restoreChanges(versions, listOf(slot))) },
                            ) {
                                val target = ViewerTarget.original(path)
                                compare(target)
                                PartPreview(if (current == target) displayed else target, setOf(key))
                            }
                        }
                    }
                    val cards: LazyListScope.(List<PartVersion>) -> Unit = { list ->
                        items(list, key = { it.mod.id }) { version ->
                            val used = version in selected
                            val status = if (used) statusOf(version.mod, applied, update) else null
                            VersionCard(
                                title = versionName(version.mod, slot.offers),
                                summary = listOfNotNull(version.mod.info.author.takeIf { it.isNotBlank() }, dateTime(version.mod.info.importedAt)).joinToString(" · "),
                                used = used,
                                // Of several in use, any can be made the only one; the others give this part up.
                                contested = used && conflict,
                                showing = version === showing,
                                enabled = busy == null,
                                note = linkedNote(version.part.linked - key),
                                onUse = { apply(amr, actions, listOf(slot), partChanges(versions, version, true)) },
                                onOpen = { navigator.push(Route.Mod(version.mod.id)) },
                                tags = { if (status?.needsAttention == true && !conflict) StatusTag(status) },
                            ) {
                                val target = ViewerTarget.mod(version.mod.id)
                                compare(target)
                                PartPreview(if (current == target) displayed else target, setOf(key))
                            }
                        }
                    }
                    // What is in use leads; the game's own comes before the candidates not in use.
                    cards(slot.offers.filter { it.mod.id in first })
                    original()
                    cards(slot.offers.filter { it.mod.id !in first })
                    if (slot.offers.isEmpty()) item("none") { Footnote(stringResource(R.string.parts_none), Modifier.padding(top = 4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun linkedNote(keys: Set<String>): String? {
    if (keys.isEmpty()) return null
    val separator = listSeparator()
    val names = keys.map { partLabel(it) }.distinct().joinToString(separator)
    return stringResource(R.string.parts_linked_with, names)
}

/** One version: what it is, whether it is the one in use, and its preview. */
@Composable
private fun VersionCard(
    title: String,
    summary: String,
    used: Boolean,
    enabled: Boolean,
    contested: Boolean = false,
    showing: Boolean = false,
    note: String?,
    onUse: () -> Unit,
    onOpen: (() -> Unit)? = null,
    tags: @Composable () -> Unit = {},
    preview: @Composable () -> Unit,
) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().conflictHighlight(contested).padding(start = 16.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PartLine(
                title, summary, accent = false, opens = onOpen != null, tags = tags,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(enabled = onOpen != null) { onOpen?.invoke() }.padding(vertical = 6.dp),
            )
            Spacer(Modifier.width(8.dp))
            when {
                contested -> {
                    ConflictTags(conflict = true, active = showing)
                    InlineAction(stringResource(R.string.parts_keep), onUse, Modifier.padding(start = 6.dp), enabled = enabled, tone = ActionTone.Primary)
                }
                used -> Tag(stringResource(R.string.parts_in_use), Modifier.padding(end = 4.dp), color = AmrColors.Success)
                else -> InlineAction(stringResource(R.string.parts_use), onUse, enabled = enabled, tone = ActionTone.Primary)
            }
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
