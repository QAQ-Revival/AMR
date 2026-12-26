package org.qaqrevival.amr.library

import kotlinx.serialization.Serializable

@Serializable
enum class FileKind { BUNDLE, RAW }

internal const val COMPARISON_VERSION = 2

@Serializable
data class ModFile(
    /** Name of the file in its version's folder. */
    val path: String,
    /** Logical game path (`chararts/char_002_amiya.ab`); null until it could be resolved. */
    val logical: String? = null,
    val kind: FileKind = FileKind.BUNDLE,
    val size: Long = 0,
    val sha1: String = "",
    val md5: String = "",
    val assetBundleName: String? = null,
    val platform: Int = 0,
    val unityVersion: String = "",
    /** Objects the mod changes, measured against the original of [deltaVersion]. */
    val delta: List<Long>? = null,
    val deltaVersion: String? = null,
    val replaced: Int = 0,
    val added: Int = 0,
    val identical: Int = 0,
    val contents: List<String> = emptyList(),
    /** Where the file was inside the imported archive. */
    val origin: String = "",
    val comparisonVersion: Int = 0,
    val textureOnly: Boolean = false,
)

/** A note about an imported file, rendered in the current language by the UI. */
@Serializable
data class ModWarning(val code: String, val file: String = "", val detail: String = "") {
    companion object {
        const val PLATFORM = "platform"
        const val PC_TEXTURES = "pc_textures"
        const val UNRESOLVED = "unresolved"
        const val SAME_AS_GAME = "same_as_game"
        const val NO_CHANGE = "no_change"
        const val FILE_MISMATCH = "file_mismatch"
    }
}

@Serializable
data class ArchiveKey(val archive: String, val password: String)

/** The bundle a version was taken from, as it was imported. [versions] is how many it was cut into. */
@Serializable
data class ImportedFile(val sha1: String, val md5: String, val size: Long, val versions: Int = 1)

/**
 * One version of one part of the game, kept in a folder of its own. It holds a single file: the
 * part cut out of an imported bundle, or the whole bundle when that has no parts to tell apart.
 */
@Serializable
data class ModInfo(
    val id: String,
    val name: String,
    val author: String = "",
    val description: String = "",
    val source: String = "",
    val importedAt: Long = 0,
    val characters: List<String> = emptyList(),
    val skins: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val file: ModFile,
    /**
     * The parts this version is for, by their keys in [org.qaqrevival.amr.unity.merge.BundleParts].
     * Several are tied together by an object they share and switch as one; none: the file has no parts.
     */
    val parts: List<String> = emptyList(),
    /** The file holds these parts and nothing else, rather than being the bundle as it was imported. */
    val cut: Boolean = false,
    /** What the bundle changes was not known when it was stored, so it is still in one piece. */
    val pending: Boolean = false,
    val from: ImportedFile? = null,
    val previews: List<String> = emptyList(),
    val warnings: List<ModWarning> = emptyList(),
    val fingerprint: String = "",
    val note: String = "",
    /** The import that brought this mod in; everything picked in one go shares it. */
    val batch: String = "",
    /** Renderer revision of generated [previews]; affected old thumbnails are redrawn after fixes. */
    val previewVersion: Int = 0,
    val archiveKeys: List<ArchiveKey> = emptyList(),
) {
    /** The file is known to change no object of the game's: the game's own, carried along in a pack. */
    val changesNothing: Boolean get() = file.delta?.isEmpty() == true
    val unresolved: Boolean get() = file.logical == null
    /** The container list alone does not tell us which parts changed. */
    val awaitingSplit: Boolean get() = pending && parts.size > 1

    /** The places in the game this version takes when it is used; none while its game file is unknown. */
    val slots: List<PartRef> get() {
        val logical = file.logical?.lowercase() ?: return emptyList()
        return if (parts.isEmpty()) listOf(PartRef(logical, WHOLE_FILE)) else parts.map { PartRef(logical, it) }
    }
}

/**
 * A version and whether the game uses it.
 *
 * @param kept the user chose to keep it though it changes nothing, and is not asked again.
 */
data class LibraryMod(
    val info: ModInfo, val inUse: Boolean = false, val kept: Boolean = false,
    /** Derived from the selected client's current list. Never saved in version.json. */
    val absent: Boolean = false,
) {
    val id: String get() = info.id
    val canUse: Boolean get() = !absent && !info.unresolved && !info.awaitingSplit

    /** Names this version's bytes in the record of what a game file was built from. */
    val layerKey: String get() = "$id:${info.file.sha1}"
}

/** Preserve the user's order, which determines the winner for overlapping versions. */
fun usableIds(mods: List<LibraryMod>, requested: Collection<String>): List<String> {
    if (requested.isEmpty()) return emptyList()
    val candidates = requested.toHashSet()
    val usable = mods.asSequence().filter { it.id in candidates && it.canUse }.mapTo(hashSetOf()) { it.id }
    return requested.filter(usable::contains)
}
