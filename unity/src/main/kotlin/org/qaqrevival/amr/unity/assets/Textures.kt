package org.qaqrevival.amr.unity.assets

import org.qaqrevival.amr.unity.bundle.StreamRange
import org.qaqrevival.amr.unity.serialized.ByteRegion
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.int
import org.qaqrevival.amr.unity.serialized.string
import java.nio.ByteBuffer

/** Unity TextureFormat values that matter for previews. */
object TextureFormat {
    const val ALPHA8 = 1
    const val ARGB4444 = 2
    const val RGB24 = 3
    const val RGBA32 = 4
    const val ARGB32 = 5
    const val RGB565 = 7
    const val R16 = 9
    const val DXT1 = 10
    const val DXT5 = 12
    const val RGBA4444 = 13
    const val BGRA32 = 14
    const val BC7 = 25
    const val BC4 = 26
    const val BC5 = 27
    const val ETC_RGB4 = 34
    const val ETC2_RGB = 45
    const val ETC2_RGBA1 = 46
    const val ETC2_RGBA8 = 47
    const val R8 = 63

    /** ASTC block size for formats 48–59 (LDR) and 66–71 (HDR), else null. */
    fun astcBlock(format: Int): Int? = when (format) {
        48, 54, 66 -> 4
        49, 55, 67 -> 5
        50, 56, 68 -> 6
        51, 57, 69 -> 8
        52, 58, 70 -> 10
        53, 59, 71 -> 12
        else -> null
    }

    fun name(format: Int): String = when (format) {
        ALPHA8 -> "Alpha8"
        ARGB4444 -> "ARGB4444"
        RGB24 -> "RGB24"
        RGBA32 -> "RGBA32"
        ARGB32 -> "ARGB32"
        RGB565 -> "RGB565"
        DXT1 -> "DXT1"
        DXT5 -> "DXT5"
        RGBA4444 -> "RGBA4444"
        BGRA32 -> "BGRA32"
        BC7 -> "BC7"
        BC4 -> "BC4"
        BC5 -> "BC5"
        ETC_RGB4 -> "ETC_RGB4"
        ETC2_RGB -> "ETC2_RGB"
        ETC2_RGBA1 -> "ETC2_RGBA1"
        ETC2_RGBA8 -> "ETC2_RGBA8"
        R8 -> "R8"
        else -> astcBlock(format)?.let { "ASTC_${it}x$it" } ?: "Format$format"
    }
}

/** Borrow the payload from the containing object or resource until a standalone array is requested. */
class TextureData internal constructor(
    val pathId: Long,
    val name: String,
    val width: Int,
    val height: Int,
    val format: Int,
    region: ByteRegion,
) {
    constructor(pathId: Long, name: String, width: Int, height: Int, format: Int, data: ByteArray) :
        this(pathId, name, width, height, format, ByteRegion(data))

    @Volatile internal var region = region
        private set

    val data: ByteArray
        get() = synchronized(this) {
            val current = region
            if (current.size != current.bytes.size) {
                region = ByteRegion(current.bytes.copyOfRange(current.offset, current.offset + current.size))
            }
            region.bytes
        }

    fun buffer(size: Int): ByteBuffer? {
        val payload = region
        if (size !in 0..payload.size) return null
        return ByteBuffer.wrap(payload.bytes, payload.offset, size).slice()
    }

    val isAlphaTexture: Boolean get() = ALPHA_SUFFIX.containsMatchIn(name)
    val baseName: String get() = ALPHA_SUFFIX.replace(name, "")

    companion object {
        private val ALPHA_SUFFIX = Regex("""(\[alpha]|\[alphe]|_alpha)$""", RegexOption.IGNORE_CASE)
    }
}

object Textures {
    /** Reads Texture2D [pathId] from [file]; stream data comes from [resources]. */
    fun extract(file: SerializedFile, pathId: Long, resources: Map<String, ByteArray>): TextureData? =
        extract(file, pathId, resources, emptyMap())

