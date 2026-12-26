package org.qaqrevival.amr.unity

/** Release builds contain exactly the arm64 library. Desktop preview and
 * unit tests use the Kotlin implementation unless testing the host JNI build. */
internal object NativeKernels {
    val available: Boolean = if (System.getProperty("java.vm.name") == "Dalvik") {
        System.loadLibrary("amr_native")
        true
    } else {
        val testLibrary = System.getProperty("amr.nativeTest")
        if (testLibrary != null) System.load(testLibrary)
        testLibrary != null
    }

    external fun decodeBlock(src: ByteArray, offset: Int, length: Int, output: ByteArray, ak: Boolean): Boolean
    /** Null means the writer should keep this block uncompressed. */
    external fun compressBlock(src: ByteArray, offset: Int, length: Int): ByteArray?
    external fun applyMask(output: IntArray, mask: IntArray, width: Int, maskWidth: Int): Boolean
    external fun decodeBc(src: ByteArray, output: IntArray, width: Int, height: Int, format: Int): Boolean
}
