package org.qaqrevival.amr.library

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.core.writeTextAtomically
import org.qaqrevival.amr.game.GameIndex
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * What the user chose: the version each part of the game uses, as `<game file>|<part>` to the
 * version's id. A part that is not listed is the game's own.
 */
@Serializable
internal data class Choices(val chosen: Map<String, String> = emptyMap(), val kept: Set<String> = emptySet())

/**
 * The versions there are, in app-specific external storage, each in the folder [Shelf] gives it:
 * `version.json`, its file and `previews/`. Which of them the game uses is kept in internal storage.
 */
class ModLibrary private constructor(folder: Lazy<File>, private val choicesFile: File) {
    val root by folder
    private var labels: Context? = null
    private var audit: OperationLog? = null

    constructor(root: File, choicesFile: File) : this(lazyOf(root), choicesFile)

    constructor(context: Context, log: OperationLog, storage: () -> File) : this(
        lazy { File(storage(), "library") },
        File(context.filesDir, "state/parts.json"),
    ) {
        audit = log
        labels = context
    }

    private val mutex = Mutex()
    private val associations = ModAssociations()
    internal val opened = OpenedMods()

    internal fun openPreview(info: ModInfo) = opened.open(fileOf(info), info.file, preview = true)
    private val folders = ConcurrentHashMap<String, File>()
    private var kept: Set<String> = emptySet()

    private val _mods = MutableStateFlow<List<LibraryMod>>(emptyList())
    val mods: StateFlow<List<LibraryMod>> = _mods.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** Change only dependent records in the in-memory view. Game-specific associations
     * are derived again on load, never baked into the version as an extra source of truth. */
    suspend fun configure(operators: List<Operator>, resources: ResourceCatalog, index: GameIndex?): Int = mutex.withLock {
        val affected = associations.configure(operators, resources, index)
        if (affected.isEmpty()) return@withLock 0
        var changed = 0
        val next = _mods.value.map { mod ->
            if (mod.id !in affected) return@map mod
            val info = associations.attach(mod.info)
            val absent = associations.absent(info)
            if (info === mod.info && absent == mod.absent) mod else {
                changed++
                mod.copy(info = info, absent = absent)
            }
        }
        if (changed > 0) _mods.value = next
        changed
    }

    /** [info] with what follows from the game's own lists: whose it is and which file it replaces. */
    internal fun derive(info: ModInfo): ModInfo = associations.attach(info)

    fun describe(info: ModInfo): String = buildString {
        append(info.name).append(" · ").append(info.id)
        if (info.source.isNotEmpty()) append("\n").append(info.source)
        append("\n").append(fileOf(info))
        for (slot in info.slots) append("\n→ ").append(slot.logical).append(" · ").append(slot.key)
    }

    /** Where a version is; for one that is being put together, where it is until [store]. */
    fun dir(id: String): File = folders[id] ?: incoming(id)
    fun fileOf(info: ModInfo): File = File(dir(info.id), info.file.path)
    fun previewOf(id: String, name: String): File = File(dir(id), "previews/$name")
    /** Where a version is put together before [store] moves it to its place. */
    internal fun incoming(id: String) = File(root, "$INCOMING/$id")

    /** Reads every record. [ready] is false while an older library still waits to be converted. */
    suspend fun load(ready: Boolean = true) = withContext(Dispatchers.IO) {
        mutex.withLock {
            root.mkdirs()
            File(root, INCOMING).deleteRecursively()
            associations.clear()
            folders.clear()
            val found = ArrayList<File>()
            fun walk(dir: File, depth: Int) {
                for (child in dir.listFiles().orEmpty()) {
                    if (child.name == Shelf.RECORD) found += dir
                    else if (depth < Shelf.DEPTH && child.name != PREVIEWS && '.' != child.name.first() && child.isDirectory) walk(child, depth + 1)
                }
            }
            walk(root, 0)
            val readers = Dispatchers.IO.limitedParallelism(8)
            val infos = found.chunked(64).map { part -> async(readers) { part.mapNotNull { dir -> read(dir)?.let { it to dir } } } }.awaitAll().flatten()
            for ((info, dir) in infos) folders[info.id] = dir
            val saved = runCatching { AppJson.decodeFromString(Choices.serializer(), choicesFile.readText()) }.getOrDefault(Choices())
            val listed = infos.distinctBy { it.first.id }.map { associations.attach(it.first) }
            kept = saved.kept
            // The map is read by its versions: one whose game file was renamed since still holds its parts.
            publish(listed, choose(listed.map { LibraryMod(it) }, saved.chosen.values.distinct()))
            _loaded.value = ready
        }
    }

    // Types follow the game paths, so records saved under an older set of types read the current one.
    private fun read(dir: File): ModInfo? = runCatching {
        AppJson.decodeFromString(ModInfo.serializer(), File(dir, Shelf.RECORD).readText())
    }.onFailure { audit?.warn("Unreadable record · $dir · ${it.message}", "MOD") }.getOrNull()
        ?.let { it.copy(tags = listOf(ContentTypes.classify(it.file.logical))) }

