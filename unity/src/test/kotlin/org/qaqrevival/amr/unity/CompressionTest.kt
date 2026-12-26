package org.qaqrevival.amr.unity

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.Assert.assertThrows
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.compress.Lz4
import kotlin.random.Random

class CompressionTest {
    @Test fun longOverlappingRunsCrossTheStreamingWindowInBothLayouts() {
        val size = 1_200_000
        val rest = size - 2 - 19
        for (ak in listOf(false, true)) {
            val header = if (ak) byteArrayOf(0xf2.toByte(), 65, 66, 0, 2) else byteArrayOf(0x2f, 65, 66, 2, 0)
            val packed = header + ByteArray(rest / 255) { -1 } + (rest % 255).toByte()
            val out = java.io.ByteArrayOutputStream()
            Lz4.readLargeBlock(packed.inputStream(), size, ak, out::write)
            assertArrayEquals(ByteArray(size) { (65 + it % 2).toByte() }, out.toByteArray())
            assertThrows(UnityFormatException::class.java) {
                Lz4.readLargeBlock(packed.inputStream(), size - 1, ak, out::write)
            }
        }
    }

    @Test
    fun lz4RoundTripsMixedData() {
        val random = Random(7)
        val samples = listOf(
            ByteArray(0),
            ByteArray(5) { it.toByte() },
            ByteArray(100_000) { (it % 251).toByte() },
            ByteArray(70_000) { random.nextInt(256).toByte() },
            ByteArray(300_000).also { bytes ->
                for (i in bytes.indices) bytes[i] = if (random.nextInt(10) < 7) 'a'.code.toByte() else random.nextInt(4).toByte()
            },
        )
        for (sample in samples) {
            val packed = Lz4.compress(sample)
            val unpacked = Lz4.decompress(packed, 0, packed.size, sample.size)
            assertArrayEquals(sample, unpacked)
        }
    }

    @Test
    fun arknightsVariantSwapsNibblesAndOffsetOrder() {
        // 4 literals "abcd", then a match at distance 4 of length 12, then an empty final sequence.
        val expected = "abcdabcdabcdabcd".toByteArray()
        val lits = "abcd".toByteArray()
        val std = byteArrayOf(0x48) + lits + byteArrayOf(4, 0, 0x00)
        assertArrayEquals(expected, Lz4.decompress(std, 0, std.size, expected.size))
        val ak = byteArrayOf(0x84.toByte()) + lits + byteArrayOf(0, 4, 0x00)
        assertArrayEquals(expected, Lz4.decompress(ak, 0, ak.size, expected.size, ak = true))
    }
}
