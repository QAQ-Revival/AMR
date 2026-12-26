package org.qaqrevival.amr.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.core.writeTextAtomically
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.game.GameRepository
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.library.ModLibrary
import java.io.File

/** Serialize cache changes, never block startup on a device permission request or index rebuild. */
class DeviceCatalog(
    private val directory: File,
    private val games: GameRepository,
    private val catalog: CharacterCatalog,
    private val library: ModLibrary,
    private val log: OperationLog,
) {
    private val mutex = Mutex()
    private var server: GameServer? = null
    private var snapshot: DeviceIndex? = null
    private var listing: GameIndex? = null

    private fun cache(server: GameServer) = File(directory, "${server.packageName}/index-v1.json")

    /** Load a small cache before the library's normal metadata read. No second mod pass. */
    suspend fun prepare() = withContext(Dispatchers.IO) {
        mutex.withLock { select(games.selectedServer()) }
    }

    private suspend fun select(next: GameServer) {
        if (next == server) return
        val cached = runCatching {
            cache(next).takeIf { it.isFile }?.let { AppJson.decodeFromString(DeviceIndex.serializer(), it.readText()) }
        }.onFailure { log.warn("Catalog cache: ${it.message}", "Catalog") }.getOrNull()
        if (cached != null) {
            catalog.useDevice(cached.materialize(catalog.bundledResources, catalog.fallbackOperators), cached.version)
        } else catalog.useFallback()
        library.configure(catalog.operators.value, catalog.resources, null)
        listing = null
        snapshot = cached
        server = next
    }

    /** Check on resume, permission grant, switches and background game-version checks.
     * If a download is incomplete, keep the last complete index and retry on the next session. */
    suspend fun observe() {
        combine(games.status.map { it.server }.distinctUntilChanged(), games.sessions) { selected, session ->
            selected to session
        }.collect { (selected, session) ->
            try {
                if (selected != null && session?.server == selected) sync(session)
                else if (selected != null) withContext(Dispatchers.IO) {
                    mutex.withLock { if (games.selectedServer() == selected) select(selected) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Catalog ${selected?.packageName}", e, "Catalog")
            }
        }
    }

    suspend fun sync(session: GameSession): Int = withContext(Dispatchers.IO) {
        library.loaded.first { it }
        mutex.withLock {
            if (session.server != games.selectedServer()) return@withLock 0
            select(session.server)
            if (listing === session.index) return@withLock catalog.operators.value.size
            // A valid game list is useful even while the story data is still downloading.
            val availability = library.configure(catalog.operators.value, catalog.resources, session.index)
            val stats = IndexStats()
            val next = DeviceIndexer.update(session.index, snapshot, stats) { info ->
                // The persistent list may still describe the preceding version mid-download.
                check(info.md5.equals(info.storedMd5, true)) { "Pending download: ${info.logical}" }
                session.originals.read(info)?.also {
                    check(info.size <= 0L || it.size.toLong() == info.size) { "Incomplete download: ${info.logical}" }
                }
            }
            if (session.server != games.selectedServer()) return@withLock 0
            val changed = next !== snapshot
            if (changed) {
                val data = next.materialize(catalog.bundledResources, catalog.fallbackOperators)
                cache(session.server).writeTextAtomically(AppJson.encodeToString(DeviceIndex.serializer(), next))
                catalog.useDevice(data, next.version)
                snapshot = next
            }
            val updated = availability + if (changed) library.configure(catalog.operators.value, catalog.resources, session.index) else 0
            listing = session.index
            if (changed || updated > 0) {
                log.info("Catalog ${session.server.packageName} ${next.version}: bundles=${stats.bundles}, scripts=${stats.parsed}, reused=${stats.reused}, removed=${stats.removed}, mods=${updated}", "Catalog")
            }
            catalog.operators.value.size
        }
    }
}
