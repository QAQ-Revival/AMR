package org.qaqrevival.amr.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.StoryPortraits
import org.qaqrevival.amr.catalog.indexOperators
import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.ark.ResourceManifest
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.writeTextAtomically
import org.qaqrevival.amr.unity.merge.BundleParts
import java.io.File

/** Build once per resource version. No file probes, unpacking, or per-card scan
 * of the full game index. A form's assets belong to its parent operator. */
internal fun operatorInventory(
    operators: List<Operator>, portraits: Map<String, String>, bundles: Set<String>, manifest: ResourceManifest,
): Map<String, List<PartRef>> {
    val byId = indexOperators(operators)
    val result = mutableMapOf<String, MutableList<PartRef>>()
    for ((logical, paths) in manifest.assetsByBundle) {
        if (logical !in bundles) continue
        val owner = when {
            logical.startsWith("avg/characters/") -> {
                val stem = logical.substringAfterLast('/').removeSuffix(".ab")
                portraits[stem] ?: StoryPortraits.resolve(stem, byId)
            }
            logical.startsWith("chararts/") || logical.startsWith("skinpack/") || logical.startsWith("arts/dynchars/") ->
                LogicalPath.characterIds(logical).firstNotNullOfOrNull { byId[it]?.id }
            else -> null
        } ?: continue
        val keys = onlyPart(logical)?.let { setOf(it) } ?: BundleParts.prefabKeys(logical, paths)
        if (keys.isNotEmpty()) {
            val slots = result.getOrPut(owner) { arrayListOf() }
            for (key in keys) slots += PartRef(logical, key)
        }
    }
    return result
}

/** Fallback for a missing manifest or an unknown operator. Cache the tiny container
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
