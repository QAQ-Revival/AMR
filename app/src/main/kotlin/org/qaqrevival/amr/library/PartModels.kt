package org.qaqrevival.amr.library

import kotlinx.serialization.Serializable
import org.qaqrevival.amr.unity.merge.BundleParts

/** The UI never stores object IDs as an instruction to the merger. Only stable keys are saved. */
@Serializable
data class PartOption(val key: String, val linked: Set<String> = setOf(key)) {
    val kind get() = key.substringBefore(':')
    val subject get() = key.substringAfter(':')
}

/**
 * The parts of one mod to have in use from now on.
 *
 * @param from the parts it had in use when this was worked out. A change made from a state that
 * is no longer the mod's is not applied: it would undo what was switched meanwhile.
 */
data class PartChange(val fileSha1: String, val keys: Set<String>, val from: Set<String>? = null)

/** One part of a game file, named as [PartOption] names it. */
data class PartRef(val logical: String, val key: String)

private val partTypes = setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC, ContentTypes.CG, ContentTypes.STORY)

fun LibraryMod.partFile(): ModFile? = info.files.singleOrNull()?.takeIf {
    it.kind == FileKind.BUNDLE && it.logical != null &&
        ContentTypes.classify(it.logical) in partTypes
}

/** A shared changed object makes two otherwise separate choices inseparable. */
fun groupParts(objects: Map<String, Set<Long>>): List<PartOption> {
    val group = objects.keys.associateWith { linkedSetOf(it) }.toMutableMap()
    val first = mutableMapOf<Long, String>()
    for ((key, ids) in objects) for (id in ids) {
        val other = first.putIfAbsent(id, key) ?: continue
        val a = group.getValue(key)
        val b = group.getValue(other)
        if (a === b) continue
        a.addAll(b)
        for (member in b) group[member] = a
    }
    return group.values.distinct().map { PartOption(it.min(), it) }
}

class PartVersion(val mod: LibraryMod, val part: PartOption, val all: Set<String>) {
    val logical = mod.info.files.single().logical!!.lowercase()
    val slot = "$logical|${part.key}"
    val active: Set<String> get() = if (!mod.enabled) emptySet() else mod.state.parts ?: all
    fun selected(draft: Map<String, Set<String>>) = (draft[mod.id] ?: active).containsAll(part.linked)
}

/** One selected version per part. Leave every other part and every unrelated file as it was. */
fun selectPart(
    draft: Map<String, Set<String>>, versions: List<PartVersion>, chosen: PartVersion, enabled: Boolean,
): Map<String, Set<String>> {
    val next = draft.toMutableMap()
    for (version in versions) {
        if (version.logical != chosen.logical || version.part.linked.none { it in chosen.part.linked }) continue
        if (!enabled && version.mod.id != chosen.mod.id) continue
        val id = version.mod.id
        val before = next[id] ?: version.active
        val after = if (enabled && id == chosen.mod.id) before + version.part.linked else before - version.part.linked
        if (after == version.active) next.remove(id) else next[id] = after
    }
    return next
}

/**
 * One asset of the game and every version mods offer of it. A version whose mod changed objects
 * that parts share carries those parts too, and they switch together.
 */
class PartSlot(val logical: String, val key: String, val offers: List<PartVersion>) {
    val kind: String get() = key.substringBefore(':')
    val subject: String get() = key.substringAfter(':')

    /** The versions in use; none means the game's own. */
    val selected: List<PartVersion> get() = offers.filter { it.selected(emptyMap()) }

    /** Several versions are in use at once: they are laid over each other and only one shows. */
    val conflicting: Boolean get() = selected.size > 1

    /** The version that shows: of several in use, the one laid on last. */
    val effective: PartVersion? get() = selected.maxWithOrNull(compareBy({ it.mod.state.priority }, { it.mod.info.importedAt }))
}

fun partSlots(versions: List<PartVersion>): List<PartSlot> {
    val offers = LinkedHashMap<Pair<String, String>, MutableList<PartVersion>>()
    for (version in versions) for (key in version.part.linked) offers.getOrPut(version.logical to key) { ArrayList() } += version
    return offers.map { (id, list) -> PartSlot(id.first, id.second, list) }
}

/** Switches [chosen] on or off, as one change: other versions of the parts it carries give way. */
fun partChanges(versions: List<PartVersion>, chosen: PartVersion, enabled: Boolean): Map<String, PartChange> =
    changesOf(versions, selectPart(emptyMap(), versions, chosen, enabled))

/** Gives [slots] back to the game: every version in use for them is switched off. */
fun restoreChanges(versions: List<PartVersion>, slots: Collection<PartSlot>): Map<String, PartChange> {
    var draft = emptyMap<String, Set<String>>()
    for (slot in slots) for (version in slot.offers) {
        if (version.selected(draft)) draft = selectPart(draft, versions, version, false)
    }
    return changesOf(versions, draft)
}

/** Keeps each of [keep] for its part; whatever else is in use for those parts gives them up. */
fun keepChanges(versions: List<PartVersion>, keep: Collection<PartVersion>): Map<String, PartChange> {
    var draft = emptyMap<String, Set<String>>()
    for (version in keep) draft = selectPart(draft, versions, version, true)
    return changesOf(versions, draft)
}

private fun changesOf(versions: List<PartVersion>, draft: Map<String, Set<String>>): Map<String, PartChange> {
    val byMod = versions.associateBy { it.mod.id }
    return draft.mapNotNull { (id, keys) -> byMod[id]?.let { id to PartChange(it.mod.info.files.single().sha1, keys, it.active) } }.toMap()
}

/** Artwork stages share their outfit's heading, as its models and animated artwork do. */
fun partOutfit(key: String): String {
    val subject = key.substringAfter(':')
    val stage = key.startsWith(BundleParts.ART + ":") && subject.substringAfterLast('_') in listOf("1", "1+", "2")
    return if (stage) subject.substringBeforeLast('_') else subject
}
