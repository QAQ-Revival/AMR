package org.qaqrevival.amr.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.core.writeAtomically
import org.qaqrevival.amr.core.writeTextAtomically
import org.qaqrevival.amr.engine.Progress
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleParts
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Records as versions before parts saved them: `library/<id>/mod.json` beside `files/` and `previews/`. */
@Serializable
internal data class OldMod(
    val id: String,
    val name: String,
    val author: String = "",
    val description: String = "",
    val source: String = "",
    val importedAt: Long = 0,
    val characters: List<String> = emptyList(),
    val skins: List<String> = emptyList(),
    val files: List<ModFile> = emptyList(),
    val previews: List<String> = emptyList(),
    val warnings: List<ModWarning> = emptyList(),
    val note: String = "",
    val batch: String = "",
    val previewVersion: Int = 0,
    val archiveKeys: List<ArchiveKey> = emptyList(),
)

@Serializable
internal data class OldState(val enabled: Boolean = false, val priority: Int = 0, val kept: Boolean = false, val parts: Set<String>? = null)

@Serializable
internal data class OldStates(val mods: Map<String, OldState> = emptyMap())

/** What became of one file of an old mod. [folder] is under the library's root. */
@Serializable
internal data class NewVersion(val id: String, val folder: String, val parts: List<String>, val delta: List<Long>? = null)

@Serializable
internal data class FilePlan(val path: String, val kind: FileKind, val cut: Boolean, val versions: List<NewVersion>)

@Serializable
internal data class ModPlan(val files: List<FilePlan>)

/** Not enough room to cut the next bundle while its original is kept. */
class LibrarySpaceException(val needed: Long, val free: Long) : IOException("Needs $needed bytes, $free free")

/**
 * Turns the library of an older version, one imported bundle to a folder, into one version of a
 * part to a folder.
 *
 * A bundle that changes one part is moved. A bundle that changes several is cut, and its original
 * goes to [backup] with every old record, from where [restore] puts the old library back. What is
 * to be done with a mod is written down before it is touched and its old record goes last, so the
 * work can stop anywhere and be taken up again. Nothing is in use until everything is converted.
 */
