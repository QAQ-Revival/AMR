package org.qaqrevival.amr.privileged

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import kotlin.system.exitProcess

/**
 * Runs inside the privileged process: as root through libsu, or as shell through Shizuku.
 * Only java.io and Os calls are used here; the app context is not available under Shizuku.
 */
@Keep
class PrivilegedService() : IPrivilegedService.Stub() {

    @Keep
    @Suppress("unused")
    constructor(context: Context) : this()

    override fun destroy() {
        exitProcess(0)
    }

    override fun uid(): Int = Process.myUid()

    override fun version(): Int = SERVICE_VERSION

    override fun stat(path: String): String? = guard {
        val file = real(path)
        if (!file.exists()) null else describe(file)
    }

    override fun list(path: String): Array<String> = guard {
        val children = real(path).listFiles() ?: return@guard emptyArray()
        children.map { "${describe(it)}\t${it.name}" }.toTypedArray()
    }

    override fun openRead(path: String): ParcelFileDescriptor = guard {
        ParcelFileDescriptor.open(real(path), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun openWrite(path: String): ParcelFileDescriptor = guard {
        val file = real(path)
        file.parentFile?.let { ensureDirectory(it) }
        val pfd = ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
        )
        adoptFolderOwner(file)
        pfd
    }

    override fun mkdirs(path: String): Boolean = guard { ensureDirectory(real(path)) }

    override fun delete(path: String, recursive: Boolean): Boolean = guard {
        val file = real(path)
        if (!file.exists()) return@guard true
        if (recursive) file.deleteRecursively() else file.delete()
    }

    override fun rename(from: String, to: String): Boolean = guard {
        val source = real(from)
        val target = real(to)
        if (!source.exists()) throw IllegalStateException("Missing file $from")
        target.parentFile?.let { ensureDirectory(it) }
        try {
            Os.rename(source.absolutePath, target.absolutePath)
        } catch (e: Exception) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
        adoptFolderOwner(target)
        true
    }

    override fun copy(from: String, to: String): Boolean = guard {
        val source = real(from)
        val target = real(to)
        target.parentFile?.let { ensureDirectory(it) }
        val temp = File(target.parentFile, ".${target.name}.amr-copy")
        source.inputStream().use { input -> temp.outputStream().use { input.copyTo(it, 256 * 1024) } }
        Os.rename(temp.absolutePath, target.absolutePath)
        adoptFolderOwner(target)
        true
    }

    override fun md5(path: String): String? = guard {
        val file = real(path)
        if (!file.isFile) return@guard null
        val digest = MessageDigest.getInstance("MD5")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    override fun forceStop(packageName: String): Boolean = guard {
        require(PACKAGE.matches(packageName)) { "Bad package name" }
        val process = ProcessBuilder("am", "force-stop", packageName).redirectErrorStream(true).start()
        process.inputStream.readBytes()
        process.waitFor() == 0
    }

    override fun isRunning(packageName: String): Boolean = guard {
        val proc = File("/proc").listFiles() ?: return@guard false
        proc.any { dir ->
            dir.name.all(Char::isDigit) && runCatching {
                val cmdline = File(dir, "cmdline").readBytes()
                val end = cmdline.indexOf(0.toByte()).let { if (it < 0) cmdline.size else it }
                val name = String(cmdline, 0, end)
                name == packageName || name.startsWith("$packageName:")
            }.getOrDefault(false)
        }
    }

    override fun freeSpace(path: String): Long = guard {
        var file: File? = real(path)
        while (file != null && !file.exists()) file = file.parentFile
        file?.usableSpace ?: 0L
    }

    override fun find(root: String, suffixes: Array<String>, maxDepth: Int, limit: Int): Array<String> = guard {
        val out = ArrayList<String>()
        val lower = suffixes.map { it.lowercase() }
        fun walk(dir: File, depth: Int) {
            if (out.size >= limit || depth > maxDepth) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (out.size >= limit) return
                if (child.isDirectory) {
                    if (!child.name.startsWith(".")) walk(child, depth + 1)
                } else if (lower.isEmpty() || lower.any { child.name.lowercase().endsWith(it) }) {
                    out += "${child.length()}\t${child.lastModified()}\t${child.absolutePath}"
                }
            }
        }
        val start = real(root)
        val prefix = start.absolutePath
        walk(start, 0)
        if (prefix != root) {
            for (i in out.indices) out[i] = out[i].replace(prefix, root.trimEnd('/'))
        }
        out.toTypedArray()
    }

    override fun strangers(root: String, owner: Int, limit: Int): Array<String> = guard {
        val out = ArrayList<String>()
        fun walk(dir: File) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (out.size >= limit) return
                if (child.isDirectory) {
                    walk(child)
                } else {
                    val uid = ownerOf(child)
                    if (uid >= 0 && uid != owner) out += "${child.length()}\t${child.lastModified()}\t$uid\t${child.absolutePath}"
                }
            }
        }
        val start = real(root)
        val prefix = start.absolutePath
        walk(start)
        if (prefix != root) {
            for (i in out.indices) out[i] = out[i].replace(prefix, root.trimEnd('/'))
        }
        out.toTypedArray()
    }

    /**
     * Root reads and writes shared storage through its backing folder (/data/media), which works
     * in any mount namespace; Android/data is isolated per app in the namespace root inherits.
     */
    private fun real(path: String): File {
        if (Process.myUid() != 0) return File(path)
        val match = STORAGE.find(path) ?: return File(path)
        val user = match.groupValues[1].ifEmpty { "0" }
        return File("/data/media/$user" + path.substring(match.range.last + 1))
    }

    private fun describe(file: File): String =
        "${if (file.isDirectory) "d" else "f"}\t${if (file.isDirectory) 0 else file.length()}\t${file.lastModified()}\t${ownerOf(file)}"

    private fun ownerOf(file: File): Int = runCatching { Os.lstat(file.absolutePath).st_uid }.getOrDefault(-1)

    private fun ensureDirectory(dir: File): Boolean {
        if (dir.isDirectory) return true
        dir.parentFile?.let { ensureDirectory(it) }
        val made = dir.mkdir() || dir.isDirectory
        if (made) adoptFolderOwner(dir)
        return made
    }

    /**
     * Root writes land as root:root; the game could not read them. A new folder gets the owner,
     * group, mode and SELinux label of the folder it is in. A new file gets the group, mode and
     * label but keeps root as its owner: the game reaches its files through the storage layer,
     * which goes by the group, and the owner is what tells a file this app wrote from the game's
     * own, as it does under Shizuku, where files stay owned by shell.
     */
    private fun adoptFolderOwner(file: File) {
        if (Process.myUid() != 0) return
        val parent = file.parentFile ?: return
        runCatching {
            val folder = Os.stat(parent.absolutePath)
            if (file.isDirectory) {
                Os.chown(file.absolutePath, folder.st_uid, folder.st_gid)
                Os.chmod(file.absolutePath, folder.st_mode and 0x0FFF)
            } else {
                Os.chown(file.absolutePath, Process.myUid(), folder.st_gid)
                Os.chmod(file.absolutePath, (folder.st_mode and 0x01B6) or OsConstants.S_IRUSR or OsConstants.S_IWUSR)
            }
        }
        runCatching {
            val label = Os.getxattr(parent.absolutePath, "security.selinux")
            Os.setxattr(file.absolutePath, "security.selinux", label, 0)
        }
    }

    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: IllegalStateException) {
        throw e
    } catch (e: Throwable) {
        throw IllegalStateException(e.message ?: e.javaClass.simpleName)
    }

    companion object {
        const val SERVICE_VERSION = 4
        private val STORAGE = Regex("""^(?:/storage/emulated/(\d+)|/sdcard|/storage/self/primary)(?=/|$)""")
        private val PACKAGE = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")
    }
}
