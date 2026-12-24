package org.qaqrevival.amr.ui.pages

import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.SectionTitle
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
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.WHOLE_FILE
import org.qaqrevival.amr.ui.keyStories
import org.qaqrevival.amr.ui.allStories
import org.qaqrevival.amr.ui.cardColumns
import org.qaqrevival.amr.ui.cards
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
import org.qaqrevival.amr.ui.AmrColors
import org.qaqrevival.amr.ui.AmrDimens
import org.qaqrevival.amr.ui.Category
import org.qaqrevival.amr.catalog.StoryPortraits
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.PageFilters
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageSearch
import org.qaqrevival.amr.ui.PageSwitch
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.StoryGroup
import org.qaqrevival.amr.ui.StoryKind
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.storyGroups
import org.qaqrevival.amr.ui.storyTitle
import org.qaqrevival.amr.ui.subjectsOf
import org.qaqrevival.amr.viewer.ViewerTarget
import top.yukonga.miuix.kmp.basic.Card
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
        ListFilter.USED -> all.filter { it.used > 0 }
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
        val columns = cardColumns()
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (visible.isEmpty()) item { EmptyState(stringResource(R.string.subjects_empty), icon = MiuixIcons.Symbol.Backup) }
            for ((section, groups) in visible.groupBy { it.kind }) {
                if (current == null) item("section:$section") { SectionTitle(stringResource(section.label)) }
                cards(groups, columns, key = { it.id }) { StoryRow(it) }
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
                    if (group.used > 0) Tag(stringResource(R.string.subject_enabled, group.used), color = AmrColors.Success)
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
 * A picture this story shows, from one of its versions. An album's first picture would do for one
 * story only: the chapters that share the album would all show it, whatever they use of it.
 */
@Composable
private fun StoryCover(group: StoryGroup, lead: LibraryMod, modifier: Modifier) {
    val amr = LocalAmr.current
    val cover = remember(group, amr.resources) {
        val shown = group.types[ContentTypes.CG].orEmpty().sortedByDescending { it.inUse }.flatMap { mod ->
            mod.info.slots.filter { it.key != WHOLE_FILE && group.id in keyStories(amr, it.logical, it.key) }.map { mod.id to it }
        }
        // A scene drawn for the story, before a background it has in common with others.
        shown.firstOrNull { (_, part) -> storyBackground(part.subject, part.logical) == null } ?: shown.firstOrNull()
    }
    if (cover == null) ModThumbnail(lead, modifier, corner = 10.dp)
    else PartThumbnail(cover.first, cover.second.logical, cover.second.key, modifier, corner = 10.dp)
}

/** What a story shows, like an operator: its pictures, backgrounds and portraits, each with its versions. */
@Composable
fun StoryPage(id: String) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val group = rememberStories().firstOrNull { it.id == id }
    var filter by rememberSaveable(id) { mutableStateOf<String?>(null) }
    val count = group?.mods?.size ?: 0
    val known = id in amr.resources.titles
    // Everything the story shows is listed, with or without a version for it.
    val mods = group?.mods.orEmpty()
    val parts = rememberParts(mods, storyId = id, game = ViewerTarget.story(id).takeIf { known })
    val current = filter?.takeIf { it in parts.types }
    PartsPanes(Route.Story(id), parts, current) { PageScaffold(
        title = storyTitle(id),
        subtitle = pluralStringResource(R.plurals.operator_mods, count, count),
        onBack = { navigator.pop() },
        pinned = { TypeTabs(parts.types, current) { filter = it } },
        scrollKey = current,
    ) { padding, modifier ->
        val columns = cardColumns(max = 2)
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (group == null && !known) {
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
            if (parts.sections.isEmpty()) item("parts-none") { EmptyState(stringResource(R.string.parts_none), icon = MiuixIcons.Symbol.Backup) }
            partSections(parts, current, columns)
        }
    } }
}
