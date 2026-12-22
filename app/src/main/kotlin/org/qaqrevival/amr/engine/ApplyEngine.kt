package org.qaqrevival.amr.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.core.Texts
import org.qaqrevival.amr.R
import org.qaqrevival.amr.game.AbInfo
import org.qaqrevival.amr.game.CheckLists
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.game.GamePaths
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.game.InstalledGame
import org.qaqrevival.amr.game.OriginalSource
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.COMPARISON_VERSION
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.privileged.GameFs
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.MergeLayer
import org.qaqrevival.amr.unity.merge.TextureCodec
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Everything needed to touch one installed client. */
class GameSession(
    val server: GameServer,
    val installed: InstalledGame?,
    val fs: GameFs,
    val index: GameIndex,
    val paths: GamePaths = GamePaths(server),
) {
    val originals = OriginalSource(fs, paths, installed?.apkPath)
}

fun interface Progress {
    fun update(step: String, done: Int, total: Int)
}

data class SyncReport(
    val written: List<String> = emptyList(),
    val restored: List<String> = emptyList(),
    val unchanged: Int = 0,
    val skipped: List<String> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    /** null when a complete reconciliation was needed, otherwise the affected logical files. */
    val targets: Set<String>? = null,
    val conflictFiles: List<String> = emptyList(),
    val rejected: Set<String> = emptySet(),
) {
    val ok: Boolean get() = errors.isEmpty()
}

/**
 * Brings the game files in line with the enabled mods.
 *
 * Every replaced bundle is rebuilt from its pristine original (kept in [BackupStore]) plus the
 * objects each enabled mod changes. When the game updates a bundle, the new file becomes the
 * original and the mods are laid over it again, keeping what the update added.
 */
