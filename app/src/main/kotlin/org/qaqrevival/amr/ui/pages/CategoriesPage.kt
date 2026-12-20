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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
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
import org.qaqrevival.amr.ui.categoryCount
import org.qaqrevival.amr.ui.EmptyState
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.LocalNavigator
import org.qaqrevival.amr.ui.ModCard
import org.qaqrevival.amr.ui.ModCardStyle
import org.qaqrevival.amr.ui.ModThumbnail
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.PageSearch
import org.qaqrevival.amr.ui.PageSwitch
import org.qaqrevival.amr.ui.PageTabs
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
import top.yukonga.miuix.kmp.icon.symbol.Tags
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

internal enum class SubjectFilter(@StringRes val label: Int) {
    ALL(R.string.subject_filter_all),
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
        Category.entries.associateWith { categoryCount(mods, it, ids, amr.resources) }
    }
    var category by rememberSaveable { mutableStateOf(Category.OPERATORS) }
    val shown = remember(counts) { Category.entries.filter { it == Category.OPERATORS || counts.getValue(it).subjects > 0 } }
    val current = if (category in shown) category else Category.OPERATORS
    // The categories are changed from the top bar, which keeps the filters to one row.
    val switch = if (shown.size > 1) {
        PageSwitch(
            MiuixIcons.Symbol.Tags,
            stringResource(R.string.tab_categories),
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
    } else {
        null
    }
    // Each category starts at the top instead of inheriting another category's collapsed title.
    key(current) {
        when (current) {
            Category.OPERATORS -> OperatorsPage(switch)
            Category.STORY -> StoriesPage(switch)
            else -> SubjectsPage(current, switch)
        }
    }
}

/** The files of [category] with mods, to filter down to those switched on, or on more than once. */
@Composable
private fun SubjectsPage(category: Category, switch: PageSwitch?) {
    val amr = LocalAmr.current
    val navigator = LocalNavigator.current
    val mods by amr.mods.collectAsState()
    val operators by amr.operators.collectAsState()
    var filter by rememberSaveable(category) { mutableStateOf(SubjectFilter.ALL) }
    val all = remember(mods, category, operators) { subjectsOf(mods, category, operators.mapTo(HashSet()) { it.id }) }
    val visible = remember(all, filter) {
        when (filter) {
            SubjectFilter.ALL -> all
            SubjectFilter.ENABLED -> all.filter { it.enabled > 0 }
            SubjectFilter.STACKED -> all.filter { it.stacked }
        }
    }
    val names = HashMap<String, String>(all.size)
    for (subject in all) names[subject.key] = subjectName(subject)
    PageScaffold(
        title = stringResource(category.label),
        subtitle = stringResource(R.string.subjects_subtitle, all.size, all.flatMap { it.mods }.distinctBy { it.id }.size),
        main = true,
        startAlignedTitle = true,
        scrollKey = category to filter,
        switch = switch,
        search = PageSearch(stringResource(R.string.subjects_search_hint)) { query ->
            val q = query.trim().lowercase()
            if (q.isEmpty()) return@PageSearch
            val found = all.filter { names[it.key].orEmpty().lowercase().contains(q) || it.key.contains(q) || it.mods.any { m -> m.info.name.lowercase().contains(q) } }
            if (found.isEmpty()) item("empty") { EmptyState(stringResource(R.string.subjects_search_empty), icon = MiuixIcons.Symbol.Backup) }
            items(found, key = { it.key }) { SubjectRow(it, names[it.key].orEmpty(), Modifier.padding(bottom = 8.dp)) { navigator.push(Route.Subject(it.key)) } }
        },
        pinned = {
            PageTabs(SubjectFilter.entries.map { stringResource(it.label) }, filter.ordinal, { filter = SubjectFilter.entries[it] }, Modifier.padding(bottom = 8.dp))
        },
    ) { padding, modifier ->
        LazyColumn(modifier = modifier, contentPadding = padding) {
            if (visible.isEmpty()) item("empty") { EmptyState(stringResource(R.string.subjects_empty), icon = MiuixIcons.Symbol.Backup) }
            for ((section, files) in visible.groupBy(::subjectSection)) {
                item("section:$section") { SmallTitle(stringResource(section)) }
                items(files, key = { it.key }) { subject ->
                    SubjectRow(subject, names[subject.key].orEmpty(), Modifier.padding(bottom = 8.dp)) { navigator.push(Route.Subject(subject.key)) }
                }
            }
        }
    }
}

/** A file with mods: a mod's picture, the file's name, how many mods and how many are on; several on at once stand out. */
@Composable
private fun SubjectRow(subject: Subject, name: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val lead = subject.mods.firstOrNull { it.enabled } ?: subject.mods.first()
    Card(
        modifier = modifier.padding(horizontal = AmrDimens.Page).fillMaxWidth(),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ModThumbnail(lead, Modifier.size(52.dp), corner = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(pluralStringResource(R.plurals.operator_mods, subject.mods.size, subject.mods.size))
                    when {
                        subject.stacked -> Tag(stringResource(R.string.subject_stacked, subject.enabled), color = AmrColors.Warning)
                        subject.enabled > 0 -> Tag(stringResource(R.string.subject_enabled, subject.enabled), color = AmrColors.Success)
                    }
                }
            }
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
    val subject = remember(mods, key) { subjectOf(mods, key) }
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
                item("mods") { SmallTitle(stringResource(R.string.group_count, stringResource(R.string.subject_mods), subject.mods.size)) }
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
            ModThumbnail(subject.mods.firstOrNull { it.enabled } ?: subject.mods.first(), Modifier.size(64.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    subject.logical?.substringAfterLast('/') ?: subject.key.removePrefix("?"),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(stringResource(ContentTypes.label(subject.type)))
                    Tag(pluralStringResource(R.plurals.operator_mods, subject.mods.size, subject.mods.size))
                    when {
                        subject.stacked -> Tag(stringResource(R.string.subject_stacked, subject.enabled), color = AmrColors.Warning)
                        subject.enabled > 0 -> Tag(stringResource(R.string.subject_enabled, subject.enabled), color = AmrColors.Success)
                    }
                }
            }
        }
    }
}
