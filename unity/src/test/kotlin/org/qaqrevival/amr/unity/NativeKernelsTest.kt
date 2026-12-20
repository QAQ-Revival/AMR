package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeKernelsTest {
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
