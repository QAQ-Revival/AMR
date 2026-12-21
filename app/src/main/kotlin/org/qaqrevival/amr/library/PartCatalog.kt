package org.qaqrevival.amr.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.writeTextAtomically
import org.qaqrevival.amr.unity.merge.BundleParts
import java.io.File

/** Demand-driven: only the selected detail page asks for parts. Cache the tiny container
 * index by content identity, never a decoded AB. Serialize cold reads on memory-limited phones. */
class PartCatalog(private val library: ModLibrary, private val dir: File) {
    private val lock = Mutex()
    private val recent = LinkedHashMap<String, List<PartOption>>(64, 0.75f, true)
    private val originals = LinkedHashMap<String, List<String>>(64, 0.75f, true)

    /**
     * The parts of the game's own bundle at [path], whether or not a mod offers a version of any.
     * Kept by [stamp], which names the bundle's bytes; null when it cannot be read now.
     */
    suspend fun original(stamp: String, path: String, read: suspend () -> ByteArray?): List<String>? = withContext(Dispatchers.IO) {
        single(path)?.let { return@withContext listOf(it) }
        val key = Hashes.sha256("game|1|$stamp|$path")
        lock.withLock {
            originals[key]?.let { return@withLock it }
            val saved = File(dir, "$key.keys.json")
            val cached = runCatching { if (saved.isFile) AppJson.decodeFromString<List<String>>(saved.readText()) else null }.getOrNull()
            val keys = cached ?: run {
                val layout = runCatching { read()?.let(BundleParts::inspect) }.getOrNull() ?: return@withLock null
                layout.objects.keys.toList().also {
                    try { saved.writeTextAtomically(AppJson.encodeToString(it)) } catch (_: java.io.IOException) { /* memory cache only */ }
                }
            }
            originals[key] = keys
            if (originals.size > 256) originals.remove(originals.keys.first())
            keys
        }
    }

    /** Single-prefab packs need no disk read to list. The merge still checks actual roots. */
    private fun single(path: String): String? {
        val stem = path.substringAfterLast('/').removeSuffix(".ab")
        return when {
            path.startsWith("avg/characters/") -> "story:$stem"
            path.startsWith("arts/dynchars/") -> "dynamic:$stem"
            else -> null
        }
    }

    suspend fun options(mod: LibraryMod): List<PartOption> = withContext(Dispatchers.IO) {
        val file = mod.partFile() ?: return@withContext emptyList()
        if (file.delta?.isEmpty() == true || file.platform !in setOf(0, 5, 13, 19)) return@withContext emptyList()
        val source = library.fileOf(mod.id, file)
        val path = file.logical!!.lowercase()
        val stem = path.substringAfterLast('/').removeSuffix(".ab")
        // Single-prefab packs need no disk read to list. The merge still checks actual roots.
        when {
            path.startsWith("avg/characters/") -> return@withContext listOf(PartOption("story:$stem"))
            path.startsWith("avg/images/") || path.startsWith("avg/backgrounds/") -> return@withContext listOf(PartOption("cg:$stem"))
            path.startsWith("arts/dynchars/") -> return@withContext listOf(PartOption("dynamic:$stem"))
        }
        val stamp = Hashes.sha256("1|${mod.id}|$path|${file.sha1}|${source.length()}|${source.lastModified()}|${file.delta}")
        lock.withLock {
            recent[stamp]?.let { return@withLock it }
            val saved = File(dir, "$stamp.json")
            val cached = runCatching { if (saved.isFile) AppJson.decodeFromString<List<PartOption>>(saved.readText()) else null }.getOrNull()
            val options = cached ?: run {
                val layout = BundleParts.inspect(source.readBytes()) ?: return@withLock emptyList()
                if (layout.name != path) return@withLock emptyList()
                val found = groupParts(layout.available(file.delta?.toSet()))
                try { saved.writeTextAtomically(AppJson.encodeToString(found)) } catch (_: java.io.IOException) { /* memory cache only */ }
                found
            }
            recent[stamp] = options
            if (recent.size > 128) recent.remove(recent.keys.first())
            options
        }
    }
}
