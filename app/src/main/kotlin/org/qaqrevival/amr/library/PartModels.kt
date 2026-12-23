package org.qaqrevival.amr.library

import org.qaqrevival.amr.unity.merge.BundleParts

/** The key of a file that has no parts: it is replaced as a whole. */
const val WHOLE_FILE = "*"

/** One part of a game file: the place a version takes. At most one version holds it, none leaves the game's own. */
data class PartRef(val logical: String, val key: String) {
    val kind: String get() = if (key == WHOLE_FILE) "" else key.substringBefore(':')
    val subject: String get() = key.substringAfter(':')

    /** The two cannot be held by different versions: they are the same part, or one is the whole file. */
    fun overlaps(other: PartRef): Boolean =
        logical == other.logical && (key == other.key || key == WHOLE_FILE || other.key == WHOLE_FILE)
}

private val partTypes = setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC, ContentTypes.CG, ContentTypes.STORY)

/** Whether game files of this kind are made of parts. */
fun hasParts(logical: String?): Boolean = ContentTypes.classify(logical) in partTypes

/** The key of a file that is one part by itself, told from its path; null for a file that must be read to know. */
fun onlyPart(logical: String): String? {
    val path = logical.lowercase()
    val stem = path.substringAfterLast('/').removeSuffix(".ab")
    return when {
        path.startsWith("avg/characters/") -> "${BundleParts.STORY}:$stem"
        path.startsWith("avg/images/") || path.startsWith("avg/backgrounds/") -> "${BundleParts.CG}:$stem"
        ContentTypes.classify(path) == ContentTypes.DYNAMIC -> "${BundleParts.DYNAMIC}:$stem"
        else -> null
    }
}

/** One part of a game file and every version there is of it. */
class PartSlot(val ref: PartRef, val offers: List<LibraryMod>) {
    val logical: String get() = ref.logical
    val key: String get() = ref.key

    val active: List<LibraryMod> = offers.filter { it.inUse }
    /** Representative for a single thumbnail. An empty selection means the original. */
    val chosen: LibraryMod? get() = active.firstOrNull()
}

/**
 * The parts [mods] have versions of, and those of [known] that have none. A version tied to
 * several parts is offered by each of them, and one that is still the whole of a file with parts
 * by every part of it.
 */
fun partSlots(mods: List<LibraryMod>, known: Collection<PartRef> = emptyList()): List<PartSlot> {
    val offers = LinkedHashMap<PartRef, MutableList<LibraryMod>>()
    for (mod in mods) {
        // Do not advertise every container in an unmeasured bundle as a version.
        // A legacy active layer remains visible so it can still be switched off.
        if (mod.info.awaitingSplit && !mod.inUse) continue
        for (ref in mod.info.slots) offers.getOrPut(ref) { ArrayList() } += mod
    }
    for (ref in known) offers.getOrPut(ref) { ArrayList() }
    for (whole in offers.keys.filter { it.key == WHOLE_FILE }) {
        val parts = offers.keys.filter { it != whole && it.logical == whole.logical }
        if (parts.isEmpty()) continue
        val list = offers.remove(whole)!!
        for (part in parts) offers.getValue(part) += list
    }
    return offers.map { (ref, list) -> PartSlot(ref, list) }
}

/** Compare the actual edited objects when both layers were measured on the same
 * game revision. Without that evidence a shared slot is exclusive. */
internal fun ModInfo.conflictsWith(other: ModInfo): Boolean {
    if (file.logical == null || !file.logical.equals(other.file.logical, true)) return false
    val a = file.delta
    val b = other.file.delta
    if (file.kind == FileKind.BUNDLE && other.file.kind == FileKind.BUNDLE &&
        !pending && !other.pending && !a.isNullOrEmpty() && !b.isNullOrEmpty() &&
        !file.deltaVersion.isNullOrBlank() && file.deltaVersion == other.file.deltaVersion &&
        file.comparisonVersion >= COMPARISON_VERSION && other.file.comparisonVersion >= COMPARISON_VERSION) {
        val changed = a.toHashSet()
        return b.any(changed::contains)
    }
    return slots.any { left -> other.slots.any(left::overlaps) }
}

/** Reuse this plan both for the conflict prompt and for committing the selection. */
fun choose(mods: List<LibraryMod>, use: Collection<String>, drop: Collection<String> = emptyList()): Set<String> {
    val byId = mods.associateBy { it.id }
    val holders = HashMap<String, LinkedHashMap<String, LibraryMod>>()
    fun of(mod: LibraryMod) = mod.info.slots.firstOrNull()?.let { holders.getOrPut(it.logical) { LinkedHashMap() } }
    for (mod in mods) if (mod.inUse) of(mod)?.put(mod.id, mod)
    for (id in drop) byId[id]?.let { of(it)?.remove(id) }
    for (id in use) {
        val mod = byId[id] ?: continue
        val file = of(mod) ?: continue
        file.values.removeAll { other -> mod.info.conflictsWith(other.info) }
        file[id] = mod
    }
    return holders.values.flatMapTo(LinkedHashSet()) { it.keys }
}

/** Artwork stages share their outfit's heading, as its models and animated artwork do. */
fun partOutfit(key: String): String {
    val subject = key.substringAfter(':')
    val stage = key.startsWith(BundleParts.ART + ":") && subject.substringAfterLast('_') in listOf("1", "1+", "2")
    return if (stage) subject.substringBeforeLast('_') else subject
}
