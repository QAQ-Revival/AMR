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
import org.qaqrevival.amr.ui.LocalStoryActions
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
import org.qaqrevival.amr.ui.ModCard
import org.qaqrevival.amr.ui.ModCardStyle
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageSearch
import org.qaqrevival.amr.ui.PageSwitch
import org.qaqrevival.amr.ui.PageFilters
import org.qaqrevival.amr.ui.Route
import org.qaqrevival.amr.ui.Subject
import org.qaqrevival.amr.ui.Tag
import org.qaqrevival.amr.ui.statusOf
import org.qaqrevival.amr.ui.subjectName
import org.qaqrevival.amr.ui.subjectOf
import org.qaqrevival.amr.ui.subjectsOf
import org.qaqrevival.amr.ui.viewer.FullscreenHost
import org.qaqrevival.amr.ui.viewer.GamePreview
import org.qaqrevival.amr.ui.viewer.ModdedAction
import org.qaqrevival.amr.ui.viewer.ModdedSheet
import org.qaqrevival.amr.ui.viewer.rememberModded
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/** What a list of the game's things shows: those mods were made for, or everything the game has. */
internal enum class ListFilter(@StringRes val label: Int) {
    WITH_MODS(R.string.filter_with_mods),
    ALL(R.string.filter_all),
    ENABLED(R.string.subject_filter_enabled),
    STACKED(R.string.subject_filter_stacked),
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
            ListFilter.ENABLED -> all.filter { it.enabled > 0 }
            ListFilter.STACKED -> all.filter { it.stacked }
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

/**
 * A file: a mod's picture (the game's own where there is no mod), its name, how many mods there
 * are and how many are on; several on at once stand out.
 */
@Composable
private fun SubjectRow(subject: Subject, name: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val lead = subject.mods.firstOrNull { it.enabled } ?: subject.mods.firstOrNull()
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
private fun SubjectTags(subject: Subject, type: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (type) Tag(stringResource(ContentTypes.label(subject.type)))
        if (subject.mods.isEmpty()) Tag(stringResource(R.string.parts_none))
        else Tag(pluralStringResource(R.plurals.operator_mods, subject.mods.size, subject.mods.size))
        when {
            subject.stacked -> Tag(stringResource(R.string.subject_stacked, subject.enabled), color = AmrColors.Warning)
            subject.enabled > 0 -> Tag(stringResource(R.string.subject_enabled, subject.enabled), color = AmrColors.Success)
        }
    }
}

/**
 * One game file and every mod made for it, like an operator's page: the game's own copy to look
 * at, a warning when several mods are on at once, then the mods with their switches.
 */
@Composable
fun SubjectPage(key: String) {
    val storyActions = LocalStoryActions.current
    val showMenu = rememberModMenu()
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val applied by amr.applied.collectAsState()
    val update by amr.update.collectAsState()
    // A file of the game without a mod is still a page: the game's own copy to look at.
    val subject = remember(mods, key) {
        subjectOf(mods, key) ?: key.takeIf { !it.startsWith("?") }?.let { Subject(it, it, ContentTypes.classify(it), emptyList()) }
    }
    val modded = rememberModded(listOfNotNull(subject?.logical))
    var managing by remember(key) { mutableStateOf(false) }
    FullscreenHost {
        PageScaffold(
            title = subject?.let { subjectName(it) } ?: key.substringAfterLast('/'),
            subtitle = subject?.let { stringResource(subjectSection(it)) }.orEmpty(),
            onBack = { navigator.pop() },
            actions = { if (modded.isNotEmpty()) ModdedAction(modded) { managing = true } },
        ) { padding, modifier ->
            LazyColumn(modifier = modifier, contentPadding = padding) {
                if (subject == null) {
                    item("gone") { EmptyState(stringResource(R.string.subjects_empty), icon = MiuixIcons.Symbol.Backup) }
                    return@LazyColumn
                }
                item("header") { SubjectHeader(subject) }
                subject.logical?.let { logical ->
                    item("game") { GamePreview(logical, title = stringResource(R.string.viewer_game_open)) }
                }
                if (subject.mods.isEmpty()) item("none") { Footnote(stringResource(R.string.parts_none), Modifier.padding(top = 4.dp)) }
                else item("mods") { SmallTitle(stringResource(R.string.group_count, stringResource(R.string.subject_mods), subject.mods.size)) }
                items(subject.mods, key = { it.id }) { mod ->
                    ModCard(
                        mod = mod,
                        status = statusOf(mod, applied, update),
                        conflict = org.qaqrevival.amr.ui.hasConflict(mod, applied),
                        style = ModCardStyle.IN_TYPE,
                        onClick = { navigator.push(Route.Mod(mod.id)) },
                        onLongPress = { showMenu(mod.id) },
                        onToggle = { storyActions.setEnabled(listOf(mod.id), it) },
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
        }
        ModdedSheet(managing, modded) { managing = false }
    }
}

@Composable
private fun SubjectHeader(subject: Subject) {
    Card(Modifier.padding(horizontal = AmrDimens.Page).padding(bottom = AmrDimens.Gap).fillMaxWidth()) {
        Row(Modifier.padding(AmrDimens.Card), verticalAlignment = Alignment.CenterVertically) {
            SubjectPicture(subject, subject.mods.firstOrNull { it.enabled } ?: subject.mods.firstOrNull(), Modifier.size(64.dp), corner = 12.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    LocalAmr.current.resources.members[subject.key]?.joinToString("、") ?: subjectName(subject),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                SubjectTags(subject, type = true)
            }
        }
    }
}