    internal fun extract(file: SerializedFile, pathId: Long, resources: Map<String, ByteArray>,
                         slices: Map<StreamRange, ByteArray>): TextureData? {
        val info = file.objects.firstOrNull { it.pathId == pathId && it.classId == ClassId.TEXTURE_2D } ?: return null
        val parsed = ParsedObject(file, info)
        if (parsed.tree == null) return null
        val value = parsed.metadata
        val width = value.int("m_Width")
        val height = value.int("m_Height")
        val format = value.int("m_TextureFormat")
        val image = value["image data"]
        val inline = when (image) {
            is ByteRegion -> image
            is ByteArray -> ByteRegion(image)
            else -> null
        }
        val data = if (inline != null && inline.size > 0) inline else {
            val ref = StreamRefs.find(parsed.tree.root, value).firstOrNull() ?: return null
            val source = resources[ref.nodeName]
            if (source == null) {
                ByteRegion(slices[StreamRange(ref.nodeName, ref.offset, ref.size)] ?: return null)
            } else {
                if (ref.size <= 0 || ref.offset < 0 || ref.offset > source.size - ref.size) return null
                ByteRegion(source, ref.offset.toInt(), ref.size.toInt())
            }
        }
        val payload = if (TextureFormat.astcBlock(format) != null) stripAstcHeader(data, width, height) else data
        return TextureData(pathId, value.string("m_Name"), width, height, format, payload)
    }

    /** Some mod tools store a whole `.astc` file, header included. */
    fun stripAstcHeader(data: ByteArray, width: Int, height: Int, block: Int): ByteArray {
        val payload = stripAstcHeader(ByteRegion(data), width, height)
        return if (payload.offset == 0) data else data.copyOfRange(payload.offset, data.size)
    }

    private fun stripAstcHeader(data: ByteRegion, width: Int, height: Int): ByteRegion {
        if (data.size < 16) return data
        fun byte(i: Int) = data.bytes[data.offset + i].toInt() and 255
        if (byte(0) != 0x13 || byte(1) != 0xAB || byte(2) != 0xA1 || byte(3) != 0x5C) return data
        fun u24(at: Int) = byte(at) or (byte(at + 1) shl 8) or (byte(at + 2) shl 16)
        val bx = byte(4)
        val by = byte(5)
        val bz = byte(6)
        if (bx == 0 || by == 0 || bz != 1) return data
        if (u24(7) != width || u24(10) != height || u24(13) != 1) return data
        val needed = ((width + bx - 1) / bx).toLong() * ((height + by - 1) / by) * 16
        return if (data.size - 16 >= needed) ByteRegion(data.bytes, data.offset + 16, data.size - 16) else data
    }

    /** Size in bytes of mip 0 for compressed formats this app can hand to the GPU. */
    fun compressedSize(format: Int, width: Int, height: Int): Int? {
        TextureFormat.astcBlock(format)?.let { b -> return ((width + b - 1) / b) * ((height + b - 1) / b) * 16 }
        val blocks = ((width + 3) / 4) * ((height + 3) / 4)
        return when (format) {
            TextureFormat.ETC_RGB4, TextureFormat.ETC2_RGB, TextureFormat.ETC2_RGBA1, TextureFormat.DXT1 -> blocks * 8
            TextureFormat.ETC2_RGBA8, TextureFormat.DXT5 -> blocks * 16
            else -> null
        }
    }

    /**
     * Decodes uncompressed and DXT formats in software into ARGB pixels, top row first.
     * Returns null for formats that need the GPU (ETC, ASTC).
     */
    fun decodeSoftware(texture: TextureData): IntArray? = decodeScaled(texture, 1)

