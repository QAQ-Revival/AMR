package org.qaqrevival.amr.core

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class LogEntry(val time: Long, val level: String, val message: String)

/** Operation log shown in the app; the last 2000 entries are kept on disk. */
class OperationLog(private val file: File) {
    private val lock = Any()
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    init {
        val loaded = runCatching {
            file.takeIf { it.isFile }?.readLines()?.mapNotNull { line ->
                runCatching { AppJson.decodeFromString(LogEntry.serializer(), line) }.getOrNull()
            }
        }.getOrNull().orEmpty()
        _entries.value = loaded.takeLast(MAX)
    }

    fun info(message: String) = add("I", message)
    fun warn(message: String) = add("W", message)
    fun error(message: String, error: Throwable? = null) {
        add("E", if (error != null) "$message: ${error.message ?: error.javaClass.simpleName}" else message)
        if (error != null) Log.e(TAG, message, error)
    }

    private fun add(level: String, message: String) {
        val entry = LogEntry(System.currentTimeMillis(), level, message)
        Log.println(if (level == "E") Log.ERROR else if (level == "W") Log.WARN else Log.INFO, TAG, message)
        synchronized(lock) {
            val next = (_entries.value + entry).takeLast(MAX)
            _entries.value = next
            runCatching {
                file.parentFile?.mkdirs()
                if (next.size == MAX && file.length() > 512 * 1024) {
                    file.writeText(next.joinToString("\n", postfix = "\n") { AppJson.encodeToString(LogEntry.serializer(), it) })
                } else {
                    file.appendText(AppJson.encodeToString(LogEntry.serializer(), entry) + "\n")
                }
            }
        }
    }

    fun clear() = synchronized(lock) {
        _entries.value = emptyList()
        file.delete()
    }

    private companion object {
        const val MAX = 2000
        const val TAG = "AMR"
    }
}