    private fun inUse(): Set<String> = buildSet {
        for (mod in _mods.value) if (mod.inUse) add(mod.id)
    }

    private fun publish(infos: List<ModInfo>, used: Set<String> = inUse()) {
        _mods.value = infos.map { LibraryMod(it, it.id in used, it.id in kept, associations.absent(it)) }
            .sortedWith(RECENT)
    }

    private fun currentInfos(): List<ModInfo> = _mods.value.map { it.info }

    fun get(id: String): LibraryMod? = _mods.value.firstOrNull { it.id == id }

    /** The versions an imported file became, when all of them are still here; [origin] names a file no game path is known for. */
    fun imported(logical: String?, origin: String, sha1: String): List<LibraryMod> {
        val found = _mods.value.filter { mod ->
            val info = mod.info
            (info.from?.sha1 ?: info.file.sha1) == sha1 &&
                if (logical == null) info.unresolved && info.file.origin == origin else info.file.logical.equals(logical, true)
        }
        return found.takeIf { it.size >= (it.firstOrNull()?.info?.from?.versions ?: 1) }.orEmpty()
    }

    /** Use the cut payload, never the source archive or the unsplit import's digest. */
    fun sameVersion(info: ModInfo, except: String = info.id): LibraryMod? = _mods.value.firstOrNull { mod ->
        val other = mod.info
        mod.id != except && other.parts == info.parts && other.file.logical.equals(info.file.logical, true) &&
            (info.file.logical != null || other.file.origin == info.file.origin) &&
            (info.file.sha1.isNotBlank() && info.file.sha1 == other.file.sha1 ||
                info.fingerprint.isNotBlank() && info.fingerprint == other.fingerprint)
    }

    /** The versions the game is to have, always in the same order: only compatible edits may share a part. */
    fun chosen(): List<LibraryMod> = _mods.value.filter { it.inUse }.sortedWith(ORDER)

    private fun write(dir: File, info: ModInfo) =
        File(dir, Shelf.RECORD).writeTextAtomically(AppJson.encodeToString(ModInfo.serializer(), info))

    /**
     * Moves a version put together in its [incoming] folder to its place, record included, without
     * listing it yet; [adopt] does. One of the same id is replaced. A run that is cut short leaves
     * nothing half there.
     */
    suspend fun store(info: ModInfo): ModInfo = withContext(Dispatchers.IO) {
        val staged = incoming(info.id)
        write(staged, info)
        folders.remove(info.id)?.deleteRecursively()
        folders[info.id] = place(staged, info)
        info
    }

    private fun place(staged: File, info: ModInfo): File {
        val target = File(root, Shelf.path(info))
        target.parentFile?.mkdirs()
        if (target.isDirectory) target.deleteRecursively()
        if (!staged.renameTo(target)) throw IOException("Cannot move $staged to $target")
        return target
    }

