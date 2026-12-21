package org.qaqrevival.amr.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import org.qaqrevival.amr.work.LockedArchive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.CharacterCatalog
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.core.newId
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.engine.Progress
import org.qaqrevival.amr.privileged.GameFs
import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.assets.BundleInspector
import org.qaqrevival.amr.unity.assets.BundleSummary
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.LooseArtwork
import java.io.File
import kotlin.coroutines.coroutineContext

sealed interface ImportSource {
    val name: String

    data class Document(val uri: Uri, override val name: String) : ImportSource
    /** A folder picked with the system's folder picker (a document tree), imported with all it holds. */
    data class Folder(val uri: Uri, override val name: String) : ImportSource
    data class Remote(val path: String) : ImportSource {
        override val name: String get() = path.substringAfterLast('/')
    }
}

/** A source and the name its mods get; a blank [title] keeps the source's own name. */
data class ImportItem(val source: ImportSource, val title: String = "")

data class ImportOutcome(
    val imported: List<ModInfo> = emptyList(),
    val duplicates: List<String> = emptyList(),
    val failures: List<String> = emptyList(),
    val locked: List<LockedArchive> = emptyList(),
    val skipped: List<String> = emptyList(),
    val sessionId: String? = null,
    /**
     * Files that are the game's own, byte for byte, and were held back: importing them changes
     * nothing. The session is kept until the user says whether to import them all the same.
     */
    val identical: List<String> = emptyList(),
)

/**
 * Turns archives, folders and loose bundles into library mods: unpacks, finds the game file each
 * bundle replaces and saves every bundle as a mod of its own, named after what was imported. A
 * pack of two hundred bundles becomes two hundred mods with one name; what tells them apart is
 * the operator and the kind of content, read from the bundle's game path.
 */