    /** Downsample in strips instead of holding the full ARGB page alongside a preview.
     * Compressed rows start on 4x4 block boundaries. The last block row may be partial.
     * Accumulating bottom-up keeps the same top-aligned averaging grid across strips. */
    fun decodeScaled(texture: TextureData, factor: Int): IntArray? {
        val w = texture.width
        val h = texture.height
        if (w !in 1..8192 || h !in 1..8192 || factor !in 1..8192) return null
        // Bytes for four rows in stored order.
        val stride = when (texture.format) {
            TextureFormat.RGBA32, TextureFormat.ARGB32, TextureFormat.BGRA32 -> w * 16
            TextureFormat.RGB24 -> w * 12
            TextureFormat.ALPHA8, TextureFormat.R8 -> w * 4
            TextureFormat.RGB565, TextureFormat.RGBA4444, TextureFormat.ARGB4444 -> w * 8
            TextureFormat.DXT1, TextureFormat.BC4 -> ((w + 3) / 4) * 8
            TextureFormat.DXT5, TextureFormat.BC5, TextureFormat.BC7 -> ((w + 3) / 4) * 16
            else -> return null
        }
        val nativeBc = texture.format in TextureFormat.BC7..TextureFormat.BC5
        val blocks = texture.format == TextureFormat.DXT1 || texture.format == TextureFormat.DXT5 || nativeBc
        val bytes = if (blocks) ((h + 3) / 4) * stride else h * (stride / 4)
        if (texture.region.size < bytes) return null
        if (factor == 1) return decodeRows(texture, 0, h, IntArray(w * h))

        val width = maxOf(1, w / factor)
        val height = maxOf(1, h / factor)
        val out = IntArray(width * height)
        val sums = LongArray(width * 4)
        val rows = minOf(h, (512 * 1024 / w) / 4 * 4)
        val scratch = IntArray(w * rows)
        val compressed = if (nativeBc && rows < h) ByteArray(rows / 4 * stride) else null
        for (start in 0 until h step rows) {
            val count = minOf(rows, h - start)
            val strip = if (nativeBc && count < rows) IntArray(w * count) else scratch
            val pixels = decodeRows(texture, start / 4 * stride, count, strip, compressed) ?: return null
            for (j in count - 1 downTo 0) {
                val y = h - start - count + j
                val target = y / factor
                if (target >= height) continue
                for (x in 0 until width) {
                    val base = x * 4
                    val n = minOf(factor, w - x * factor)
                    var i = j * w + x * factor
                    repeat(n) {
                        val p = pixels[i++]
                        sums[base] += p ushr 24
                        sums[base + 1] += p ushr 16 and 255
                        sums[base + 2] += p ushr 8 and 255
                        sums[base + 3] += p and 255
                    }
                    if (y % factor == 0) {
                        val area = n * minOf(factor, h)
                        out[target * width + x] = ((sums[base] / area).toInt() shl 24) or
                            ((sums[base + 1] / area).toInt() shl 16) or ((sums[base + 2] / area).toInt() shl 8) or
                            (sums[base + 3] / area).toInt()
                    }
                }
                if (y % factor == 0) sums.fill(0)
            }
        }
        return out
    }

