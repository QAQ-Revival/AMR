package org.qaqrevival.amr.engine

import android.content.Context
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.writeAtomically
import org.qaqrevival.amr.core.writeTextAtomically
import org.qaqrevival.amr.game.GameServer
import java.io.File

/** Where the pristine copy of a replaced bundle came from. */
@Serializable
enum class OriginalLocation { DOWNLOADED, APK }

@Serializable
data class AppliedBundle(
    val logical: String,
    /** File name under `Bundles/` at the time of writing (may carry a content tag). */
    val physical: String,
    val originalMd5: String,
    val originalSize: Long,
    val originalLocation: OriginalLocation = OriginalLocation.DOWNLOADED,
    val outputMd5: String,
    val outputSize: Long,
    val outputModified: Long = 0,
    /** `modId:fileSha1` of every layer, lowest priority first. */
    val layers: List<String>,
    val versionId: String,
    val appliedAt: Long,
    val conflicts: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Serializable
data class AppliedState(
    val server: String = "",
    val versionId: String = "",
    val apkVersionCode: Long = 0,
    val bundles: Map<String, AppliedBundle> = emptyMap(),
    val checkedAt: Long = 0,
)

/** Record of what this app wrote into the game, per server. */
class AppliedStore(private val dir: File) {
    constructor(context: Context) : this(File(context.filesDir, "state"))

    private fun file(server: GameServer) = File(dir, "applied-${server.packageName}.json")

    fun load(server: GameServer): AppliedState = runCatching {
        AppJson.decodeFromString(AppliedState.serializer(), file(server).readText())
    }.getOrElse { AppliedState(server.packageName) }

    fun save(server: GameServer, state: AppliedState) {
        dir.mkdirs()
        file(server).writeTextAtomically(AppJson.encodeToString(AppliedState.serializer(), state))
    }
}

@Serializable
data class BackupEntry(
    val md5: String,
    val logical: String,
    val physical: String,
    val size: Long,
    val versionId: String,
    val savedAt: Long,
)

@Serializable
private data class BackupIndex(val entries: List<BackupEntry> = emptyList())

/** Pristine copies of game bundles, stored by md5. */
class BackupStore(private val root: File) {
    constructor(context: Context) : this(File(context.getExternalFilesDir(null) ?: context.filesDir, "backups"))

    private fun dir(server: GameServer) = File(root, server.packageName)
    private fun indexFile(server: GameServer) = File(dir(server), "index.json")
    fun fileOf(server: GameServer, md5: String) = File(dir(server), "$md5.bin")

    fun entries(server: GameServer): List<BackupEntry> = runCatching {
        AppJson.decodeFromString(BackupIndex.serializer(), indexFile(server).readText()).entries
    }.getOrDefault(emptyList())

    private fun write(server: GameServer, entries: List<BackupEntry>) {
        indexFile(server).writeTextAtomically(AppJson.encodeToString(BackupIndex.serializer(), BackupIndex(entries)))
    }

    fun has(server: GameServer, md5: String): Boolean = fileOf(server, md5).isFile

    fun read(server: GameServer, md5: String): ByteArray? {
        val file = fileOf(server, md5).takeIf { it.isFile } ?: return null
        val bytes = file.readBytes()
        return if (Hashes.md5(bytes) == md5) bytes else null
    }

    @Synchronized
    fun save(server: GameServer, logical: String, physical: String, versionId: String, bytes: ByteArray, md5: String = Hashes.md5(bytes)) {
        val file = fileOf(server, md5)
        if (!file.isFile || file.length() != bytes.size.toLong()) file.writeAtomically(bytes)
        val entries = entries(server).filter { it.md5 != md5 } +
            BackupEntry(md5, logical, physical, bytes.size.toLong(), versionId, System.currentTimeMillis())
        write(server, entries)
    }

    /** Keeps [referenced] and the newest [keep] copies of every bundle; deletes the rest. */
    @Synchronized
    fun prune(server: GameServer, referenced: Set<String>, keep: Int): Long {
        val entries = entries(server)
        val survivors = entries.groupBy { it.logical.lowercase() }.flatMap { (_, list) ->
            val sorted = list.sortedByDescending { it.savedAt }
            sorted.filterIndexed { index, entry -> index < keep || entry.md5 in referenced }
        }
        var freed = 0L
        for (entry in entries - survivors.toSet()) {
            val file = fileOf(server, entry.md5)
            freed += file.length()
            file.delete()
        }
        write(server, survivors)
        return freed
    }

    fun totalSize(server: GameServer): Long = dir(server).listFiles()?.filter { it.name.endsWith(".bin") }?.sumOf { it.length() } ?: 0L

    fun clear(server: GameServer, referenced: Set<String>) = prune(server, referenced, 0)
}
