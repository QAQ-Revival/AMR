package org.qaqrevival.amr.library

import com.github.junrar.Archive
import com.github.junrar.ArchiveOptions
import com.github.junrar.UnrarCallback
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsupportedDictionarySizeException
import com.github.junrar.volume.Volume
import kotlinx.coroutines.CancellationException
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import java.io.File
import java.io.IOException
import java.nio.charset.Charset

enum class ArchiveType { ZIP, SEVEN_ZIP, RAR }

enum class ExtractFailure { NOT_ARCHIVE, TOO_MANY_FILES, TOO_LARGE, MEMORY, RAR5, OTHER }

sealed interface ExtractResult {
    data class Ok(val password: String?) : ExtractResult
    data class NeedsPassword(val archive: String, val wrong: Boolean) : ExtractResult
    data class Failed(val reason: ExtractFailure, val detail: String = "") : ExtractResult
}

/** Unpacks mod archives with zip-slip protection and size limits. */
object ArchiveExtractor {
    private const val MAX_ENTRIES = 50_000
    private const val MAX_TOTAL = 8L * 1024 * 1024 * 1024
    private const val BUFFER_SIZE = 64 * 1024

    // Bound decoder workspaces, not the file or solid block size. Leave room for the
    // running app and for the decoder's own buffers on top of its dictionary.
    private fun dictionaryBudget(): Long = Runtime.getRuntime().run {
        val available = maxMemory() - (totalMemory() - freeMemory())
        minOf(maxMemory() * 3 / 5, available - 16L * 1024 * 1024).coerceAtLeast(1024L)
    }

    fun typeOf(file: File): ArchiveType? {
        val head = ByteArray(8)
        val n = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        if (n < 4) return null
        fun byte(at: Int) = head[at].toInt() and 0xFF
        return when {
            byte(0) == 0x50 && byte(1) == 0x4B && (byte(2) == 0x03 || byte(2) == 0x05 || byte(2) == 0x07) -> ArchiveType.ZIP
            n >= 6 && byte(0) == 0x37 && byte(1) == 0x7A && byte(2) == 0xBC && byte(3) == 0xAF && byte(4) == 0x27 && byte(5) == 0x1C -> ArchiveType.SEVEN_ZIP
            byte(0) == 0x52 && byte(1) == 0x61 && byte(2) == 0x72 && byte(3) == 0x21 -> ArchiveType.RAR
            else -> null
        }
    }

    /** Tries no password first, then each of [passwords]. */
    fun extract(
        file: File, target: File, passwords: Sequence<String>,
        dictionaryBytes: Long = dictionaryBudget(), check: () -> Unit = {},
    ): ExtractResult {
        val type = typeOf(file) ?: return ExtractResult.Failed(ExtractFailure.NOT_ARCHIVE)
        val attempts = sequenceOf<String?>(null) + passwords.distinct()
        var sawWrong = false
        for (password in attempts) {
            check()
            target.deleteRecursively()
            target.mkdirs()
            try {
                when (type) {
                    ArchiveType.ZIP -> extractZip(file, target, password, check)
                    ArchiveType.SEVEN_ZIP -> extractSevenZip(file, target, password, dictionaryBytes, check)
                    ArchiveType.RAR -> extractRar(file, target, password, dictionaryBytes, check)
                }
                return ExtractResult.Ok(password)
            } catch (_: OutOfMemoryError) {
                // Third-party header readers allocate directory metadata before
                // the first entry can be checked against our limits.
                target.deleteRecursively()
                return ExtractResult.Failed(ExtractFailure.MEMORY)
            } catch (error: Exception) {
                target.deleteRecursively()
                when (error) {
                    is CancellationException -> throw error
                    is MemoryLimitException, is UnsupportedDictionarySizeException -> return ExtractResult.Failed(ExtractFailure.MEMORY)
                    is LimitExceeded -> return ExtractResult.Failed(error.reason)
                    is PasswordNeeded -> if (password != null) sawWrong = true
                    else -> {
                        if (password == null) return describe(error)
                        sawWrong = true
                    }
                }
            }
        }
        return ExtractResult.NeedsPassword(file.name, sawWrong)
    }

    private class PasswordNeeded : IOException("Password required")
    private class LimitExceeded(val reason: ExtractFailure) : IOException(reason.name)

    private fun describe(error: Throwable): ExtractResult.Failed = when {
        error.javaClass.simpleName.contains("RarV5", ignoreCase = true) -> ExtractResult.Failed(ExtractFailure.RAR5)
        else -> ExtractResult.Failed(ExtractFailure.OTHER, error.message ?: error.javaClass.simpleName)
    }

