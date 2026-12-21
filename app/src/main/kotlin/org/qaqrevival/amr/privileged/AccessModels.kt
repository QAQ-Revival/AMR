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

/** Lazy so a working Shizuku connection never needs to probe for su. */
internal fun accessOrder(
    fixed: AccessMode?,
    last: AccessMode?,
    grantedShizuku: () -> Boolean,
    rootLikely: () -> Boolean,
): Sequence<AccessMode> = sequence {
    if (fixed != null) {
        yield(fixed)
        return@sequence
    }
    val root by lazy(rootLikely)
    val first = last ?: if (grantedShizuku() || !root) AccessMode.SHIZUKU else AccessMode.ROOT
    yield(first)
    if (first == AccessMode.ROOT) yield(AccessMode.SHIZUKU)
    else if (root) yield(AccessMode.ROOT)
}

/** Shizuku status for the settings page. */
data class ShizukuStatus(val installed: Boolean, val running: Boolean, val granted: Boolean, val version: Int)

/** @param owner uid that owns the file, or -1 when that is not known. */
data class RemoteEntry(val name: String, val path: String, val isDirectory: Boolean, val size: Long, val modified: Long, val owner: Int = -1)