    private fun decodeRows(texture: TextureData, start: Int, h: Int, out: IntArray, compressed: ByteArray? = null): IntArray? {
        val w = texture.width
        val payload = texture.region
        val d = payload.bytes
        val offset = payload.offset + start
        fun at(i: Int) = d[offset + i].toInt() and 0xFF
        fun put(x: Int, y: Int, argb: Int) {
            out[(h - 1 - y) * w + x] = argb // Unity stores rows bottom-up
        }
        when (texture.format) {
            TextureFormat.BC4, TextureFormat.BC5, TextureFormat.BC7 -> {
                val native = org.qaqrevival.amr.unity.NativeKernels
                if (!native.available) return null
                val size = ((w + 3) / 4) * ((h + 3) / 4) * if (texture.format == TextureFormat.BC4) 8 else 16
                // JNI may copy the entire input array. Pass only the blocks being decoded.
                val input = when {
                    d.size == size -> d
                    compressed?.size == size -> d.copyInto(compressed, 0, offset, offset + size)
                    else -> d.copyOfRange(offset, offset + size)
                }
                if (!native.decodeBc(input, out, w, h, texture.format)) return null
            }
            TextureFormat.RGBA32 -> {
                for (i in 0 until w * h) {
                    val p = i * 4
                    put(i % w, i / w, (at(p + 3) shl 24) or (at(p) shl 16) or (at(p + 1) shl 8) or at(p + 2))
                }
            }
            TextureFormat.ARGB32 -> {
                for (i in 0 until w * h) {
                    val p = i * 4
                    put(i % w, i / w, (at(p) shl 24) or (at(p + 1) shl 16) or (at(p + 2) shl 8) or at(p + 3))
                }
            }
            TextureFormat.BGRA32 -> {
                for (i in 0 until w * h) {
                    val p = i * 4
                    put(i % w, i / w, (at(p + 3) shl 24) or (at(p + 2) shl 16) or (at(p + 1) shl 8) or at(p))
                }
            }
            TextureFormat.RGB24 -> {
                for (i in 0 until w * h) {
                    val p = i * 3
                    put(i % w, i / w, (0xFF shl 24) or (at(p) shl 16) or (at(p + 1) shl 8) or at(p + 2))
                }
            }
            TextureFormat.ALPHA8 -> {
                for (i in 0 until w * h) put(i % w, i / w, (at(i) shl 24) or 0xFFFFFF)
            }
            TextureFormat.R8 -> {
                for (i in 0 until w * h) put(i % w, i / w, (0xFF shl 24) or (at(i) shl 16))
            }
            TextureFormat.RGB565 -> {
                for (i in 0 until w * h) {
                    val v = at(i * 2) or (at(i * 2 + 1) shl 8)
                    put(i % w, i / w, (0xFF shl 24) or (expand5(v shr 11) shl 16) or (expand6(v shr 5 and 63) shl 8) or expand5(v and 31))
                }
            }
            TextureFormat.RGBA4444, TextureFormat.ARGB4444 -> {
                for (i in 0 until w * h) {
                    val v = at(i * 2) or (at(i * 2 + 1) shl 8)
                    val argb4 = if (texture.format == TextureFormat.RGBA4444) ((v and 15) shl 12) or (v ushr 4) else v
                    val argb = (((argb4 and 0xf000) shl 12) or ((argb4 and 0xf00) shl 8) or
                        ((argb4 and 0xf0) shl 4) or (argb4 and 15)) * 17
                    put(i % w, i / w, argb)
                }
            }
            TextureFormat.DXT1, TextureFormat.DXT5 -> {
                val blockSize = if (texture.format == TextureFormat.DXT1) 8 else 16
                val bw = (w + 3) / 4
                val bh = (h + 3) / 4
                val pixels = IntArray(16)
                val palette = DxtPalette()
                for (by in 0 until bh) for (bx in 0 until bw) {
                    val base = offset + (by * bw + bx) * blockSize
                    decodeDxtBlock(d, base, texture.format == TextureFormat.DXT5, pixels, palette)
                    for (py in 0 until 4) for (px in 0 until 4) {
                        val x = bx * 4 + px
                        val y = by * 4 + py
                        if (x < w && y < h) put(x, y, pixels[py * 4 + px])
                    }
                }
            }
            else -> return null
        }
        return out
    }

    private fun expand5(v: Int) = (v shl 3) or (v shr 2)
    private fun expand6(v: Int) = (v shl 2) or (v shr 4)

    private class DxtPalette {
        val r = IntArray(4)
        val g = IntArray(4)
        val b = IntArray(4)
        val alpha = IntArray(8)
    }