class ApplyEngine(
    private val library: ModLibrary,
    private val backups: BackupStore,
    private val applied: AppliedStore,
    private val log: OperationLog,
    codecProvider: () -> TextureCodec = { TextureCodec() },
    private val qualityProvider: suspend () -> ArtworkQuality = { ArtworkQuality() },
    private val texts: Texts,
) {
    internal val codec by lazy(codecProvider)
    private data class Layer(val mod: LibraryMod, val file: ModFile)

    /** @param saved whether a copy is in the backups already; one that is not is stored before the file is replaced. */
    private class Original(val bytes: ByteArray, val md5: String, val location: OriginalLocation, val saved: Boolean)

    suspend fun sync(
        session: GameSession,
        enabled: List<LibraryMod>,
        force: Set<String> = emptySet(),
        progress: Progress = Progress { _, _, _ -> },
        targets: Set<String>? = null,
        quality: Map<String, Boolean> = emptyMap(),
        clearQuality: Boolean = false,
        stopRequested: () -> Boolean = { false },
    ): SyncReport = withContext(Dispatchers.IO) {
        val server = session.server
        val fs = session.fs
        val state = applied.load(server)
        val policy = qualityProvider()
        val managed = state.qualityPaths.toMutableSet()
        if (clearQuality) managed.clear() else state.bundles.filterValues { it.enhancedPages > 0 }.keys.forEach { managed += it }
        // A client/resource update needs a full reconciliation. Ordinary switches only touch
        // their own files, including all enabled layers that share any of those files.
        // A one-bundle quality action must not reapply unrelated MODs, even if a
        // client update is pending. Leave the global version stamp for a full sync.
        val scopedQuality = quality.isNotEmpty()
        val selected = if (scopedQuality) quality.keys else targets?.map { it.lowercase() }?.toSet()?.takeIf {
            state.versionId == session.index.versionId &&
                (session.installed == null || state.apkVersionCode == session.installed.versionCode)
        }
        val records = state.bundles.toMutableMap()
        val returned = state.returned.toMutableMap()
        val desired = LinkedHashMap<String, MutableList<Layer>>()
        for (mod in enabled) for (file in mod.info.files) {
            val logical = file.logical ?: continue
            if (selected != null && logical.lowercase() !in selected) continue
            // A file known to change nothing (the game's own, carried along in a pack) is no layer.
            if (file.delta?.isEmpty() == true && !needsComparison(file, session.index.versionId)) continue
            desired.getOrPut(logical.lowercase()) { ArrayList() } += Layer(mod, file)
        }
        val modDigests = library.mods.value.flatMap { mod -> mod.info.files.map { it.md5 } }.filter { it.isNotEmpty() }.toSet()
        // The game owns what it wrote. A file of another owner in its folder was put there by this
        // app's helper (shell or root) or by another tool, and that holds whatever became of the records.
        val gameUid = runCatching { fs.stat(session.paths.bundles)?.owner }.getOrNull()?.takeIf { it >= 0 }
        val strangers = if (gameUid == null) emptyMap() else runCatching { strangers(session, gameUid, selected) }.getOrDefault(emptyMap())
        returned.keys.retainAll { key -> (selected != null && key !in selected) || strangers[key]?.modified == returned[key] }
        val saved by lazy { backups.entries(server).filter { it.versionId == session.index.versionId }.groupBy { it.logical.lowercase() } }

        val written = ArrayList<String>()
        val restored = ArrayList<String>()
        val skipped = ArrayList<String>()
        val conflicts = ArrayList<String>()
        val conflictFiles = LinkedHashSet<String>()
        val errors = ArrayList<String>()
        val rejected = hashSetOf<String>()
        var unchanged = 0
        val listChanges = HashMap<String, Pair<String, Long>>()

        // A stranger no record and no mod accounts for is left from a run that was cut short.
        val leftovers = strangers.keys.filter { it !in records && it !in desired && it !in returned }
        val keys = (records.keys + desired.keys + leftovers + quality.keys).distinct().filter { selected == null || it in selected }
        try {
            for ((i, key) in keys.withIndex()) {
                coroutineContext.ensureActive()
                if (stopRequested()) {
                    skipped += texts.get(R.string.quality_stopped)
                    break
                }
                val layers = desired[key].orEmpty()
                val record = records[key]
                val wasEnhanced = (record?.enhancedPages ?: 0) > 0
                val canEnhance = (ArtworkQuality.supports(key) || layers.isNotEmpty() && ArtworkQuality.supportsMod(key)) &&
                    layers.all { it.file.kind == FileKind.BUNDLE }
                val enhance = !clearQuality && policy.permits(key) && canEnhance &&
                    (quality[key] ?: (wasEnhanced || key in managed || layers.isNotEmpty()))
                val excluded = if (enhance) policy.excluded(key) else emptySet()
                val display = record?.logical ?: layers.firstOrNull()?.file?.logical ?: key
                progress.update(display, i, keys.size)
                val info = session.index.resolve(key)
                fun context() = buildString {
                    append(session.server.packageName).append(" · ").append(session.index.versionId)
                    if (info != null) append("\n").append(session.paths.bundle(info.stored))
                    for (layer in layers) {
                        append("\n").append(library.describe(layer.mod.info))
                        layer.mod.state.parts?.let { append("\n").append(it.joinToString()) }
                    }
                    if (layers.isEmpty() && record != null) append("\n").append(record.layers.joinToString())
                }
                if (info == null) {
                    if (layers.isNotEmpty() || enhance) {
                        rejected += key
                        skipped += texts.get(R.string.sync_missing_in_game, display)
                        log.warn("${skipped.last()}\n${context()}", "Apply")
                    }
                    continue
                }
                try {
                    val path = session.paths.bundle(info.stored)
                    val intact = record != null && isIntact(fs, path, info, record)
                    if (record != null && record.physical != info.stored) removeOrphan(fs, session.paths, record)

                    // Not the game's own file, and not an original this app put back there.
                    val foreign = strangers[key]?.path == path && key !in returned

                    if (layers.isEmpty() && !enhance) {
                        if (record != null && intact) {
                            restore(session, info, record, listChanges, returned)
                            restored += display
                        } else if (record == null && foreign) {
                            // Left over. With its original in the backups it is put back; without, it is not this app's to judge.
                            backedUp(session, info, null, saved)?.let { original ->
                                if (fs.md5(path) == original.md5) {
                                    strangers[key]?.let { returned[key] = it.modified }
                                } else {
                                    putBack(session, info, original.bytes, original.md5, listChanges, returned)
                                    restored += display
                                }
                            }
                        }
                        records.remove(key)
                        continue
                    }
                    val signature = layers.map { it.mod.layerKey(it.file) }
                    if (record != null && intact && record.layers == signature && key !in force &&
                        record.matchesQuality(enhance, excluded) &&
                        layers.none { needsComparison(it.file, session.index.versionId) } && (record.layers.size < 2 || record.activeMods != null)) {
                        if (record.conflicts.isNotEmpty()) {
                            conflictFiles += display
                            conflicts += record.conflicts.map { texts.get(R.string.sync_item_detail, display, it) }
                        }
                        listChanges[info.logical.lowercase()] = record.outputMd5 to record.outputSize
                        unchanged++
                        continue
                    }

                    val original = when {
                        record != null && intact -> pristine(session, info, record)
                        else -> currentOriginal(session, info, path, modDigests, foreign, record, saved)
                    }
                    if (original == null) {
                        rejected += key
                        skipped += texts.get(R.string.sync_replaced_by_other, display)
                        log.warn("${skipped.last()}\n${context()}", "Apply")
                        continue
                    }
                    // A newly imported copy of an unchanged game file must not become
                    // a request to enhance the original merely because HD is on by default.
                    if ((!enhance || key !in quality && key !in managed) && layers.none { it.mod.partial } &&
                        layers.all { it.file.md5.equals(original.md5, ignoreCase = true) }) {
                        // The mod is the game's own file, byte for byte: nothing to lay over it, now or after an update.
                        if (record != null && intact) restore(session, info, record, listChanges, returned)
                        records.remove(key)
                        log.info("Skipped identical · $display\n${context()}", "Apply")
                        learnDeltas(layers, layers.associate { it.mod.id to emptySet<Long>() }, session.index.versionId)
                        unchanged++
                        continue
                    }
                    val built = build(session, original.bytes, layers, enhance, excluded)
                    conflicts += built.conflicts.map { texts.get(R.string.sync_item_detail, display, it) }
                    if (built.conflicts.isNotEmpty()) conflictFiles += display
                    if (built.bytes == null) {
                        // The mods change nothing here; make sure the original is in place.
                        if (record != null && intact) restore(session, info, record, listChanges, returned)
                        records.remove(key)
                        log.info("No changed objects · $display\n${context()}", "Apply")
                        learnDeltas(layers, built.deltas, session.index.versionId)
                        unchanged++
                        continue
                    }
                    val outMd5 = Hashes.md5(built.bytes)
                    if (built.enhanced > 0) {
                        val free = java.io.File(session.paths.storageRoot).usableSpace
                        val needed = built.bytes.size.toLong() + (if (original.saved) 0 else original.bytes.size) + 256L * 1024 * 1024
                        if (free in 1 until needed) {
                            errors += texts.get(R.string.quality_storage)
                            rejected += key
                            break
                        }
                    }
                    // The original is kept before the file that holds it is replaced.
                    if (!original.saved && original.location == OriginalLocation.DOWNLOADED) {
                        backups.save(server, info.logical, info.stored, session.index.versionId, original.bytes, original.md5)
                    }
                    fs.writeBytes(path, built.bytes)
                    returned.remove(key)
                    // From here the file is replaced, so nothing may come between the write and its record.
                    val stat = runCatching { fs.stat(path) }.getOrNull()
                    records[key] = AppliedBundle(
                        logical = info.logical,
                        physical = info.stored,
                        originalMd5 = original.md5,
                        originalSize = original.bytes.size.toLong(),
                        originalLocation = original.location,
                        outputMd5 = outMd5,
                        outputSize = built.bytes.size.toLong(),
                        outputModified = stat?.modified ?: 0,
                        layers = signature,
                        versionId = session.index.versionId,
                        appliedAt = System.currentTimeMillis(),
                        conflicts = built.conflicts,
                        warnings = built.warnings,
                        conflictMods = built.conflictMods,
                        activeMods = built.activeMods,
                        enhancedPages = built.enhanced,
                        enhancementVersion = if (enhance) 2 else 0,
                        excludedParts = excluded,
                    )
                    if (built.enhanced > 0) managed += key
                    listChanges[info.logical.lowercase()] = outMd5 to built.bytes.size.toLong()
                    written += display
                    log.info("${texts.get(R.string.logs_written)} · $display\n${context()}\n${built.bytes.size} bytes · $outMd5", "Apply")
                    if (built.warnings.isNotEmpty() || built.conflicts.isNotEmpty())
                        log.warn("$display\n${context()}\n${(built.warnings + built.conflicts).joinToString("\n")}", "Apply")
                    learnDeltas(layers, built.deltas, session.index.versionId)
                } catch (e: Throwable) {
                    // Running out of memory on one large bundle is that bundle's failure, not the end of the run.
                    if (e is CancellationException) throw e
                    rejected += key
                    log.error(texts.get(R.string.sync_failed_log, display) + "\n" + context(), e, "Apply")
                    val reason = if (e is OutOfMemoryError) texts.get(R.string.sync_bundle_memory) else e.message ?: e.javaClass.simpleName
                    errors += texts.get(R.string.sync_item_detail, display, reason)
                }
            }
        } finally {
            // Whatever stops the run, what it wrote goes on record: a replaced file without a record
            // would be taken for the game's own the next time, and backed up as the original.
            progress.update(texts.get(R.string.sync_step_check_lists), keys.size, keys.size)
            runCatching { CheckLists.patch(fs, session.paths, listChanges) }
                .onFailure { errors += texts.get(R.string.sync_item_detail, texts.get(R.string.sync_check_lists), it.message ?: ""); log.error(texts.get(R.string.sync_check_lists_failed), it) }
            applied.save(
                server,
                state.copy(
                    server = server.packageName,
                    versionId = if (scopedQuality) state.versionId else session.index.versionId,
                    apkVersionCode = if (scopedQuality) state.apkVersionCode else session.installed?.versionCode ?: state.apkVersionCode,
                    bundles = records,
                    checkedAt = System.currentTimeMillis(),
                    returned = returned,
                    qualityPaths = managed,
                ),
            )
        }
        SyncReport(written, restored, unchanged, skipped, conflicts.distinct(), errors, selected, conflictFiles.toList(), rejected)
    }

    private fun AppliedBundle.matchesQuality(enabled: Boolean, excluded: Set<String>) =
        if (enabled) enhancementVersion >= 2 && excludedParts == excluded else enhancedPages == 0

    /** Compares the game with what this app last wrote. */
    suspend fun check(session: GameSession, enabled: List<LibraryMod>, targets: Set<String>? = null, previous: UpdateReport? = null): UpdateReport = withContext(Dispatchers.IO) {
        val state = applied.load(session.server)
        val policy = qualityProvider()
        val selected = targets?.map { it.lowercase() }?.toSet()?.takeIf {
            previous != null && previous.newVersion == session.index.versionId &&
                previous.checkedServer == session.server.packageName && previous.checkedApkVersion == session.installed?.versionCode
        }
        val overwritten = if (selected == null) ArrayList() else ArrayList(previous!!.overwritten.filter { it.lowercase() !in selected })
        val missing = if (selected == null) ArrayList() else ArrayList(previous!!.missing.filter { it.lowercase() !in selected })
        for ((key, record) in state.bundles) {
            if (selected != null && key !in selected) continue
            val info = session.index.resolve(key)
            if (info == null) {
                missing += record.logical
                continue
            }
            if (!isIntact(session.fs, session.paths.bundle(info.stored), info, record)) overwritten += record.logical
        }
        val affected = enabled.filter { mod ->
            mod.info.files.any { file ->
                val logical = file.logical?.lowercase() ?: return@any false
                if (file.delta?.isEmpty() == true) return@any false
                val record = state.bundles[logical]
                val wantsHd = file.kind == FileKind.BUNDLE && ArtworkQuality.supportsMod(logical) && policy.permits(logical)
                session.index.resolve(logical) != null &&
                    (record == null || record.logical in overwritten || mod.layerKey(file) !in record.layers ||
                        !record.matchesQuality(wantsHd, policy.excluded(logical)))
            }
        }.map { it.id }
        val absent = enabled.filter { mod ->
            mod.info.files.any { file -> file.logical != null && session.index.resolve(file.logical) == null }
        }.map { it.id }
        UpdateReport(
            state.versionId,
            session.index.versionId,
            state.apkVersionCode != 0L && session.installed != null && session.installed.versionCode != state.apkVersionCode,
            overwritten,
            affected,
            missing,
            absent,
            session.server.packageName,
            session.installed?.versionCode,
        )
    }

    /** Puts every original back and forgets all records. */
    suspend fun restoreAll(session: GameSession, progress: Progress = Progress { _, _, _ -> }): SyncReport =
        sync(session, emptyList(), emptySet(), progress, clearQuality = true)

    fun appliedState(server: GameServer): AppliedState = applied.load(server)

    /**
     * Renames layers in the records of every client after mods were split: [moved] maps
     * `oldModId:fileSha1` to the layer's new name. The game files stay as they are.
     */
    fun renameLayers(moved: Map<String, String>) {
        if (moved.isEmpty()) return
        for (server in GameServer.entries) {
            val state = applied.load(server)
            if (state.bundles.values.none { bundle -> bundle.layers.any { it in moved } }) continue
            applied.save(server, state.copy(bundles = state.bundles.mapValues { (_, bundle) -> bundle.copy(layers = bundle.layers.map { moved[it] ?: it }) }))
        }
    }

    /**
     * The unmodified game file for [info], for measuring what a mod changes: the backup when this
     * app has replaced the file, otherwise the current file unless it is itself a mod.
     */
    fun pristineOriginal(session: GameSession, info: AbInfo): ByteArray? {
        val record = applied.load(session.server).bundles[info.logical.lowercase()]
        val path = session.paths.bundle(info.stored)
        if (record != null && runCatching { isIntact(session.fs, path, info, record) }.getOrDefault(false)) {
            return runCatching { pristine(session, info, record).bytes }.getOrNull()
        }
        val bytes = session.originals.read(info) ?: return null
        val md5 = Hashes.md5(bytes)
        if (library.mods.value.any { mod -> mod.info.files.any { it.md5 == md5 } }) return null
        if (info.md5.isNotEmpty() && !info.md5.equals(md5, true)) return null
        return bytes
    }

    /** Read-only A/B preview. Reuse the real merge order, never substitute a stale
     * backup or omit an enabled layer when comparing with the installed output. */
    internal fun beforeEnhancement(session: GameSession, info: AbInfo): ByteArray? {
        val key = info.logical.lowercase()
        val record = applied.load(session.server).bundles[key] ?: return null
        if (record.enhancedPages == 0 || !isIntact(session.fs, session.paths.bundle(info.stored), info, record)) return null
        val layers = library.enabledInOrder().flatMap { mod ->
            mod.info.files.filter { it.logical?.lowercase() == key && it.delta?.isEmpty() != true }.map { Layer(mod, it) }
        }
        if (layers.map { it.mod.layerKey(it.file) } != record.layers) return null
        val pristine = pristine(session, info, record).bytes
        return if (layers.isEmpty()) pristine else build(session, pristine, layers, enhance = false).bytes ?: pristine
    }

    private fun isIntact(fs: GameFs, path: String, info: AbInfo, record: AppliedBundle): Boolean {
        if (record.physical != info.stored) return false
        val stat = fs.stat(path) ?: return false
        if (stat.size != record.outputSize) return false
        if (record.outputModified != 0L && stat.modified == record.outputModified) return true
        return fs.md5(path) == record.outputMd5
    }

    private fun removeOrphan(fs: GameFs, paths: GamePaths, record: AppliedBundle) {
        val old = paths.bundle(record.physical)
        runCatching { if (fs.md5(old) == record.outputMd5) fs.delete(old) }
    }

    private fun pristine(session: GameSession, info: AbInfo, record: AppliedBundle): Original {
        backups.read(session.server, record.originalMd5)?.let { return Original(it, record.originalMd5, record.originalLocation, saved = true) }
        if (record.originalLocation == OriginalLocation.APK) {
            session.originals.readFromApk(info.name)?.let { bytes ->
                val md5 = Hashes.md5(bytes)
                if (md5 == record.originalMd5) return Original(bytes, md5, OriginalLocation.APK, saved = true)
            }
        }
        throw IOException(texts.get(R.string.sync_backup_missing))
    }

    /**
     * Bundles in the game's folder that the game does not own, by logical path, each under the
     * name it is stored by. Half-written files of a run that was cut short are cleared away.
     */
    private fun strangers(session: GameSession, gameUid: Int, targets: Set<String>? = null): Map<String, RemoteEntry> {
        val root = session.paths.bundles
        val found = HashMap<String, RemoteEntry>()
        val candidates = if (targets == null) session.fs.strangers(root, gameUid) else targets.mapNotNull { key ->
            session.index.resolve(key)?.let { session.fs.stat(session.paths.bundle(it.stored)) }
                ?.takeIf { it.owner >= 0 && it.owner != gameUid }
        }
        for (entry in candidates) {
            if (entry.name.startsWith(".") && (entry.name.endsWith(".amr-tmp") || entry.name.endsWith(".amr-copy"))) {
                runCatching { session.fs.delete(entry.path) }
                continue
            }
            if (!entry.name.endsWith(".ab", ignoreCase = true)) continue
            val key = LogicalPath.of(entry.path.removePrefix(root).trimStart('/')).lowercase()
            val info = session.index.resolve(key) ?: continue
            if (session.paths.bundle(info.stored) == entry.path) found[key] = entry
        }
        return found
    }

    /** The original of [info] from the backups: the one [record] names, else the newest kept under this resource version. */
    private fun backedUp(session: GameSession, info: AbInfo, record: AppliedBundle?, saved: Map<String, List<BackupEntry>>): Original? {
        if (record != null) {
            backups.read(session.server, record.originalMd5)?.let { return Original(it, record.originalMd5, record.originalLocation, saved = true) }
        }
        val entry = saved[info.logical.lowercase()]?.maxByOrNull { it.savedAt } ?: return null
        val bytes = backups.read(session.server, entry.md5) ?: return null
        return Original(bytes, entry.md5, OriginalLocation.DOWNLOADED, saved = true)
    }

    /**
     * The game's own copy of [info] as it stands on disk, or null when what is there is not the game's.
     *
     * @param foreign the file belongs to someone other than the game: this app's helper wrote it, or another tool.
     */
    private fun currentOriginal(
        session: GameSession,
        info: AbInfo,
        path: String,
        modDigests: Set<String>,
        foreign: Boolean,
        record: AppliedBundle?,
        saved: Map<String, List<BackupEntry>>,
    ): Original? {
        val fs = session.fs
        if (!fs.exists(path)) {
            val shipped = session.originals.readFromApk(info.name) ?: throw IOException(texts.get(R.string.sync_original_missing, info.name))
            return Original(shipped, Hashes.md5(shipped), OriginalLocation.APK, saved = true)
        }
        // A file this app replaced and lost the record of still has its original in the backups.
        if (foreign) backedUp(session, info, record, saved)?.let { return it }
        val bytes = fs.readBytes(path)
        val md5 = Hashes.md5(bytes)
        // A pack may carry the game's own files along; one that is byte for byte what the game has on
        // record is an original all the same. Anything else that is a mod's file, or that the game
        // did not write, is not.
        if ((md5 in modDigests || foreign) && !info.lists(md5)) return null
        return Original(bytes, md5, OriginalLocation.DOWNLOADED, saved = false)
    }

    private fun restore(session: GameSession, info: AbInfo, record: AppliedBundle, changes: MutableMap<String, Pair<String, Long>>, returned: MutableMap<String, Long>) {
        if (record.originalLocation == OriginalLocation.APK) {
            session.fs.delete(session.paths.bundle(info.stored))
            log.info("${texts.get(R.string.logs_restored)} · APK\n${session.paths.bundle(info.stored)}\n${record.layers}", "Restore")
            returned.remove(info.logical.lowercase())
            changes[info.logical.lowercase()] = record.originalMd5 to record.originalSize
        } else {
            val bytes = backups.read(session.server, record.originalMd5)
                ?: throw IOException(texts.get(R.string.sync_backup_missing))
            putBack(session, info, bytes, record.originalMd5, changes, returned)
        }
    }

    /** Writes an original back and notes that this file, though this app wrote it, is the game's content. */
    private fun putBack(session: GameSession, info: AbInfo, bytes: ByteArray, md5: String, changes: MutableMap<String, Pair<String, Long>>, returned: MutableMap<String, Long>) {
        val path = session.paths.bundle(info.stored)
        val key = info.logical.lowercase()
        session.fs.writeBytes(path, bytes)
        log.info("${texts.get(R.string.logs_restored)} · ${info.logical}\n$path\n$md5", "Restore")
        changes[key] = md5 to bytes.size.toLong()
        runCatching { session.fs.stat(path) }.getOrNull()?.let { returned[key] = it.modified }
    }

    private class Built(val bytes: ByteArray?, val conflicts: List<String>, val warnings: List<String>, val deltas: Map<String, Set<Long>>, val conflictMods: List<String> = emptyList(), val activeMods: List<String> = emptyList(), val enhanced: Int = 0)

    private fun readForApply(bytes: ByteArray, modName: String? = null): BundleFile {
        return try {
            BundleFile.read(bytes)
        } catch (e: Exception) {
            if (e !is IOException && e !is org.qaqrevival.amr.unity.io.UnityFormatException) throw e
            val label = if (modName == null) texts.get(R.string.sync_game_bundle_read)
                else texts.get(R.string.sync_mod_bundle_read, modName)
            throw IOException(texts.get(R.string.sync_item_detail, label, e.message ?: e.javaClass.simpleName), e)
        }
    }

    private fun needsComparison(file: ModFile, version: String): Boolean =
        !file.textureOnly && file.comparisonVersion < COMPARISON_VERSION &&
            (file.platform in setOf(5, 19) || file.platform == 13 && file.deltaVersion == version)

    private fun build(session: GameSession, original: ByteArray, layers: List<Layer>, enhance: Boolean, excluded: Set<String> = emptySet()): Built {
        val files = layers.map { it to library.fileOf(it.mod.id, it.file) }
        // Never silently fall back to replacing a Unity bundle with raw bytes (or vice versa).
        val unity = BundleFile.isUnityFs(original)
        if (files.any { isUnityFs(it.second) != unity } || (!unity && layers.any { it.mod.partial })) {
            throw IOException(texts.get(R.string.parts_incompatible))
        }
        if (!unity) {
            if (files.isEmpty()) throw IOException(texts.get(R.string.quality_unavailable))
            val top = files.last()
            val bytes = top.second.readBytes()
            val ids = files.map { it.first.mod.id }.distinct()
            val conflicts = if (ids.size > 1) listOf(texts.get(R.string.sync_whole_file, top.first.mod.info.name)) else emptyList()
            return Built(if (bytes.contentEquals(original)) null else bytes, conflicts, emptyList(), emptyMap(), if (ids.size > 1) ids else emptyList(), listOf(top.first.mod.id))
        }
        val base = readForApply(original)
        // Each mod file is parsed and let go of at once, and the merge empties the parsed bundles as
        // it takes their data: a voice mod of a hundred megabytes otherwise does not fit the heap.
        val mergeLayers = files.map { (layer, file) ->
            MergeLayer(layer.mod.id, {
                val bytes = file.readBytes()
                if ((layer.mod.partial || layer.file.textureOnly) && layer.file.sha1.isNotBlank() && Hashes.sha1(bytes) != layer.file.sha1) {
                    throw IOException(texts.get(R.string.parts_refresh))
                }
                readForApply(bytes, layer.mod.info.name)
            }, layer.file.delta?.takeUnless { needsComparison(layer.file, session.index.versionId) }?.toSet(),
                layer.mod.state.parts, textureOnly = layer.file.textureOnly)
        }
        val result = try {
            BundleMerger.merge(base, mergeLayers, consume = true, codec = codec,
                enhance = enhance && base.serializedNodes.size == 1, excludedParts = excluded)
        } catch (e: org.qaqrevival.amr.unity.io.UnityFormatException) {
            if (layers.none { it.mod.partial }) throw e
            throw IOException(texts.get(R.string.parts_incompatible) + " " + e.message, e)
        }
        val names = layers.associate { it.mod.id to it.mod.info.name }
        val conflicts = result.conflicts.map { conflict ->
            val who = conflict.layers.mapNotNull { names[it] }.joinToString(" / ")
            val winner = names[conflict.layers.last()].orEmpty()
            texts.get(R.string.sync_conflict, conflict.name.ifEmpty { texts.get(R.string.sync_object, conflict.pathId.toString()) }, who, winner)
        }
        val warnings = result.layers.flatMap { report -> report.warnings.map { "${names[report.id]}: $it" } }
        val deltas = result.layers.associate { it.id to it.completeDelta }
        return Built(result.bytes, conflicts, warnings, deltas,
            result.conflicts.flatMap { it.layers }.distinct(), layers.map { it.mod.id }.filter { it in result.activeLayers }.distinct(), result.enhancedPages)
    }

    private fun isUnityFs(file: java.io.File): Boolean {
        val head = ByteArray(8)
        return file.inputStream().use { it.read(head) } == 8 && BundleFile.isUnityFs(head)
    }

    /** Remembers which objects each mod changes, measured against a pristine original. */
    private suspend fun learnDeltas(layers: List<Layer>, deltas: Map<String, Set<Long>>, versionId: String) {
        for (layer in layers) {
            if (layer.file.delta != null && !needsComparison(layer.file, versionId)) continue
            val delta = deltas[layer.mod.id] ?: continue
            library.update(layer.mod.id) { info ->
                info.copy(files = info.files.map { file ->
                    if (file.sha1 == layer.file.sha1 && (file.delta == null || needsComparison(file, versionId)))
                        file.copy(delta = delta.sorted(), deltaVersion = versionId, comparisonVersion = COMPARISON_VERSION) else file
                })
            }
        }
    }
}
