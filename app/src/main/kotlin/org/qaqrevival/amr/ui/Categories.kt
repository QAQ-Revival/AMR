package org.qaqrevival.amr.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.unity.ark.LogicalPath

/**
 * What the second tab is browsed by. Operators come first and keep their own page; the others
 * list the game files mods were made for, which belong to no operator (NPCs, CGs, music…).
 */
enum class Category(@StringRes val label: Int, val types: Set<String>) {
    OPERATORS(R.string.category_operators, emptySet()),
    STORY(R.string.category_story, setOf(ContentTypes.STORY)),
    CG(R.string.category_cg, setOf(ContentTypes.CG)),
    AUDIO(R.string.category_audio, setOf(ContentTypes.MUSIC, ContentTypes.SOUND)),
    INTERFACE(R.string.category_interface, setOf(ContentTypes.HOME, ContentTypes.NAMECARD, ContentTypes.AVATAR, ContentTypes.UI)),
    OTHER(R.string.category_other, setOf(ContentTypes.CHIBI, ContentTypes.ENEMY, ContentTypes.EFFECT, ContentTypes.OTHER)),
}

/**
 * A game file and the mods made for it. [key] is its game path in lower case, or the file's own
 * name when the path is unknown.
 */
class Subject(val key: String, val logical: String?, val type: String, val mods: List<LibraryMod>) {
    val enabled: Int get() = mods.count { it.enabled }

    /** More than one mod is on for the file: they stack, and often only one is wanted. */
    val stacked: Boolean get() = enabled > 1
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
private fun allSubjects(mods: List<LibraryMod>): List<Subject> {
    val groups = LinkedHashMap<String, Pair<ModFile?, MutableList<LibraryMod>>>()
    for (mod in mods) {
        if (mod.info.files.isEmpty()) groups.getOrPut("?" + mod.id) { null to ArrayList() }.second += mod
        for (file in mod.info.files.distinctBy(::subjectKey)) {
            groups.getOrPut(subjectKey(file)) { file to ArrayList() }.second += mod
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
    val operatorTypes = setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC, ContentTypes.VOICE)
    return allSubjects(mods).filter { subject ->
        val known = subject.mods.any { mod -> mod.info.characters.any { operatorIds == null || it in operatorIds } }
        subject.type in category.types || (category == Category.OTHER && subject.type in operatorTypes && !known)
    }.sortedWith(compareByDescending<Subject> { it.stacked }.thenByDescending { it.enabled }.thenBy { it.key })
}

/** All mods for the file [key]. */
fun subjectOf(mods: List<LibraryMod>, key: String): Subject? = allSubjects(mods).firstOrNull { it.key == key }

data class CategoryCount(val subjects: Int, val mods: Int)

/** Counts objects with mods; a shared mod is counted once even when it belongs to several objects. */
fun categoryCount(mods: List<LibraryMod>, category: Category, operatorIds: Set<String>): CategoryCount {
    if (category == Category.OPERATORS) {
        val owned = mods.filter { it.info.characters.any(operatorIds::contains) }
        return CategoryCount(owned.flatMap { it.info.characters }.filter(operatorIds::contains).distinct().size, owned.distinctBy { it.id }.size)
    }
    val subjects = subjectsOf(mods, category, operatorIds)
    return CategoryCount(subjects.size, subjects.flatMap { it.mods }.distinctBy { it.id }.size)
}

private val NPC = Regex("""avg_npc_(\d+)(?:_(\d+))?""")

/**
 * What a file is called in lists: the operator and number of a story portrait (`子月 1`),
 * `NPC 083` for an NPC's, else the file's name.
 */
@Composable
fun subjectName(subject: Subject): String {
    val amr = LocalAmr.current
    val stem = (subject.logical ?: subject.key.removePrefix("?"))
        .substringAfterLast('/').substringBeforeLast('.')
    if (subject.type == ContentTypes.STORY) {
        NPC.find(stem)?.let { m ->
            return stringResource(R.string.subject_npc, m.groupValues[1]) + (m.groupValues[2].takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
        }
        val operator = LogicalPath.characterIds(stem).firstNotNullOfOrNull { amr.operator(it) }
        if (operator != null) {
            val number = stem.substringAfterLast('_').takeIf { it.all(Char::isDigit) }
            return operatorName(operator) + (number?.let { " $it" } ?: "")
        }
    }
    return stem
}
