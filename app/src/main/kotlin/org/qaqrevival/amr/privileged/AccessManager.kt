package org.qaqrevival.amr.privileged

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.qaqrevival.amr.BuildConfig
import org.qaqrevival.amr.R
import rikka.shizuku.Shizuku

enum class AccessMode(val label: String) {
    ROOT("Root"),
    SHIZUKU("Shizuku"),
}

sealed interface AccessState {
    data object Idle : AccessState
    data class Connecting(val mode: AccessMode) : AccessState
    data class Ready(val mode: AccessMode, val uid: Int) : AccessState {
        val identity: String get() = if (uid == 0) "root" else if (uid == 2000) "shell" else "uid $uid"
    }
    data class NeedsPermission(val mode: AccessMode) : AccessState
    data class Unavailable(val mode: AccessMode, val reason: String) : AccessState
}

/** Shizuku status for the settings page. */
data class ShizukuStatus(val installed: Boolean, val running: Boolean, val granted: Boolean, val version: Int)

class AccessUnavailableException(message: String) : Exception(message)

/**
 * Connects to the privileged file service, either through libsu (root) or Shizuku.
 */
class AccessManager(private val context: Context) {
    private val _state = MutableStateFlow<AccessState>(AccessState.Idle)
    val state: StateFlow<AccessState> = _state.asStateFlow()

