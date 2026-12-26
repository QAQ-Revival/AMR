package org.qaqrevival.amr.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.qaqrevival.amr.BuildConfig
import java.io.File
import java.io.RandomAccessFile
import java.io.Writer
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Append-only JSON lines. Old entries still decode without a tag. Expiry, search and export run off the UI thread. */
class OperationLog(
    private val file: File,
    private val label: (String) -> String = { it },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    private var retention: Int? = null
    private var nextCheck = Long.MAX_VALUE

    /** Sample only during file operations, including suspensions on other dispatchers. */
    internal suspend fun <T> measure(title: String, block: suspend () -> T): T {
        val runtime = Runtime.getRuntime()
        fun used() = runtime.totalMemory() - runtime.freeMemory()
        var peak = used()
        val build = "AMR ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.SOURCE_COMMIT})"
        info("$title\n$build · Java heap limit=${runtime.maxMemory()} bytes", "Start")
        try {
            return coroutineScope {
                val sampler = launch(Dispatchers.Default) {
                    while (true) {
                        delay(50)
                        peak = maxOf(peak, used())
                    }
                }
                try {
                    block()
                } finally {
                    sampler.cancel()
                }
            }
        } finally {
            // coroutineScope has joined the sampler, including on failure.
            info("$title · $build\nJava heap sampledPeak=${maxOf(peak, used())} bytes (50 ms)", "Operation")
        }
    }

    fun archive(event: String, path: String, password: String? = null) {
        val detail = if (password == null) path else "$path\n${label("Password")} · $password"
        add(if (password == null) "W" else "I", "${label(event)}\n$detail", "Archive")
    }

    fun info(message: String, tag: String = "") = add("I", message, tag)
    fun warn(message: String, tag: String = "") = add("W", message, tag)
    fun error(message: String, error: Throwable? = null, tag: String = "") {
        val trace = error?.stackTraceToString()?.take(8192)
        add("E", if (trace == null) message else "$message\n$trace", tag)
    }

    @Synchronized
    private fun add(level: String, message: String, tag: String) {
        val now = clock()
        if (now >= nextCheck) retention?.let { setRetention(it) }
        val entry = LogEntry(now, level, if (tag == "Archive" || tag == "Import") message else redact(message), label(tag))
        try {
            file.parentFile?.mkdirs()
            file.appendText(AppJson.encodeToString(LogEntry.serializer(), entry) + "\n")
            revision.value++
        } catch (e: java.io.IOException) {
            // A full disk must not turn a successful game write into a failed operation.
            android.util.Log.e("AMR", "Cannot append operation log", e)
        }
    }

    private fun decode(line: String): LogEntry? = runCatching {
        AppJson.decodeFromString(LogEntry.serializer(), line)
    }.getOrNull()

    /** First call comes from persisted preferences. Never expire history on the
     * provisional seven-day UI default while the user's setting is loading. */
    @Synchronized
    fun setRetention(days: Int) {
        require(days in LOG_RETENTION_DAYS)
        val now = clock()
        if (days == retention && now < nextCheck) return
        retention = days
        nextCheck = if (days == 0) Long.MAX_VALUE else now + 60 * 60 * 1000L
        if (days == 0 || !file.isFile) return
        val cutoff = now - days * DAY
        val temp = File(file.parentFile, file.name + ".retained")
        try {
            // Usually the oldest entry is still within the window.
            val first = file.useLines { lines -> lines.firstNotNullOfOrNull(::decode) } ?: return
            if (first.time >= cutoff) {
                nextCheck = first.time + days * DAY + 1
                return
            }
            temp.bufferedWriter().use { out ->
                file.forEachLine { line ->
                    val entry = decode(line)
                    if (entry == null || entry.time >= cutoff) out.appendLine(line)
                }
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            revision.value++
        } catch (e: java.io.IOException) {
            android.util.Log.e("AMR", "Cannot expire operation log", e)
        } finally {
            temp.delete()
        }
    }

    // Read newest first in blocks. Split at LF bytes before decoding UTF-8 so
    // multibyte file names survive chunk boundaries. Only the requested matches are retained.
    private fun visit(filter: LogFilter, accept: (LogEntry) -> Boolean) {
        val reader = synchronized(this) {
            if (clock() >= nextCheck) retention?.let { setRetention(it) }
            if (!file.isFile) return
            RandomAccessFile(file, "r")
        }
        reader.use { input ->
            val block = ByteArray(64 * 1024)
            var end = input.length()
            var tail = ByteArray(0)
            fun emit(start: Int, stop: Int): Boolean {
                val line = if (tail.isEmpty()) String(block, start, stop - start, Charsets.UTF_8)
                    else (block.copyOfRange(start, stop) + tail).toString(Charsets.UTF_8)
                tail = ByteArray(0)
                val entry = decode(line) ?: return true
                return !filter.matches(entry) || accept(entry)
            }
            while (end > 0) {
                val size = minOf(end, block.size.toLong()).toInt()
                end -= size
                input.seek(end)
                input.readFully(block, 0, size)
                var stop = size
                for (i in size - 1 downTo 0) {
                    if (block[i] != 10.toByte()) continue
                    if ((i + 1 < stop || tail.isNotEmpty()) && !emit(i + 1, stop)) return
                    stop = i
                }
                if (end == 0L) emit(0, stop) else tail = block.copyOfRange(0, stop) + tail
            }
        }
    }

    fun read(filter: LogFilter, limit: Int): List<LogEntry> = buildList {
        visit(filter) {
            add(it)
            size < limit
        }
    }

    fun export(filter: LogFilter, output: Writer) {
        visit(filter) { output.appendLine(it.detail()).appendLine(); true }
    }

    @Synchronized
    fun clear() {
        if (file.exists() && !file.delete()) throw java.io.IOException("Cannot clear operation log")
        revision.value++
    }

    private companion object {
        const val DAY = 86_400_000L
        val secret = Regex("""(?i)(\b(?:password|passwd|pwd|authorization|access_token|token)|密码|密碼)(["']?\s*[:=：]\s*)[^\r\n]*""")
        fun redact(message: String) = secret.replace(message) { it.groupValues[1] + it.groupValues[2] + "***" }
    }
}
