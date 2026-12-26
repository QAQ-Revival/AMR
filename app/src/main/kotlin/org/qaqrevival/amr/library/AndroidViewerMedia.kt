package org.qaqrevival.amr.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.assets.TextureFormat
import org.qaqrevival.amr.unity.assets.TextureQuality
import org.qaqrevival.amr.unity.assets.AtlasReconstruction
import org.qaqrevival.amr.unity.audio.AudioDecoder
import org.qaqrevival.amr.unity.spine.BlendMode
import org.qaqrevival.amr.unity.spine.SpineBatch
import org.qaqrevival.amr.viewer.Pixels
import org.qaqrevival.amr.viewer.ViewerMedia
import java.util.WeakHashMap

/** The viewer on Android: GPU texture decoding, `drawVertices` meshes, MediaPlayer playing from memory. */
class AndroidViewerMedia(private val context: Context) : ViewerMedia {
    override val audio = AudioDecoder { runCatching { context.assets.open("vorbis_setups.bin") }.getOrNull() }

    override fun decode(texture: TextureData, maxSide: Int): Pixels? = PreviewRenderer.decodeRaw(texture, maxSide)

    /** A 3664-square page takes 51 MiB per copy. Upload bounded strips
     * straight from the serialized texture to the final bitmap. */
    override fun atlasPage(texture: TextureData, premultiplied: Boolean): ImageBitmap? {
        val w = texture.width
        val h = texture.height
        if (texture.format != TextureFormat.RGBA32 || w !in 1..4096 || h !in 1..4096) return null
        val pixels = texture.buffer(w * h * 4)?.order(java.nio.ByteOrder.LITTLE_ENDIAN)?.asIntBuffer() ?: return null
        val pma = premultiplied && TextureQuality.looksPremultipliedRgba(pixels, w, h)
        val rows = minOf(h, 512 * 1024 / w)
        val stripe = IntArray(rows * w)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // Preserve already multiplied channels instead of multiplying twice.
        if (pma) bitmap.setPremultiplied(false)
        for (y in 0 until h step rows) {
            val count = minOf(rows, h - y)
            pixels.get(stripe, 0, count * w)
            for (i in 0 until count * w) {
                val p = if (pma) AtlasReconstruction.bounded(stripe[i]) else stripe[i]
                stripe[i] = (p and 0xff00ff00.toInt()) or (p ushr 16 and 255) or ((p and 255) shl 16)
            }
            bitmap.setPixels(stripe, (count - 1) * w, -w, 0, h - y - count, w, count)
        }
        if (pma) bitmap.setPremultiplied(true)
        return bitmap.asImageBitmap()
    }

    override fun image(pixels: Pixels): ImageBitmap {
        if (!pixels.premultiplied) return Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888).asImageBitmap()
        // Already premultiplied: copied in as they are, since createBitmap would multiply them again.
        // ARGB_8888 keeps R, G, B, A bytes, which a little-endian int reads as ABGR.
        val abgr = IntArray(pixels.argb.size)
        for (i in abgr.indices) {
            val p = AtlasReconstruction.bounded(pixels.argb[i])
            abgr[i] = (p and 0xFF00FF00.toInt()) or ((p shr 16) and 0xFF) or ((p and 0xFF) shl 16)
        }
        val bitmap = Bitmap.createBitmap(pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(java.nio.IntBuffer.wrap(abgr))
        return bitmap.asImageBitmap()
    }

    // Without anti-aliasing: Spine parts meet edge to edge, and smoothed edges let the background through.
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shaders = WeakHashMap<ImageBitmap, BitmapShader>()

    private val tints = object : android.util.LruCache<Long, android.graphics.ColorMatrixColorFilter>(64) {}

    @Synchronized
    override fun drawMesh(canvas: Canvas, image: ImageBitmap, batch: SpineBatch) {
        if (batch.indexCount == 0) return
        paint.shader = shaders.getOrPut(image) { BitmapShader(image.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        paint.colorFilter = if (batch.dark == 0) null else {
            val key = (batch.light.toLong() shl 24) or batch.dark.toLong()
            tints.get(key) ?: android.graphics.ColorMatrixColorFilter(batch.tintMatrix(255f)).also { tints.put(key, it) }
        }
        paint.blendMode = when (batch.blend) {
            BlendMode.NORMAL -> android.graphics.BlendMode.SRC_OVER
            BlendMode.ADDITIVE -> android.graphics.BlendMode.PLUS
            BlendMode.MULTIPLY -> android.graphics.BlendMode.MULTIPLY
            BlendMode.SCREEN -> android.graphics.BlendMode.SCREEN
        }
        canvas.nativeCanvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLES,
            batch.vertexCount * 2, batch.positions, 0,
            batch.uvs, 0,
            batch.colors, 0,
            batch.indices, 0, batch.indexCount,
            paint,
        )
    }

    // ---- sound -----------------------------------------------------------------------------------

    private val _playing = MutableStateFlow<String?>(null)
    override val playing: StateFlow<String?> = _playing.asStateFlow()
    private val _paused = MutableStateFlow(false)
    override val paused: StateFlow<Boolean> = _paused.asStateFlow()
    private val players = ArrayList<MediaPlayer>()
    /** Where each part starts, in milliseconds from the start of the first. */
    private var starts = IntArray(0)
    private var part = 0

    override fun play(key: String, parts: List<AudioDecoder.Decoded>, loopLast: Boolean) {
        stop()
        if (parts.isEmpty()) return
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val created = runCatching {
            parts.mapIndexed { i, part ->
                MediaPlayer().apply {
                    setAudioAttributes(attributes)
                    setDataSource(BytesSource(part.bytes))
                    prepare()
                    isLooping = loopLast && i == parts.lastIndex
                }
            }
        }.getOrElse {
            _playing.value = null
            return
        }
        starts = IntArray(created.size)
        for (i in 1 until created.size) starts[i] = starts[i - 1] + created[i - 1].duration.coerceAtLeast(0)
        for (i in 0 until created.size - 1) {
            created[i].setNextMediaPlayer(created[i + 1])
            created[i].setOnCompletionListener { part = i + 1 }
        }
        created.last().setOnCompletionListener { if (_playing.value == key) stop() }
        players += created
        part = 0
        _paused.value = false
        _playing.value = key
        created.first().start()
    }

    override fun pause() {
        players.getOrNull(part)?.let { runCatching { it.pause() } }
        _paused.value = true
    }

    override fun resume() {
        players.getOrNull(part)?.let { runCatching { it.start() } }
        _paused.value = false
    }

    override fun position(): Float {
        val player = players.getOrNull(part) ?: return 0f
        val ms = runCatching { player.currentPosition }.getOrDefault(0)
        return (starts[part] + ms) / 1000f
    }

    override fun seek(seconds: Float) {
        if (players.isEmpty()) return
        val ms = (seconds * 1000).toInt().coerceAtLeast(0)
        // Only within the part now playing: the parts are chained to start one after the other.
        val player = players[part]
        val local = (ms - starts[part]).coerceIn(0, player.duration.coerceAtLeast(0))
        runCatching { player.seekTo(local) }
    }

    override fun stop() {
        players.forEach { runCatching { it.release() } }
        players.clear()
        part = 0
        _paused.value = false
        _playing.value = null
    }

    private class BytesSource(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val n = minOf(size, bytes.size - position.toInt())
            System.arraycopy(bytes, position.toInt(), buffer, offset, n)
            return n
        }

        override fun getSize(): Long = bytes.size.toLong()
        override fun close() = Unit
    }
}
