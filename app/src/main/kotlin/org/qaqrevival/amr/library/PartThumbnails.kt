package org.qaqrevival.amr.library

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.writeAtomically
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.viewer.PartStill
import org.qaqrevival.amr.viewer.ViewerMedia
import java.io.ByteArrayOutputStream
import java.io.File
import androidx.core.graphics.scale
import kotlin.time.Duration.Companion.milliseconds

/**
 * Small stills of single parts, drawn when a list first shows them and kept on disk by what the
 * bundle is. One bundle is read at a time; the rows of one outfit ask for the same bundle in a
 * row, so the last one stays open for a moment.
 */
class PartThumbnails(private val dir: File, private val media: ViewerMedia, private val scope: CoroutineScope) {
    private val lock = Mutex()
    private var opened: Pair<String, BundleContents>? = null
    private var release: Job? = null

    /**
     * @param stamp names the bundle's bytes: another stamp is another picture.
     * @param read the bundle, asked for only when the picture is not on disk yet.
     */
    suspend fun get(stamp: String, key: String, effects: org.qaqrevival.amr.viewer.EffectReader? = null, read: suspend () -> ByteArray?): File? = withContext(Dispatchers.IO) {
        val folder = File(dir, Hashes.sha256("$VERSION|$stamp").take(32))
        val name = Hashes.sha256(key).take(24)
        val file = File(folder, "$name.webp")
        // What could not be drawn is remembered by what could be drawn at the time, and tried again once that grows.
        val none = File(folder, "$name.none$DRAWS")
        if (file.isFile) return@withContext file
        if (none.isFile) return@withContext null
        lock.withLock {
            if (file.isFile) return@withLock file
            if (none.isFile) return@withLock null
            try {
                val contents = opened?.takeIf { it.first == stamp }?.second ?: run {
                    opened = null
                    val bytes = read() ?: return@withLock null
                    val raw = BundleContents.read(BundleFile.read(bytes), consume = true)
                    val linked = if (effects != null && raw.isEmpty) effects(raw.effectTargets()) else null
                    (linked ?: raw).also { if (it.retainedBytes <= (32L shl 20)) opened = stamp to it }
                }
                val still = PartStill.render(contents, key, media, SIDE)?.asAndroidBitmap()
                folder.mkdirs()
                if (still == null) {
                    if (contents.isEmpty) none.createNewFile()
                    return@withLock null
                }
                val scale = SIDE.toFloat() / maxOf(still.width, still.height)
                val small = if (scale < 1f) still.scale(
                    (still.width * scale).toInt().coerceAtLeast(1),
                    (still.height * scale).toInt().coerceAtLeast(1)
                ) else still
                val out = ByteArrayOutputStream()
                small.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, out)
                file.writeAtomically(out.toByteArray())
                file
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Too large for memory now, or unreadable: the row keeps its icon and may try again later.
                opened = null
                null
            } finally {
                release?.cancel()
                release = scope.launch {
                    delay(3000.milliseconds)
                    lock.withLock { opened = null }
                }
            }
        }
    }

    private companion object {
        const val VERSION = 1
        /** Raised when more kinds of part get a still: 2 draws a portrait that is one picture. */
        const val DRAWS = 4
        const val SIDE = 360
    }
}