    private val mutex = Mutex()
    @Volatile private var service: IPrivilegedService? = null
    @Volatile private var mode: AccessMode? = null
    private var rootConnection: ServiceConnection? = null
    private var shizukuConnection: ServiceConnection? = null
    private var permissionWaiter: CompletableDeferred<Boolean>? = null

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == PERMISSION_CODE) permissionWaiter?.complete(result == PackageManager.PERMISSION_GRANTED)
    }
    private val deadListener = Shizuku.OnBinderDeadListener {
        if (mode == AccessMode.SHIZUKU) {
            service = null
            _state.value = AccessState.Unavailable(AccessMode.SHIZUKU, context.getString(R.string.access_shizuku_stopped))
        }
    }

    init {
        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER).setTimeout(20))
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderDeadListener(deadListener)
    }

    val current: IPrivilegedService?
        get() = service?.takeIf { it.asBinder().isBinderAlive }

    fun shizukuStatus(): ShizukuStatus {
        val installed = runCatching { context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true }.getOrDefault(false)
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        val version = if (running) runCatching { Shizuku.getVersion() }.getOrDefault(0) else 0
        return ShizukuStatus(installed || running, running, granted, version)
    }

    /** Connects with [preferred]; returns the service or throws [AccessUnavailableException]. */
    suspend fun connect(preferred: AccessMode, askPermission: Boolean = true): IPrivilegedService = mutex.withLock {
        current?.let { existing ->
            if (mode == preferred) return@withLock existing
        }
        disconnectLocked()
        _state.value = AccessState.Connecting(preferred)
        val result = runCatching {
            when (preferred) {
                AccessMode.ROOT -> connectRoot()
                AccessMode.SHIZUKU -> connectShizuku(askPermission)
            }
        }
        result.fold(
            onSuccess = { bound ->
                service = bound
                mode = preferred
                _state.value = AccessState.Ready(preferred, runCatching { bound.uid() }.getOrDefault(-1))
                bound
            },
            onFailure = { error ->
                if (_state.value !is AccessState.NeedsPermission) {
                    _state.value = AccessState.Unavailable(preferred, error.message ?: context.getString(R.string.access_cannot_connect))
                }
                throw (error as? AccessUnavailableException ?: AccessUnavailableException(error.message ?: context.getString(R.string.access_cannot_connect)))
            },
        )
    }

    suspend fun disconnect() = mutex.withLock { disconnectLocked() }

    private fun disconnectLocked() {
        rootConnection?.let { runCatching { RootService.unbind(it) } }
        rootConnection = null
        shizukuConnection?.let { connection ->
            runCatching { Shizuku.unbindUserService(userServiceArgs(), connection, true) }
        }
        shizukuConnection = null
        service = null
        mode = null
        _state.value = AccessState.Idle
    }

    private suspend fun connectRoot(): IPrivilegedService {
        val granted = withContext(Dispatchers.IO) {
            runCatching { Shell.getShell().isRoot }.getOrDefault(false)
        }
        if (!granted) {
            Shell.getCachedShell()?.let { runCatching { it.close() } }
            throw AccessUnavailableException(context.getString(R.string.access_root_denied))
        }
        val deferred = CompletableDeferred<IPrivilegedService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val proxy = binder?.let { IPrivilegedService.Stub.asInterface(it) }
                if (proxy != null) deferred.complete(proxy) else deferred.completeExceptionally(AccessUnavailableException(context.getString(R.string.access_root_no_binder)))
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (mode == AccessMode.ROOT) {
                    service = null
                    _state.value = AccessState.Unavailable(AccessMode.ROOT, context.getString(R.string.access_root_disconnected))
                }
            }
        }
        rootConnection = connection
        withContext(Dispatchers.Main) {
            RootService.bind(Intent(context, RootServiceHost::class.java), connection)
        }
        return withTimeoutOrNull(CONNECT_TIMEOUT) { deferred.await() }
            ?: throw AccessUnavailableException(context.getString(R.string.access_root_timeout))
    }

    private suspend fun connectShizuku(askPermission: Boolean): IPrivilegedService {
        val status = shizukuStatus()
        if (!status.running) {
            throw AccessUnavailableException(context.getString(if (status.installed) R.string.access_shizuku_not_running else R.string.access_shizuku_not_installed))
        }
        if (Shizuku.isPreV11()) throw AccessUnavailableException(context.getString(R.string.access_shizuku_too_old))
        if (!status.granted) {
            if (!askPermission) {
                _state.value = AccessState.NeedsPermission(AccessMode.SHIZUKU)
                throw AccessUnavailableException(context.getString(R.string.access_needs_shizuku_permission))
            }
            val waiter = CompletableDeferred<Boolean>()
            permissionWaiter = waiter
            withContext(Dispatchers.Main) { Shizuku.requestPermission(PERMISSION_CODE) }
            val granted = withTimeoutOrNull(PERMISSION_TIMEOUT) { waiter.await() } ?: false
            permissionWaiter = null
            if (!granted) {
                _state.value = AccessState.NeedsPermission(AccessMode.SHIZUKU)
                throw AccessUnavailableException(context.getString(R.string.access_shizuku_denied))
            }
        }
        val deferred = CompletableDeferred<IPrivilegedService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder != null && binder.pingBinder()) {
                    deferred.complete(IPrivilegedService.Stub.asInterface(binder))
                } else {
                    deferred.completeExceptionally(AccessUnavailableException(context.getString(R.string.access_shizuku_invalid)))
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (mode == AccessMode.SHIZUKU) {
                    service = null
                    _state.value = AccessState.Unavailable(AccessMode.SHIZUKU, context.getString(R.string.access_shizuku_disconnected))
                }
            }
        }
        shizukuConnection = connection
        withContext(Dispatchers.Main) { Shizuku.bindUserService(userServiceArgs(), connection) }
        val bound = withTimeoutOrNull(CONNECT_TIMEOUT) { deferred.await() }
            ?: throw AccessUnavailableException(context.getString(R.string.access_shizuku_timeout))
        if (runCatching { bound.version() }.getOrDefault(0) != PrivilegedService.SERVICE_VERSION) {
            // A service from an older install is still alive; restart it.
            runCatching { bound.destroy() }
            throw AccessUnavailableException(context.getString(R.string.access_shizuku_version_mismatch))
        }
        return bound
    }

    private fun userServiceArgs() = Shizuku.UserServiceArgs(ComponentName(context.packageName, PrivilegedService::class.java.name))
        .daemon(false)
        .processNameSuffix("files")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE * 10 + PrivilegedService.SERVICE_VERSION)

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val PERMISSION_CODE = 3810
        private const val CONNECT_TIMEOUT = 20_000L
        private const val PERMISSION_TIMEOUT = 60_000L

        /** Whether this device looks rooted, without prompting. */
        fun rootLikelyAvailable(): Boolean = Shell.isAppGrantedRoot() == true ||
            listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su").any { java.io.File(it).exists() }
    }
}

/** libsu root service host; the binder is the same implementation Shizuku runs. */
class RootServiceHost : RootService() {
    override fun onBind(intent: Intent): IBinder = PrivilegedService(this)
}