    private class Destination(private val root: File) {
        private val prefix = root.canonicalPath + File.separator
        private var folder = root
        private var entries = 0
        private var bytes = 0L
        fun entry(name: String, size: Long): File? {
            entries++
            if (entries > MAX_ENTRIES) throw LimitExceeded(ExtractFailure.TOO_MANY_FILES)
            if (size > MAX_TOTAL - bytes) throw LimitExceeded(ExtractFailure.TOO_LARGE)
            bytes += maxOf(0, size)
            val clean = name.replace('\\', '/').trimStart('/')
            if (clean.isEmpty() || clean.split('/').any { it == ".." }) return null
            val file = File(root, clean)
            if (!file.canonicalPath.startsWith(prefix)) return null
            val parent = file.parentFile ?: return null
            if (parent != folder) {
                parent.mkdirs()
                folder = parent
            }
            return file
        }
    }

    private inline fun copy(out: File, buffer: ByteArray, check: () -> Unit, read: (ByteArray) -> Int) {
        out.outputStream().use { stream ->
            while (true) {
                check()
                val n = read(buffer)
                if (n < 0) break
                stream.write(buffer, 0, n)
            }
        }
    }

    private fun extractZip(file: File, target: File, password: String?, check: () -> Unit) {
        var zip = ZipFile(file)
        // zip4j clones the entire directory on every getFileHeaders() call.
        var headers = zip.fileHeaders
        if (headers.any { '\uFFFD' in it.fileName }) {
            zip.close()
            zip = ZipFile(file).also { it.charset = Charset.forName("GBK") }
            headers = zip.fileHeaders
        }
        zip.use { archive ->
            if (archive.isEncrypted) {
                if (password == null) throw PasswordNeeded()
                archive.setPassword(password.toCharArray())
            }
            val destination = Destination(target)
            val buffer = ByteArray(BUFFER_SIZE)
            for (header in headers) {
                check()
                if (header.isDirectory) continue
                val out = destination.entry(header.fileName, header.uncompressedSize) ?: continue
                try {
                    val input = archive.getInputStream(header)
                    copy(out, buffer, check, input::read)
                    // zip4j holds every stream (including closed ones) in openInputStreams.
                    // ZipFile.close() closes and clears those streams, keeping the directory.
                    archive.close()
                } catch (e: ZipException) {
                    if (e.type == ZipException.Type.WRONG_PASSWORD || header.isEncrypted) throw PasswordNeeded()
                    throw e
                }
            }
        }
    }

    private fun extractSevenZip(file: File, target: File, password: String?, dictionaryBytes: Long, check: () -> Unit) {
        val builder = SevenZFile.builder().setFile(file).setMaxMemoryLimitKiB((dictionaryBytes / 1024).toInt())
        if (password != null) builder.setPassword(password.toCharArray())
        val archive = try {
            builder.get()
        } catch (e: MemoryLimitException) {
            throw e
        } catch (e: PasswordRequiredException) {
            throw PasswordNeeded()
        } catch (e: IOException) {
            if (password != null) throw PasswordNeeded()
            throw e
        }
        archive.use { seven ->
            val destination = Destination(target)
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                check()
                val entry = try {
                    seven.nextEntry
                } catch (e: PasswordRequiredException) {
                    throw PasswordNeeded()
                } ?: break
                if (entry.isDirectory || !entry.hasStream()) continue
                val out = destination.entry(entry.name, entry.size) ?: continue
                try {
                    copy(out, buffer, check, seven::read)
                } catch (e: MemoryLimitException) {
                    throw e
                } catch (e: PasswordRequiredException) {
                    throw PasswordNeeded()
                } catch (e: IOException) {
                    if (password != null) throw PasswordNeeded()
                    throw e
                }
            }
        }
    }

    private fun extractRar(file: File, target: File, password: String?, dictionaryBytes: Long, check: () -> Unit) {
        val options = ArchiveOptions.builder().password(password?.toCharArray()).maxDictionarySize(dictionaryBytes)
            .unrarCallback(object : UnrarCallback {
                override fun isNextVolumeReady(nextVolume: Volume) = true
                override fun volumeProgressChanged(current: Long, total: Long) = check()
            }).build()
        val archive = try {
            Archive(file, options)
        } catch (e: RarException) {
            if (e.javaClass.simpleName.contains("RarV5")) throw e
            if (password != null) throw PasswordNeeded()
            throw e
        }
        archive.use { rar ->
            if ((rar.isEncrypted || rar.isPasswordProtected) && password == null) throw PasswordNeeded()
            val destination = Destination(target)
            for (header in rar.fileHeaders) {
                check()
                if (header.isDirectory) continue
                val out = destination.entry(header.fileName, header.fullUnpackSize) ?: continue
                try {
                    out.outputStream().use { rar.extractFile(header, it) }
                } catch (e: RarException) {
                    if (e is UnsupportedDictionarySizeException) throw e
                    (e.cause as? CancellationException)?.let { throw it }
                    if (header.isEncrypted) throw PasswordNeeded()
                    throw e
                }
            }
        }
    }
}
