package org.qaqrevival.amr.work

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.AppGraph
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.core.formatBytes
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.engine.Progress
import org.qaqrevival.amr.engine.SyncReport
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.game.GameInstalls
import org.qaqrevival.amr.library.ImportItem
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.ImportSource
import org.qaqrevival.amr.library.LibrarySpaceException
import org.qaqrevival.amr.privileged.RemoteEntry

/**
 * Runs every operation that touches files, one at a time, and reports progress to the UI
 * and to the foreground service.
 */
class OperationRunner(private val context: Context, private val graph: AppGraph, private val scope: CoroutineScope) {
    private val mutex = Mutex()
    private val _progress = MutableStateFlow<OperationProgress?>(null)
    val progress: StateFlow<OperationProgress?> = _progress.asStateFlow()

    private val _results = MutableSharedFlow<OperationResult>(extraBufferCapacity = 8)
    val results: SharedFlow<OperationResult> = _results.asSharedFlow()

    private val _update = MutableStateFlow<UpdateReport?>(null)
    val update: StateFlow<UpdateReport?> = _update.asStateFlow()

    private val _password = MutableStateFlow<PasswordRequest?>(null)
    val password: StateFlow<PasswordRequest?> = _password.asStateFlow()

    private val _found = MutableStateFlow<List<RemoteEntry>?>(null)
    val found: StateFlow<List<RemoteEntry>?> = _found.asStateFlow()

    private val _held = MutableStateFlow<HeldImport?>(null)
    val held: StateFlow<HeldImport?> = _held.asStateFlow()

    private val _usable = MutableStateFlow<UsableImport?>(null)
    val usable: StateFlow<UsableImport?> = _usable.asStateFlow()

    /** Set once the older library is back in its place: this version of the app has nothing to work with. */
    private val _closing = MutableStateFlow(false)
    val closing: StateFlow<Boolean> = _closing.asStateFlow()

    /** Why the older library could not be converted; nothing that needs the library runs until it is. */
    private val _stopped = MutableStateFlow<String?>(null)
    val stopped: StateFlow<String?> = _stopped.asStateFlow()

    private val applyQueue: ApplyQueue = ApplyQueue(scope, save = ::choose, apply = ::apply, failed = { failure(t(R.string.op_apply), it) })

    /**
     * What was in use for each game file before the choices that have not reached the game yet. A
     * file the game cannot take gets that back, so what is shown as in use is what the game has.
     */
    private val undo = HashMap<String, Set<String>>()

    val busy: Boolean get() = _progress.value != null

