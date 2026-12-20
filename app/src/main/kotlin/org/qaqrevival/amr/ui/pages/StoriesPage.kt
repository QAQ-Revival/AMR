package org.qaqrevival.amr.ui.pages

import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.UNASSIGNED
import top.yukonga.miuix.kmp.preference.ArrowPreference
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.ui.allStories
import org.qaqrevival.amr.viewer.PartStill
import org.qaqrevival.amr.ui.storyBackground
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.partFile
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.Category
import org.qaqrevival.amr.catalog.StoryPortraits
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.LocalStoryActions
import org.qaqrevival.amr.ui.ModCard
import org.qaqrevival.amr.ui.ModCardStyle
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.PageFilters
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageSearch
import org.qaqrevival.amr.ui.PageSwitch
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.StoryGroup
import org.qaqrevival.amr.ui.StoryKind
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.hasConflict
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.storyGroups
import org.qaqrevival.amr.ui.storyTitle
import org.qaqrevival.amr.ui.resourceName
import org.qaqrevival.amr.ui.subjectsOf
import org.qaqrevival.amr.ui.viewer.ModdedAction
import org.qaqrevival.amr.viewer.ViewerTarget
import org.qaqrevival.amr.ui.viewer.ModdedSheet
import org.qaqrevival.amr.ui.viewer.rememberModded
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Composable
private fun rememberStories(): List<StoryGroup> {
    val amr = LocalAmr.current
    val mods by amr.mods.collectAsState()
    return remember(mods, amr.resources) { storyGroups(subjectsOf(mods, Category.STORY), amr.resources) }
}

@Composable
fun StoriesPage(switch: PageSwitch?) {
    val amr = LocalAmr.current
    val all = rememberStories()
    val count = remember(all) { all.flatMap { it.mods }.distinctBy { it.id }.size }
    // Under "all", every story the game has: also those nothing was made for yet.
    val navigator = LocalNavigator.current
    val recent = remember(navigator) { navigator.recent() }
    val everything = remember(all, amr.resources, recent) {
        allStories(all, amr.resources).sortedWith(compareByDescending<StoryGroup> { it.mods.isNotEmpty() }.thenByDescending { recent[it.id] ?: 0 })
    }
    var chosenFilter by rememberSaveable { mutableStateOf<ListFilter?>(null) }
    val filter = chosenFilter ?: if (all.isEmpty()) ListFilter.ALL else ListFilter.WITH_MODS
    var kind by rememberSaveable { mutableStateOf<StoryKind?>(null) }
    val listed = when (filter) {
        ListFilter.WITH_MODS -> all
        ListFilter.ALL -> everything
        ListFilter.ENABLED -> all.filter { it.enabled > 0 }
        ListFilter.STACKED -> all.filter { it.stacked }
    }
    val kinds = (if (filter == ListFilter.ALL) everything else all).map { it.kind }.distinct().sortedBy { it.ordinal }
    val current = kind?.takeIf { it in kinds }
    val visible = listed.filter { current == null || it.kind == current }
    val operators by amr.operators.collectAsState()
    val searchText = remember(all, operators, amr.resources) {
        all.associate { group ->
            group.id to buildString {
                appendLine(amr.resources.titles[group.id].orEmpty())
                appendLine(group.id)
                for (file in group.files) {
                    appendLine(file.key)
                    if (file.type == ContentTypes.STORY) {
                        val stem = file.key.substringAfterLast('/').substringBefore('.')
                        StoryPortraits.npcNames[StoryPortraits.identity(stem)]?.let { appendLine(it) }
                    }
                    for (mod in file.mods) {
                        appendLine(mod.info.name)
                        for (id in mod.info.characters) amr.operator(id)?.let { appendLine(it.name); appendLine(it.en) }
                    }
                }
            }
        }
    }
    PageScaffold(
        title = stringResource(R.string.category_story),
        subtitle = if (everything.size > all.size) stringResource(R.string.stories_all_subtitle, everything.size, all.size)
            else stringResource(R.string.stories_subtitle, all.size, count),
        main = true,
        startAlignedTitle = true,
        scrollKey = filter to current,
        switch = switch,
        search = PageSearch(stringResource(R.string.stories_search)) { query ->
            val q = query.trim()
            if (q.isEmpty()) return@PageSearch
            // A story without mods is found by its title or id; there is nothing else of it to search.
            val found = everything.filter { story ->
                searchText[story.id]?.contains(q, ignoreCase = true) ?: (amr.resources.titles[story.id].orEmpty().contains(q, ignoreCase = true) || story.id.contains(q, ignoreCase = true))
            }
            if (found.isEmpty()) item { EmptyState(stringResource(R.string.subjects_search_empty), icon = MiuixIcons.Symbol.Backup) }
            items(found, key = { it.id }) { StoryRow(it) }
        },
        pinned = {
            // One row, as the operators have: the filters, then the kind of story as a menu at its end.
            PageFilters(
                ListFilter.entries.map { stringResource(it.label) }, filter.ordinal, { chosenFilter = ListFilter.entries[it] },
                options = listOf(stringResource(R.string.filter_all_types)) + kinds.map { stringResource(it.label) },
                picked = kinds.indexOfFirst { it == current } + 1,
                onPick = { kind = kinds.getOrNull(it - 1) },
                defaultLabel = stringResource(R.string.filter_type),
            )
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (visible.isEmpty()) item { EmptyState(stringResource(R.string.subjects_empty), icon = MiuixIcons.Symbol.Backup) }
            for ((section, groups) in visible.groupBy { it.kind }) {
                if (current == null) item("section:$section") { SmallTitle(stringResource(section.label)) }
                items(groups, key = { it.id }) { StoryRow(it) }
            }
        }
    }
}

