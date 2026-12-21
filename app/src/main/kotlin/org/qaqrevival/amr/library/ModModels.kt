package org.qaqrevival.amr.library

import kotlinx.serialization.Serializable

@Serializable
enum class FileKind { BUNDLE, RAW }

internal const val COMPARISON_VERSION = 2

@Serializable
data class ModFile(
    /** Path inside the mod's `files/` folder. */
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
    val files: List<ModFile> = emptyList(),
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
    val totalSize: Long get() = files.sumOf { it.size }

    /** Every file is known to change no object of the game's: the game's own files, carried along in a pack. */
    val changesNothing: Boolean get() = files.isNotEmpty() && files.all { it.delta?.isEmpty() == true }
    val unresolved: List<ModFile> get() = files.filter { it.logical == null }
}

/** @param kept the user chose to keep this mod though it changes nothing, and is not asked again. */
@Serializable
data class ModState(
    val enabled: Boolean = false, val priority: Int = 0, val favorite: Boolean = false, val kept: Boolean = false,
    /** null means the whole mod (including pre-existing records); otherwise game asset keys. */
    val parts: Set<String>? = null,
)

/** A mod with its switch state. */
data class LibraryMod(val info: ModInfo, val state: ModState) {
    val id: String get() = info.id
    val enabled: Boolean get() = state.enabled
    val partial: Boolean get() = enabled && state.parts != null

    /** Keep old signatures valid. A selection change must invalidate an otherwise intact build. */
    fun layerKey(file: ModFile): String = "$id:${file.sha1}" + (state.parts?.sorted()?.joinToString("|", ":") ?: "")
}
