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
import org.qaqrevival.amr.unity.bundle.BundleFile
import java.io.File

@Serializable
private data class StateFile(val mods: Map<String, ModState> = emptyMap())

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
                    // Types follow the game paths, so mods saved under an older set of types read the current one.
                    ?.let { info ->
                        // Old parsers could leave a readable Unity bundle marked as a raw file.
                        // Inspect only its header; the viewer reads the contents when opened.
                        val files = info.files.map { file ->
                            val bundle = file.kind == FileKind.RAW && runCatching {
                                val header = ByteArray(8)
                                fileOf(info.id, file).inputStream().use { it.read(header) } == header.size && BundleFile.isUnityFs(header)
                            }.getOrDefault(false)
                            if (bundle) file.copy(kind = FileKind.BUNDLE) else file
                        }
                        info.copy(files = files, tags = ContentTypes.of(files))
                    }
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

    /** Writes [info] to disk without listing it yet, so long work survives being cut short; [adopt] lists it. */
    suspend fun store(info: ModInfo) = withContext(Dispatchers.IO) {
        File(dir(info.id), "mod.json").writeTextAtomically(AppJson.encodeToString(ModInfo.serializer(), info))
    }

    /** Lists mods that were [store]d, all at once. */
    suspend fun adopt(infos: List<ModInfo>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val ids = infos.mapTo(HashSet()) { it.id }
            publish(currentInfos().filter { it.id !in ids } + infos)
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

    /** Applies a saved set of switches together, with one state write and one library update. */
    suspend fun setEnabled(changes: Map<String, Boolean>) = withContext(Dispatchers.IO) {
        if (changes.isEmpty()) return@withContext
        mutex.withLock {
            val top = (states.values.maxOfOrNull { it.priority } ?: 0) + 1
            for ((id, enabled) in changes) {
                val state = states[id] ?: ModState()
                states[id] = state.copy(enabled = enabled, priority = if (enabled && !state.enabled) top else state.priority)
            }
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
