package org.qaqrevival.amr.library

import android.content.Context
import org.qaqrevival.amr.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.game.GameIndex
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
    private var labels: Context? = null
    private var audit: org.qaqrevival.amr.core.OperationLog? = null
    constructor(context: Context, log: org.qaqrevival.amr.core.OperationLog) : this(
        File(context.getExternalFilesDir(null) ?: context.filesDir, "library"),
        File(context.filesDir, "state/mods.json"),
    ) { audit = log; labels = context }
    private val mutex = Mutex()
    private val associations = ModAssociations()

    /** Change only dependent records in the in-memory view. Game-specific associations
     * are derived again on load, never baked into the mod as an extra source of truth. */
    suspend fun configure(operators: List<Operator>, resources: ResourceCatalog, index: GameIndex?): Int = mutex.withLock {
        val affected = associations.configure(operators, resources, index)
        if (affected.isEmpty()) return@withLock 0
        var changed = 0
        val next = _mods.value.map { mod ->
            if (mod.id !in affected) return@map mod
            val info = associations.attach(mod.info)
            if (info === mod.info) mod else {
                changed++
                mod.copy(info = info)
            }
        }
        if (changed > 0) _mods.value = next
        changed
    }

    private val _mods = MutableStateFlow<List<LibraryMod>>(emptyList())
    val mods: StateFlow<List<LibraryMod>> = _mods.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private var states: MutableMap<String, ModState> = HashMap()

    fun describe(info: ModInfo): String = buildString {
        append(info.name).append(" · ").append(info.id)
        if (info.source.isNotEmpty()) append("\n").append(info.source)
        for (file in info.files) {
            append("\n").append(fileOf(info.id, file))
            if (file.logical != null) append("\n→ ").append(file.logical)
        }
    }

    private fun auditStates(before: Map<String, ModState>, ids: Collection<String>) {
        if (audit == null) return
        for (mod in _mods.value) {
            if (mod.id !in ids) continue
            val previous = before[mod.id] ?: ModState()
            val next = mod.state
            if (previous == next) continue
            val actionId = when {
                previous.enabled != next.enabled -> if (next.enabled) R.string.logs_enabled else R.string.logs_disabled
                previous.parts != next.parts -> R.string.parts_apply
                previous.kept != next.kept -> R.string.logs_preserve
                previous.priority != next.priority -> R.string.logs_priority
                else -> R.string.logs_settings
            }
            audit?.info("${labels?.getString(actionId)} · ${describe(mod.info)}\n$previous → $next", "MOD")
        }
    }

    fun dir(id: String): File = File(root, id)
    fun fileOf(id: String, file: ModFile): File = File(dir(id), "files/${file.path}")
    fun previewOf(id: String, name: String): File = File(dir(id), "previews/$name")

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            root.mkdirs()
            states = runCatching { AppJson.decodeFromString(StateFile.serializer(), stateFile.readText()).mods.toMutableMap() }
                .getOrDefault(HashMap())
            associations.clear()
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
                        associations.attach(info.copy(files = files, tags = ContentTypes.of(files)))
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
            publish(currentInfos().filter { it.id != info.id } + associations.attach(info))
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
            publish(currentInfos().filter { it.id !in ids } + infos.map(associations::attach))
        }
    }

    suspend fun update(id: String, transform: (ModInfo) -> ModInfo) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val existing = get(id)?.info ?: return@withLock
            val updated = transform(existing)
            store(updated)
            publish(currentInfos().map { if (it.id == id) associations.attach(updated) else it })
        }
    }

    /** New images are written under fresh names before this call. Retire old files only
     * after committing the record, and never delete outside this mod's previews. */
    suspend fun commitPreviews(previous: ModInfo, updated: ModInfo) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val id = previous.id
            check(id == updated.id && get(id)?.info == previous)
            store(updated)
            publish(currentInfos().map { if (it.id == id) associations.attach(updated) else it })
            audit?.info("${labels?.getString(R.string.mod_edit_title)} · ${previous.name} → ${describe(updated)}\nPreviews: ${updated.previews.joinToString()}", "MOD")
            val folder = File(dir(id), "previews")
            for (name in previous.previews - updated.previews.toSet()) {
                val file = previewOf(id, name)
                if (file.parentFile == folder && file.isFile) file.delete()
            }
        }
    }

    suspend fun delete(ids: Collection<String>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val removed = _mods.value.associateBy { it.id }
            for (id in ids) {
                val detail = removed[id]?.let { describe(it.info) } ?: dir(id).path
                associations.forget(id)
                if (dir(id).deleteRecursively()) audit?.info("${labels?.getString(R.string.op_delete)} · $detail", "MOD")
                else audit?.warn("Delete failed · $detail", "MOD")
            }
            states.keys.removeAll(ids.toSet())
            writeStates()
            publish(currentInfos().filter { it.id !in ids })
        }
    }

    suspend fun setStates(changes: Map<String, (ModState) -> ModState>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val before = changes.keys.associateWith { states[it] ?: ModState() }
            for ((id, change) in changes) states[id] = change(before.getValue(id))
            writeStates()
            publish(currentInfos())
            auditStates(before, changes.keys)
        }
    }

    /** Applies a saved set of switches together, with one state write and one library update. */
    suspend fun setEnabled(changes: Map<String, Boolean>) = withContext(Dispatchers.IO) {
        if (changes.isEmpty()) return@withContext
        mutex.withLock {
            val before = changes.keys.associateWith { states[it] ?: ModState() }
            val top = (states.values.maxOfOrNull { it.priority } ?: 0) + 1
            for ((id, enabled) in changes) {
                val state = states[id] ?: ModState()
                states[id] = state.copy(enabled = enabled, parts = null, priority = if (enabled && !state.enabled) top else state.priority)
            }
            writeStates()
            publish(currentInfos())
            auditStates(before, changes.keys)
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
