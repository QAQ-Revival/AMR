package org.qaqrevival.amr.unity.bundle

import org.qaqrevival.amr.unity.compress.Codecs
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.compress.Lz4
import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.io.UnityFormatException
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.RandomAccessFile

/** A seekable source for one read. Streams share the cursor and are used sequentially. */
internal class BundleInput private constructor(
    private val bytes: ByteArray?, private val file: RandomAccessFile?, val size: Int,
) {
    constructor(bytes: ByteArray) : this(bytes, null, bytes.size)
    constructor(file: RandomAccessFile) : this(null, file, file.length().let {
        if (it > Int.MAX_VALUE) throw UnityFormatException("Bundle too large")
        it.toInt()
    })

    // Three bounded C strings (16, 64, 64), fixed fields and 16-byte alignment.
    fun header() = ByteReader(bytes ?: ByteArray(minOf(256, size)).also { copy(0, it, 0, it.size) })

    fun packedBytes(): ByteArray = checkNotNull(bytes)

    fun copy(at: Int, dst: ByteArray, offset: Int, length: Int) {
        if (bytes != null) System.arraycopy(bytes, at, dst, offset, length)
        else {
            val source = checkNotNull(file)
            if (source.filePointer != at.toLong()) source.seek(at.toLong())
            source.readFully(dst, offset, length)
        }
    }

    private var buffer = ByteArray(0)
    private var decoded = ByteArray(0)

    /** The caller scatters this block into its final nodes before asking for the next one. */
    fun lz4(at: Int, length: Int, expected: Int, ak: Boolean): ByteArray {
        if (decoded.size != expected) decoded = ByteArray(expected)
        if (bytes != null) return Lz4.decompressInto(bytes, at, length, decoded, ak)
        if (buffer.size < length) buffer = ByteArray(maxOf(BundleFile.DEFAULT_BLOCK_SIZE, length))
        copy(at, buffer, 0, length)
        return Lz4.decompressInto(buffer, 0, length, decoded, ak)
    }

    fun decode(type: Int, at: Int, length: Int, expected: Int): ByteArray {
        if (at < 0 || length < 0 || length > size - at || expected < 0) throw UnityFormatException("Invalid block bounds")
        if (bytes != null) return Codecs.decompress(type, bytes, at, length, expected)
        if (type == CompressionType.NONE) {
            if (expected != length) throw UnityFormatException("Stored block size mismatch")
            return ByteArray(length).also { copy(at, it, 0, length) }
        }
        // The directory is read once. Do not retain its compressed data as block scratch.
        val packed = ByteArray(length)
        copy(at, packed, 0, length)
        return Codecs.decompress(type, packed, 0, length, expected)
    }

    fun stream(at: Int, length: Int): InputStream {
        if (bytes != null) return ByteArrayInputStream(bytes, at, length)
        val source = checkNotNull(file)
        source.seek(at.toLong())
        return object : InputStream() {
            private var left = length
            override fun read(): Int {
                if (left == 0) return -1
                left--
                return source.read()
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (left == 0) return -1
                return source.read(b, off, minOf(left, len)).also { if (it > 0) left -= it }
            }
        }.buffered(64 * 1024)
    }
}
