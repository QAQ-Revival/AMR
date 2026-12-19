package org.qaqrevival.amr.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.CharacterCatalog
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

data class ImportOutcome(
    val imported: List<ModInfo> = emptyList(),
    val duplicates: List<String> = emptyList(),
    val failures: List<String> = emptyList(),
    /** Archive that needs a password; the session is kept so the import can resume. */
    val passwordFor: String? = null,
    val wrongPassword: Boolean = false,
    val sessionId: String? = null,
)

/**
 * Turns archives, folders and loose bundles into library mods: unpacks, finds the game file each
 * bundle replaces, groups files into mods, detects operators and skins, records what each bundle
 * changes and renders previews.
 */
class ModImporter(
    private val context: Context,
    private val library: ModLibrary,
    private val catalog: CharacterCatalog,
    private val engine: org.qaqrevival.amr.engine.ApplyEngine,
    private val log: OperationLog,
) {
    private fun t(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun describe(result: ExtractResult.Failed): String = when (result.reason) {
        ExtractFailure.NOT_ARCHIVE -> t(R.string.extract_not_archive)
        ExtractFailure.TOO_MANY_FILES -> t(R.string.extract_too_many_files)
        ExtractFailure.TOO_LARGE -> t(R.string.extract_too_large)
        ExtractFailure.RAR5 -> t(R.string.extract_rar5)
        ExtractFailure.OTHER -> result.detail
    }

    private val sessions = HashMap<String, File>()
    private val knownRoots = listOf(
        "chararts", "skinpack", "charpack", "arts", "avg", "audio", "battle", "spritepack", "refs", "ui",
        "activity", "building", "scenes", "retro", "graphics", "pkgrps", "raw", "crisisv2longterm", "crisisv2seasons",
    )

    fun cleanupStale() {
        File(context.cacheDir, "import").listFiles()?.forEach { if (it.name !in sessions.keys) it.deleteRecursively() }
    }

    fun discard(sessionId: String) {
        sessions.remove(sessionId)?.deleteRecursively()
    }

    suspend fun import(
        sources: List<ImportSource>,
        remote: GameFs?,
        game: GameSession?,
        passwords: List<String>,
        resumeSession: String? = null,
        progress: Progress,
    ): ImportOutcome = withContext(Dispatchers.IO) {
        val sessionId = resumeSession ?: newId()
        val sessionDir = sessions.getOrPut(sessionId) { File(context.cacheDir, "import/$sessionId") }
        val inbox = File(sessionDir, "in")
        try {
            if (resumeSession == null) {
                inbox.mkdirs()
                sources.forEachIndexed { i, source ->
                    progress.update(t(R.string.import_step_copy, source.name), i, sources.size)
                    stage(source, File(inbox, "$i"), remote)
                }
            }
            val roots = inbox.listFiles()?.sortedBy { it.name.toIntOrNull() ?: 0 }.orEmpty()
            val units = ArrayList<Pair<File, File>>()
            for (slot in roots) {
                val item = slot.listFiles()?.firstOrNull() ?: continue
                progress.update(t(R.string.import_step_extract, item.name), units.size, roots.size)
                when (val expanded = expand(item, File(sessionDir, "x/${slot.name}"), passwords, 0)) {
                    is Expanded.Done -> units += item to expanded.root
                    is Expanded.Password -> return@withContext ImportOutcome(passwordFor = expanded.archive, wrongPassword = expanded.wrong, sessionId = sessionId)
                    is Expanded.Failed -> return@withContext ImportOutcome(failures = listOf(t(R.string.item_detail, item.name, expanded.message)))
                }
            }
            val imported = ArrayList<ModInfo>()
            val duplicates = ArrayList<String>()
            val failures = ArrayList<String>()
            for ((index, unit) in units.withIndex()) {
                coroutineContext.ensureActive()
                val (item, root) = unit
                val sourceName = item.name
                // Folder names keep their dots ("skin v1.2"); only files lose the extension.
                val title = (if (item.isDirectory) sourceName else sourceName.substringBeforeLast('.')).ifBlank { sourceName }
                progress.update(t(R.string.import_step_analyze, sourceName), index, units.size)
                runCatching { analyze(sourceName, title, root, game, progress) }
                    .onSuccess { result ->
                        imported += result.first
                        duplicates += result.second
                        if (result.first.isEmpty() && result.second.isEmpty()) failures += t(R.string.item_detail, sourceName, t(R.string.import_no_bundles))
                    }
                    .onFailure {
                        log.error(t(R.string.import_failed_log, sourceName), it)
                        failures += t(R.string.item_detail, sourceName, it.message ?: it.javaClass.simpleName)
                    }
            }
            discard(sessionId)
            ImportOutcome(imported, duplicates, failures)
        } catch (e: Throwable) {
            discard(sessionId)
            throw e
        }
    }

    private fun stage(source: ImportSource, slot: File, remote: GameFs?) {
        slot.mkdirs()
        when (source) {
            is ImportSource.Document -> {
                val name = displayName(source.uri) ?: source.name
                val target = File(slot, sanitize(name))
                context.contentResolver.openInputStream(source.uri)?.use { input ->
                    target.outputStream().use { input.copyTo(it, 256 * 1024) }
                } ?: throw java.io.IOException(t(R.string.import_cannot_read, name))
            }
            is ImportSource.Folder -> {
                val rootId = DocumentsContract.getTreeDocumentId(source.uri)
                val name = displayName(DocumentsContract.buildDocumentUriUsingTree(source.uri, rootId)) ?: source.name
                copyTree(source.uri, rootId, File(slot, sanitize(name)), depth = 0, copied = IntArray(1))
            }
            is ImportSource.Remote -> {
                val fs = remote ?: throw java.io.IOException(t(R.string.import_needs_access, source.path))
                val entry = fs.stat(source.path) ?: throw java.io.IOException(t(R.string.import_missing_file, source.path))
                if (entry.isDirectory) {
                    val target = File(slot, sanitize(source.name))
                    for (file in fs.find(source.path, emptyList(), maxDepth = 12, limit = 20000)) {
                        val relative = file.path.removePrefix(source.path).trimStart('/')
                        val out = File(target, relative)
                        out.parentFile?.mkdirs()
                        fs.read(file.path) { input -> out.outputStream().use { input.copyTo(it, 256 * 1024) } }
                    }
                } else {
                    val target = File(slot, sanitize(source.name))
                    fs.read(source.path) { input -> target.outputStream().use { input.copyTo(it, 256 * 1024) } }
                }
            }
        }
    }

    /** Copies folder [documentId] of the picked [tree] into [target], as deep and as many files as a remote folder. */
    private fun copyTree(tree: Uri, documentId: String, target: File, depth: Int, copied: IntArray) {
        target.mkdirs()
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val children = context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId), columns, null, null, null)?.use { cursor ->
            buildList<Triple<String, String?, String?>> {
                while (cursor.moveToNext()) add(Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2)))
            }
        } ?: throw java.io.IOException(t(R.string.import_cannot_read, target.name))
        for ((id, name, mime) in children) {
            val out = File(target, sanitize(name ?: id))
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                if (depth < 12) copyTree(tree, id, out, depth + 1, copied)
                continue
            }
            if (++copied[0] > 20000) throw java.io.IOException(t(R.string.import_folder_too_many_files))
            context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { input ->
                out.outputStream().use { input.copyTo(it, 256 * 1024) }
            } ?: throw java.io.IOException(t(R.string.import_cannot_read, name ?: id))
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun sanitize(name: String): String = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").ifBlank { "mod" }

    private sealed interface Expanded {
        data class Done(val root: File) : Expanded
        data class Password(val archive: String, val wrong: Boolean) : Expanded
        data class Failed(val message: String) : Expanded
    }

    /** Unpacks [item] (and archives inside it, two levels deep) into [target]. */
    private fun expand(item: File, target: File, passwords: List<String>, depth: Int): Expanded {
        val type = if (item.isFile) ArchiveExtractor.typeOf(item) else null
        if (type == null) {
            if (item.isDirectory) return nested(item, passwords, depth)
            return Expanded.Done(item)
        }
        return when (val result = ArchiveExtractor.extract(item, target, passwords)) {
            ExtractResult.Ok -> nested(target, passwords, depth)
            is ExtractResult.NeedsPassword -> Expanded.Password(result.archive, result.wrong)
            is ExtractResult.Failed -> Expanded.Failed(describe(result))
        }
    }

    private fun nested(root: File, passwords: List<String>, depth: Int): Expanded {
        if (depth >= 2) return Expanded.Done(root)
        val archives = root.walkTopDown().filter { it.isFile && ArchiveExtractor.typeOf(it) != null }.toList()
        for (archive in archives) {
            val out = File(archive.parentFile, archive.nameWithoutExtension + ".unpacked")
            when (val result = expand(archive, out, passwords, depth + 1)) {
                is Expanded.Done -> archive.delete()
                is Expanded.Password -> return result
                is Expanded.Failed -> log.warn(t(R.string.import_skip_inner, archive.name, result.message))
            }
        }
        return Expanded.Done(root)
    }

    private class BundleCandidate(
        val file: File,
        val relative: String,
        val logical: String?,
        val summary: BundleSummary?,
        val sha1: String,
        val md5: String,
        val raw: Boolean,
    ) {
        /** Folder of the mod this file belongs to (relative, may be ""). */
        lateinit var modRoot: String
    }

    private val images = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    private suspend fun analyze(sourceName: String, archiveTitle: String, root: File, game: GameSession?, progress: Progress): Pair<List<ModInfo>, List<String>> {
        val base = if (root.isFile) root.parentFile!! else root
        val files = if (root.isFile) listOf(root) else root.walkTopDown().filter { it.isFile }.toList()
        val candidates = ArrayList<BundleCandidate>()
        val pictures = ArrayList<Pair<String, File>>()
        val texts = ArrayList<Pair<String, File>>()
        for ((i, file) in files.withIndex()) {
            coroutineContext.ensureActive()
            val relative = file.relativeTo(base).invariantSeparatorsPath
            val ext = file.extension.lowercase()
            when {
                isUnityFs(file) -> {
                    progress.update(t(R.string.import_step_analyze, file.name), i, files.size)
                    val bytes = file.readBytes()
                    val bundle = runCatching { BundleFile.read(bytes) }.getOrNull()
                    val summary = bundle?.let { runCatching { BundleInspector.summarize(it) }.getOrNull() }
                    val logical = resolveLogical(relative, summary, game)
                    candidates += BundleCandidate(file, relative, logical, summary, Hashes.sha1(bytes), Hashes.md5(bytes), raw = bundle == null)
                }
                ext in images -> pictures += relative to file
                ext in setOf("txt", "md") || file.name.lowercase().startsWith("readme") || file.name.startsWith("说明") -> texts += relative to file
                ext == "ab" && game != null -> {
                    // Not UnityFS but named like a bundle: replace the whole file if the game has it.
                    val info = game.index.match(relative)
                    if (info != null) {
                        val bytes = file.readBytes()
                        candidates += BundleCandidate(file, relative, info.logical, null, Hashes.sha1(bytes), Hashes.md5(bytes), raw = true)
                    }
                }
            }
        }
        if (candidates.isEmpty()) return emptyList<ModInfo>() to emptyList()

        for (candidate in candidates) candidate.modRoot = modRootOf(candidate.relative, candidate.logical)
        // Mods nested inside another mod's folder belong to that outer mod.
        val roots = candidates.map { it.modRoot }.distinct().sortedBy { it.length }
        val merged = HashMap<String, String>()
        for (r in roots) merged[r] = roots.firstOrNull { other -> other != r && other.isNotEmpty() && r.startsWith("$other/") } ?: r
        candidates.forEach { it.modRoot = merged[it.modRoot] ?: it.modRoot }
        val groups = candidates.groupBy { it.modRoot }

        val imported = ArrayList<ModInfo>()
        val duplicates = ArrayList<String>()
        for ((modRoot, members) in groups) {
            coroutineContext.ensureActive()
            val unique = members.distinctBy { it.logical ?: it.relative }
            val fingerprint = Hashes.sha256(unique.map { "${it.logical ?: it.relative}|${it.sha1}" }.sorted().joinToString("\n"))
            val name = when {
                modRoot.isEmpty() -> archiveTitle
                groups.size == 1 -> modRoot.substringAfterLast('/').let { if (it.equals(archiveTitle, true)) it else "$archiveTitle · $it" }
                else -> "$archiveTitle · ${modRoot.substringAfterLast('/')}"
            }
            val existing = library.byFingerprint(fingerprint)
            if (existing != null) {
                duplicates += t(R.string.import_duplicate, name, existing.info.name)
            } else {
                imported += save(name, sourceName, modRoot, unique, pictures, texts, groups.size == 1, fingerprint, game)
            }
        }
        return imported to duplicates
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

    private fun modRootOf(relative: String, logical: String?): String {
        val parent = relative.substringBeforeLast('/', "")
        if (logical == null) return parent
        val logicalDir = logical.substringBeforeLast('/', "")
        val normalized = LogicalPath.of(relative).lowercase()
        if (normalized.endsWith(logical.lowercase())) {
            return relative.substring(0, normalized.length - logical.length).trimEnd('/')
        }
        // The archive kept only the last folder (e.g. `dynchars/` instead of `arts/dynchars/`).
        val tail = logicalDir.substringAfterLast('/')
        if (tail.isNotEmpty() && parent.substringAfterLast('/').equals(tail, true)) return parent.substringBeforeLast('/', "")
        return parent
    }

    private suspend fun save(
        name: String,
        sourceName: String,
        modRoot: String,
        members: List<BundleCandidate>,
        pictures: List<Pair<String, File>>,
        texts: List<Pair<String, File>>,
        single: Boolean,
        fingerprint: String,
        game: GameSession?,
    ): ModInfo {
        val id = newId()
        val dir = library.dir(id)
        val filesDir = File(dir, "files").apply { mkdirs() }
        val warnings = LinkedHashSet<ModWarning>()
        val modFiles = ArrayList<ModFile>()
        val tags = LinkedHashSet<String>()
        val characterIds = LinkedHashSet<String>()
        val skinTexts = ArrayList<String>()
        for (member in members) {
            val path = member.logical ?: "unresolved/${member.sha1.take(8)}_${member.file.name}"
            val target = File(filesDir, path)
            target.parentFile?.mkdirs()
            member.file.copyTo(target, overwrite = true)
            val summary = member.summary
            tags += ContentTypes.classify(member.logical, summary)
            summary?.characterIds?.let(characterIds::addAll)
            member.logical?.let { characterIds += LogicalPath.characterIds(it); skinTexts += it }
            summary?.let { s -> skinTexts += s.containers; skinTexts += s.textures.map { it.name } }
            if (summary != null && summary.targetPlatform != 0 && summary.targetPlatform != BundleSummary.PLATFORM_ANDROID) {
                warnings += ModWarning(ModWarning.PLATFORM, member.file.name, BundleSummary.platformName(summary.targetPlatform))
            }
            if (member.logical == null) warnings += ModWarning(ModWarning.UNRESOLVED, member.file.name)
            var delta: List<Long>? = null
            var deltaVersion: String? = null
            var replaced = 0
            var added = 0
            var identical = 0
            if (game != null && member.logical != null && !member.raw) {
                runCatching {
                    val info = game.index.resolve(member.logical) ?: return@runCatching
                    val current = game.fs.md5(game.paths.bundle(info.name))
                    if (current == member.md5) {
                        warnings += ModWarning(ModWarning.SAME_AS_GAME, member.file.name)
                        return@runCatching
                    }
                    // Measure against the unmodified original; skip when none can be trusted.
                    val original = engine.pristineOriginal(game, info) ?: return@runCatching
                    val result = BundleMerger.delta(BundleFile.read(original), BundleFile.read(target.readBytes()))
                    if (result.matchedFile) {
                        delta = result.delta.sorted()
                        deltaVersion = game.index.versionId
                        replaced = result.replaced
                        added = result.added
                        identical = result.identical
                        if (result.delta.isEmpty()) warnings += ModWarning(ModWarning.NO_CHANGE, member.file.name)
                    } else {
                        warnings += ModWarning(ModWarning.FILE_MISMATCH, member.file.name)
                    }
                }.onFailure { log.warn(t(R.string.import_compare_failed, member.file.name, it.message ?: "")) }
            }
            modFiles += ModFile(
                path = path,
                logical = member.logical,
                kind = if (member.raw) FileKind.RAW else FileKind.BUNDLE,
                size = member.file.length(),
                sha1 = member.sha1,
                md5 = member.md5,
                assetBundleName = summary?.assetBundleName,
                platform = summary?.targetPlatform ?: 0,
                unityVersion = summary?.unityVersion.orEmpty(),
                delta = delta,
                deltaVersion = deltaVersion,
                replaced = replaced,
                added = added,
                identical = identical,
                contents = ContentTypes.classify(member.logical, summary).toList(),
                origin = member.relative,
            )
        }

        // Pictures and notes that sit in the mod's folder (or anywhere, for single-mod archives).
        fun inScope(relative: String) = single || modRoot.isEmpty() || relative.startsWith("$modRoot/")
        val previewDir = File(dir, "previews").apply { mkdirs() }
        val previews = ArrayList<String>()
        pictures.filter { inScope(it.first) }
            .sortedWith(compareByDescending<Pair<String, File>> { it.second.nameWithoutExtension.lowercase().let { n -> n.startsWith("preview") || n.startsWith("cover") || n.contains("预览") } }.thenBy { it.first })
            .take(8).forEachIndexed { i, (_, file) ->
                savePreview(file, File(previewDir, "image$i.webp"))?.let { previews += it.name }
            }
        if (previews.isEmpty()) {
            for (member in members) {
                if (previews.size >= 2 || member.raw) continue
                runCatching {
                    val bundle = BundleFile.read(member.file.readBytes())
                    PreviewRenderer.render(bundle, 2 - previews.size).forEachIndexed { i, bitmap ->
                        val out = File(previewDir, "render${previews.size + i}.webp")
                        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it) }
                        previews += out.name
                    }
                }.onFailure { log.warn(t(R.string.import_preview_failed, it.message ?: "")) }
            }
        }
        val note = texts.filter { inScope(it.first) }.sortedBy { it.first.length }.firstOrNull()?.second
        val description = note?.let { readText(it) }.orEmpty()
        val author = Regex("""(?:作者|制作|author)\s*[:：]\s*(.+)""", RegexOption.IGNORE_CASE).find(description)?.groupValues?.get(1)?.trim().orEmpty()

        val operators = characterIds.filter { catalog.operator(it) != null }
        val skins = catalog.skinsIn(skinTexts)
        val info = ModInfo(
            id = id,
            name = name,
            author = author.take(60),
            description = description.take(4000),
            source = sourceName,
            importedAt = System.currentTimeMillis(),
            characters = operators,
            skins = skins.toList(),
            tags = tags.toList(),
            files = modFiles,
            previews = previews,
            warnings = warnings.toList(),
            fingerprint = fingerprint,
        )
        library.save(info)
        log.info(t(R.string.import_done_log, name, modFiles.size))
        return info
    }

    private fun readText(file: File): String {
        val bytes = file.readBytes().take(16 * 1024).toByteArray()
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) String(bytes, charset("GBK")) else utf8.removePrefix("\uFEFF")
    }

    private fun savePreview(source: File, target: File): File? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        if (bounds.outWidth <= 0) return@runCatching null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        val bitmap = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it) }
        bitmap.recycle()
        target
    }.getOrNull()
}