    private fun decodeDxtBlock(d: ByteArray, base: Int, hasAlpha: Boolean, out: IntArray, palette: DxtPalette) {
        fun u(i: Int) = d[i].toInt() and 0xFF
        val colorAt = if (hasAlpha) base + 8 else base
        val c0 = u(colorAt) or (u(colorAt + 1) shl 8)
        val c1 = u(colorAt + 2) or (u(colorAt + 3) shl 8)
        val r = palette.r
        val g = palette.g
        val b = palette.b
        r[0] = expand5(c0 shr 11); g[0] = expand6(c0 shr 5 and 63); b[0] = expand5(c0 and 31)
        r[1] = expand5(c1 shr 11); g[1] = expand6(c1 shr 5 and 63); b[1] = expand5(c1 and 31)
        val transparent = !hasAlpha && c0 <= c1
        if (!transparent) {
            r[2] = (2 * r[0] + r[1]) / 3; g[2] = (2 * g[0] + g[1]) / 3; b[2] = (2 * b[0] + b[1]) / 3
            r[3] = (r[0] + 2 * r[1]) / 3; g[3] = (g[0] + 2 * g[1]) / 3; b[3] = (b[0] + 2 * b[1]) / 3
        } else {
            r[2] = (r[0] + r[1]) / 2; g[2] = (g[0] + g[1]) / 2; b[2] = (b[0] + b[1]) / 2
        }
        val bits = u(colorAt + 4) or (u(colorAt + 5) shl 8) or (u(colorAt + 6) shl 16) or (u(colorAt + 7) shl 24)
        val table = palette.alpha
        var alphaBits = 0L
        if (hasAlpha) {
            val a0 = u(base)
            val a1 = u(base + 1)
            table[0] = a0; table[1] = a1
            if (a0 > a1) {
                for (i in 1..6) table[i + 1] = ((7 - i) * a0 + i * a1) / 7
            } else {
                for (i in 1..4) table[i + 1] = ((5 - i) * a0 + i * a1) / 5
                table[6] = 0; table[7] = 255
            }
            for (i in 0 until 6) alphaBits = alphaBits or (u(base + 2 + i).toLong() shl (8 * i))
        }
        for (i in 0 until 16) {
            val index = (bits ushr (2 * i)) and 3
            val alpha = if (hasAlpha) table[((alphaBits ushr (3 * i)) and 7).toInt()] else 255
            out[i] = if (transparent && index == 3) 0 else
                (alpha shl 24) or (r[index] shl 16) or (g[index] shl 8) or b[index]
        }
    }

    /** Returns a new ARGB buffer, keeping the source untouched. */
    fun applyAlpha(color: IntArray, alpha: IntArray, width: Int, height: Int, alphaWidth: Int, alphaHeight: Int): IntArray {
        return color.copyOf().also { applyAlphaInPlace(it, alpha, width, height, alphaWidth, alphaHeight) }
    }

    /** Bilinear at texel centres for half-resolution masks, matching normalized GPU UVs. */
    fun applyAlphaInPlace(color: IntArray, alpha: IntArray, width: Int, height: Int, alphaWidth: Int, alphaHeight: Int, fromAlpha: Boolean = false) {
        val shift = if (fromAlpha) 24 else 16
        if (width == alphaWidth && height == alphaHeight) {
            if (!fromAlpha && color.size >= 4096 && org.qaqrevival.amr.unity.NativeKernels.available &&
                color.size.toLong() == width.toLong() * height && alpha.size.toLong() == alphaWidth.toLong() * alphaHeight) {
                if (org.qaqrevival.amr.unity.NativeKernels.applyMask(color, alpha, width, alphaWidth)) return
            }
            for (i in color.indices) color[i] = ((alpha[i] ushr shift) shl 24) or (color[i] and 0xffffff)
            return
        }
        fun coordinates(n: Int, src: Int) = IntArray(n) {
            (((2L * it + 1) * src * 128 / n).toInt() - 128).coerceIn(0, (src - 1) * 256)
        }
        val xs = coordinates(width, alphaWidth)
        val ys = coordinates(height, alphaHeight)
        for (y in 0 until height) for (x in 0 until width) {
            val x0 = xs[x] ushr 8
            val x1 = minOf(x0 + 1, alphaWidth - 1)
            val y0 = ys[y] ushr 8
            val y1 = minOf(y0 + 1, alphaHeight - 1)
            val fx = xs[x] and 255
            val fy = ys[y] and 255
            fun row(j: Int) = (alpha[j * alphaWidth + x0] ushr shift and 255) * (256 - fx) +
                (alpha[j * alphaWidth + x1] ushr shift and 255) * fx
            val a = (row(y0) * (256 - fy) + row(y1) * fy + 32768) ushr 16
            val i = y * width + x
            color[i] = (a shl 24) or (color[i] and 0xffffff)
        }
    }
}
