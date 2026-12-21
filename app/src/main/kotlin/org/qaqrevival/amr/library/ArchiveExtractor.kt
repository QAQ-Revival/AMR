package org.qaqrevival.amr.library

import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.PasswordRequiredException
import java.io.File
import java.io.IOException
import java.nio.charset.Charset

enum class ArchiveType { ZIP, SEVEN_ZIP, RAR }

enum class ExtractFailure { NOT_ARCHIVE, TOO_MANY_FILES, TOO_LARGE, RAR5, OTHER }

sealed interface ExtractResult {
    data class Ok(val password: String?) : ExtractResult
    data class NeedsPassword(val archive: String, val wrong: Boolean) : ExtractResult
    data class Failed(val reason: ExtractFailure, val detail: String = "") : ExtractResult
}

/** Unpacks mod archives with zip-slip protection and size limits. */
object ArchiveExtractor {
    private const val MAX_ENTRIES = 50_000
    private const val MAX_TOTAL = 8L * 1024 * 1024 * 1024

    fun typeOf(file: File): ArchiveType? {
        val head = ByteArray(8)
        val n = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        if (n < 4) return null
        val b = head.map { it.toInt() and 0xFF }
        return when {
            b[0] == 0x50 && b[1] == 0x4B && (b[2] == 0x03 || b[2] == 0x05 || b[2] == 0x07) -> ArchiveType.ZIP
            n >= 6 && b[0] == 0x37 && b[1] == 0x7A && b[2] == 0xBC && b[3] == 0xAF && b[4] == 0x27 && b[5] == 0x1C -> ArchiveType.SEVEN_ZIP
            b[0] == 0x52 && b[1] == 0x61 && b[2] == 0x72 && b[3] == 0x21 -> ArchiveType.RAR
            else -> null
        }
    }

    /** Tries no password first, then each of [passwords]. */
    fun extract(file: File, target: File, passwords: Sequence<String>): ExtractResult {
        val type = typeOf(file) ?: return ExtractResult.Failed(ExtractFailure.NOT_ARCHIVE)
        val attempts = sequenceOf<String?>(null) + passwords.distinct()
        var sawWrong = false
        for (password in attempts) {
            target.deleteRecursively()
            target.mkdirs()
            val outcome = runCatching {
                when (type) {
                    ArchiveType.ZIP -> extractZip(file, target, password)
                    ArchiveType.SEVEN_ZIP -> extractSevenZip(file, target, password)
                    ArchiveType.RAR -> extractRar(file, target, password)
                }
            }
            val error = outcome.exceptionOrNull() ?: return ExtractResult.Ok(password)
            when {
                error is PasswordNeeded -> if (password != null) sawWrong = true
                error is LimitExceeded -> return ExtractResult.Failed(error.reason)
                else -> {
                    if (password == null) return describe(error)
                    sawWrong = true
                }
            }
        }
        target.deleteRecursively()
        return ExtractResult.NeedsPassword(file.name, sawWrong)
    }

    private class PasswordNeeded : IOException("Password required")
    private class LimitExceeded(val reason: ExtractFailure) : IOException(reason.name)

    private fun describe(error: Throwable): ExtractResult.Failed = when {
        error.javaClass.simpleName.contains("RarV5", ignoreCase = true) -> ExtractResult.Failed(ExtractFailure.RAR5)
        else -> ExtractResult.Failed(ExtractFailure.OTHER, error.message ?: error.javaClass.simpleName)
    }

    private fun safeTarget(root: File, name: String): File? {
        val clean = name.replace('\\', '/').trimStart('/')
        if (clean.isEmpty() || clean.split('/').any { it == ".." }) return null
        val file = File(root, clean)
        return if (file.canonicalPath.startsWith(root.canonicalPath + File.separator)) file else null
    }

    private class Budget {
        var entries = 0
        var bytes = 0L
        fun add(size: Long) {
            entries++
            bytes += maxOf(0, size)
            if (entries > MAX_ENTRIES) throw LimitExceeded(ExtractFailure.TOO_MANY_FILES)
            if (bytes > MAX_TOTAL) throw LimitExceeded(ExtractFailure.TOO_LARGE)
        }
    }

    private fun looksMisdecoded(names: List<String>): Boolean = names.any { it.contains('\uFFFD') }

    private fun extractZip(file: File, target: File, password: String?) {
        var zip = ZipFile(file)
        if (looksMisdecoded(zip.fileHeaders.map { it.fileName })) {
            zip.close()
            zip = ZipFile(file).also { it.charset = Charset.forName("GBK") }
        }
        zip.use { archive ->
            if (archive.isEncrypted) {
                if (password == null) throw PasswordNeeded()
                archive.setPassword(password.toCharArray())
            }
            val budget = Budget()
            for (header in archive.fileHeaders) {
                if (header.isDirectory) continue
                budget.add(header.uncompressedSize)
                val out = safeTarget(target, header.fileName) ?: continue
                out.parentFile?.mkdirs()
                try {
                    archive.getInputStream(header).use { input -> out.outputStream().use { input.copyTo(it, 256 * 1024) } }
                } catch (e: ZipException) {
                    if (e.type == ZipException.Type.WRONG_PASSWORD || header.isEncrypted) throw PasswordNeeded()
                    throw e
                }
            }
        }
    }

    private fun extractSevenZip(file: File, target: File, password: String?) {
        val builder = SevenZFile.builder().setFile(file)
        if (password != null) builder.setPassword(password.toCharArray())
        val archive = try {
            builder.get()
        } catch (e: PasswordRequiredException) {
            throw PasswordNeeded()
        } catch (e: IOException) {
            if (password != null) throw PasswordNeeded()
            throw e
        }
        archive.use { seven ->
            val budget = Budget()
            while (true) {
                val entry = try {
                    seven.nextEntry
                } catch (e: PasswordRequiredException) {
                    throw PasswordNeeded()
                } ?: break
                if (entry.isDirectory || !entry.hasStream()) continue
                budget.add(entry.size)
                val out = safeTarget(target, entry.name) ?: continue
                out.parentFile?.mkdirs()
                try {
                    out.outputStream().use { stream ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val n = seven.read(buffer)
                            if (n < 0) break
                            stream.write(buffer, 0, n)
                        }
                    }
                } catch (e: PasswordRequiredException) {
                    throw PasswordNeeded()
                } catch (e: IOException) {
                    if (password != null) throw PasswordNeeded()
                    throw e
                }
            }
        }
    }

    private fun extractRar(file: File, target: File, password: String?) {
        val archive = try {
            if (password != null) Archive(file, password) else Archive(file)
        } catch (e: RarException) {
            if (e.javaClass.simpleName.contains("RarV5")) throw e
            if (password != null) throw PasswordNeeded()
            throw e
        }
        archive.use { rar ->
            if ((rar.isEncrypted || rar.isPasswordProtected) && password == null) throw PasswordNeeded()
            val budget = Budget()
            for (header in rar.fileHeaders) {
                if (header.isDirectory) continue
                budget.add(header.fullUnpackSize)
                val name = header.fileName
                val out = safeTarget(target, name) ?: continue
                out.parentFile?.mkdirs()
                try {
                    out.outputStream().use { rar.extractFile(header, it) }
                } catch (e: RarException) {
                    if (header.isEncrypted) throw PasswordNeeded()
                    throw e
                }
            }
        }
    }
}
