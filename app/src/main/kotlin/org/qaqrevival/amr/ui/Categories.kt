package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModFile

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
 * A game file and the mods made for it. [key] is its game path in lower case, or the file's own
 * name when the path is unknown.
 */
class Subject(val key: String, val logical: String?, val type: String, val mods: List<LibraryMod>) {
    val enabled: Int get() = mods.count { it.enabled }

    /** More than one mod is on for the file: they stack, and often only one is wanted. */
    val stacked: Boolean get() {
        if (enabled < 2) return false
        val seen = hashSetOf<String>()
        for (mod in mods) if (mod.enabled) {
            val parts = mod.state.parts ?: return true
            if (parts.any { !seen.add(it) }) return true
        }
        return false
    }
}

/** Older records can mark an AB as RAW; its known game path still identifies the subject. */
private fun subjectFile(mod: LibraryMod) =
    mod.info.files.firstOrNull { it.kind == FileKind.BUNDLE } ?: mod.info.files.firstOrNull()

private fun subjectKey(file: ModFile): String =
    file.logical?.lowercase() ?: ("?" + file.origin.ifEmpty { file.path }.lowercase())

/** The game file a mod is for, as [Subject.key]. */
fun subjectKey(mod: LibraryMod): String {
    val file = subjectFile(mod) ?: return "?" + mod.id
    return subjectKey(file)
}

/** Every game file stays reachable while a legacy multi-file mod is being upgraded. */
private fun allSubjects(mods: List<LibraryMod>, only: String? = null): List<Subject> {
    val groups = LinkedHashMap<String, Pair<ModFile?, MutableList<LibraryMod>>>()
    for (mod in mods) {
        if (mod.info.files.isEmpty() && (only == null || only == "?" + mod.id)) groups.getOrPut("?" + mod.id) { null to ArrayList() }.second += mod
        for (file in mod.info.files) {
            val key = subjectKey(file)
            if (only != null && key != only) continue
            val items = groups.getOrPut(key) { file to ArrayList() }.second
            if (items.lastOrNull() !== mod) items += mod
        }
    }
    return groups.map { (key, pair) ->
        val (file, members) = pair
        Subject(key, file?.logical, ContentTypes.classify(file?.logical), members)
    }
}

/** The files of [category] that have mods, most mods switched on first. */
fun subjectsOf(mods: List<LibraryMod>, category: Category, operatorIds: Set<String>? = null): List<Subject> {
    if (category == Category.OPERATORS) return emptyList()
    return allSubjects(mods).filter { it.belongsTo(category, operatorIds) }.sortedWith(compareByDescending<Subject> { it.stacked }.thenByDescending { it.enabled }.thenBy { it.key })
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

/** All mods for the file [key]. */
fun subjectOf(mods: List<LibraryMod>, key: String): Subject? = allSubjects(mods, key).firstOrNull()

data class CategoryCount(val subjects: Int, val mods: Int)

/** Counts objects with mods; a shared mod is counted once even when it belongs to several objects. */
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
        for (mod in mods) for (file in mod.info.files) {
            if (ContentTypes.classify(file.logical) !in category.types) continue
            owners += mod.id
            ids += catalog.storyIds(file.logical, file.delta).ifEmpty { listOf(UNASSIGNED) }
        }
        return CategoryCount(ids.size, owners.size)
    }
    val subjects = subjectsOf(mods, category, operatorIds)
    return CategoryCount(subjects.size, subjects.flatMap { it.mods }.distinctBy { it.id }.size)
}