    private fun t(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun q(id: Int, count: Int): String = context.resources.getQuantityString(id, count, count)

    private fun startService() {
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, OperationService::class.java))
        }
    }

    /** The library is read, and an older one converted, before anything works with it. */
    private suspend fun awaitLibrary() {
        val reason = combine(graph.library.loaded, stopped) { loaded, reason -> if (loaded) "" else reason }.first { it != null }
        if (!reason.isNullOrEmpty()) throw IllegalStateException(t(R.string.upgrade_stopped, reason))
    }

    private suspend fun <T> exclusive(title: String, detailed: Boolean = false, block: suspend (Progress) -> T): T {
        awaitLibrary()
        return alone(title, detailed, block)
    }

    private suspend fun <T> alone(title: String, detailed: Boolean, block: suspend (Progress) -> T): T = mutex.withLock {
        _progress.value = OperationProgress(title, detailed = detailed)
        startService()
        graph.log.info(title, "Start")
        try {
            block(Progress { step, done, total -> _progress.value = OperationProgress(title, step, done, total, detailed) })
        } finally {
            _progress.value = null
        }
    }

    private fun emit(result: OperationResult) {
        _results.tryEmit(result)
        if (!AppVisibility.visible) Notifications.result(context, result.title, result.message)
        if (result.success) graph.log.info(t(R.string.item_detail, result.title, result.message), "Result") else graph.log.warn(t(R.string.item_detail, result.title, result.message), "Result")
    }

    private fun failure(title: String, error: Throwable) {
        graph.log.error(title, error, "Operation")
        _results.tryEmit(OperationResult(title, error.message ?: error.javaClass.simpleName, false))
        if (!AppVisibility.visible) Notifications.result(context, title, error.message ?: t(R.string.result_failed))
    }

    // ---- choosing --------------------------------------------------------------------------

    /**
     * Has the game use the versions [use] for their parts, and its own files for the parts of
     * [drop]. Choices show at once and are written together shortly after.
     */
    fun choose(use: Collection<String>, drop: Collection<String> = emptyList()): Unit = applyQueue.choose(use, drop)

    private suspend fun choose(choice: Choice): Set<String> {
        awaitLibrary()
        check(choice.use.none { graph.library.get(it)?.info?.awaitingSplit == true }) { t(R.string.parts_pending) }
        val before = graph.library.choose(choice.use, choice.drop)
        val named = choice.use + choice.drop
        val files = HashSet<String>()
        val held = HashMap<String, HashSet<String>>()
        for (mod in graph.library.mods.value) {
            val logical = mod.info.file.logical?.lowercase() ?: continue
            if (mod.id in before || mod.id in named) files += logical
            if (before[mod.id] ?: mod.inUse) held.getOrPut(logical) { HashSet() } += mod.id
        }
        synchronized(undo) { for (file in files) undo.putIfAbsent(file, held[file].orEmpty()) }
        return files
    }

    /** Gives [files] back what they had, unless something else has been chosen for them since. */
    private suspend fun revert(files: Map<String, Set<String>>) {
        val back = synchronized(undo) {
            // The later choice is still to be written; if that fails too, this is what it falls back to.
            val (later, last) = files.entries.partition { it.key in undo }
            for ((file, held) in later) undo[file] = held
            last.associate { it.toPair() }
        }
        if (back.isEmpty()) return
        val now = graph.library.mods.value.filter { it.inUse && it.info.file.logical?.lowercase() in back }.map { it.id }
        val held = back.values.flatten()
        graph.library.choose(held, now - held.toSet())
    }

    fun requestApply() {
        applyQueue.request()
    }

    private suspend fun prepare(session: GameSession) {
        if (session.fs.isRunning(session.server.packageName)) {
            if (graph.settings.current.stopGameBeforeApply) {
                session.fs.forceStop(session.server.packageName)
                delay(600)
            } else {
                throw IllegalStateException(t(R.string.error_game_running))
            }
        }
    }

    private suspend fun apply(targets: Set<String>?) {
        val title = t(R.string.op_apply)
        var open = emptyMap<String, Set<String>>()
        runCatching {
            exclusive(title) { progress ->
                open = synchronized(undo) { undo.toMap().also { undo.clear() } }
                val session = graph.games.session()
                prepare(session)
                settle(session, progress)
                val report = graph.engine.sync(session, graph.library.chosen(), progress = progress, targets = targets)
                revert(open.filterKeys { it in report.rejected })
                open = emptyMap()
                _update.value = graph.engine.check(session, graph.library.chosen(), targets = report.targets, previous = _update.value)
                report
            }
        }.onSuccess { emit(summary(title, it)) }.onFailure {
            revert(open)
            failure(title, it)
        }
    }

    /** Files imported before the game could be read are cut into their parts now that it can. */
    private suspend fun settle(session: GameSession, progress: Progress) {
        if (graph.importer.unsettled(session).isNotEmpty()) graph.importer.settle(session, progress, graph.upgrade::keep)
    }

    private fun summary(title: String, report: SyncReport): OperationResult {
        val parts = buildList {
            if (report.written.isNotEmpty()) add(q(R.plurals.sync_written, report.written.size))
            if (report.restored.isNotEmpty()) add(q(R.plurals.sync_restored, report.restored.size))
            if (report.ok && report.written.isEmpty() && report.restored.isEmpty() && report.skipped.isEmpty()) add(t(R.string.sync_nothing))
            if (report.skipped.isNotEmpty()) add(q(R.plurals.sync_skipped, report.skipped.size))
            if (report.errors.isNotEmpty()) add(q(R.plurals.sync_errors, report.errors.size))
        }
        return OperationResult(title, parts.joinToString(t(R.string.list_separator)), report.ok, report.errors + report.skipped)
    }

    // ---- updates & repair ------------------------------------------------------------------

    private val _checking = MutableStateFlow<OperationProgress?>(null)
    val checking: StateFlow<OperationProgress?> = _checking.asStateFlow()

    // The game files change throughout sync, but their applied record is committed
    // once at the end. Keep the check and publication in the same critical section.
    internal suspend fun checkWhenIdle(session: GameSession): UpdateReport? {
        if (!mutex.tryLock()) return null
        return try {
            val title = t(R.string.op_check_mods)
            _checking.value = OperationProgress(title)
            graph.engine.check(session, graph.library.chosen(), progress = { file, done, total ->
                _checking.value = OperationProgress(title, file, done, total)
            }).also { _update.value = it }
        } finally {
            _checking.value = null
            mutex.unlock()
        }
    }

    fun checkForUpdates() {
        if (busy) return
        scope.launch {
            runCatching {
                awaitLibrary()
                if (busy) return@launch
                val session = graph.games.session(askPermission = false)
                if (graph.importer.unsettled(session).isNotEmpty() && !busy) exclusive(t(R.string.op_import)) { settle(session, it) }
                checkWhenIdle(session)
            }.onFailure {
                if (it is CancellationException) throw it
                graph.log.warn("Update check · ${it.javaClass.simpleName} · ${it.message}", "Check")
            }
        }
    }

    fun repair() {
        scope.launch {
            val title = t(R.string.op_repair)
            runCatching { exclusive(title) { repairNow(it) } }
                .onSuccess { emit(summary(title, it)) }
                .onFailure { failure(title, it) }
        }
    }

    /** Called under mutex by both the UI and the background worker. */
    private suspend fun repairNow(progress: Progress): SyncReport {
        val session = graph.games.session(askPermission = false)
        prepare(session)
        settle(session, progress)
        _update.value = null
        Notifications.cancel(context, Notifications.ID_UPDATE)
        return try {
            graph.engine.sync(session, graph.library.chosen(), progress = progress, repair = true)
        } finally {
            // Only publish the post-commit state, even after a partial repair.
            _update.value = graph.engine.check(session, graph.library.chosen())
        }
    }

    /** Called by the worker: run [repairNow] under the shared lock. */
    suspend fun repairExclusive(progress: (OperationProgress) -> Unit): SyncReport {
        awaitLibrary()
        return mutex.withLock {
            val title = t(R.string.op_repair)
            _progress.value = OperationProgress(title)
            try {
                repairNow { step, done, total ->
                    val p = OperationProgress(title, step, done, total)
                    _progress.value = p
                    progress(p)
                }
            } finally {
                _progress.value = null
            }
        }
    }

    @Volatile private var stopHd = false

    fun stopArtwork() { stopHd = true }
    fun applyAllArtwork() = updateArtwork(null, true)
    fun setTextureQuality(choice: QualityScope, enabled: Boolean) = updateArtwork(choice, enabled)

    /** A preference applies immediately to previews even when game storage is offline.
     * A master toggle revisits installed layers and previously managed originals only.
     * Scanning the entire client is an explicit, interruptible foreground operation. */
    private fun updateArtwork(choice: QualityScope?, enabled: Boolean) {
        scope.launch {
            val title = t(if (choice == null) R.string.quality_all else if (enabled) R.string.quality_on else R.string.quality_off)
            runCatching {
                exclusive(title, detailed = choice?.logical == null) { progress ->
                    stopHd = false
                    if (choice != null) graph.settings.setQuality(choice, enabled)
                    val policy = graph.settings.readQuality()
                    val session = graph.games.session()
                    val previous = graph.engine.appliedState(session.server)
                    val mods = graph.library.chosen()
                    val keys = linkedSetOf<String>()
                    keys += previous.qualityPaths
                    keys += previous.bundles.keys
                    for (mod in mods) if (mod.info.file.kind == org.qaqrevival.amr.library.FileKind.BUNDLE)
                        mod.info.file.logical?.lowercase()?.let(keys::add)
                    if (choice == null || enabled && choice.operators.isNotEmpty()) {
                        for (info in session.index.all) {
                            if (stopHd) break
                            val path = info.logical.lowercase()
                            if (ArtworkQuality.supports(path) && policy.permits(path) &&
                                (choice == null || choice.matches(path)) && session.originals.has(info)) keys += path
                        }
                    }
                    if (enabled) choice?.logical?.lowercase()?.let(keys::add)
                    val target = keys.filter { path ->
                        ArtworkQuality.supportsMod(path) && (choice == null || choice.matches(path)) &&
                            (policy.permits(path) || (previous.bundles[path]?.enhancedPages ?: 0) > 0)
                    }.associateWith(policy::permits)
                    if (stopHd) return@exclusive SyncReport(skipped = listOf(t(R.string.quality_stopped)))
                    if (target.isEmpty()) return@exclusive SyncReport()
                    prepare(session)
                    val report = graph.engine.sync(session, mods, progress = progress, quality = target, stopRequested = { stopHd })
                    _update.value = graph.engine.check(session, graph.library.chosen(), targets = report.targets, previous = _update.value)
                    report
                }
            }.onSuccess { report ->
                if (choice != null && report.ok && report.written.isEmpty() && report.restored.isEmpty() && report.skipped.isEmpty())
                    emit(OperationResult(title, t(R.string.quality_saved), true))
                else emit(summary(title, report))
            }.onFailure { failure(title, it) }
        }
    }

    fun restoreAll() {
        scope.launch {
            val title = t(R.string.op_restore_all)
            runCatching {
                exclusive(title) { progress ->
                    val session = graph.games.session()
                    prepare(session)
                    graph.library.choose(emptyList(), graph.library.chosen().map { it.id })
                    synchronized(undo) { undo.clear() }
                    graph.engine.restoreAll(session, progress)
                }
            }.onSuccess { emit(summary(title, it)) }.onFailure { failure(title, it) }
        }
    }

    // ---- library ---------------------------------------------------------------------------

    fun refreshMod(id: String) {
        scope.launch {
            val title = t(R.string.mod_refresh)
            runCatching {
                exclusive(title) {
                    val session = runCatching { graph.games.session(askPermission = false) }.getOrNull()
                    graph.importer.refreshMod(id, session)
                }
            }.onSuccess { rendered ->
                graph.library.get(id)?.let { graph.log.info("$title · ${graph.library.describe(it.info)}", "MOD") }
                checkForUpdates()
                emit(OperationResult(title, t(if (rendered) R.string.mod_refreshed else R.string.mod_refreshed_no_image), true))
            }.onFailure { failure(title, it) }
        }
    }

    /**
     * Takes versions out of the game's files and then out of the library, in the one turn every
     * operation takes: nothing can lay them back in between, and a deletion that cannot reach the
     * game leaves them as they were rather than files changed by versions that no longer exist.
     */
    fun delete(ids: Collection<String>, part: PartRef? = null) {
        scope.launch {
            val title = t(R.string.op_delete)
            val gone = ids.toSet()
            runCatching {
                exclusive(title) { progress ->
                    val mods = graph.library.mods.value.filter { it.id in gone }
                    // Recheck after taking the operation lock, before touching any game files.
                    if (part != null) check(gone.size == 1 && mods.singleOrNull()?.info?.slots?.singleOrNull() == part) {
                        t(R.string.part_delete_blocked)
                    }
                    val files = mods.mapNotNull { it.info.file.logical?.lowercase() }.toSet()
                    // Also one no longer in use whose files have not been put back yet. With the game
                    // gone from the device there are no files of its to keep right.
                    val server = graph.games.selectedServer()
                    val laid = GameInstalls.find(context, server) != null && (mods.any { it.inUse } ||
                        graph.engine.appliedState(server).bundles.values.any { record -> record.layers.any { it.substringBefore(':') in gone } })
                    if (laid) {
                        val session = graph.games.session()
                        prepare(session)
                        val staying = graph.library.chosen().filter { it.id !in gone }
                        graph.engine.sync(session, staying, progress = progress, targets = files.takeIf { it.isNotEmpty() })
                    }
                    graph.library.delete(ids, part)
                    // What the last check said about them went with them.
                    _update.value = _update.value?.let { it.copy(affectedMods = it.affectedMods - gone, absent = it.absent - gone) }
                }
            }.onSuccess { emit(OperationResult(title, q(R.plurals.deleted_mods, ids.size), true)) }
                .onFailure { failure(title, it) }
        }
    }

    fun import(items: List<ImportItem>) = runImport(items, null, null)

    /**
     * Converts the library of an older version, once, as soon as the app is opened with it. What
     * it could not finish, because it was stopped or space ran out, is taken up the next time.
     */
    fun upgradeLibrary() {
        if (graph.library.loaded.value) return
        scope.launch {
            val title = t(R.string.op_upgrade)
            _stopped.value = null
            runCatching { alone(title, detailed = true) { progress -> graph.upgrade.run(progress) } }
                .onSuccess { count ->
                    emit(OperationResult(title, q(R.plurals.upgrade_done, count), true))
                }
                .onFailure { error ->
                    val reason = if (error is LibrarySpaceException) t(R.string.upgrade_space, formatBytes(error.needed), formatBytes(error.free))
                        else error.message ?: error.javaClass.simpleName
                    graph.log.error(title, error, "Operation")
                    emit(OperationResult(title, reason, false))
                    _stopped.value = reason
                }
        }
    }

    /** Puts the library back as the older version kept it, and closes the app, which would convert it again. */
    fun restoreLibrary() {
        scope.launch {
            val title = t(R.string.op_restore_library)
            runCatching { exclusive(title, detailed = true) { progress -> graph.upgrade.restore(progress) } }
                .onSuccess { count ->
                    graph.log.info("$title · $count", "Result")
                    _closing.value = true
                }
                .onFailure {
                    if (!graph.library.loaded.value) _stopped.value = it.message ?: it.javaClass.simpleName
                    failure(title, it)
                }
        }
    }

    /** The versions the last import brought are used, or stay as they are; it is asked once. */
    fun answerUsable(use: Boolean) {
        val import = _usable.value ?: return
        _usable.value = null
        if (use) choose(import.ids)
    }

    private fun offer(ids: List<String>) {
        val idle = ids.filter { id -> graph.library.get(id)?.inUse == false }
        if (idle.isNotEmpty()) _usable.value = UsableImport(idle)
    }

    fun answerPasswords(answers: Map<Int, String>) {
        val request = _password.value ?: return
        _password.value = null
        runImport(emptyList(), request.sessionId, answers)
    }

    /**
     * Refreshes generated thumbnails affected by renderer fixes once after an update,
     * with progress like any operation.
     */
    fun redrawPreviews() {
        scope.launch {
            // An older library is converted first; why it is not is reported there.
            runCatching { awaitLibrary() }.onFailure { if (it is CancellationException) throw it else return@launch }
            val mods = graph.importer.previewsToRedraw()
            if (mods.isEmpty()) return@launch
            val title = t(R.string.op_redraw_previews)
            runCatching { exclusive(title, detailed = true) { progress -> graph.importer.redrawPreviews(mods, progress) } }
                .onFailure { failure(title, it) }
        }
    }

    fun answerHeld(import: Boolean) {
        val offer = _held.value ?: return
        if (offer.comparisons.isEmpty()) offer.decision.complete(offer.files.associateWith {
            if (import) ImportDecision.BOTH else ImportDecision.EXISTING
        })
    }

    private suspend fun review(offer: HeldImport): Map<String, ImportDecision> {
        _held.value = offer
        return try {
            offer.decision.await()
        } finally {
            _held.value = null
        }
    }

    private fun runImport(items: List<ImportItem>, session: String?, answers: Map<Int, String>?) {
        scope.launch {
            val title = t(R.string.op_import)
            runCatching {
                exclusive(title, detailed = true) { progress ->
                    val needsRemote = items.any { it.source is ImportSource.Remote }
                    val game = if (answers != null && answers.isEmpty()) null else runCatching { graph.games.session(askPermission = needsRemote) }.getOrNull()
                    val remote = game?.fs ?: if (needsRemote) graph.games.remote() else null
                    graph.importer.import(items, remote, game, answers, session, progress, ::review)
                }
            }.onSuccess { outcome ->
                if (outcome.locked.isNotEmpty() && outcome.sessionId != null) {
                    _password.value = PasswordRequest(outcome.sessionId, outcome.locked, outcome.imported.size)
                    return@onSuccess
                }
                val message = buildList {
                    if (outcome.imported.isNotEmpty()) add(q(R.plurals.import_imported, outcome.imported.size))
                    if (outcome.identical.isNotEmpty()) add(q(R.plurals.import_identical, outcome.identical.size))
                    if (outcome.duplicates.isNotEmpty()) add(q(R.plurals.import_duplicates, outcome.duplicates.size))
                    if (outcome.skipped.isNotEmpty()) add(t(R.string.import_skipped_passwords, outcome.skipped.size))
                    if (outcome.failures.isNotEmpty()) add(q(R.plurals.import_failures, outcome.failures.size))
                }.joinToString(t(R.string.list_separator)).ifEmpty { t(R.string.import_nothing) }
                val fine = outcome.imported.isNotEmpty() || (outcome.failures.isEmpty() && (outcome.identical.isNotEmpty() || outcome.skipped.isNotEmpty() || outcome.duplicates.isNotEmpty()))
                emit(OperationResult(title, message, fine, outcome.failures + outcome.duplicates + outcome.skipped))
                if (outcome.reapply.isNotEmpty()) applyQueue.request(outcome.reapply)
                offer(outcome.usable)
            }.onFailure { failure(title, it) }
        }
    }

    /** Lists archives and bundles in the configured download folders. */
    fun scanDownloads() {
        scope.launch {
            val title = t(R.string.op_scan)
            runCatching {
                exclusive(title) { progress ->
                    val fs = graph.games.remote()
                    val user = android.os.Process.myUid() / 100_000
                    val folders = graph.settings.current.scanFolders.toList()
                    val known = graph.library.mods.value.map { it.info.source }.toSet()
                    val results = ArrayList<RemoteEntry>()
                    folders.forEachIndexed { i, folder ->
                        progress.update(folder, i, folders.size)
                        runCatching {
                            results += fs.find("/storage/emulated/$user/$folder", listOf(".zip", ".7z", ".rar", ".ab"), maxDepth = 3, limit = 500)
                        }
                    }
                    results.distinctBy { it.path }.filter { it.name !in known }.sortedByDescending { it.modified }
                }
            }.onSuccess { list ->
                _found.value = list
                if (list.isEmpty()) emit(OperationResult(title, t(R.string.scan_nothing), true))
            }.onFailure { failure(title, it) }
        }
    }

    fun clearFound() {
        _found.value = null
    }

    fun launchGame() {
        scope.launch {
            val server = graph.games.selectedServer()
            val intent = GameInstalls.launchIntent(context, server)
            if (intent == null) {
                _results.tryEmit(OperationResult(t(R.string.op_launch), t(R.string.error_not_installed, t(server.label)), false))
                return@launch
            }
            if (!graph.library.loaded.value) {
                runCatching { awaitLibrary() }.onFailure { failure(t(R.string.op_launch), it); return@launch }
            }
            // Make sure what is in use is in place first when access is available without prompting.
            val report = runCatching {
                val session = graph.games.session(askPermission = false)
                mutex.withLock {
                    graph.engine.check(session, graph.library.chosen()).also { _update.value = it }
                }
            }.getOrNull()
            if (report != null) {
                if (report.needsRepair && graph.settings.current.autoRepair) {
                    runCatching { exclusive(t(R.string.op_repair)) { repairNow(it) } }
                }
            }
            context.startActivity(intent)
        }
    }
}

/** Tracks whether an activity is in front, so results go to a notification otherwise. */
object AppVisibility {
    @Volatile var visible: Boolean = false
}
