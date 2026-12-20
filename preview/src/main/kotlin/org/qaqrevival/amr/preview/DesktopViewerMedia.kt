package org.qaqrevival.amr.preview

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Shader
import org.jetbrains.skia.VertexMode
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.audio.AudioDecoder
import org.qaqrevival.amr.unity.spine.BlendMode
import org.qaqrevival.amr.unity.spine.SpineBatch
import org.qaqrevival.amr.viewer.Pixels
import org.qaqrevival.amr.viewer.ViewerMedia
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.WeakHashMap
import javax.imageio.ImageIO

/**
 * The viewer on the desktop. Formats the JVM cannot decode (ETC, ASTC, BC7) are looked up as
 * `<pathId>.png` in [textures], a folder of pictures decoded beforehand; sound is not played.
 */
class DesktopViewerMedia(private val textures: File?) : ViewerMedia {
    override val audio = AudioDecoder { listOf("app", "../app").map { File(it, "src/main/assets/vorbis_setups.bin") }.firstOrNull { it.isFile }?.inputStream() }

    override fun decode(texture: TextureData, maxSide: Int): Pixels? {
        val full = Textures.decodeSoftware(texture)?.let { Pixels(texture.width, texture.height, it) }
            ?: textures?.let { File(it, "${texture.pathId}.png") }?.takeIf { it.isFile }?.let { file ->
                val image = ImageIO.read(file) ?: return@let null
                val argb = IntArray(image.width * image.height)
                image.getRGB(0, 0, image.width, image.height, argb, 0, image.width)
                Pixels(image.width, image.height, argb)
            }
            ?: return null
        val side = maxOf(full.width, full.height)
        if (side <= maxSide) return full
        val scale = maxSide.toFloat() / side
        val w = (full.width * scale).toInt().coerceAtLeast(1)
        val h = (full.height * scale).toInt().coerceAtLeast(1)
        val source = BufferedImage(full.width, full.height, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, full.width, full.height, full.argb, 0, full.width) }
        val target = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        target.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(source, 0, 0, w, h, null)
            dispose()
        }
        val out = IntArray(w * h)
        target.getRGB(0, 0, w, h, out, 0, w)
        return Pixels(w, h, out)
    }

    override fun image(pixels: Pixels): ImageBitmap {
        if (!pixels.premultiplied) {
            return BufferedImage(pixels.width, pixels.height, BufferedImage.TYPE_INT_ARGB)
                .apply { setRGB(0, 0, pixels.width, pixels.height, pixels.argb, 0, pixels.width) }
                .toComposeImageBitmap()
        }
        // BGRA bytes read as a little-endian int are ARGB: the values go in as they are.
        val bytes = java.nio.ByteBuffer.allocate(pixels.argb.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.asIntBuffer().put(pixels.argb)
        val info = ImageInfo(pixels.width, pixels.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        val bitmap = org.jetbrains.skia.Bitmap()
        bitmap.allocPixels(info)
        bitmap.installPixels(info, bytes.array(), pixels.width * 4)
        return bitmap.asComposeImageBitmap()
    }

    private val shaders = WeakHashMap<ImageBitmap, Shader>()

    override fun drawMesh(canvas: Canvas, image: ImageBitmap, batch: SpineBatch) {
        if (batch.indexCount == 0) return
        val shader = shaders.getOrPut(image) {
            Image.makeFromBitmap(image.asSkiaBitmap()).makeShader(
                FilterTileMode.CLAMP, FilterTileMode.CLAMP, FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE), null,
            )
        }
        val paint = Paint().apply {
            this.shader = shader
            if (batch.dark != 0) colorFilter = org.jetbrains.skia.ColorFilter.makeMatrix(org.jetbrains.skia.ColorMatrix(batch.tintMatrix(1f)))
            isAntiAlias = false
            blendMode = when (batch.blend) {
                BlendMode.NORMAL -> org.jetbrains.skia.BlendMode.SRC_OVER
                BlendMode.ADDITIVE -> org.jetbrains.skia.BlendMode.PLUS
                BlendMode.MULTIPLY -> org.jetbrains.skia.BlendMode.MULTIPLY
                BlendMode.SCREEN -> org.jetbrains.skia.BlendMode.SCREEN
            }
        }
        canvas.nativeCanvas.drawVertices(
            VertexMode.TRIANGLES,
            batch.positions.copyOf(batch.vertexCount * 2),
            batch.colors.copyOf(batch.vertexCount),
            batch.uvs.copyOf(batch.vertexCount * 2),
            batch.indices.copyOf(batch.indexCount),
            org.jetbrains.skia.BlendMode.MODULATE,
            paint,
        )
    }

    override val playing = MutableStateFlow<String?>(null)
    override val paused = MutableStateFlow(false)
    private var startedAt = 0L
    private var heldAt = 0f

    // No sound on the desktop: time just runs, so the controls can be looked at.
    override fun play(key: String, parts: List<AudioDecoder.Decoded>, loopLast: Boolean) {
        startedAt = System.nanoTime()
        paused.value = false
        playing.value = key
    }

    override fun pause() {
        heldAt = position()
        paused.value = true
    }

    override fun resume() {
        startedAt = System.nanoTime() - (heldAt * 1e9).toLong()
        paused.value = false
    }

    override fun position(): Float = if (paused.value) heldAt else (System.nanoTime() - startedAt) / 1e9f

    override fun seek(seconds: Float) {
        heldAt = seconds
        startedAt = System.nanoTime() - (seconds * 1e9).toLong()
    }

    override fun stop() {
        paused.value = false
        playing.value = null
    }
}