class ModImporter(
    private val context: Context,
    private val library: ModLibrary,
    private val catalog: CharacterCatalog,
    private val engine: org.qaqrevival.amr.engine.ApplyEngine,
    private val log: OperationLog,
    private val media: org.qaqrevival.amr.viewer.ViewerMedia,
) {
    private fun t(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun describe(result: ExtractResult.Failed): String = when (result.reason) {
        ExtractFailure.NOT_ARCHIVE -> t(R.string.extract_not_archive)
        ExtractFailure.TOO_MANY_FILES -> t(R.string.extract_too_many_files)
        ExtractFailure.TOO_LARGE -> t(R.string.extract_too_large)
        ExtractFailure.RAR5 -> t(R.string.extract_rar5)
        ExtractFailure.OTHER -> result.detail
    }

    /** Save successes immediately and carry only the report and unresolved files over to retries. */
    private class Session(val dir: File, val archives: ArchiveBatch) {
        val imported = ArrayList<ModInfo>()
        val duplicates = ArrayList<String>()
        val failures = ArrayList<String>()
        val held = ArrayList<Held>()
    }

    private class Held(val unit: Staged, val found: Found, val logical: String)

    /** Who owns each game folder looked at, so that a file the game did not write is not taken for its own. */
    private val folderOwners = HashMap<String, Int>()

    private val sessions = java.util.concurrent.ConcurrentHashMap<String, Session>()
    private val knownRoots = listOf(
        "chararts", "skinpack", "charpack", "arts", "avg", "audio", "battle", "spritepack", "refs", "ui",
        "activity", "building", "scenes", "retro", "graphics", "pkgrps", "raw", "crisisv2longterm", "crisisv2seasons",
    )

    fun cleanupStale() {
        File(context.cacheDir, "import").listFiles()?.forEach { if (it.name !in sessions.keys) it.deleteRecursively() }
    }

    fun discard(sessionId: String) {
        sessions.remove(sessionId)?.dir?.deleteRecursively()
    }

    /** [source] under the name its provider shows for it, which a content URI does not carry. */
    fun named(source: ImportSource): ImportSource = when (source) {
        is ImportSource.Document -> displayName(source.uri)?.let { source.copy(name = it) } ?: source
        is ImportSource.Folder -> runCatching {
            displayName(DocumentsContract.buildDocumentUriUsingTree(source.uri, DocumentsContract.getTreeDocumentId(source.uri)))
        }.getOrNull()?.let { source.copy(name = it) } ?: source
        is ImportSource.Remote -> source
    }

    suspend fun import(
        items: List<ImportItem>,
        remote: GameFs?,
        game: GameSession?,
        answers: Map<Int, String>?,
        resumeSession: String?,
        progress: Progress,
    ): ImportOutcome = withContext(Dispatchers.IO) {
        val id = resumeSession ?: newId()
        val session = if (resumeSession == null) {
            val dir = File(context.cacheDir, "import/$id")
            Session(dir, ArchiveBatch(dir, log, ::isUnityFs)).also { sessions[id] = it }
        } else sessions.getValue(id)
        try {
            val sources = if (answers == null) stage(items, session, id, remote, progress) else emptyList()
            val locked = session.archives.run(sources, answers,
                progress = { name, done, total, archive ->
                    val step = if (archive) R.string.import_step_extract else R.string.import_step_analyze
                    progress.update(t(step, name), done, total)
                },
                failed = { name, error ->
                    log.warn(t(R.string.item_detail, name, describe(error)), "Import")
                    session.failures += t(R.string.item_detail, name, describe(error))
                },
            ) { unit, done, total ->
                val nested = if (total == 1) progress else Progress { step, index, count ->
                    // A loose file counts individually. Multiple bundles inside one
                    // archive share its position in the outer queue.
                    val completed = done + index.coerceAtMost(unit.fileCount - 1)
                    val detail = if (unit.fileCount == 1 && count > 1) "$step (${index + 1}/$count)" else step
                    progress.update(detail, completed, total)
                }
                val before = session.imported.size + session.duplicates.size + session.failures.size + session.held.size
                analyze(unit, game, nested, session.imported, session.duplicates, session.failures, session.held)
                if (session.imported.size + session.duplicates.size + session.failures.size + session.held.size == before) {
                    session.failures += t(R.string.item_detail, unit.sourceName, t(R.string.import_no_bundles))
                }
            }
            val keep = locked.isNotEmpty() || session.held.isNotEmpty()
            if (!keep) discard(id)
            ImportOutcome(
                session.imported, session.duplicates, session.failures, locked, session.archives.skipped,
                sessionId = id.takeIf { keep }, identical = session.held.map { it.found.file.name },
            )
        } catch (e: Throwable) {
            discard(id)
            throw e
        }
    }

    private class Copy(val target: File, val write: (File) -> Unit)

    /** Count actual documents first. A folder URI is not a unit of progress. */
    private suspend fun stage(
        items: List<ImportItem>, session: Session, id: String, remote: GameFs?, progress: Progress,
    ): List<Staged> {
        val copies = ArrayList<Copy>()
        val units = ArrayList<Staged>()
        val folders = mutableMapOf<File, String>()
        for ((i, item) in items.withIndex()) {
            coroutineContext.ensureActive()
            val source = item.source
            val sourcePath = when (source) {
                is ImportSource.Document -> source.uri.path
                is ImportSource.Folder -> source.uri.path
                is ImportSource.Remote -> source.path
            }
            log.info("${source.name}\n$sourcePath\n${item.title}", "Import")
            progress.update(t(R.string.import_step_scan, source.name), 0, 0)
            val target = File(session.dir, "in/$i/${sanitize(source.name)}")
            val planned = ArrayList<Copy>()
            try {
                val folder = when (source) {
                    is ImportSource.Document -> {
                        planned += document(source.uri, target)
                        false
                    }
                    is ImportSource.Folder -> {
                        planTree(source.uri, DocumentsContract.getTreeDocumentId(source.uri), target, 0, planned)
                        true
                    }
                    is ImportSource.Remote -> {
                        val fs = remote ?: throw java.io.IOException(t(R.string.import_needs_access, source.path))
                        val entry = fs.stat(source.path) ?: throw java.io.IOException(t(R.string.import_missing_file, source.path))
                        val files = if (entry.isDirectory) fs.find(source.path, emptyList(), maxDepth = 12, limit = 20000) else listOf(entry)
                        for (file in files) {
                            val out = if (entry.isDirectory) {
                                val relative = file.path.removePrefix(source.path).trimStart('/')
                                require(relative.isNotEmpty() && ".." !in relative.split('/'))
                                File(target, relative)
                            } else target
                            planned += Copy(out) { dest ->
                                fs.read(file.path) { input -> dest.outputStream().use { input.copyTo(it, 256 * 1024) } }
                            }
                        }
                        entry.isDirectory
                    }
                }
                if (planned.isEmpty()) session.failures += t(R.string.item_detail, source.name, t(R.string.import_no_bundles))
                else {
                    copies += planned
                    units += Staged(source.name, item.title.trim().ifBlank { defaultTitle(source.name, folder) }, target, id)
                    if (!folder && LoosePng.key(target) != null) {
                        val provider = (source as? ImportSource.Document)?.uri?.authority.orEmpty()
                        folders[target] = "$provider|${sourcePath?.substringBeforeLast('/', "")}"
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                log.error(source.name, e, "Import")
                session.failures += t(R.string.item_detail, source.name, e.message ?: e.javaClass.simpleName)
            }
        }
        for ((i, copy) in copies.withIndex()) {
            coroutineContext.ensureActive()
            val step = t(R.string.import_step_copy, copy.target.name)
            progress.update(step, i, copies.size)
            try {
                copy.target.parentFile?.mkdirs()
                copy.write(copy.target)
            } catch (e: Exception) {
                copy.target.delete()
                if (e is CancellationException) throw e
                log.error(copy.target.name, e, "Import")
                session.failures += t(R.string.item_detail, copy.target.name, e.message ?: e.javaClass.simpleName)
            }
            progress.update(step, i + 1, copies.size)
        }
        progress.update(t(R.string.import_step_scan, ""), 0, 0)
        val ready = units.filter { it.root.exists() }
        val standalone = ready.filter { it.root !in folders }
        val grouped = ready.filter { it.root in folders }.groupBy { folders[it.root] }.values.flatMap { files ->
            val first = files.firstOrNull { LoosePng.isColor(it.root) }
            if (first == null) files else listOf(first.copy(fileCount = files.size, looseFiles = files.map { it.root }))
        }
        return standalone + grouped
    }

    private fun document(uri: Uri, target: File) = Copy(target) { dest ->
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { input.copyTo(it, 256 * 1024) }
        } ?: throw java.io.IOException(t(R.string.import_cannot_read, dest.name))
    }

    private suspend fun planTree(tree: Uri, documentId: String, target: File, depth: Int, planned: MutableList<Copy>) {
        coroutineContext.ensureActive()
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val children = context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId), columns, null, null, null)?.use { cursor ->
            buildList<Triple<String, String?, String?>> {
                while (cursor.moveToNext()) add(Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2)))
            }
        } ?: throw java.io.IOException(t(R.string.import_cannot_read, target.name))
        for ((id, name, mime) in children) {
            val out = File(target, sanitize(name ?: id))
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                if (depth < 12) planTree(tree, id, out, depth + 1, planned)
                continue
            }
            if (planned.size >= 20000) throw java.io.IOException(t(R.string.import_folder_too_many_files))
            planned += document(DocumentsContract.buildDocumentUriUsingTree(tree, id), out)
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun sanitize(name: String): String = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").takeUnless { it.isBlank() || it == "." || it == ".." } ?: "mod"

    /** A bundle found in a source. [unity] is false for a file that is only named like one. */
    private class Found(val relative: String, val file: File, val unity: Boolean)

    private val images = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    /** Saves every bundle of [unit] as a mod of its own, adding to [imported], [duplicates] and [failures]. */
    private suspend fun analyze(
        unit: Staged,
        game: GameSession?,
        progress: Progress,
        imported: MutableList<ModInfo>,
        duplicates: MutableList<String>,
        failures: MutableList<String>,
        held: MutableList<Held>,
    ) {
        val root = unit.root
        val base = if (root.isFile) root.parentFile!! else root
        val files = if (root.isFile) listOf(root) else root.walkTopDown().filter { it.isFile }.toList()
        val bundles = ArrayList<Found>()
        val pictures = ArrayList<Pair<String, File>>()
        val texts = ArrayList<Pair<String, File>>()
        for (file in files) {
            val relative = file.relativeTo(base).invariantSeparatorsPath
            val ext = file.extension.lowercase()
            when {
                isUnityFs(file) -> bundles += Found(relative, file, unity = true)
                ext in images -> pictures += relative to file
                ext in setOf("txt", "md") || file.name.lowercase().startsWith("readme") || file.name.startsWith("说明") -> texts += relative to file
                // Not UnityFS but named like a bundle: replace the whole file if the game has it.
                ext == "ab" && game?.index?.match(relative) != null -> bundles += Found(relative, file, unity = false)
            }
        }
        if (bundles.isEmpty()) {
            // Existing AB imports keep their own cover images. A loose-only source
            // instead binds PNGs to a verified, pristine Android layout.
            val groups = if (unit.looseFiles.isNotEmpty()) listOf(unit.looseFiles) else files.groupBy { it.parentFile }.values
            val layouts = mutableMapOf<String, Set<String>>()
            for (group in groups) {
                if (group.none(LoosePng::isColor)) continue
                if (game == null) throw java.io.IOException(t(R.string.png_needs_game))
                importArtwork(unit, game, group, layouts, progress, imported, duplicates, failures)
            }
            return
        }
        val picturesOf = shared(pictures, bundles)
        val textsOf = shared(texts, bundles)
        val renders = if (bundles.size > SHARED_LIMIT) 1 else 2
        var saved = 0
        for ((i, found) in bundles.withIndex()) {
            coroutineContext.ensureActive()
            progress.update(t(R.string.import_step_analyze, found.file.name), i, bundles.size)
            runCatching {
                val bytes = found.file.readBytes()
                val bundle = if (found.unity) runCatching { BundleFile.read(bytes) }.getOrNull() else null
                val summary = bundle?.let { runCatching { BundleInspector.summarize(it) }.getOrNull() }
                val logical = if (found.unity) resolveLogical(found.relative, summary, game) else game?.index?.match(found.relative)?.logical
                val sha1 = Hashes.sha1(bytes)
                val fingerprint = Hashes.sha256("${logical ?: found.relative}|$sha1")
                val existing = library.byFingerprint(fingerprint)
                if (existing != null) {
                    log.warn(t(R.string.import_duplicate, found.relative, existing.info.name) + "\n${unit.sourceName}\n${library.dir(existing.id)}", "Import")
                    duplicates += t(R.string.import_duplicate, found.file.name, existing.info.name)
                } else if (game != null && logical != null && isGamesOwn(game, logical, bytes)) {
                    // A pack carries the game's own files along. Importing one changes nothing, so it waits for the user's say.
                    log.info("Identical to game · ${unit.sourceName}\n$logical\n${found.relative}", "Import")
                    held += Held(unit, found, logical)
                } else {
                    val note = textsOf[found.relative].orEmpty().minByOrNull { it.first.length }?.second
                    imported += save(unit, found, bytes, bundle, summary, logical, sha1, fingerprint, picturesOf[found.relative].orEmpty(), note, renders, game)
                    saved++
                }
            }.onFailure {
                if (it is CancellationException) throw it
                log.error(t(R.string.import_failed_log, found.relative), it)
                failures += t(R.string.item_detail, found.file.name, it.message ?: it.javaClass.simpleName)
            }
        }
        if (saved > 0) log.info(t(R.string.import_done_log, unit.title, saved))
    }

    private suspend fun importArtwork(
        unit: Staged, game: GameSession, files: List<File>, layouts: MutableMap<String, Set<String>>,
        progress: Progress, imported: MutableList<ModInfo>, duplicates: MutableList<String>, failures: MutableList<String>,
    ) {
        fun pristine(logical: String): ByteArray {
            val info = game.index.resolve(logical) ?: error(t(R.string.png_target, logical))
            return engine.pristineOriginal(game, info) ?: error(t(R.string.png_target, logical))
        }
        val inputs = linkedMapOf<String, MutableList<LooseArtwork.Input>>()
        val groups = files.filter { LoosePng.key(it) != null }.groupBy { LoosePng.key(it)!! }
        for ((i, entry) in groups.entries.withIndex()) {
            coroutineContext.ensureActive()
            val key = entry.key
            progress.update(t(R.string.import_step_analyze, key), i, groups.size)
            try {
                val input = LoosePng.group(key, entry.value)
                val logical = LooseArtwork.candidates(key).filter { path ->
                    game.index.resolve(path) != null && key in layouts.getOrPut(path) {
                        LooseArtwork.available(BundleFile.read(pristine(path)) { _, flags -> flags and 4 == 0 }, path)
                    }
                }.singleOrNull() ?: error(t(R.string.png_target, key))
                inputs.getOrPut(logical) { mutableListOf() } += input
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failures += t(R.string.item_detail, key, e.message.orEmpty())
            }
        }
        for ((logical, pages) in inputs) {
            coroutineContext.ensureActive()
            val names = pages.associate { page -> page.key to groups.getValue(page.key).single(LoosePng::isColor) }.toMutableMap()
            fun label() = names.values.joinToString { it.name }
            try {
                val prepared = BundleMerger.prepareArtwork(BundleFile.read(pristine(logical)), logical, pages, engine.codec) { key, reason ->
                    names.remove(key)
                    failures += t(R.string.item_detail, key, reason.message.orEmpty())
                }
                if (names.isEmpty()) continue
                val label = label()
                if (prepared == null) {
                    duplicates += t(R.string.warning_no_change, label)
                    continue
                }
                val (bytes, ids) = prepared
                val sha1 = Hashes.sha1(bytes)
                val fingerprint = Hashes.sha256("$logical|$sha1")
                val existing = library.byFingerprint(fingerprint)
                if (existing != null) {
                    duplicates += t(R.string.import_duplicate, label, existing.info.name)
                    continue
                }
                val bundle = BundleFile.read(bytes)
                imported += save(unit, Found(label, names.values.first(), true), bytes, bundle, BundleInspector.summarize(bundle),
                    logical, sha1, fingerprint, emptyList(), null, 1, game, textures = ids)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                val label = label()
                log.error(t(R.string.import_failed_log, label), e)
                failures += t(R.string.item_detail, label, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /**
     * Whether [bytes] are, beyond doubt, the game's own file for [logical] as it stands on disk:
     * the checksum is one the game has on record, the file there is the game's and not one this
     * app or another tool wrote, and it holds the same bytes.
     */
    private fun isGamesOwn(game: GameSession, logical: String, bytes: ByteArray): Boolean = runCatching {
        val info = game.index.resolve(logical) ?: return false
        val md5 = Hashes.md5(bytes)
        if (!info.lists(md5)) return false
        val path = game.paths.bundle(info.stored)
        val stat = game.fs.stat(path) ?: return false
        if (stat.size != bytes.size.toLong()) return false
        val owner = folderOwners.getOrPut(game.paths.bundles) { game.fs.stat(game.paths.bundles)?.owner ?: -1 }
        if (owner >= 0 && stat.owner >= 0 && stat.owner != owner) return false
        game.fs.md5(path) == md5
    }.getOrDefault(false)

    /**
     * Imports what [import] held back as the game's own files, on the user's say. They are saved
     * as mods that change nothing and marked as kept, so switching them on raises no question.
     */
    suspend fun importHeld(sessionId: String, game: GameSession?, progress: Progress): ImportOutcome = withContext(Dispatchers.IO) {
        val session = sessions[sessionId] ?: return@withContext ImportOutcome()
        val imported = ArrayList<ModInfo>()
        val failures = ArrayList<String>()
        try {
            for ((i, held) in session.held.withIndex()) {
                coroutineContext.ensureActive()
                progress.update(t(R.string.import_step_analyze, held.found.file.name), i, session.held.size)
                runCatching {
                    val bytes = held.found.file.readBytes()
                    val bundle = if (held.found.unity) runCatching { BundleFile.read(bytes) }.getOrNull() else null
                    val summary = bundle?.let { runCatching { BundleInspector.summarize(it) }.getOrNull() }
                    val sha1 = Hashes.sha1(bytes)
                    val fingerprint = Hashes.sha256("${held.logical}|$sha1")
                    imported += save(held.unit, held.found, bytes, bundle, summary, held.logical, sha1, fingerprint, emptyList(), null, 1, game, noop = true)
                }.onFailure {
                    log.error(t(R.string.import_failed_log, held.found.relative), it)
                    failures += t(R.string.item_detail, held.found.file.name, it.message ?: it.javaClass.simpleName)
                }
            }
            library.setStates(imported.associate { info -> info.id to { state: ModState -> state.copy(kept = true) } })
        } finally {
            discard(sessionId)
        }
        ImportOutcome(imported, emptyList(), failures)
    }

    /**
     * Pictures and notes by the bundle they describe. One belongs to the bundles under its folder
     * (or under the nearest folder above that holds any); when those are many it describes the
     * pack rather than a mod, and goes to none.
     */
    private fun shared(entries: List<Pair<String, File>>, bundles: List<Found>): Map<String, List<Pair<String, File>>> {
        val out = HashMap<String, MutableList<Pair<String, File>>>()
        fun under(dir: String) = if (dir.isEmpty()) bundles else bundles.filter { it.relative.startsWith("$dir/") }
        for (entry in entries) {
            var dir = entry.first.substringBeforeLast('/', "")
            var owners = under(dir)
            while (owners.isEmpty() && dir.isNotEmpty()) {
                dir = dir.substringBeforeLast('/', "")
                owners = under(dir)
            }
            if (owners.size <= SHARED_LIMIT) owners.forEach { out.getOrPut(it.relative) { ArrayList() } += entry }
        }
        return out
    }

    private fun isUnityFs(file: File): Boolean = runCatching {
        val head = ByteArray(8)
        file.inputStream().use { it.read(head) } == 8 && BundleFile.isUnityFs(head)
    }.getOrDefault(false)

    private fun resolveLogical(relative: String, summary: BundleSummary?, game: GameSession?): String? {
        val index = game?.index
        summary?.logicalName?.let { named ->
            if (index == null) return named
            index.resolve(named)?.let { return it.logical }
        }
        if (index != null) index.match(relative)?.let { return it.logical }
        // Without the game, fall back to the folder layout inside the archive.
        val segments = LogicalPath.of(relative).split('/')
        val start = segments.indexOfFirst { it.lowercase() in knownRoots }
        return if (start >= 0 && relative.endsWith(".ab", true)) segments.drop(start).joinToString("/").lowercase() else summary?.logicalName
    }

    /** Inspect a newly imported or refreshed file without applying it to the game. */
    private suspend fun inspectFile(
        path: String, name: String, origin: String, logical: String?, bytes: ByteArray, sha1: String,
        bundle: BundleFile?, summary: BundleSummary?, game: GameSession?, warnings: MutableCollection<ModWarning>,
        noop: Boolean = false, previous: ModFile? = null,
    ): ModFile {
        val md5 = Hashes.md5(bytes)
        if (summary != null && summary.targetPlatform != 0 && summary.targetPlatform != BundleSummary.PLATFORM_ANDROID) {
            val pc = summary.targetPlatform in setOf(BundleSummary.PLATFORM_WINDOWS, BundleSummary.PLATFORM_WINDOWS64)
            warnings += ModWarning(if (pc) ModWarning.PC_TEXTURES else ModWarning.PLATFORM, name, BundleSummary.platformName(summary.targetPlatform))
        }
        if (logical == null) warnings += ModWarning(ModWarning.UNRESOLVED, name)
        var delta: List<Long>? = null
        var deltaVersion: String? = null
        var replaced = 0
        var added = 0
        var identical = 0
        var comparisonVersion = COMPARISON_VERSION
        if (previous != null && previous.delta != null && previous.sha1 == sha1 && previous.logical == logical &&
            (previous.textureOnly || previous.comparisonVersion >= COMPARISON_VERSION || game == null ||
                (previous.platform == 13 && previous.deltaVersion != game.index.versionId))) {
            comparisonVersion = previous.comparisonVersion
            // A delta is based on the original at import. Keep it across game upgrades.
            delta = previous.delta
            deltaVersion = previous.deltaVersion
            replaced = previous.replaced
            added = previous.added
            identical = previous.identical
            if (delta.isEmpty()) warnings += ModWarning(ModWarning.NO_CHANGE, name)
        } else if (noop) {
            // The game's own file, imported at the user's wish: known to change nothing.
            delta = emptyList()
            deltaVersion = game?.index?.versionId
        } else if (game != null && logical != null && bundle != null) {
            runCatching {
                val info = game.index.resolve(logical) ?: return@runCatching
                val current = game.fs.md5(game.paths.bundle(info.stored))
                if (current == md5) {
                    warnings += ModWarning(ModWarning.SAME_AS_GAME, name)
                }
                // Measure against the unmodified original; skip when none can be trusted.
                val original = engine.pristineOriginal(game, info) ?: return@runCatching
                val result = BundleMerger.delta(BundleFile.read(original), bundle, engine.codec)
                if (result.matchedFile) {
                    delta = result.delta.sorted()
                    deltaVersion = game.index.versionId
                    replaced = result.replaced
                    added = result.added
                    identical = result.identical
                    if (result.delta.isEmpty()) warnings += ModWarning(ModWarning.NO_CHANGE, name)
                } else {
                    warnings += ModWarning(ModWarning.FILE_MISMATCH, name)
                }
            }.onFailure { log.warn(t(R.string.import_compare_failed, name, it.message ?: "")) }
        }
        val type = ContentTypes.classify(logical)
        return ModFile(
            path = path,
            logical = logical,
            kind = if (bundle == null) FileKind.RAW else FileKind.BUNDLE,
            size = bytes.size.toLong(),
            sha1 = sha1,
            md5 = md5,
            assetBundleName = summary?.assetBundleName,
            platform = summary?.targetPlatform ?: 0,
            unityVersion = summary?.unityVersion.orEmpty(),
            delta = delta,
            deltaVersion = deltaVersion,
            replaced = replaced,
            added = added,
            identical = identical,
            contents = listOf(type),
            origin = origin,
            comparisonVersion = comparisonVersion,
        )
    }

    private suspend fun save(
        unit: Staged,
        found: Found,
        bytes: ByteArray,
        bundle: BundleFile?,
        summary: BundleSummary?,
        logical: String?,
        sha1: String,
        fingerprint: String,
        pictures: List<Pair<String, File>>,
        note: File?,
        renders: Int,
        game: GameSession?,
        noop: Boolean = false,
        textures: Set<Long>? = null,
    ): ModInfo {
        val id = newId()
        val dir = library.dir(id)
        try {
            val path = logical ?: "unresolved/${sha1.take(8)}_${found.file.name}"
            val target = File(dir, "files/$path")
            target.parentFile?.mkdirs()
            if (textures == null) found.file.copyTo(target, overwrite = true) else target.writeBytes(bytes)
            val warnings = LinkedHashSet<ModWarning>()
            val file = inspectFile(path, found.file.name, found.relative, logical, bytes, sha1, bundle, summary,
                game.takeIf { textures == null }, warnings, noop).let { info ->
                if (textures == null) info else info.copy(textureOnly = true, delta = textures.sorted(),
                    deltaVersion = game?.index?.versionId, replaced = textures.size)
            }
            val type = ContentTypes.classify(logical)

            val previewDir = File(dir, "previews").apply { mkdirs() }
            val previews = ArrayList<String>()
            pictures
                .sortedWith(compareByDescending<Pair<String, File>> { it.second.nameWithoutExtension.lowercase().let { n -> n.startsWith("preview") || n.startsWith("cover") || n.contains("预览") } }.thenBy { it.first })
                .take(8).forEachIndexed { i, (_, picture) ->
                    savePreview(picture, File(previewDir, "image$i.webp"))?.let { previews += it.name }
                }
            if (previews.isEmpty() && bundle != null) previews += renderPreviews(bundle, previewDir, renders, changed = file.delta, textureOnly = file.textureOnly)
            val description = note?.let { readText(it) }.orEmpty()
            val author = Regex("""(?:作者|制作|author)\s*[:：]\s*(.+)""", RegexOption.IGNORE_CASE).find(description)?.groupValues?.get(1)?.trim().orEmpty()

            val info = ModInfo(
                id = id,
                name = unit.title,
                author = author.take(60),
                description = description.take(4000),
                source = unit.sourceName,
                importedAt = System.currentTimeMillis(),
                characters = operatorsOf(logical) { summary },
                skins = skinsOf(logical),
                tags = listOf(type),
                files = listOf(file),
                previews = previews,
                warnings = warnings.toList(),
                fingerprint = fingerprint,
                batch = unit.batch,
                archiveKeys = unit.archiveKeys,
                previewVersion = PREVIEW_VERSION,
            )
            library.save(info)
            log.info("${t(R.string.op_import)} · ${info.name}\n${unit.sourceName} / ${found.relative}\n${library.fileOf(id, file)}\n${logical.orEmpty()}\nID $id", "Import")
            return info
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
    }

    /**
     * The operators a bundle is for. Its path names them; a bundle that names none there but many
     * inside (an avatar hub) belongs to no one. [summary] is only asked for when the path is silent.
     */
    private fun operatorsOf(logical: String?, summary: () -> BundleSummary?): List<String> {
        if (logical != null && ContentTypes.classify(logical) == ContentTypes.STORY) {
            return listOfNotNull(catalog.resources.portraitOwner(logical)?.let { catalog.operator(it)?.id })
        }
        val named = logical?.let { LogicalPath.characterIds(it) }.orEmpty()
        val ids = named.ifEmpty { summary()?.characterIds.orEmpty().takeIf { it.size <= SHARED_LIMIT }.orEmpty() }
        return ids.mapNotNull { catalog.operator(it)?.id }.distinct()
    }

    /** Only a bundle made for one outfit (animated artwork) names it; `skinpack/` holds them all. */
    private fun skinsOf(logical: String?): List<String> = logical?.let { catalog.skinsIn(listOf(it)) }.orEmpty().toList()

    /** Renders up to [limit] textures of [bundle] into [dir]; returns the file names. */
    private fun renderPreviews(
        bundle: BundleFile, dir: File, limit: Int, prefix: String = "render${PREVIEW_VERSION}", changed: List<Long>? = null,
        textureOnly: Boolean = false,
    ): List<String> {
        dir.mkdirs()
        val names = ArrayList<String>()
        runCatching {
            PreviewRenderer.render(bundle, limit, media, changed.orEmpty().toSet(), textureOnly).forEachIndexed { i, bitmap ->
                val out = File(dir, "${prefix}_$i.webp")
                try {
                    out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it)) }
                    names += out.name
                } finally {
                    bitmap.recycle()
                }
            }
        }.onFailure { log.warn(t(R.string.import_preview_failed, it.message ?: "")) }
        return names
    }

    /**
     * Splits mods that hold several bundles, as older versions saved them, into one mod per
     * bundle. The pieces keep the name, switch and order of the mod they come from and count as
     * one import; the records of what is in the game follow them, so nothing is written there.
     *
     * @return how many mods the library gained.
     */
    suspend fun splitLegacy(progress: Progress): Int = withContext(Dispatchers.IO) {
        val legacy = library.mods.value.filter { it.info.files.size > 1 }
        val total = legacy.sumOf { it.info.files.size }
        var done = 0
        var gained = 0
        for (mod in legacy) {
            val old = mod.info
            // Pictures that came with a small mod stay with every piece; a pack's pieces get their own.
            val sharePictures = old.files.size <= SHARED_LIMIT && old.previews.any { it.startsWith("image") }
            val moved = HashMap<String, String>()
            val pieces = ArrayList<ModInfo>()
            for (file in old.files) {
                coroutineContext.ensureActive()
                progress.update(file.logical ?: file.path, done++, total)
                val source = library.fileOf(old.id, file)
                // Gone when an earlier run was cut short after moving it.
                if (!source.isFile) continue
                runCatching {
                    // The first piece stays where the mod was, so its id keeps meaning what it meant.
                    val id = if (pieces.isEmpty()) old.id else newId()
                    val target = library.fileOf(id, file)
                    if (id != old.id) {
                        target.parentFile?.mkdirs()
                        if (!source.renameTo(target)) {
                            source.copyTo(target, overwrite = true)
                            source.delete()
                        }
                    }
                    val bundle by lazy { if (file.kind == FileKind.BUNDLE) runCatching { BundleFile.read(target.readBytes()) }.getOrNull() else null }
                    val previewDir = File(library.dir(id), "previews")
                    val previews = if (sharePictures) {
                        if (id != old.id) old.previews.forEach { name -> runCatching { library.previewOf(old.id, name).copyTo(File(previewDir, name), overwrite = true) } }
                        old.previews
                    } else {
                        previewDir.deleteRecursively()
                        bundle?.let { renderPreviews(it, previewDir, 1) }.orEmpty()
                    }
                    val type = ContentTypes.classify(file.logical)
                    val name = file.origin.ifEmpty { file.path }.substringAfterLast('/')
                    val piece = old.copy(
                        id = id,
                        characters = operatorsOf(file.logical) { bundle?.let { runCatching { BundleInspector.summarize(it) }.getOrNull() } },
                        skins = skinsOf(file.logical),
                        tags = listOf(type),
                        files = listOf(file.copy(contents = listOf(type))),
                        previews = previews,
                        warnings = old.warnings.filter { it.file.isEmpty() || it.file == name },
                        fingerprint = Hashes.sha256("${file.logical ?: file.origin}|${file.sha1}"),
                        batch = old.batch.ifEmpty { old.id },
                        previewVersion = if (sharePictures) old.previewVersion else PREVIEW_VERSION,
                    )
                    // A moved bundle is on record at once, so a run that is cut short loses nothing.
                    if (id != old.id) {
                        library.store(piece)
                        moved["${old.id}:${file.sha1}"] = "$id:${file.sha1}"
                    }
                    pieces += piece
                }.onFailure { log.error(t(R.string.import_failed_log, file.logical ?: file.path), it) }
            }
            if (pieces.isEmpty()) {
                // Every bundle was moved by a run that did not get to finish; nothing is left of the old mod.
                if (old.files.none { library.fileOf(old.id, it).isFile }) library.delete(listOf(old.id))
                continue
            }
            // The pieces appear together, and the old mod is rewritten last: until then it is picked up again.
            val added = pieces.drop(1)
            library.adopt(added)
            library.setStates(added.associate { piece -> piece.id to { _: ModState -> mod.state } })
            engine.renameLayers(moved)
            library.save(pieces.first())
            gained += added.size
        }
        if (gained > 0) log.info(t(R.string.upgrade_done_log, gained))
        gained
    }

    private fun readText(file: File): String {
        val bytes = file.readBytes().take(16 * 1024).toByteArray()
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) String(bytes, charset("GBK")) else utf8.removePrefix("\uFEFF")
    }

    private fun savePreview(source: File, target: File): File? = runCatching {
        writePreview(target) { source.inputStream() }
        target
    }.getOrNull()

    private fun writePreview(target: File, open: () -> java.io.InputStream) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { t(R.string.preview_invalid) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        val bitmap = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: error(t(R.string.preview_invalid))
        try {
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    /** The editor holds document URIs until Save. Only app-owned file names reach mod.json. */
    suspend fun edit(id: String, name: String, description: String, previews: List<String>) = withContext(Dispatchers.IO) {
        val old = library.get(id)?.info ?: error(t(R.string.mod_deleted))
        val created = mutableListOf<File>()
        try {
            val names = previews.map { source ->
                if (source in old.previews) return@map source
                val uri = Uri.parse(source)
                require(uri.scheme == "content") { t(R.string.preview_invalid) }
                val target = library.previewOf(id, "custom_${newId()}.webp")
                target.parentFile?.mkdirs()
                created += target
                writePreview(target) { context.contentResolver.openInputStream(uri) ?: error(t(R.string.preview_invalid)) }
                target.name
            }
            library.commitPreviews(old, old.copy(
                name = name.trim().ifEmpty { old.name }, description = description.trim().take(4000),
                previews = names, previewVersion = if (names == old.previews) old.previewVersion else PREVIEW_VERSION,
            ))
        } finally {
            val saved = library.get(id)?.info?.previews.orEmpty()
            created.filterNot { it.name in saved }.forEach { it.delete() }
        }
    }

    /** Inspect the installed copy, without reimporting it or changing its switch or priority. */
    suspend fun refreshMod(id: String, game: GameSession?): Boolean = withContext(Dispatchers.IO) {
        val previous = library.get(id)?.info ?: error(t(R.string.mod_deleted))
        val dir = library.dir(id)
        val disk = AppJson.decodeFromString(ModInfo.serializer(), File(dir, "mod.json").readText())
        check(disk.id == id && disk.files.map { it.path } == previous.files.map { it.path })
        val generated = mutableListOf<String>()
        val owners = linkedSetOf<String>()
        val skins = linkedSetOf<String>()
        val warnings = mutableListOf<ModWarning>()
        try {
            val files = disk.files.map { file ->
                val source = library.fileOf(id, file)
                val bytes = source.readBytes()
                val bundle = if (file.kind == FileKind.BUNDLE || BundleFile.isUnityFs(bytes)) BundleFile.read(bytes) else null
                val summary = bundle?.let(BundleInspector::summarize)
                val logical = resolveLogical(file.origin.ifEmpty { file.path }, summary, game) ?: file.logical
                val sha1 = Hashes.sha1(bytes)
                owners += operatorsOf(logical) { summary }
                skins += skinsOf(logical)
                if (file.textureOnly && (sha1 != file.sha1 || logical != file.logical || file.delta.isNullOrEmpty()))
                    throw java.io.IOException(t(R.string.png_target, source.name))
                val refreshed = inspectFile(
                    file.path, source.name, file.origin, logical, bytes, sha1, bundle, summary, game, warnings, previous = file,
                ).copy(textureOnly = file.textureOnly)
                if (bundle != null && generated.isEmpty()) {
                    generated += renderPreviews(bundle, File(dir, "previews"), 2, "render${PREVIEW_VERSION}_${newId()}", refreshed.delta, refreshed.textureOnly)
                }
                refreshed
            }
            val kept = disk.previews.filter { name ->
                File(name).name == name && library.previewOf(id, name).isFile && (generated.isEmpty() || !name.startsWith("render"))
            }
            val fingerprint = files.singleOrNull()?.let { Hashes.sha256("${it.logical ?: it.origin}|${it.sha1}") } ?: disk.fingerprint
            library.commitPreviews(previous, disk.copy(
                files = files, tags = ContentTypes.of(files), characters = owners.toList(), skins = skins.toList(),
                warnings = warnings, fingerprint = fingerprint, previews = kept + generated,
                previewVersion = if (generated.isNotEmpty()) PREVIEW_VERSION else disk.previewVersion,
            ))
            generated.isNotEmpty()
        } finally {
            val saved = library.get(id)?.info?.previews.orEmpty()
            generated.filterNot { it in saved }.forEach { library.previewOf(id, it).delete() }
        }
    }

    /** Generated pictures affected by renderer fixes; supplied pictures are left intact. */
    fun previewsToRedraw(): List<ModInfo> = library.mods.value.map { it.info }.filter(::needsPreviewRedraw)

    /**
     * Draws the pictures of [mods] again with the current renderer: a still of animated artwork
     * or a model instead of its atlas page, or artwork with corrected transparency. Pictures
     * supplied with a mod are never touched; unreadable bundles keep their old thumbnails.
     */
    suspend fun redrawPreviews(mods: List<ModInfo>, progress: Progress) = withContext(Dispatchers.IO) {
        mods.forEachIndexed { i, info ->
            progress.update(info.name, i, mods.size)
            val file = info.files.firstOrNull { it.kind == FileKind.BUNDLE && it.size <= REDRAW_LIMIT } ?: return@forEachIndexed
            val source = library.fileOf(info.id, file)
            val pictures = if (source.isFile) {
                runCatching { PreviewRenderer.render(BundleFile.read(source.readBytes()), 1, media, file.delta.orEmpty().toSet(), file.textureOnly) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            if (library.get(info.id)?.info != info) {
                pictures.forEach { it.recycle() }
                return@forEachIndexed
            }
            // A failed render has not upgraded the stored picture; keep it eligible for retry.
            if (pictures.isEmpty()) return@forEachIndexed
            val names = run {
                val dir = File(library.dir(info.id), "previews")
                dir.mkdirs()
                pictures.mapIndexed { n, bitmap ->
                    // A new name each time, so no cached copy of the old picture is shown.
                    val out = File(dir, "render${PREVIEW_VERSION}_$n.webp")
                    out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it) }
                    bitmap.recycle()
                    out.name
                }
            }
            library.update(info.id) { current ->
                if (current.previews == info.previews) current.copy(previews = names, previewVersion = PREVIEW_VERSION) else current
            }
            val saved = library.get(info.id)?.info?.previews.orEmpty()
            File(library.dir(info.id), "previews").listFiles()
                ?.filter { it.name.startsWith("render") && it.name !in saved }?.forEach { it.delete() }
        }
        progress.update("", mods.size, mods.size)
    }

    companion object {
        /** Bumped when rendered pictures change enough to redraw old ones. */
        const val PREVIEW_VERSION = 5
        private const val REDRAW_LIMIT = 96L * 1024 * 1024

        internal fun needsPreviewRedraw(info: ModInfo): Boolean {
            // Audio-only bundles intentionally have no generated image.
            if (info.tags.isNotEmpty() && info.tags.all { it in setOf(ContentTypes.VOICE, ContentTypes.MUSIC, ContentTypes.SOUND) }) return false
            val required = when {
                // Version 5 shows a picture the mod changes, which only an album known to be changed in part can gain from.
                info.tags.any { it == ContentTypes.CG } && info.files.any { !it.delta.isNullOrEmpty() } -> 5
                info.previews.isEmpty() || info.tags.any { it in setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.STORY) } -> 4
                // Version 3 already fixed animated/model thumbnails; don't redraw them again
                // for version 4's static-artwork transparency correction.
                info.tags.any { it in setOf(ContentTypes.DYNAMIC, ContentTypes.CHIBI, ContentTypes.ENEMY) } -> 3
                else -> 0
            }
            return info.previewVersion < required && info.previews.all { it.startsWith("render") } &&
                info.files.any { it.kind == FileKind.BUNDLE && it.size <= REDRAW_LIMIT }
        }

        /** Up to this many bundles share the pictures and notes beside them, and get a second rendered preview. */
        private const val SHARED_LIMIT = 4

        /** The name mods of [source] get unless another is typed: its own, without a file's extension. */
        fun defaultTitle(source: ImportSource): String = defaultTitle(source.name, source is ImportSource.Folder)

        /** Folder names keep their dots ("skin v1.2"); only files lose the extension. */
        private fun defaultTitle(name: String, folder: Boolean): String = (if (folder) name else name.substringBeforeLast('.')).ifBlank { name }
    }
}
