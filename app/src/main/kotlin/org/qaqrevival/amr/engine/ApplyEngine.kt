package org.qaqrevival.amr.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.core.Hashes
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
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.privileged.GameFs
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.MergeLayer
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
) {
    val ok: Boolean get() = errors.isEmpty()
}

data class UpdateReport(
    val oldVersion: String,
    val newVersion: String,
    val apkChanged: Boolean,
    /** Bundles the game replaced since this app wrote them. */
    val overwritten: List<String>,
    /** Enabled mods whose files are not in effect. */
    val affectedMods: List<String>,
    /** Bundles this app manages that the current game no longer lists. */
    val missing: List<String>,
) {
    val versionChanged: Boolean get() = oldVersion.isNotEmpty() && oldVersion != newVersion
    val needsRepair: Boolean get() = overwritten.isNotEmpty() || affectedMods.isNotEmpty()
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
    private val texts: Texts,
) {
    private data class Layer(val mod: LibraryMod, val file: ModFile)

    private class Original(val bytes: ByteArray, val md5: String, val location: OriginalLocation)

    suspend fun sync(
        session: GameSession,
        enabled: List<LibraryMod>,
        force: Set<String> = emptySet(),
        progress: Progress = Progress { _, _, _ -> },
    ): SyncReport = withContext(Dispatchers.IO) {
        val server = session.server
        val fs = session.fs
        val state = applied.load(server)
        val records = state.bundles.toMutableMap()
        val desired = LinkedHashMap<String, MutableList<Layer>>()
        for (mod in enabled) for (file in mod.info.files) {
            val logical = file.logical ?: continue
            desired.getOrPut(logical.lowercase()) { ArrayList() } += Layer(mod, file)
        }
        val modDigests = library.mods.value.flatMap { mod -> mod.info.files.map { it.md5 } }.filter { it.isNotEmpty() }.toSet()

        val written = ArrayList<String>()
        val restored = ArrayList<String>()
        val skipped = ArrayList<String>()
        val conflicts = ArrayList<String>()
        val errors = ArrayList<String>()
        var unchanged = 0
        val listChanges = HashMap<String, Pair<String, Long>>()

        val keys = (records.keys + desired.keys).distinct()
        for ((i, key) in keys.withIndex()) {
            coroutineContext.ensureActive()
            val layers = desired[key].orEmpty()
            val record = records[key]
            val display = record?.logical ?: layers.firstOrNull()?.file?.logical ?: key
            progress.update(display, i, keys.size)
            val info = session.index.resolve(key)
            if (info == null) {
                if (layers.isNotEmpty()) skipped += texts.get(R.string.sync_missing_in_game, display)
                continue
            }
            try {
                val path = session.paths.bundle(info.name)
                val intact = record != null && isIntact(fs, path, info, record)
                if (record != null && record.physical != info.name) removeOrphan(fs, session.paths, record)

                if (layers.isEmpty()) {
                    if (record != null && intact) {
                        restore(session, info, record, listChanges)
                        restored += display
                    }
                    records.remove(key)
                    continue
                }
                val signature = layers.map { "${it.mod.id}:${it.file.sha1}" }
                if (record != null && intact && record.layers == signature && key !in force) {
                    listChanges[info.name] = record.outputMd5 to record.outputSize
                    unchanged++
                    continue
                }

                val original = when {
                    record != null && intact -> pristine(session, info, record)
                    else -> currentOriginal(session, info, path, modDigests)
                }
                if (original == null) {
                    skipped += texts.get(R.string.sync_replaced_by_other, display)
                    continue
                }
                val built = build(session, original.bytes, layers)
                conflicts += built.conflicts.map { texts.get(R.string.sync_item_detail, display, it) }
                if (built.bytes == null) {
                    // The mods change nothing here; make sure the original is in place.
                    if (record != null && intact) restore(session, info, record, listChanges)
                    records.remove(key)
                    skipped += texts.get(R.string.sync_no_change, display)
                    learnDeltas(layers, built.deltas, session.index.versionId)
                    continue
                }
                fs.writeBytes(path, built.bytes)
                val outMd5 = Hashes.md5(built.bytes)
                val stat = fs.stat(path)
                records[key] = AppliedBundle(
                    logical = info.logical,
                    physical = info.name,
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
                )
                listChanges[info.name] = outMd5 to built.bytes.size.toLong()
                written += display
                learnDeltas(layers, built.deltas, session.index.versionId)
            } catch (e: Exception) {
                log.error(texts.get(R.string.sync_failed_log, display), e)
                errors += texts.get(R.string.sync_item_detail, display, e.message ?: e.javaClass.simpleName)
            }
        }
        progress.update(texts.get(R.string.sync_step_check_lists), keys.size, keys.size)
        runCatching { CheckLists.patch(fs, session.paths, listChanges) }
            .onFailure { errors += texts.get(R.string.sync_item_detail, texts.get(R.string.sync_check_lists), it.message ?: ""); log.error(texts.get(R.string.sync_check_lists_failed), it) }
        applied.save(
            server,
            state.copy(
                server = server.packageName,
                versionId = session.index.versionId,
                apkVersionCode = session.installed?.versionCode ?: state.apkVersionCode,
                bundles = records,
                checkedAt = System.currentTimeMillis(),
            ),
        )
        SyncReport(written, restored, unchanged, skipped, conflicts.distinct(), errors)
    }

    /** Compares the game with what this app last wrote. */
    suspend fun check(session: GameSession, enabled: List<LibraryMod>): UpdateReport = withContext(Dispatchers.IO) {
        val state = applied.load(session.server)
        val overwritten = ArrayList<String>()
        val missing = ArrayList<String>()
        for ((key, record) in state.bundles) {
            val info = session.index.resolve(key)
            if (info == null) {
                missing += record.logical
                continue
            }
            if (!isIntact(session.fs, session.paths.bundle(info.name), info, record)) overwritten += record.logical
        }
        val affected = enabled.filter { mod ->
            mod.info.files.any { file ->
                val logical = file.logical?.lowercase() ?: return@any false
                if (file.delta?.isEmpty() == true) return@any false
                val record = state.bundles[logical]
                session.index.resolve(logical) != null &&
                    (record == null || record.logical in overwritten || record.layers.none { it.startsWith(mod.id + ":") })
            }
        }.map { it.id }
        UpdateReport(
            state.versionId,
            session.index.versionId,
            state.apkVersionCode != 0L && session.installed != null && session.installed.versionCode != state.apkVersionCode,
            overwritten,
            affected,
            missing,
        )
    }

    /** Puts every original back and forgets all records. */
    suspend fun restoreAll(session: GameSession, progress: Progress = Progress { _, _, _ -> }): SyncReport =
        sync(session, emptyList(), emptySet(), progress)

    fun appliedState(server: GameServer): AppliedState = applied.load(server)

    /**
     * The unmodified game file for [info], for measuring what a mod changes: the backup when this
     * app has replaced the file, otherwise the current file unless it is itself a mod.
     */
    fun pristineOriginal(session: GameSession, info: AbInfo): ByteArray? {
        val record = applied.load(session.server).bundles[info.logical.lowercase()]
        val path = session.paths.bundle(info.name)
        if (record != null && runCatching { isIntact(session.fs, path, info, record) }.getOrDefault(false)) {
            return runCatching { pristine(session, info, record).bytes }.getOrNull()
        }
        val bytes = session.originals.read(info) ?: return null
        val md5 = Hashes.md5(bytes)
        if (library.mods.value.any { mod -> mod.info.files.any { it.md5 == md5 } }) return null
        if (info.md5.isNotEmpty() && !info.md5.equals(md5, true)) return null
        return bytes
    }

    private fun isIntact(fs: GameFs, path: String, info: AbInfo, record: AppliedBundle): Boolean {
        if (record.physical != info.name) return false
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
        backups.read(session.server, record.originalMd5)?.let { return Original(it, record.originalMd5, record.originalLocation) }
        if (record.originalLocation == OriginalLocation.APK) {
            session.originals.readFromApk(info.name)?.let { bytes ->
                val md5 = Hashes.md5(bytes)
                if (md5 == record.originalMd5) return Original(bytes, md5, OriginalLocation.APK)
            }
        }
        throw IOException(texts.get(R.string.sync_backup_missing))
    }

    private fun currentOriginal(session: GameSession, info: AbInfo, path: String, modDigests: Set<String>): Original? {
        val fs = session.fs
        if (fs.exists(path)) {
            val bytes = fs.readBytes(path)
            val md5 = Hashes.md5(bytes)
            if (md5 in modDigests) return null
            backups.save(session.server, info.logical, info.name, session.index.versionId, bytes, md5)
            return Original(bytes, md5, OriginalLocation.DOWNLOADED)
        }
        val shipped = session.originals.readFromApk(info.name) ?: throw IOException(texts.get(R.string.sync_original_missing, info.name))
        return Original(shipped, Hashes.md5(shipped), OriginalLocation.APK)
    }

    private fun restore(session: GameSession, info: AbInfo, record: AppliedBundle, changes: MutableMap<String, Pair<String, Long>>) {
        val path = session.paths.bundle(info.name)
        if (record.originalLocation == OriginalLocation.APK) {
            session.fs.delete(path)
        } else {
            val bytes = backups.read(session.server, record.originalMd5)
                ?: throw IOException(texts.get(R.string.sync_backup_missing))
            session.fs.writeBytes(path, bytes)
        }
        changes[info.name] = record.originalMd5 to record.originalSize
    }

    private class Built(val bytes: ByteArray?, val conflicts: List<String>, val warnings: List<String>, val deltas: Map<String, Set<Long>>)

    private fun build(session: GameSession, original: ByteArray, layers: List<Layer>): Built {
        val loaded = layers.map { it to library.fileOf(it.mod.id, it.file).readBytes() }
        // Files that are not bundles (or originals that are not) are replaced whole; the top layer wins.
        if (!BundleFile.isUnityFs(original) || loaded.any { !BundleFile.isUnityFs(it.second) }) {
            val top = loaded.last()
            val names = loaded.map { it.first.mod.info.name }.distinct()
            val conflicts = if (names.size > 1) listOf(texts.get(R.string.sync_whole_file, top.first.mod.info.name)) else emptyList()
            return Built(if (top.second.contentEquals(original)) null else top.second, conflicts, emptyList(), emptyMap())
        }
        val base = BundleFile.read(original)
        val mergeLayers = loaded.map { (layer, bytes) ->
            MergeLayer(layer.mod.id, BundleFile.read(bytes), layer.file.delta?.toSet())
        }
        val result = BundleMerger.merge(base, mergeLayers)
        val names = layers.associate { it.mod.id to it.mod.info.name }
        val conflicts = result.conflicts.map { conflict ->
            val who = conflict.layers.mapNotNull { names[it] }.joinToString(" / ")
            val winner = names[conflict.layers.last()].orEmpty()
            texts.get(R.string.sync_conflict, conflict.name.ifEmpty { texts.get(R.string.sync_object, conflict.pathId.toString()) }, who, winner)
        }
        val warnings = result.layers.flatMap { report -> report.warnings.map { "${names[report.id]}: $it" } }
        val deltas = result.layers.associate { it.id to it.delta }
        return Built(result.bytes, conflicts, warnings, deltas)
    }

    /** Remembers which objects each mod changes, measured against a pristine original. */
    private suspend fun learnDeltas(layers: List<Layer>, deltas: Map<String, Set<Long>>, versionId: String) {
        for (layer in layers) {
            if (layer.file.delta != null) continue
            val delta = deltas[layer.mod.id] ?: continue
            library.update(layer.mod.id) { info ->
                info.copy(files = info.files.map { file ->
                    if (file.sha1 == layer.file.sha1 && file.delta == null) file.copy(delta = delta.sorted(), deltaVersion = versionId) else file
                })
            }
        }
    }
}
