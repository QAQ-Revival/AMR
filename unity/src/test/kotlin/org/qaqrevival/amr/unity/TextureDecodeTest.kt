package org.qaqrevival.amr.unity

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.unity.assets.StockTextures
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.assets.TextureFormat
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.merge.sampleRgba
import org.qaqrevival.amr.unity.serialized.ByteRegion

class TextureDecodeTest {
    @Test fun previewsAndStockDigestsRespectTheBorrowedPayloadBounds() {
        val bytes = ByteArray(64) { it.toByte() }
        val slice = TextureData(1, "a", 3, 4, TextureFormat.RGBA32, ByteRegion(bytes, 7, 48))
        val owned = TextureData(1, "a", 3, 4, TextureFormat.RGBA32, bytes.copyOfRange(7, 55))
        assertArrayEquals(StockTextures.digest("a.ab", owned), StockTextures.digest("a.ab", slice))
        assertArrayEquals(Textures.decodeSoftware(owned), Textures.decodeSoftware(slice))
        assertArrayEquals(sampleRgba(owned, 2)!!.data, sampleRgba(slice, 2)!!.data)
        assertSame(bytes, slice.region.bytes)
        assertEquals(7, slice.buffer(48)!!.get().toInt())
        assertNull(slice.buffer(49))
        assertArrayEquals(owned.data, slice.data)
        val short = TextureData(1, "a", 3, 4, TextureFormat.RGBA32, ByteRegion(bytes, 7, 47))
        assertNull(Textures.decodeScaled(short, 2))
        assertNull(sampleRgba(short, 2))
    }

    @Test fun downsamplingAcrossStripsMatchesFullDecodeAtOddDimensions() {
        val w = 1027
        val h = 533
        val formats = mutableListOf(TextureFormat.R8, TextureFormat.DXT1, TextureFormat.DXT5)
        if (NativeKernels.available) formats += TextureFormat.BC4
        val bytes = Random(5).nextBytes(1048576)
        for (format in formats) {
            val texture = TextureData(1, "a", w, h, format, ByteRegion(bytes, 69))
            val full = Textures.decodeSoftware(texture)!!
            val width = w / 3
            val expected = IntArray(width * (h / 3)) { i ->
                val start = (i / width * w + i % width) * 3
                var pixel = 0
                for (shift in 0..24 step 8) {
                    var sum = 0
                    for (dy in 0..2) for (dx in 0..2) sum += full[start + dy*w + dx] ushr shift and 255
                    pixel = pixel or (sum / 9 shl shift)
                }
                pixel
            }
            assertArrayEquals(TextureFormat.name(format), expected, Textures.decodeScaled(texture, 3))
        }
    }

    @Test fun transparentDxtBlocksNeverInheritThePreviousPalette() {
        val blocks = byteArrayOf(-1, -1, 0, 0, -1, -1, -1, -1, 0, 0, -1, -1, -1, -1, -1, -1)
        val out = Textures.decodeSoftware(TextureData(1, "a", 8, 4, TextureFormat.DXT1, blocks))!!
        assertEquals(0xff555555.toInt(), out.first())
        assertEquals(0, out.last())
    }
}