class LibraryUpgrade(
    private val library: ModLibrary,
    private val oldStates: File,
    private val backup: File,
    private val log: OperationLog,
    /** Rewrites the layers in the record of every game file, given its path; null leaves a record as it is. */
    private val rewriteLayers: ((String, List<String>) -> List<String>?) -> Unit,
    private val freeSpace: () -> Long = { library.root.usableSpace },
) {
    private val saved get() = File(backup, "mods")
    private val savedStates get() = File(backup, "states.json")

    private fun oldFolders(): List<File> = library.root.listFiles().orEmpty().filter { it.name[0] != '.' && File(it, OLD_RECORD).isFile }

    val needed: Boolean get() = oldStates.isFile || oldFolders().isNotEmpty()

    /** Bytes the backup takes; 0 without one. */
    fun size(): Long = if (!backup.isDirectory) 0 else backup.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** Gone in one step for the app, however long its files take. */
    fun delete() {
        cleanUp()
        if (backup.isDirectory && !backup.renameTo(doomed)) backup.deleteRecursively()
        cleanUp()
    }

    private val doomed get() = File(backup.parentFile, ".${backup.name}.deleted")

    /** Finishes a deletion that was cut short. */
    fun cleanUp() {
        doomed.deleteRecursively()
    }

    private fun <T> read(file: File, serializer: kotlinx.serialization.KSerializer<T>): T? =
        if (!file.isFile) null else runCatching { AppJson.decodeFromString(serializer, file.readText()) }
            .onFailure { log.warn("$file · ${it.message}", "Upgrade") }.getOrNull()

    private fun <T> write(file: File, serializer: kotlinx.serialization.KSerializer<T>, value: T) =
        file.writeTextAtomically(AppJson.encodeToString(serializer, value))

    /** Returns how many versions the library has afterwards. */
    suspend fun run(progress: Progress): Int = withContext(Dispatchers.IO) {
        val folders = oldFolders()
        if (folders.isNotEmpty() || saved.isDirectory) {
            if (!savedStates.isFile) savedStates.writeAtomically(if (oldStates.isFile) oldStates.readBytes() else "{}".toByteArray())
            val records = folders.mapNotNull { folder -> read(File(folder, OLD_RECORD), OldMod.serializer())?.let { folder to it } }
            // Cutting keeps the original beside its parts. The most it can take is asked for first.
            val most = records.sumOf { (_, mod) -> mod.files.filter { hasParts(it.logical) && onlyPart(it.logical!!) == null }.sumOf { it.size } }
            requireSpace(most)
            for ((i, entry) in records.withIndex()) {
                coroutineContext.ensureActive()
                val (folder, mod) = entry
                progress.update(mod.files.firstOrNull()?.logical ?: mod.name, i, records.size)
                convert(folder, mod)
            }
            progress.update("", records.size, records.size)
        }
        finish()
        library.mods.value.size
    }

    private fun requireSpace(bytes: Long) {
        val free = freeSpace()
        val needed = bytes + RESERVE
        if (free in 1 until needed) throw LibrarySpaceException(needed, free)
    }

    private fun source(mod: OldMod, file: ModFile, id: String, name: String): ModInfo {
        val info = ModInfo(
            id = id, name = mod.name, author = mod.author, description = mod.description, source = mod.source, importedAt = mod.importedAt,
            characters = mod.characters, skins = mod.skins, tags = listOf(ContentTypes.classify(file.logical)), file = file.copy(path = name),
            warnings = if (mod.files.size == 1) mod.warnings else mod.warnings.filter { it.file.isEmpty() || it.file == file.origin.ifEmpty { file.path }.substringAfterLast('/') },
            fingerprint = Pieces.fingerprint(file.logical, file.origin, file.sha1), note = mod.note, batch = mod.batch.ifEmpty { mod.id },
            previewVersion = mod.previewVersion, archiveKeys = mod.archiveKeys,
        )
        val owners = library.derive(info)
        return info.copy(characters = owners.characters, skins = owners.skins)
    }

    private fun convert(folder: File, mod: OldMod) {
        val keep = File(saved, folder.name)
        val planFile = File(keep, PLAN)
        val record = File(keep, OLD_RECORD)
        if (!record.isFile) record.writeAtomically(File(folder, OLD_RECORD).readBytes())
        // A plan is followed to the end once made: the folders in it are where files may already be.
        val plan = read(planFile, ModPlan.serializer()) ?: ModPlan(mod.files.mapNotNull { plan(folder, mod, it) }).also { write(planFile, ModPlan.serializer(), it) }
        val pictures = File(folder, ModLibrary.PREVIEWS)
        // Pictures drawn from a bundle show it as a whole; those that came with it belong to every version.
        val supplied = mod.previews.filter { !it.startsWith("render") && File(pictures, it).isFile }
        for (made in plan.files) {
            var step = made
            val file = mod.files.first { it.path == step.path }.copy(kind = step.kind)
            val original = File(folder, "files/${step.path}")
            val name = file.path.substringAfterLast('/')
            if (step.cut) {
                if (!original.isFile) continue // Already in the backup, so its versions are all there.
                requireSpace(original.length())
                try {
                    cut(mod, file, name, original, step, supplied.map { File(pictures, it) })
                    original.moveTo(File(keep, "files/${step.path}"))
                    continue
                } catch (e: Exception) {
                    if (!Pieces.uncuttable(e)) throw e
                    log.warn("Kept in one piece · ${file.logical} · ${e.message}", "Upgrade")
                    for (version in step.versions) File(library.root, version.folder).deleteRecursively()
                    step = step(mod, file, listOf(Pieces.whole(step.versions.map { Piece(it.parts, it.delta) }, file.delta)))
                    val files = plan.files.map { if (it === made) step else it }
                    write(planFile, ModPlan.serializer(), ModPlan(files))
                }
            }
            val version = step.versions.single()
            val target = File(library.root, version.folder)
            if (complete(target, name)) continue
            if (original.isFile) original.moveTo(File(target, name))
            if (!File(target, name).isFile) {
                log.warn("Missing file · $original", "Upgrade")
                continue
            }
            var previews = emptyList<String>()
            if (mod.files.size == 1) {
                if (pictures.isDirectory) pictures.moveTo(File(target, ModLibrary.PREVIEWS))
                previews = mod.previews
            } else if (supplied.isNotEmpty()) {
                for (picture in supplied) File(pictures, picture).copyTo(File(target, "${ModLibrary.PREVIEWS}/$picture"), overwrite = true)
                previews = supplied
            }
            write(File(target, Shelf.RECORD), ModInfo.serializer(), source(mod, file, version.id, name).copy(
                parts = version.parts, pending = version.delta == null && version.parts.isNotEmpty(), previews = previews,
                from = ImportedFile(file.sha1, file.md5, file.size),
            ))
        }
        // The old record goes last of all: until then this mod is taken up again. What it did not
        // list, or could not be placed, is kept with it.
        File(folder, OLD_RECORD).delete()
        val left = folder.walkBottomUp().filter { it.isFile }.toList()
        for (file in left) file.moveTo(File(keep, file.relativeTo(folder).path))
        folder.deleteRecursively()
    }

    private fun origin(mod: OldMod, file: ModFile) = if (mod.files.size == 1) mod.id else Pieces.id(mod.id, listOf(file.path))

    private fun complete(folder: File, name: String) = File(folder, Shelf.RECORD).isFile && File(folder, name).isFile

    private fun cut(mod: OldMod, file: ModFile, name: String, original: File, step: FilePlan, supplied: List<File>) {
        val places = step.versions.associateBy { it.id }
        val pieces = step.versions.map { Piece(it.parts, it.delta, cut = true) }
        Pieces.cut(source(mod, file, origin(mod, file), name), BundleFile.read(original), pieces) { version, bytes ->
            val target = File(library.root, places.getValue(version.id).folder)
            if (complete(target, name)) return@cut
            File(target, name).writeAtomically(bytes)
            for (picture in supplied) picture.copyTo(File(target, "${ModLibrary.PREVIEWS}/${picture.name}"), overwrite = true)
            write(File(target, Shelf.RECORD), ModInfo.serializer(), version.copy(previews = supplied.map { it.name }))
        }
    }

    private fun step(mod: OldMod, file: ModFile, pieces: List<Piece>): FilePlan {
        val origin = origin(mod, file)
        val info = source(mod, file, origin, file.path)
        return FilePlan(file.path, file.kind, pieces.first().cut, pieces.map { piece ->
            val id = if (piece.cut) Pieces.id(origin, piece.parts) else origin
            NewVersion(id, Shelf.path(info.copy(id = id, parts = piece.parts)), piece.parts, piece.delta)
        })
    }

    private fun plan(folder: File, mod: OldMod, listed: ModFile): FilePlan? {
        val original = File(folder, "files/${listed.path}")
        if (!original.isFile) {
            log.warn("Missing file · $original", "Upgrade")
            return null
        }
        // Older parsers could leave a readable bundle marked as a raw file.
        val header = ByteArray(8)
        val unity = original.inputStream().use { it.read(header) } == header.size && BundleFile.isUnityFs(header)
        val file = if (unity) listed.copy(kind = FileKind.BUNDLE) else listed
        return step(mod, file, Pieces.plan(file, trim = false) {
            runCatching { BundleParts.inspect(BundleFile.read(original) { _, flags -> flags and 4 == 0 }) }.getOrNull()
        })
    }

    /** Carries the choices over: of several mods that were on for a part, the one that showed. */
    private suspend fun finish() {
        library.load(ready = false)
        val states = read(savedStates, OldStates.serializer()) ?: OldStates()
        if (oldStates.isFile) {
            class Converted(val mod: OldMod, val plan: ModPlan, val state: OldState)
            val mods = saved.listFiles().orEmpty().mapNotNull { keep ->
                val mod = read(File(keep, OLD_RECORD), OldMod.serializer()) ?: return@mapNotNull null
                val plan = read(File(keep, PLAN), ModPlan.serializer()) ?: return@mapNotNull null
                Converted(mod, plan, states.mods[mod.id] ?: OldState())
            }
            fun taken(mod: Converted) = mod.plan.files.flatMap { it.versions }.filter { version ->
                // The game's own file changed nothing before, and must not take a part from what did.
                version.delta?.isEmpty() != true &&
                    (mod.state.parts == null || version.parts.isEmpty() || mod.state.parts.containsAll(version.parts))
            }
            val order = mods.filter { it.state.enabled }.sortedWith(compareBy({ it.state.priority }, { it.mod.importedAt }))
            library.choose(order.flatMap { mod -> taken(mod).map { it.id } }, quiet = true)
            library.keep(mods.filter { it.state.kept }.flatMap { mod -> mod.plan.files.flatMap { file -> file.versions.map { it.id } } }, quiet = true)

            // A game file stays as it is when every object in it still comes from the mod it came from.
            val byId = mods.associateBy { it.mod.id }
            val owner = mods.flatMap { mod -> mod.plan.files.flatMap { file -> file.versions.map { it.id to mod.mod.id } } }.toMap()
            val now = library.chosen().filter { !it.info.changesNothing }.groupBy { it.info.file.logical?.lowercase() }
            rewriteLayers { logical, layers ->
                val next = now[logical.lowercase()].orEmpty()
                val before = HashMap<Long, String>()
                for (layer in layers) {
                    val mod = byId[layer.substringBefore(':')] ?: return@rewriteLayers null
                    val sha1 = layer.split(':', limit = 3)[1]
                    val file = mod.mod.files.firstOrNull { it.sha1 == sha1 } ?: return@rewriteLayers null
                    val chosen = layer.split(':', limit = 3).getOrNull(2)?.split('|')?.toSet()
                    for (version in mod.plan.files.first { it.path == file.path }.versions) {
                        if (chosen != null && !chosen.containsAll(version.parts)) continue
                        for (id in version.delta ?: return@rewriteLayers null) before[id] = mod.mod.id
                    }
                }
                val after = HashMap<Long, String>()
                for (version in next) for (id in version.info.file.delta ?: return@rewriteLayers null) after[id] = owner[version.id] ?: return@rewriteLayers null
                if (before == after) next.map { it.layerKey } else null
            }
        }
        oldStates.delete()
        library.load()
    }

    /**
     * Puts the old library back as it was: originals from the backup, moved files from where they
     * went, the old records and switches. Versions imported since stay where they are. What was
     * deleted since and had not been cut is gone, and is left out. Ends without a backup.
     *
     * @return how many old mods are back.
     */
    suspend fun restore(progress: Progress): Int = withContext(Dispatchers.IO) {
        val folders = saved.listFiles().orEmpty().filter { File(it, OLD_RECORD).isFile }
        // First of all, so that a restore that is cut short is converted again with its switches.
        if (savedStates.isFile) oldStates.writeAtomically(savedStates.readBytes())
        var restored = 0
        for ((i, keep) in folders.withIndex()) {
            coroutineContext.ensureActive()
            val mod = read(File(keep, OLD_RECORD), OldMod.serializer()) ?: continue
            progress.update(mod.files.firstOrNull()?.logical ?: mod.name, i, folders.size)
            val plan = read(File(keep, PLAN), ModPlan.serializer()) ?: ModPlan(emptyList())
            val folder = File(library.root, keep.name)
            for (step in plan.files) for (version in step.versions) {
                val place = File(library.root, version.folder)
                // Without its record a folder is no version any more, whatever is still in it.
                File(place, Shelf.RECORD).delete()
                if (!step.cut) {
                    val file = File(place, step.path.substringAfterLast('/'))
                    if (file.isFile) file.moveTo(File(folder, "files/${step.path}"))
                    val pictures = File(place, ModLibrary.PREVIEWS)
                    for (name in mod.previews) File(pictures, name).takeIf { it.isFile }?.moveTo(File(folder, "${ModLibrary.PREVIEWS}/$name"))
                }
                place.deleteRecursively()
            }
            for (file in keep.walkBottomUp().filter { it.isFile && it.parentFile != keep }.toList()) file.moveTo(File(folder, file.relativeTo(keep).path))
            if (mod.files.any { File(folder, "files/${it.path}").isFile }) {
                File(folder, OLD_RECORD).writeAtomically(File(keep, OLD_RECORD).readBytes())
                restored++
            } else folder.deleteRecursively()
            keep.deleteRecursively()
        }
        for (dir in library.root.walkBottomUp().filter { it.isDirectory && it != library.root }) dir.delete()
        delete()
        progress.update("", folders.size, folders.size)
        library.load(ready = false)
        restored
    }

    /**
     * Keeps the [file] of version [id] when it was moved here from the old library in one piece
     * and is cut only now, so that [restore] still finds it.
     */
    fun keep(id: String, file: File) {
        for (folder in saved.listFiles().orEmpty()) {
            val step = read(File(folder, PLAN), ModPlan.serializer())?.files?.firstOrNull { step -> !step.cut && step.versions.any { it.id == id } } ?: continue
            file.moveTo(File(folder, "files/${step.path}"))
            return
        }
    }

    companion object {
        private const val OLD_RECORD = "mod.json"
        private const val PLAN = "plan.json"

        /** Left free for the game and the system. */
        private const val RESERVE = 512L * 1024 * 1024
    }
}
