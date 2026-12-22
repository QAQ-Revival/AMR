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
class PartCatalog(private val dir: File) {
    private val lock = Mutex()
    private val originals = LinkedHashMap<String, List<String>>(64, 0.75f, true)

    /**
     * The parts of the game's own bundle at [path], whether or not a mod offers a version of any.
     * Kept by [stamp], which names the bundle's bytes; null when it cannot be read now.
     */
    suspend fun original(stamp: String, path: String, read: suspend () -> ByteArray?): List<String>? = withContext(Dispatchers.IO) {
        onlyPart(path)?.let { return@withContext listOf(it) }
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
}
