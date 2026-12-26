package org.qaqrevival.amr.ui.viewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.qaqrevival.amr.viewer.BundleViewer
import org.qaqrevival.amr.viewer.ViewerFile

/** Different pictures in an album use the same viewer. A second card may ask for
 * the bundle before the first open finishes, even when decoding is serialized. */
internal class ViewerCache(
    private val count: Int = 3,
    private val bytes: Long = minOf(96L shl 20, Runtime.getRuntime().maxMemory() / 8),
) {
    data class Key private constructor(
        val path: String, val size: Long, val changed: Set<Long>, val textureOnly: Boolean,
        val exclusions: Set<String>?, val revision: String?, val output: String?,
    ) {
        constructor(file: ViewerFile, exclusions: Set<String>?, output: String?) :
            this(file.key, file.size, file.changed, file.textureOnly, exclusions, file.revision, output)
    }

    private val opened = LinkedHashMap<Key, BundleViewer>(8, 0.75f, true)
    private val pending = HashMap<Key, CompletableDeferred<Result<BundleViewer>>>()

    @Synchronized fun get(key: Key): BundleViewer? = opened[key]

    suspend fun open(key: Key, load: suspend () -> BundleViewer): Result<BundleViewer> {
        while (true) {
            currentCoroutineContext().ensureActive()
            val gate = CompletableDeferred<Result<BundleViewer>>()
            val existing = synchronized(this) {
                opened[key]?.let { return Result.success(it) }
                pending.putIfAbsent(key, gate)
            }
            if (existing != null) {
                val result = existing.await()
                // A card scrolled away while it owned this read. The next
                // live requester can take over without inheriting its cancellation.
                if (result.exceptionOrNull() is CancellationException) continue
                return result
            }
            val result = runCatching { load().also { currentCoroutineContext().ensureActive() } }
            synchronized(this) {
                pending.remove(key)
                result.getOrNull()?.let { viewer ->
                    if (viewer.contents.retainedBytes > bytes) opened.clear()
                    else {
                        opened[key] = viewer
                        while (opened.size > count || opened.values.sumOf { it.contents.retainedBytes } > bytes) {
                            opened.remove(opened.keys.first())
                        }
                    }
                }
            }
            gate.complete(result)
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            return result
        }
    }
}
