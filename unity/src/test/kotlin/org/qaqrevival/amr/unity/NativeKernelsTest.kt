package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeKernelsTest {
    @Test fun nativeBlockCompressionKeepsTheSameBytesAsTheKotlinWriter() {
        assumeTrue(NativeKernels.available)
        val random = kotlin.random.Random(42)
        for (size in listOf(65536, 65537, 97517, 131072)) {
            val bytes = random.nextBytes(size + 37)
            for (mode in 0..3) {
                when (mode) {
                    1 -> for (i in bytes.indices step 7) bytes.fill(42, i, minOf(bytes.size, i + 5))
                    2 -> bytes.copyInto(bytes, 65535, 0, minOf(65535, bytes.size - 65535))
                    3 -> bytes.fill(0)
                }
                val expected = org.qaqrevival.amr.unity.compress.Lz4.compress(bytes, 29, size)
                val packed = NativeKernels.compressBlock(bytes, 29, size)
                assertArrayEquals(expected.takeIf { it.size < size }, packed)
            }
        }
        assertNull(NativeKernels.compressBlock(ByteArray(65536), 1, 65536))
        assertNull(NativeKernels.compressBlock(ByteArray(1), -1, 1))
    }

    @Test
    fun verifiesNativeOffsetsBoundsAndMaskScaling() {
        assumeTrue(System.getProperty("amr.nativeTest") != null)
        assertTrue(NativeKernels.available)
        for (ak in listOf(false, true)) {
            val bytes = if (ak) byteArrayOf(0, 0x42, 65, 66, 0, 2) else byteArrayOf(0, 0x24, 65, 66, 2, 0)
            val decoded = ByteArray(10)
            assertTrue(NativeKernels.decodeBlock(bytes, 1, 5, decoded, ak))
            assertArrayEquals("ABABABABAB".toByteArray(), decoded)
            assertFalse(NativeKernels.decodeBlock(bytes, 1, 6, decoded, ak))
            assertFalse(NativeKernels.decodeBlock(bytes, 1, 4, decoded, ak))
        }
        val pixels = IntArray(8) { 0x123456 }
        val red = intArrayOf(0x770000, 0x110000)
        assertTrue(NativeKernels.applyMask(pixels, red, 4, 2))
        assertArrayEquals(IntArray(8) { if (it % 4 < 2) 0x77123456 else 0x11123456 }, pixels)
        assertFalse(NativeKernels.applyMask(pixels, pixels, 4, 4))
    }
}