@Composable
private fun StoryRow(group: StoryGroup) {
    val navigator = LocalNavigator.current
    val lead = group.types[ContentTypes.CG]?.firstOrNull() ?: group.mods.firstOrNull()
    Card(
        modifier = Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = 8.dp).fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = { navigator.push(Route.Story(group.id)) },
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (lead != null) StoryCover(group, lead, Modifier.size(52.dp)) else GameStoryCover(group.id, Modifier.size(52.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(storyTitle(group.id), style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (group.mods.isEmpty()) Tag(stringResource(R.string.parts_none))
                    group.types.forEach { (type, mods) ->
                        val label = if (type == ContentTypes.CG) R.string.story_cg_count else R.string.story_portrait_count
                        Tag(stringResource(label, mods.size))
                    }
                    if (group.stacked) Tag(stringResource(R.string.subject_filter_stacked), color = AmrColors.Warning)
                    else if (group.enabled > 0) Tag(stringResource(R.string.subject_enabled, group.enabled), color = AmrColors.Success)
                }
            }
        }
    }
}

/** A story nothing was made for yet shows a picture of its own from the game, where the game can be read. */
@Composable
private fun GameStoryCover(id: String, modifier: Modifier) {
    val amr = LocalAmr.current
    val access by amr.access.collectAsState()
    val cover by produceState<PartRef?>(null, id, access) {
        value = try {
            val parts = amr.gameParts(ViewerTarget.story(id))
            val pictures = parts.filter { it.key.startsWith("cg:") }
            pictures.firstOrNull { storyBackground(it.key.substringAfter(':'), it.logical) == null } ?: pictures.firstOrNull() ?: parts.firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    val found = cover
    // Until then, and for a story without pictures, the same tile every list has for a picture.
    PartThumbnail(null, found?.logical ?: "avg/images/$id.ab", found?.key ?: PartStill.FILE, modifier, corner = 10.dp)
}

/**
 * A picture this story shows, from one of its mods. An album's first picture would do for one
 * story only: the chapters that share the album would all show it, whatever they use of it.
 */
@Composable
private fun StoryCover(group: StoryGroup, lead: LibraryMod, modifier: Modifier) {
    val amr = LocalAmr.current
    val albums = group.types[ContentTypes.CG].orEmpty()
    val cover by produceState<Triple<String, String, String>?>(null, group.id, albums.map { it.id to it.info.files.firstOrNull()?.sha1 }) {
        value = withContext(Dispatchers.IO) {
            for (mod in albums.take(4)) {
                val logical = mod.partFile()?.logical?.lowercase() ?: continue
                val keys = try {
                    amr.modParts(mod).flatMap { it.linked }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                val own = keys.filter { group.id in keyStories(amr, logical, it) }
                // A scene drawn for the story, before a background it has in common with others.
                val key = own.firstOrNull { storyBackground(it.substringAfter(':'), logical) == null } ?: own.firstOrNull() ?: continue
                return@withContext Triple(mod.id, logical, key)
            }
            null
        }
    }
    val found = cover
    if (found == null) ModThumbnail(lead, modifier, corner = 10.dp)
    else PartThumbnail(found.first, found.second, found.third, modifier, corner = 10.dp)
}

/** Like an operator, one story exposes its mods directly. Shared files keep the same mod ID. */
@Composable
fun StoryPage(id: String) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val actions = LocalStoryActions.current
    val showMenu = rememberModMenu()
    val applied by amr.applied.collectAsState()
    val update by amr.update.collectAsState()
    val group = rememberStories().firstOrNull { it.id == id }
    val settings by amr.settings.collectAsState()
    val all = group?.types.orEmpty()
    var filter by rememberSaveable(id) { mutableStateOf<String?>(null) }
    val modded = rememberModded(group?.files.orEmpty().mapNotNull { it.logical })
    var managing by remember(id) { mutableStateOf(false) }
    val count = group?.mods?.size ?: 0
    // Whole mods or single pictures and portraits: two lists of this one page. By part, a mod
    // that cannot be taken apart is still listed whole under the parts.
    val supportsParts = group?.mods?.any { it.partFile() != null } == true
    // A story nothing was made for yet is its parts as the game has them, and nothing to switch to.
    val bare = group == null && id in amr.resources.titles
    val inParts = (settings.byPart && supportsParts) || bare
    // By part everything the story shows is listed, mod or no mod: its pictures, backgrounds and portraits.
    val parts = if (inParts) rememberParts(group?.mods.orEmpty(), storyId = id, game = ViewerTarget.story(id)) else null
    val listed = remember(all, parts, inParts) {
        if (!inParts) all
        else parts?.let { model -> all.mapValues { (_, list) -> list.filter { it.id !in model.covered } }.filterValues { it.isNotEmpty() } }.orEmpty()
    }
    // The pictures drawn for the story lead, as in the lists; the portraits it shares with others follow.
    val types = remember(listed, parts) { listOf(ContentTypes.CG, ContentTypes.STORY).filter { it in listed || parts?.types?.contains(it) == true } }
    val current = filter?.takeIf { it in types }
    PageScaffold(
        title = storyTitle(id),
        subtitle = pluralStringResource(R.plurals.operator_mods, count, count),
        onBack = { navigator.pop() },
        actions = { if (modded.isNotEmpty()) ModdedAction(modded) { managing = true } },
        pinned = {
            PartModeRow(
                tabs = listOf(stringResource(R.string.filter_all)) + types.map { type ->
                    val label = stringResource(ContentTypes.label(type))
                    if (inParts) label else stringResource(R.string.group_count, label, listed[type]?.size ?: 0)
                }.takeIf { types.size > 1 }.orEmpty(),
                selected = types.indexOf(current) + 1,
                onSelect = { filter = types.getOrNull(it - 1) },
                parts = if (supportsParts) inParts else null,
                onMode = { amr.setByPart(it) },
            )
        },
        scrollKey = inParts to current,
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (group == null && !bare) {
                item { EmptyState(stringResource(R.string.subjects_empty), icon = MiuixIcons.Symbol.Backup) }
                return@LazyColumn
            }
            // The story as the game shows it now, in one place: what is in use, without going down the list.
            if (id != UNASSIGNED) item("game-files") {
                Section {
                    ArrowPreference(
                        title = stringResource(R.string.viewer_game_open),
                        summary = stringResource(R.string.viewer_story_open_summary),
                        onClick = { navigator.push(Route.Viewer(ViewerTarget.story(id))) },
                    )
                }
            }
            if (inParts) {
                if (parts == null) item("parts-loading") { Footnote(stringResource(R.string.viewer_loading), Modifier.padding(top = 8.dp)) }
                else if (bare && parts.sections.isEmpty()) item("parts-none") { EmptyState(stringResource(R.string.parts_none), icon = MiuixIcons.Symbol.Backup) }
                else partSections(parts, current)
            }
            for ((type, list) in listed) {
                if (current != null && current != type) continue
                item("header:$type") { SmallTitle(stringResource(R.string.group_count, stringResource(ContentTypes.label(type)), list.size)) }
                items(list, key = { "$type:${it.id}" }) { mod ->
                    val files = group?.files.orEmpty().filter { it.type == type && mod in it.mods }
                    val logical = files.singleOrNull()?.logical
                    val target = if (logical != null) {
                        resourceName(logical, mod.info.files.firstOrNull { it.logical.equals(logical, true) }?.delta)
                    } else stringResource(R.string.mod_files, files.size)
                    ModCard(
                        mod = mod, style = ModCardStyle.IN_TYPE, target = target,
                        status = statusOf(mod, applied, update), conflict = hasConflict(mod, applied),
                        onClick = { navigator.push(Route.Mod(mod.id)) },
                        onLongPress = { showMenu(mod.id) },
                        onToggle = { actions.setEnabled(listOf(mod.id), it) },
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
        }
    }
    ModdedSheet(managing, modded) { managing = false }
}
