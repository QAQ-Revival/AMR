package org.qaqrevival.amr.work

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.AppGraph
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.core.QualityScope
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.engine.Progress
import org.qaqrevival.amr.engine.SyncReport
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.game.GameInstalls
import org.qaqrevival.amr.library.ImportItem
import org.qaqrevival.amr.library.ImportSource
import org.qaqrevival.amr.library.PartChange
import org.qaqrevival.amr.library.partFile
import org.qaqrevival.amr.library.LibraryMod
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

    private val applyQueue = ApplyQueue(scope,
        save = { changes ->
            val targets = graph.library.mods.value.filter { it.id in changes }.flatMap { mod -> mod.info.files.mapNotNull { it.logical?.lowercase() } }.toSet()
            graph.library.setEnabled(changes)
            targets
        },
        apply = ::apply,
        failed = { failure(t(R.string.op_apply), it) },
    )

    val busy: Boolean get() = _progress.value != null

    private fun t(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun q(id: Int, count: Int): String = context.resources.getQuantityString(id, count, count)

    private fun startService() {
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, OperationService::class.java))
        }
    }

    private suspend fun <T> exclusive(title: String, detailed: Boolean = false, block: suspend (Progress) -> T): T = mutex.withLock {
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

    // ---- switching -------------------------------------------------------------------------

    fun setEnabled(changes: Map<String, Boolean>) {
        applyQueue.setEnabled(changes)
    }

    /** Lets [id] win over other enabled mods on shared objects. */
    fun bringToFront(id: String) {
        scope.launch {
            graph.library.raisePriority(id)
            graph.library.get(id)?.takeIf { it.enabled }?.let { mod ->
                applyQueue.request(mod.info.files.mapNotNull { it.logical?.lowercase() }.toSet())
            }
        }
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

    /** Stage all choices, build each affected game AB once and commit only accepted files.
     * A failed compatibility check leaves that AB and its previous switches alone. */
    fun applyParts(changes: Map<String, PartChange>) {
        if (changes.isEmpty()) return
        scope.launch {
            val title = t(R.string.parts_apply)
            runCatching {
                exclusive(title) { progress ->
                    val session = graph.games.session()
                    val mods = graph.library.mods.value
                    val indexed = mods.associateBy { it.id }
                    val paths = changes.mapValues { (id, change) ->
                        val mod = indexed[id]
                        val file = mod?.partFile()
                        check(mod != null && file != null && file.sha1 == change.fileSha1) { t(R.string.parts_refresh) }
                        // Worked out before another switch of this mod landed: applying it would undo that switch.
                        if (change.from != null) {
                            val now = if (!mod.enabled) emptySet() else mod.state.parts ?: graph.parts.options(mod).flatMapTo(hashSetOf()) { it.linked }
                            check(now == change.from) { t(R.string.parts_stale) }
                        }
                        file.logical!!.lowercase()
                    }
                    val top = (mods.maxOfOrNull { it.state.priority } ?: 0) + 1
                    val projected = mods.map { mod ->
                        val choice = changes[mod.id] ?: return@map mod
                        mod.copy(state = mod.state.copy(
                            enabled = choice.keys.isNotEmpty(), parts = choice.keys.takeIf { it.isNotEmpty() },
                            priority = if (mod.enabled) mod.state.priority else top,
                        ))
                    }
                    val enabled = projected.filter { it.enabled }.sortedWith(compareBy<LibraryMod> { it.state.priority }.thenBy { it.info.importedAt })
                    prepare(session)
                    val report = graph.engine.sync(session, enabled, progress = progress, targets = paths.values.toSet())
                    val accepted = projected.filter { it.id in changes && paths[it.id] !in report.rejected }
                    // A switch made while the files were written stands: this one is not laid over it,
                    // and the files are brought in line with it right after.
                    fun switches(state: org.qaqrevival.amr.library.ModState) = Triple(state.enabled, state.parts, state.priority)
                    val overtaken = hashSetOf<String>()
                    if (accepted.isNotEmpty()) graph.library.setStates(accepted.associate { mod ->
                        mod.id to { state: org.qaqrevival.amr.library.ModState ->
                            if (indexed[mod.id]?.let { switches(it.state) } == switches(state)) {
                                state.copy(enabled = mod.enabled, parts = mod.state.parts, priority = mod.state.priority)
                            } else {
                                paths[mod.id]?.let { overtaken += it }
                                state
                            }
                        }
                    })
                    if (overtaken.isNotEmpty()) applyQueue.request(overtaken)
                    _update.value = graph.engine.check(session, graph.library.enabledInOrder(), report.targets, _update.value)
                    report
                }
            }.onSuccess { emit(summary(title, it)) }.onFailure { failure(title, it) }
        }
    }

    private suspend fun apply(targets: Set<String>?) {
        val title = t(R.string.op_apply)
        runCatching {
            exclusive(title) { progress ->
                val session = graph.games.session()
                prepare(session)
                val report = graph.engine.sync(session, graph.library.enabledInOrder(), progress = progress, targets = targets)
                _update.value = graph.engine.check(session, graph.library.enabledInOrder(), targets = report.targets, previous = _update.value)
                report
            }
        }.onSuccess { emit(summary(title, it)) }.onFailure { failure(title, it) }
    }

    private fun summary(title: String, report: SyncReport): OperationResult {
        val parts = buildList {
            if (report.written.isNotEmpty()) add(q(R.plurals.sync_written, report.written.size))
            if (report.restored.isNotEmpty()) add(q(R.plurals.sync_restored, report.restored.size))
            if (report.ok && report.written.isEmpty() && report.restored.isEmpty() && report.skipped.isEmpty()) add(t(R.string.sync_nothing))
            if (report.conflicts.isNotEmpty()) add(q(R.plurals.sync_conflicts, report.conflicts.size))
            if (report.skipped.isNotEmpty()) add(q(R.plurals.sync_skipped, report.skipped.size))
            if (report.errors.isNotEmpty()) add(q(R.plurals.sync_errors, report.errors.size))
        }
        return OperationResult(title, parts.joinToString(t(R.string.list_separator)), report.ok, report.errors + report.conflicts + report.skipped, report.conflictFiles)
    }

    // ---- updates & repair ------------------------------------------------------------------

    fun checkForUpdates() {
        scope.launch {
            runCatching {
                val session = graph.games.session(askPermission = false)
                graph.engine.check(session, graph.library.enabledInOrder())
            }.onSuccess { _update.value = it }.onFailure { graph.log.warn("Update check · ${it.message}", "Access") }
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

    /** Re-lays every enabled mod over the current game files. Used by the UI and the background worker. */
    suspend fun repairNow(progress: Progress): SyncReport {
        val session = graph.games.session(askPermission = false)
        prepare(session)
        val enabled = graph.library.enabledInOrder()
        val before = graph.engine.check(session, enabled)
        val force = before.overwritten.map { it.lowercase() }.toSet()
        val report = graph.engine.sync(session, enabled, force, progress)
        // The run teaches the library what each mod changes, so the mods are read again for the check.
        _update.value = graph.engine.check(session, graph.library.enabledInOrder())
        Notifications.cancel(context, Notifications.ID_UPDATE)
        return report
    }

    /** Called by the worker: run [repairNow] under the shared lock. */
    suspend fun repairExclusive(progress: (OperationProgress) -> Unit): SyncReport = mutex.withLock {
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
                    val mods = graph.library.enabledInOrder()
                    val keys = linkedSetOf<String>()
                    keys += previous.qualityPaths
                    keys += previous.bundles.keys
                    for (mod in mods) for (file in mod.info.files) if (file.kind == org.qaqrevival.amr.library.FileKind.BUNDLE)
                        file.logical?.lowercase()?.let(keys::add)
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
                    _update.value = graph.engine.check(session, graph.library.enabledInOrder(), targets = report.targets, previous = _update.value)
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
                    val ids = graph.library.mods.value.filter { it.enabled }.map { it.id }
                    graph.library.setStates(ids.associateWith { { s: org.qaqrevival.amr.library.ModState -> s.copy(enabled = false) } })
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
     * Takes mods out of the game's files and then out of the library, in the one turn every
     * operation takes: nothing can lay them back in between, and a deletion that cannot reach the
     * game leaves the mods as they were rather than files changed by mods that no longer exist.
     */
    fun delete(ids: Collection<String>) {
        scope.launch {
            val title = t(R.string.op_delete)
            val gone = ids.toSet()
            runCatching {
                exclusive(title) { progress ->
                    val mods = graph.library.mods.value.filter { it.id in gone }
                    val files = mods.flatMap { mod -> mod.info.files.mapNotNull { it.logical?.lowercase() } }.toSet()
                    // Also a mod switched off whose files have not been put back yet. With the game
                    // gone from the device there are no files of its to keep right.
                    val server = graph.games.selectedServer()
                    val laid = GameInstalls.find(context, server) != null && (mods.any { it.enabled } ||
                        graph.engine.appliedState(server).bundles.values.any { record -> record.layers.any { it.substringBefore(':') in gone } })
                    if (laid) {
                        val session = graph.games.session()
                        prepare(session)
                        val staying = graph.library.enabledInOrder().filter { it.id !in gone }
                        graph.engine.sync(session, staying, progress = progress, targets = files.takeIf { it.isNotEmpty() })
                    }
                    graph.library.delete(ids)
                    // What the last check said about these mods went with them.
                    _update.value = _update.value?.let { it.copy(affectedMods = it.affectedMods - gone, absent = it.absent - gone) }
                }
            }.onSuccess { emit(OperationResult(title, q(R.plurals.deleted_mods, ids.size), true)) }
                .onFailure { failure(title, it) }
        }
    }

    fun import(items: List<ImportItem>) = runImport(items, null, null)

    /** Splits mods saved by older versions into one mod per bundle. A library without any is left alone. */
    fun upgradeLibrary() {
        scope.launch {
            if (graph.library.mods.value.none { it.info.files.size > 1 }) return@launch
            val title = t(R.string.op_upgrade)
            runCatching { exclusive(title, detailed = true) { progress -> graph.importer.splitLegacy(progress) } }
                .onSuccess { gained -> if (gained > 0) emit(OperationResult(title, q(R.plurals.upgrade_done, gained), true)) }
                .onFailure { failure(title, it) }
        }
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
            val mods = graph.importer.previewsToRedraw()
            if (mods.isEmpty()) return@launch
            val title = t(R.string.op_redraw_previews)
            runCatching { exclusive(title, detailed = true) { progress -> graph.importer.redrawPreviews(mods, progress) } }
                .onFailure { failure(title, it) }
        }
    }

    /** Imports the files a finished import held back as the game's own, or lets them go. */
    fun answerHeld(import: Boolean) {
        val held = _held.value ?: return
        _held.value = null
        if (!import) {
            scope.launch(Dispatchers.IO) {
                graph.log.info("Skipped originals · ${held.files.size}\n${held.files.joinToString("\n")}", "Import")
                graph.importer.discard(held.sessionId)
            }
            return
        }
        scope.launch {
            val title = t(R.string.op_import)
            runCatching {
                exclusive(title, detailed = true) { progress ->
                    val game = runCatching { graph.games.session(askPermission = false) }.getOrNull()
                    graph.importer.importHeld(held.sessionId, game, progress)
                }
            }.onSuccess { outcome ->
                val message = buildList {
                    if (outcome.imported.isNotEmpty()) add(q(R.plurals.import_imported, outcome.imported.size))
                    if (outcome.failures.isNotEmpty()) add(q(R.plurals.import_failures, outcome.failures.size))
                }.joinToString(t(R.string.list_separator)).ifEmpty { t(R.string.import_nothing) }
                emit(OperationResult(title, message, outcome.failures.isEmpty(), outcome.failures))
            }.onFailure { failure(title, it) }
        }
    }

    private fun runImport(items: List<ImportItem>, session: String?, answers: Map<Int, String>?) {
        // A new import answers an unanswered question about the last one: those files are let go.
        if (session == null) _held.value?.let { answerHeld(import = false) }
        scope.launch {
            val title = t(R.string.op_import)
            runCatching {
                exclusive(title, detailed = true) { progress ->
                    val needsRemote = items.any { it.source is ImportSource.Remote }
                    val game = if (answers != null && answers.isEmpty()) null else runCatching { graph.games.session(askPermission = needsRemote) }.getOrNull()
                    val remote = game?.fs ?: if (needsRemote) graph.games.remote() else null
                    graph.importer.import(items, remote, game, answers, session, progress)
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
                // Holding back the game's own files is no failure; the question about them follows.
                val fine = outcome.imported.isNotEmpty() || (outcome.failures.isEmpty() && (outcome.identical.isNotEmpty() || outcome.skipped.isNotEmpty()))
                emit(OperationResult(title, message, fine, outcome.failures + outcome.duplicates + outcome.skipped))
                if (outcome.identical.isNotEmpty() && outcome.sessionId != null) _held.value = HeldImport(outcome.sessionId, outcome.identical)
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
            // Make sure the mods are in place first when access is available without prompting.
            val report = runCatching {
                val session = graph.games.session(askPermission = false)
                graph.engine.check(session, graph.library.enabledInOrder())
            }.getOrNull()
            if (report != null) {
                _update.value = report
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
