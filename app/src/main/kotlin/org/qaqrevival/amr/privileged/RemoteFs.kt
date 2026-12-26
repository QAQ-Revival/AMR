package org.qaqrevival.amr.privileged

import android.os.ParcelFileDescriptor
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The descriptor and APK entry both report their actual size. Avoid growing
 * a second copy alongside the original bundle, and never accept a short read. */
internal fun InputStream.readSized(size: Long): ByteArray {
    if (size < 0) return readBytes()
    if (size > Int.MAX_VALUE || size >= Runtime.getRuntime().maxMemory()) throw IOException("File too large ($size bytes)")
    val bytes = ByteArray(size.toInt())
    DataInputStream(this).readFully(bytes)
    if (read() != -1) throw IOException("File changed while reading")
    return bytes
}

/** File operations the engine needs on the game's storage. */
interface GameFs {
    fun stat(path: String): RemoteEntry?
    fun exists(path: String): Boolean = stat(path) != null
    fun readBytes(path: String): ByteArray
    fun writeBytes(path: String, bytes: ByteArray)
    fun md5(path: String): String?
    fun delete(path: String, recursive: Boolean = false): Boolean
    fun isRunning(packageName: String): Boolean
    fun forceStop(packageName: String): Boolean
    fun find(root: String, suffixes: List<String>, maxDepth: Int = 6, limit: Int = 2000): List<RemoteEntry>

    /** Files under [root] that [owner] does not own; none where owners cannot be told. */
    fun strangers(root: String, owner: Int, limit: Int = 100_000): List<RemoteEntry> = emptyList()
    fun <T> read(path: String, block: (InputStream) -> T): T
}

/** Client side of [IPrivilegedService]. Data moves through file descriptors, not the binder. */
class RemoteFs(private val service: IPrivilegedService) : GameFs {
    val uid: Int get() = service.uid()

    override fun stat(path: String): RemoteEntry? = call {
        service.stat(path)?.let { parse(it, path.substringAfterLast('/'), path) }
    }

    fun list(path: String): List<RemoteEntry> = call {
        service.list(path).orEmpty().mapNotNull { line ->
            // "d|f\tsize\tmtime\towner\tname"; the name comes last and may itself hold tabs.
            val parts = line.split('\t', limit = 5)
            if (parts.size < 5) null else parse(parts.take(4).joinToString("\t"), parts[4], "${path.trimEnd('/')}/${parts[4]}")
        }
    }

    override fun <T> read(path: String, block: (InputStream) -> T): T {
        val pfd = call { service.openRead(path) } ?: throw IOException("Cannot read $path")
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use(block)
    }

    override fun readBytes(path: String): ByteArray {
        val pfd = call { service.openRead(path) } ?: throw IOException("Cannot read $path")
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readSized(pfd.statSize) }
    }

    /** Writes through a temporary file next to [path], then swaps it in. */
    fun writeAtomic(path: String, block: (OutputStream) -> Unit) {
        val dir = path.substringBeforeLast('/')
        val name = path.substringAfterLast('/')
        val temp = "$dir/.$name.amr-tmp"
        val pfd = call { service.openWrite(temp) } ?: throw IOException("Cannot write $path")
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out ->
                block(out)
                out.flush()
                runCatching { out.fd.sync() }
            }
        } catch (e: Throwable) {
            runCatching { service.delete(temp, false) }
            throw e
        }
        if (!call { service.rename(temp, path) }) throw IOException("Cannot replace $path")
    }

    override fun writeBytes(path: String, bytes: ByteArray) = writeAtomic(path) { it.write(bytes) }

    fun copyFrom(path: String, input: InputStream) = writeAtomic(path) { input.copyTo(it, 256 * 1024) }

    override fun md5(path: String): String? = call { service.md5(path) }

    override fun delete(path: String, recursive: Boolean): Boolean = call { service.delete(path, recursive) }

    fun mkdirs(path: String): Boolean = call { service.mkdirs(path) }

    fun rename(from: String, to: String): Boolean = call { service.rename(from, to) }

    fun copy(from: String, to: String): Boolean = call { service.copy(from, to) }

    override fun forceStop(packageName: String): Boolean = call { service.forceStop(packageName) }

    override fun isRunning(packageName: String): Boolean = call { service.isRunning(packageName) }

    fun freeSpace(path: String): Long = call { service.freeSpace(path) }

    override fun find(root: String, suffixes: List<String>, maxDepth: Int, limit: Int): List<RemoteEntry> = call {
        service.find(root, suffixes.toTypedArray(), maxDepth, limit).orEmpty().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) null else RemoteEntry(parts[2].substringAfterLast('/'), parts[2], false, parts[0].toLongOrNull() ?: 0, parts[1].toLongOrNull() ?: 0)
        }
    }

    override fun strangers(root: String, owner: Int, limit: Int): List<RemoteEntry> = call {
        service.strangers(root, owner, limit).orEmpty().mapNotNull { line ->
            val parts = line.split('\t', limit = 4)
            if (parts.size < 4) null else RemoteEntry(parts[3].substringAfterLast('/'), parts[3], false, parts[0].toLongOrNull() ?: 0, parts[1].toLongOrNull() ?: 0, parts[2].toIntOrNull() ?: -1)
        }
    }

    private fun parse(line: String, name: String, path: String): RemoteEntry? {
        val parts = line.split('\t')
        if (parts.size < 3) return null
        return RemoteEntry(name, path, parts[0] == "d", parts[1].toLongOrNull() ?: 0, parts[2].toLongOrNull() ?: 0, parts.getOrNull(3)?.toIntOrNull() ?: -1)
    }

    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (e: android.os.RemoteException) {
        throw IOException("Privileged service disconnected: ${e.message ?: ""}", e)
    } catch (e: IllegalStateException) {
        throw IOException(e.message ?: "Privileged operation failed", e)
    } catch (e: SecurityException) {
        throw IOException(e.message ?: "Permission denied", e)
    }
}
