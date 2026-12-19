package org.qaqrevival.amr.privileged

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

data class RemoteEntry(val name: String, val path: String, val isDirectory: Boolean, val size: Long, val modified: Long)
