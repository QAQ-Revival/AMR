package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod

/**
 * Browse by operator or story, and by game file within the remaining sections.
 */
enum class Category(@StringRes val label: Int, val types: Set<String>) {
    OPERATORS(R.string.category_operators, emptySet()),
    STORY(R.string.category_story, setOf(ContentTypes.STORY, ContentTypes.CG)),
    NAMECARDS(R.string.category_namecard, setOf(ContentTypes.NAMECARD)),
    INTERFACE(R.string.category_interface, setOf(ContentTypes.HOME, ContentTypes.AVATAR, ContentTypes.UI)),
    AUDIO(R.string.category_audio, setOf(ContentTypes.MUSIC, ContentTypes.SOUND)),
    OTHER(R.string.category_other, setOf(ContentTypes.CHIBI, ContentTypes.ENEMY, ContentTypes.EFFECT, ContentTypes.OTHER)),
}

/**
 * A game file and the versions made for it. [key] is its game path in lower case, or the file's own
 * name when the path is unknown.
 */
class Subject(val key: String, val logical: String?, val type: String, val mods: List<LibraryMod>) {
    val used: Int = mods.count { it.inUse }
}

/** The game file a version is for, as [Subject.key]. */
fun subjectKey(mod: LibraryMod): String =
    mod.info.file.let { it.logical?.lowercase() ?: ("?" + it.origin.ifEmpty { it.path }.lowercase()) }

private fun allSubjects(mods: List<LibraryMod>): List<Subject> = mods.groupBy(::subjectKey).map { (key, members) ->
    val logical = members.first().info.file.logical
    Subject(key, logical, ContentTypes.classify(logical), members)
}

/** The files of [category] that have versions, most of them in use first. */
fun subjectsOf(mods: List<LibraryMod>, category: Category, operatorIds: Set<String>? = null): List<Subject> {
    if (category == Category.OPERATORS) return emptyList()
    return allSubjects(mods).filter { it.belongsTo(category, operatorIds) }.sortedWith(compareByDescending<Subject> { it.used }.thenBy { it.key })
}

private val operatorTypes = setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC, ContentTypes.VOICE)
private fun Subject.belongsTo(category: Category, operatorIds: Set<String>?) =
    type in category.types || (category == Category.OTHER && type in operatorTypes &&
        mods.none { mod -> mod.info.characters.any { operatorIds == null || it in operatorIds } })

/** The menu only needs counts. Group files once without sorting every category's rows. */
fun categoryCounts(mods: List<LibraryMod>, operatorIds: Set<String>, catalog: ResourceCatalog): Map<Category, CategoryCount> {
    val subjects = allSubjects(mods)
    return Category.entries.associateWith { category ->
        if (category == Category.OPERATORS || category == Category.STORY) categoryCount(mods, category, operatorIds, catalog)
        else {
            val owners = hashSetOf<String>()
            var count = 0
            for (subject in subjects) if (subject.belongsTo(category, operatorIds)) {
                count++
                subject.mods.mapTo(owners) { it.id }
            }
            CategoryCount(count, owners.size)
        }
    }
}

/** All versions for the file [key]. */
fun subjectOf(mods: List<LibraryMod>, key: String): Subject? = allSubjects(mods.filter { subjectKey(it) == key }).firstOrNull()

data class CategoryCount(val subjects: Int, val mods: Int)

/** Counts things with versions; a version several of them share is counted once. */
fun categoryCount(
    mods: List<LibraryMod>, category: Category, operatorIds: Set<String>,
    catalog: ResourceCatalog = ResourceCatalog(),
): CategoryCount {
    if (category == Category.OPERATORS) {
        val owned = mods.filter { it.info.characters.any(operatorIds::contains) }
        return CategoryCount(owned.flatMap { it.info.characters }.filter(operatorIds::contains).distinct().size, owned.distinctBy { it.id }.size)
    }
    if (category == Category.STORY) {
        val ids = mutableSetOf<String>()
        val owners = mutableSetOf<String>()
        for (mod in mods) {
            val file = mod.info.file
            if (ContentTypes.classify(file.logical) !in category.types) continue
            owners += mod.id
            ids += catalog.storyIds(file.logical, file.delta).ifEmpty { listOf(UNASSIGNED) }
        }
        return CategoryCount(ids.size, owners.size)
    }
    val subjects = subjectsOf(mods, category, operatorIds)
    return CategoryCount(subjects.size, subjects.flatMap { it.mods }.distinctBy { it.id }.size)
}
