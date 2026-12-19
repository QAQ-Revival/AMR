package org.qaqrevival.amr.library

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.writeTextAtomically
import java.io.File

@Serializable
enum class FileKind { BUNDLE, RAW }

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
)

/** A note about an imported file, rendered in the current language by the UI. */
@Serializable
data class ModWarning(val code: String, val file: String = "", val detail: String = "") {
    companion object {
        const val PLATFORM = "platform"
        const val UNRESOLVED = "unresolved"
        const val SAME_AS_GAME = "same_as_game"
        const val NO_CHANGE = "no_change"
        const val FILE_MISMATCH = "file_mismatch"
    }
}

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
) {
    val totalSize: Long get() = files.sumOf { it.size }
    val unresolved: List<ModFile> get() = files.filter { it.logical == null }
}

@Serializable
data class ModState(val enabled: Boolean = false, val priority: Int = 0, val favorite: Boolean = false)

@Serializable
private data class StateFile(val mods: Map<String, ModState> = emptyMap())

/** A mod with its switch state. */
data class LibraryMod(val info: ModInfo, val state: ModState) {
    val id: String get() = info.id
    val enabled: Boolean get() = state.enabled
}

/**
 * Imported mods live in app-specific external storage:
 * `library/<id>/mod.json`, `library/<id>/files/…`, `library/<id>/previews/…`.
 * Switch state and order are kept in internal storage.
 */
class ModLibrary(val root: File, private val stateFile: File) {
    constructor(context: Context) : this(
        File(context.getExternalFilesDir(null) ?: context.filesDir, "library"),
        File(context.filesDir, "state/mods.json"),
    )
    private val mutex = Mutex()

    private val _mods = MutableStateFlow<List<LibraryMod>>(emptyList())
    val mods: StateFlow<List<LibraryMod>> = _mods.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private var states: MutableMap<String, ModState> = HashMap()

    fun dir(id: String): File = File(root, id)
    fun fileOf(id: String, file: ModFile): File = File(dir(id), "files/${file.path}")
    fun previewOf(id: String, name: String): File = File(dir(id), "previews/$name")

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            root.mkdirs()
            states = runCatching { AppJson.decodeFromString(StateFile.serializer(), stateFile.readText()).mods.toMutableMap() }
                .getOrDefault(HashMap())
            val infos = root.listFiles()?.filter { it.isDirectory }?.mapNotNull { dir ->
                runCatching { AppJson.decodeFromString(ModInfo.serializer(), File(dir, "mod.json").readText()) }.getOrNull()
            }.orEmpty()
            states.keys.retainAll(infos.map { it.id }.toSet())
            publish(infos)
            _loaded.value = true
        }
    }

    private fun publish(infos: List<ModInfo>) {
        _mods.value = infos.map { LibraryMod(it, states[it.id] ?: ModState()) }
            .sortedWith(compareByDescending<LibraryMod> { it.info.importedAt })
    }

    private fun currentInfos(): List<ModInfo> = _mods.value.map { it.info }

    fun get(id: String): LibraryMod? = _mods.value.firstOrNull { it.id == id }

    fun byFingerprint(fingerprint: String): LibraryMod? = _mods.value.firstOrNull { it.info.fingerprint == fingerprint }

    /** Enabled mods, lowest priority first, so later layers win. */
    fun enabledInOrder(): List<LibraryMod> = _mods.value.filter { it.enabled }
        .sortedWith(compareBy<LibraryMod> { it.state.priority }.thenBy { it.info.importedAt })

    suspend fun save(info: ModInfo) = withContext(Dispatchers.IO) {
        mutex.withLock {
            File(dir(info.id), "mod.json").writeTextAtomically(AppJson.encodeToString(ModInfo.serializer(), info))
            publish(currentInfos().filter { it.id != info.id } + info)
        }
    }

    suspend fun update(id: String, transform: (ModInfo) -> ModInfo) {
        val existing = get(id)?.info ?: return
        save(transform(existing))
    }

    suspend fun delete(ids: Collection<String>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ids.forEach { dir(it).deleteRecursively() }
            states.keys.removeAll(ids.toSet())
            writeStates()
            publish(currentInfos().filter { it.id !in ids })
        }
    }

    suspend fun setStates(changes: Map<String, (ModState) -> ModState>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            for ((id, change) in changes) states[id] = change(states[id] ?: ModState())
            writeStates()
            publish(currentInfos())
        }
    }

    /** Puts [id] on top of the other enabled mods that touch the same bundles. */
    suspend fun raisePriority(id: String) {
        val top = (_mods.value.maxOfOrNull { it.state.priority } ?: 0) + 1
        setStates(mapOf(id to { s: ModState -> s.copy(priority = top) }))
    }

    private fun writeStates() {
        stateFile.parentFile?.mkdirs()
        stateFile.writeTextAtomically(AppJson.encodeToString(StateFile.serializer(), StateFile(states.toMap())))
    }
}
