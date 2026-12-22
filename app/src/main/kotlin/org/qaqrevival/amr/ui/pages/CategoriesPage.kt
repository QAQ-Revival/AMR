package org.qaqrevival.amr.ui.pages

import androidx.annotation.StringRes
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
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CancellationException
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.WHOLE_FILE
import org.qaqrevival.amr.library.hasParts
import org.qaqrevival.amr.ui.Section
import org.qaqrevival.amr.ui.listSeparator
import org.qaqrevival.amr.viewer.ViewerTarget
import top.yukonga.miuix.kmp.preference.ArrowPreference
import org.qaqrevival.amr.ui.Footnote
import org.qaqrevival.amr.viewer.PartStill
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
import org.qaqrevival.amr.ui.subjectSection
import org.qaqrevival.amr.ui.categoryCounts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageSearch
import org.qaqrevival.amr.ui.PageSwitch
import org.qaqrevival.amr.ui.PageFilters
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Subject
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.subjectName
import org.qaqrevival.amr.ui.subjectOf
import org.qaqrevival.amr.ui.subjectsOf
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/** What a list of the game's things shows: those with versions, or everything the game has. */
internal enum class ListFilter(@StringRes val label: Int) {
    WITH_MODS(R.string.filter_with_mods),
    ALL(R.string.filter_all),
    USED(R.string.filter_enabled),
}

/**
 * The second tab: the operators as they always were, or the game files of one other kind that mods
 * were made for (NPC portraits, CGs, music…), picked in a row of their own above. The row shows
 * only once there is a mod of another kind.
 */
@Composable
fun CategoriesPage() {
    val amr = LocalAmr.current
    val mods by amr.mods.collectAsState()
    val operators by amr.operators.collectAsState()
    val counts = remember(mods, operators, amr.resources) {
        val ids = operators.mapTo(HashSet()) { it.id }
        categoryCounts(mods, ids, amr.resources)
    }
    var category by rememberSaveable { mutableStateOf(Category.OPERATORS) }
    // Every category is offered, also one without a mod yet: the list says what kinds there are.
    val shown = Category.entries
    val current = category
    // The categories are changed from the title itself, which keeps the filters to one row.
    val switch = run {
        PageSwitch(
            stringResource(R.string.categories_switch),
            shown.map { c ->
                val count = counts.getValue(c).let {
                    val label = when (c) {
                        Category.OPERATORS -> R.string.operators_category_subtitle
                        Category.STORY -> R.string.stories_subtitle
                        else -> R.string.subjects_subtitle
                    }
                    stringResource(label, it.subjects, it.mods)
                }
                DropdownItem(text = stringResource(c.label), selected = c == current, summary = count, onClick = { category = c })
            },
        )
    }
    // Each category starts at the top instead of inheriting another category's collapsed title.
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    pages.SaveableStateProvider(current.name) {
        when (current) {
            Category.OPERATORS -> OperatorsPage(switch)
            Category.STORY -> StoriesPage(switch)
            else -> SubjectsPage(current, switch)
        }
    }
}


/** A name the catalog gives the file, for a search that does not draw every row to ask for it. */
private fun catalogName(catalog: ResourceCatalog, key: String): String? {
    val stem = key.substringAfterLast('/').removeSuffix(".ab")
    return catalog.gameName(key) ?: catalog.cardName(stem) ?: catalog.enemyName(stem) ?: catalog.backgroundName(stem) ?: catalog.themeName(stem) ?: catalog.musicName(stem)
}

/**
 * The files of [category]: those with mods, or under "all" everything the game has of the kind,
 * which shows what there is still no mod for. Unrecognised ABs are grouped under Other.
 */