    /** Saves [info] over the record it has, and moves the version to where it belongs now. */
    internal suspend fun relocate(info: ModInfo) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val before = dir(info.id)
            write(before, info)
            if (before != File(root, Shelf.path(info))) {
                folders[info.id] = place(before, info)
                clearEmpty(before)
            }
            publish(currentInfos().map { if (it.id == info.id) associations.attach(info) else it })
            writeChoices()
        }
    }

    /** Lists versions that were [store]d, all at once. */
    suspend fun adopt(infos: List<ModInfo>) = withContext(Dispatchers.IO) {
        if (infos.isEmpty()) return@withContext
        mutex.withLock {
            val ids = infos.mapTo(HashSet()) { it.id }
            // Keep the existing rows, including their selection. Only replaced ids need their flags transferred.
            val before = _mods.value
            val next = ArrayList<LibraryMod>(before.size + infos.size)
            val active = HashSet<String>()
            for (mod in before) {
                if (mod.id !in ids) next += mod
                else if (mod.inUse) active += mod.id
            }
            for (info in infos) {
                val attached = associations.attach(info)
                next += LibraryMod(attached, info.id in active, info.id in kept, associations.absent(attached))
            }
            next.sortWith(RECENT)
            _mods.value = next
        }
    }

    suspend fun update(id: String, transform: (ModInfo) -> ModInfo) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val existing = get(id)?.info ?: return@withLock
            val updated = transform(existing)
            if (updated == existing) return@withLock
            write(dir(id), updated)
            publish(currentInfos().map { if (it.id == id) associations.attach(updated) else it })
        }
    }

    /** New images are written under fresh names before this call. Retire old files only
     * after committing the record, and never delete outside this version's previews. */
    suspend fun commitPreviews(previous: ModInfo, updated: ModInfo) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val id = previous.id
            check(id == updated.id && get(id)?.info == previous)
            write(dir(id), updated)
            publish(currentInfos().map { if (it.id == id) associations.attach(updated) else it })
            audit?.info("${labels?.getString(R.string.mod_edit_title)} · ${previous.name} → ${describe(updated)}\nPreviews: ${updated.previews.joinToString()}", "MOD")
            val folder = File(dir(id), PREVIEWS)
            for (name in previous.previews - updated.previews.toSet()) {
                val file = previewOf(id, name)
                if (file.parentFile == folder && file.isFile) file.delete()
            }
        }
    }

    /** Only after the replacement is stored. Keep the old folder outside
     * the library and transfer its active choice in the same locked update. */
    internal suspend fun archiveReplaced(layer: String, replacement: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = checkNotNull(get(layer.substringBefore(':')))
            val next = checkNotNull(get(replacement))
            check(old.layerKey == layer && old.id != next.id && !next.inUse)
            check(old.info.slots.size == 1 && old.info.slots == next.info.slots && fileOf(next.info).isFile)
            val source = folders.getValue(old.id)
            val archived = File(root.parentFile, "replaced-mods/$replacement")
            archived.parentFile?.mkdirs()
            check(!archived.exists() && source.renameTo(archived)) { "Cannot archive ${old.info.name}" }
            val updated = _mods.value.filterNot { it.id == old.id }.map {
                if (it.id == replacement && old.inUse) it.copy(inUse = true) else it
            }
            val marked = kept - old.id
            try {
                writeChoices(updated, marked)
            } catch (e: Throwable) {
                check(archived.renameTo(source)) { "Previous version retained at $archived" }
                throw e
            }
            kept = marked
            folders.remove(old.id)
            associations.forget(old.id)
            _mods.value = updated
            clearEmpty(source)
            audit?.info("${old.info.name} → ${next.info.name}\n$archived", "Import")
            old.inUse
        }
    }

    suspend fun delete(ids: Collection<String>, part: PartRef? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val removed = _mods.value.associateBy { it.id }
            if (part != null) require(removed[ids.singleOrNull()]?.info?.slots?.singleOrNull() == part)
            for (id in ids) {
                val detail = removed[id]?.let { describe(it.info) } ?: id
                val dir = dir(id)
                associations.forget(id)
                if (dir.deleteRecursively()) audit?.info("${labels?.getString(R.string.op_delete)} · $detail", "MOD")
                else audit?.warn("Delete failed · $detail", "MOD")
                folders.remove(id)
                clearEmpty(dir)
            }
            val deleted = ids.toSet()
            kept = kept - deleted
            _mods.value = _mods.value.filterNot { it.id in deleted }
            writeChoices()
        }
    }

    /** Folders of parts and items go with their last version. */
    private fun clearEmpty(gone: File) {
        var parent = gone.parentFile
        while (parent != null && parent != root && parent.path.startsWith(root.path) && parent.delete()) parent = parent.parentFile
    }

    /**
     * Has the game use [use] for the parts they are for, and its own files for those of [drop].
     * Returns the choice made before for every version that changed.
     */
    suspend fun choose(use: Collection<String>, drop: Collection<String> = emptyList(), quiet: Boolean = false): Map<String, Boolean> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val before = _mods.value
            val next = choose(before, use, drop)
            val changed = before.filter { it.inUse != (it.id in next) }
            if (changed.isEmpty()) return@withLock emptyMap()
            _mods.value = before.map { mod ->
                val selected = mod.id in next
                if (mod.inUse == selected) mod else mod.copy(inUse = selected)
            }
            writeChoices()
            if (!quiet) for (mod in changed) {
                audit?.info("${labels?.getString(if (mod.inUse) R.string.logs_disabled else R.string.logs_enabled)} · ${describe(mod.info)}", "MOD")
            }
            changed.associate { it.id to it.inUse }
        }
    }

    /** Marks versions that change nothing as kept on the user's say. */
    suspend fun keep(ids: Collection<String>, quiet: Boolean = false) = withContext(Dispatchers.IO) {
        mutex.withLock {
            kept = kept + ids
            _mods.value = _mods.value.map { mod -> if (mod.kept || mod.id !in kept) mod else mod.copy(kept = true) }
            writeChoices()
            if (!quiet) {
                val marked = ids.toSet()
                for (mod in _mods.value) if (mod.id in marked) audit?.info("${labels?.getString(R.string.logs_preserve)} · ${describe(mod.info)}", "MOD")
            }
        }
    }

    private fun writeChoices(mods: List<LibraryMod> = _mods.value, marked: Set<String> = kept) {
        val chosen = sortedMapOf<String, String>()
        for (mod in mods) if (mod.inUse) for (slot in mod.info.slots) {
            val key = "${slot.logical}|${slot.key}"
            // Older saves use a single key per slot. Readers restore the distinct values.
            chosen[if (key in chosen) "$key|${mod.id}" else key] = mod.id
        }
        choicesFile.writeTextAtomically(AppJson.encodeToString(Choices.serializer(), Choices(chosen, marked)))
    }

    companion object {
        /** Where versions are put together, inside the library so that moving them out is a rename. */
        internal const val INCOMING = ".incoming"
        internal const val PREVIEWS = "previews"

        private val RECENT = compareByDescending<LibraryMod> { it.info.importedAt }
            .thenBy { it.info.file.logical }.thenBy { it.info.parts.firstOrNull() }

        internal val ORDER = compareBy<LibraryMod>({ it.info.file.logical?.lowercase() }, { it.info.parts.firstOrNull() }, { it.id })
    }
}
