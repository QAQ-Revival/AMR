package org.qaqrevival.amr.game

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.SettingsRepository
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.privileged.AccessManager
import org.qaqrevival.amr.privileged.AccessMode
import org.qaqrevival.amr.privileged.RemoteFs
import org.qaqrevival.amr.unity.ark.ResourceManifest
import java.io.IOException

class GameRepository(
    private val context: Context,
    private val settings: SettingsRepository,
    private val access: AccessManager,
) {
    private val _status = MutableStateFlow(GameStatus())
    val status: StateFlow<GameStatus> = _status.asStateFlow()

    /** A fresh listing is also the trigger for read-only, asynchronous catalog maintenance. */
    private val _sessions = MutableStateFlow<GameSession?>(null)
    val sessions = _sessions.asStateFlow()

    @Volatile private var cachedIndex: Triple<GameServer, Long, GameIndex>? = null
    private var cachedManifest: Pair<String, ResourceManifest>? = null

    fun selectedServer(): GameServer {
        val installed = _status.value.installed.ifEmpty { GameInstalls.find(context) }
        return settings.current.server?.let(GameServer::of)
            ?: installed.firstOrNull()?.server
            ?: GameServer.OFFICIAL
    }

    fun preferredMode(): AccessMode = settings.current.accessMode
        ?: if (AccessManager.rootLikelyAvailable()) AccessMode.ROOT else AccessMode.SHIZUKU

    fun refreshInstalled() {
        val installed = GameInstalls.find(context)
        _status.update { it.copy(installed = installed, server = selectedServer()) }
    }

    suspend fun remote(askPermission: Boolean = true): RemoteFs = RemoteFs(access.connect(preferredMode(), askPermission))

    /** Opens the selected client; fails with a readable message. */
    suspend fun session(askPermission: Boolean = true): GameSession = withContext(Dispatchers.IO) {
        refreshInstalled()
        val server = selectedServer()
        val installed = GameInstalls.find(context, server)
            ?: throw IOException(context.getString(R.string.error_not_installed, context.getString(server.label)))
        val fs = remote(askPermission)
        val paths = GamePaths(server)
        val stat = fs.stat(paths.hotUpdateList)
            ?: throw IOException(context.getString(R.string.error_no_resource_list))
        // Both lists make the index: one names the bundles, the other says what the downloaded ones are called on disk.
        val stored = fs.stat(paths.persistentResList)
        val stamp = listOf(stat.modified, stat.size, stored?.modified ?: 0L, stored?.size ?: 0L, installed.lastUpdated).fold(0L) { h, v -> h * 31 + v }
        val index = cachedIndex?.takeIf { it.first == server && it.second == stamp }?.third
            ?: GameIndex.parse(
                fs.readBytes(paths.hotUpdateList).toString(Charsets.UTF_8),
                stored?.let { runCatching { fs.readBytes(paths.persistentResList).toString(Charsets.UTF_8) }.getOrNull() },
            ).also { cachedIndex = Triple(server, stamp, it) }
        val running = runCatching { fs.isRunning(server.packageName) }.getOrDefault(false)
        _status.update { it.copy(server = server, versionId = index.versionId, bundleCount = index.size, running = running, error = null) }
        GameSession(server, installed, fs, index).also { _sessions.value = it }
    }

    /** Asset paths per bundle from the game's `.idx`; used to follow bundles that moved. */
    suspend fun manifest(session: GameSession): ResourceManifest? = withContext(Dispatchers.IO) {
        val name = session.index.manifestName ?: return@withContext null
        val key = "${session.server}:${session.index.versionId}:$name"
        cachedManifest?.takeIf { it.first == key }?.let { return@withContext it.second }
        runCatching {
            ResourceManifest.parse(session.fs.readBytes(session.paths.bundle(name))).also { cachedManifest = key to it }
        }.getOrNull()
    }

    /**
     * Re-reads the installed clients and, when access is already available (or has never been
     * tried), the resource version. A refused root or Shizuku request is not repeated here; the
     * user retries from the access page.
     */
    suspend fun refresh() {
        refreshInstalled()
        val state = access.state.value
        if (state is org.qaqrevival.amr.privileged.AccessState.Unavailable || state is org.qaqrevival.amr.privileged.AccessState.NeedsPermission) {
            _status.update { it.copy(error = (state as? org.qaqrevival.amr.privileged.AccessState.Unavailable)?.reason ?: context.getString(R.string.access_needs_shizuku_permission)) }
            return
        }
        runCatching { session(askPermission = false) }.onFailure { error ->
            _status.update { it.copy(error = error.message) }
        }
    }

    fun clearError() = _status.update { it.copy(error = null) }
}
