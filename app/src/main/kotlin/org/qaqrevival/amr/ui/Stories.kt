package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.unity.ark.LogicalPath

enum class StoryKind(@StringRes val label: Int) {
    MAIN(R.string.story_main), ACTIVITY(R.string.story_activity), ROGUE(R.string.story_rogue),
    RECORD(R.string.story_record), OTHER(R.string.content_other),
}

internal const val UNASSIGNED = "unassigned"

fun storyKind(id: String): StoryKind = when {
    id == UNASSIGNED -> StoryKind.OTHER
    id.startsWith("main_") -> StoryKind.MAIN
    id.startsWith("rogue_") -> StoryKind.ROGUE
    id.startsWith("story_") -> StoryKind.RECORD
    else -> StoryKind.ACTIVITY
}

private val digits = Regex("""\d+""")
private fun naturalKey(value: String) = digits.replace(value) { it.value.padStart(8, '0') }
private val storyOrder = compareBy<String>({ storyKind(it).ordinal }, { naturalKey(it) })

fun resourceStem(path: String): String = LogicalPath.of(path).substringAfterLast('/').substringBeforeLast('.')

/** Match the entire variant, including its number. Only expression suffixes are stripped at generation. */
fun ResourceCatalog.storyIds(logical: String?, delta: List<Long>? = null): List<String> {
    val path = logical?.lowercase() ?: return emptyList()
    return when (ContentTypes.classify(path)) {
        ContentTypes.STORY -> portraits[resourceStem(path)].orEmpty()
        ContentTypes.CG -> pictureStories(resourceStem(path), delta)
        else -> emptyList()
    }
}

fun ResourceCatalog.storyIds(mod: ModInfo): List<String> =
    mod.files.flatMap { storyIds(it.logical, it.delta) }.distinct().sortedWith(storyOrder)

@Composable
fun storyTitle(id: String): String = LocalAmr.current.resources.titles[id] ?: stringResource(R.string.story_unknown)

/** A story is a view over the files. Nothing about ownership, switches or conflicts is copied. */
class StoryGroup(val id: String, val files: List<Subject>) {
    val kind = storyKind(id)
    val mods = files.flatMap { it.mods }.distinctBy { it.id }
    val enabled = mods.count { it.enabled }
    val stacked = files.any { it.stacked }
    val types = files.groupBy { it.type }.mapValues { (_, subjects) ->
        subjects.flatMap { it.mods }.distinctBy { it.id }
    }
}

/** Every story the game has, in its own order: those with mods as [groups] has them, the others without files. */
fun allStories(groups: List<StoryGroup>, catalog: ResourceCatalog): List<StoryGroup> {
    val known = groups.mapTo(hashSetOf()) { it.id }
    return (groups + catalog.titles.keys.filter { it !in known }.map { StoryGroup(it, emptyList()) }).sortedWith(compareByDescending<StoryGroup> { it.files.isNotEmpty() }.thenBy(storyOrder) { it.id })
}

fun storyGroups(subjects: List<Subject>, catalog: ResourceCatalog): List<StoryGroup> {
    val groups = mutableMapOf<String, MutableList<Subject>>()
    val ordered = subjects.map { naturalKey(it.key) to it }.sortedWith(compareBy({ it.second.type != ContentTypes.CG }, { it.first }))
    for ((_, subject) in ordered) {
        val byStory = mutableMapOf<String, MutableList<LibraryMod>>()
        for (mod in subject.mods) {
            val delta = mod.info.files.firstOrNull { it.logical.equals(subject.logical, true) }?.delta
            for (id in catalog.storyIds(subject.logical, delta).ifEmpty { listOf(UNASSIGNED) }) {
                byStory.getOrPut(id) { ArrayList() } += mod
            }
        }
        for ((id, mods) in byStory) {
            val file = if (mods.size == subject.mods.size) subject else Subject(subject.key, subject.logical, subject.type, mods)
            groups.getOrPut(id) { ArrayList() } += file
        }
    }
    return groups.keys.sortedWith(storyOrder).map { StoryGroup(it, groups.getValue(it)) }
}