@Composable
private fun SubjectsPage(category: Category, switch: PageSwitch?) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val operators by amr.operators.collectAsState()
    val access by amr.access.collectAsState()
    val status by amr.game.collectAsState()
    val recent = remember(category) { navigator.recent() }
    val all = remember(mods, category, operators, recent) {
        subjectsOf(mods, category, operators.mapTo(HashSet()) { it.id }).sortedByDescending { recent[it.key] ?: 0 }
    }
    // Do not remember an empty inventory as the user's choice while Mods are still loading.
    var chosenFilter by rememberSaveable(category) { mutableStateOf<ListFilter?>(null) }
    val filter = chosenFilter ?: if (all.isEmpty()) ListFilter.ALL else ListFilter.WITH_MODS
    val types = category.types
    val game by produceState(emptyList<Subject>(), types, access, status.versionId, recent) {
        value = try {
            val paths = amr.gameSubjects(types)
            withContext(Dispatchers.Default) {
                paths.sortedByDescending { recent[it] ?: 0 }.map { Subject(it, it, ContentTypes.classify(it), emptyList()) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    val everything = remember(all, game) {
        val known = all.mapTo(hashSetOf()) { it.key }
        all + game.filter { it.key !in known }
    }
    // What kinds the list has (music, story sounds, enemy sounds…), to keep to one of them.
    var section by rememberSaveable(category) { mutableStateOf<Int?>(null) }
    val kinds = remember(all, everything, filter) {
        (if (filter == ListFilter.ALL) everything else all).distinctBy(::subjectSection)
            .sortedWith(compareBy({ ContentTypes.ALL.indexOf(it.type) }, { subjectSection(it) })).map(::subjectSection)
    }
    val current = section?.takeIf { it in kinds }
    val visible = remember(all, everything, filter, current) {
        when (filter) {
            ListFilter.WITH_MODS -> all
            ListFilter.ALL -> everything
            ListFilter.USED -> all.filter { it.used > 0 }
        }.filter { current == null || subjectSection(it) == current }
    }
    // The sections stand in the order the menu names them, whichever file a switch brings to the top.
    val sections = remember(visible, kinds) { visible.groupBy(::subjectSection).let { found -> kinds.mapNotNull { kind -> found[kind]?.let { kind to it } }.sortedByDescending { (_, rows) -> rows.any { it.mods.isNotEmpty() } } } }
    // Names of the files with mods, which are few; the others are named as their rows are drawn.
    val names = HashMap<String, String>(all.size)
    for (subject in all) names[subject.key] = subjectName(subject)
    val withMods = remember(all) { all.flatMap { it.mods }.distinctBy { it.id }.size }
    PageScaffold(
        title = stringResource(category.label),
        subtitle = if (game.isEmpty()) stringResource(R.string.subjects_subtitle, all.size, withMods)
            else stringResource(R.string.subjects_all_subtitle, everything.size, all.size),
        main = true,
        startAlignedTitle = true,
        scrollKey = Triple(category, filter, current),
        switch = switch,
        search = PageSearch(stringResource(R.string.subjects_search_hint)) { query ->
            val q = query.trim().lowercase()
            if (q.isEmpty()) return@PageSearch
            val found = everything.filter {
                names[it.key].orEmpty().lowercase().contains(q) || it.key.contains(q) || amr.resources.members[it.key].orEmpty().any { name -> name.contains(q, true) } || it.mods.any { m -> m.info.name.lowercase().contains(q) } ||
                    (it.mods.isEmpty() && catalogName(amr.resources, it.key)?.lowercase()?.contains(q) == true)
            }
            if (found.isEmpty()) item("empty") { EmptyState(stringResource(R.string.subjects_search_empty), icon = MiuixIcons.Symbol.Backup) }
            items(found, key = { it.key }) { SubjectRow(it, names[it.key], Modifier.padding(bottom = 8.dp)) { navigator.push(Route.Subject(it.key)) } }
        },
        pinned = {
            PageFilters(
                ListFilter.entries.map { stringResource(it.label) }, filter.ordinal, { chosenFilter = ListFilter.entries[it] },
                options = listOf(stringResource(R.string.filter_all_types)) + kinds.map { stringResource(it) },
                picked = kinds.indexOf(current) + 1,
                onPick = { section = kinds.getOrNull(it - 1) },
                defaultLabel = stringResource(R.string.filter_type),
            )
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (visible.isEmpty()) item("empty") { EmptyState(stringResource(R.string.subjects_empty), icon = MiuixIcons.Symbol.Backup) }
            for ((title, files) in sections) {
                if (current == null) item("section:$title") { SmallTitle(stringResource(title)) }
                items(files, key = { it.key }) { subject ->
                    SubjectRow(subject, names[subject.key], Modifier.padding(bottom = 8.dp)) { navigator.push(Route.Subject(subject.key)) }
                }
            }
        }
    }
}

/** A file: the picture of the version in use, else of one there is, else the game's own; its name, and how many versions it has. */
@Composable
private fun SubjectRow(subject: Subject, name: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val lead = subject.mods.firstOrNull { it.inUse } ?: subject.mods.firstOrNull()
    Card(
        modifier = modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SubjectPicture(subject, lead, Modifier.size(52.dp), corner = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name ?: subjectName(subject), style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                SubjectTags(subject)
            }
        }
    }
}

@Composable
private fun SubjectPicture(subject: Subject, lead: LibraryMod?, modifier: Modifier, corner: Dp) {
    val logical = subject.logical
    when {
        lead != null -> ModThumbnail(lead, modifier, corner = corner)
        logical != null -> PartThumbnail(null, logical.lowercase(), PartStill.FILE, modifier, corner = corner)
    }
}

@Composable
private fun SubjectTags(subject: Subject) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (subject.mods.isEmpty()) Tag(stringResource(R.string.parts_none))
        else Tag(pluralStringResource(R.plurals.operator_mods, subject.mods.size, subject.mods.size))
        if (subject.used == 1) Tag(stringResource(R.string.parts_in_use), color = AmrColors.Success)
        else if (subject.used > 1) Tag(stringResource(R.string.subject_enabled, subject.used), color = AmrColors.Success)
    }
}

/**
 * One game file: the versions of it, or of each of its parts when it is made of parts. A file of
 * the game without a version is still a page: the game's own copy to look at.
 */
@Composable
fun SubjectPage(key: String) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val subject = remember(mods, key) {
        subjectOf(mods, key) ?: Subject(key, key.takeIf { !it.startsWith("?") }, ContentTypes.classify(key), emptyList())
    }
    val logical = subject.logical
    val title = subjectName(subject)
    val section = stringResource(subjectSection(subject))
    if (logical != null && !hasParts(logical)) {
        PartPage(logical, WHOLE_FILE, title, section) {
            // What a file that holds many things has in it, by the game's own names.
            amr.resources.members[subject.key]?.let { names -> item("members") { Footnote(names.joinToString(listSeparator()), Modifier.padding(bottom = AmrDimens.Gap)) } }
        }
        return
    }
    val parts = rememberParts(subject.mods)
    PageScaffold(title = title, subtitle = section, onBack = { navigator.pop() }) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (logical != null) item("game-files") {
                Section {
                    ArrowPreference(
                        title = stringResource(R.string.viewer_game_open),
                        summary = stringResource(R.string.viewer_file_open_summary),
                        onClick = { navigator.push(Route.Viewer(ViewerTarget.bundle(logical))) },
                    )
                }
            }
            if (logical != null) partSections(parts, null) else unmatchedVersions(subject.mods)
            if (subject.mods.isEmpty()) item("none") { EmptyState(stringResource(R.string.parts_none), icon = MiuixIcons.Symbol.Backup) }
        }
    }
}
