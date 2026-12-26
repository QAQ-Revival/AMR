package org.qaqrevival.amr.unity.compress

import org.qaqrevival.amr.unity.io.UnityFormatException
import org.tukaani.xz.CorruptedInputException
import org.tukaani.xz.LZMAInputStream
import java.io.DataInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream

/** Compression codes used in UnityFS headers and block flags. */
object CompressionType {
    const val NONE = 0
    const val LZMA = 1
    const val LZ4 = 2
    const val LZ4HC = 3

    /** Unity reserves 4 for LZHAM; Arknights uses it (and 5) for its own LZ4 variant. */
    const val LZ4AK = 4
    const val LZ4AK_ALT = 5
}

object Codecs {
    fun decompress(type: Int, source: ByteArray, offset: Int, length: Int, uncompressedSize: Int): ByteArray =
        when (type) {
            CompressionType.NONE -> {
                if (length != uncompressedSize) throw UnityFormatException("Stored block size mismatch")
                source.copyOfRange(offset, offset + length)
            }
            CompressionType.LZMA -> Lzma.decompress(source, offset, length, uncompressedSize)
            CompressionType.LZ4, CompressionType.LZ4HC -> Lz4.decompress(source, offset, length, uncompressedSize, ak = false)
            CompressionType.LZ4AK, CompressionType.LZ4AK_ALT -> Lz4.decompress(source, offset, length, uncompressedSize, ak = true)
            else -> throw UnityFormatException("Unsupported compression type $type")
        }
}

object Lzma {
    fun decompress(source: ByteArray, offset: Int, length: Int, uncompressedSize: Int): ByteArray {
        val out = ByteArray(uncompressedSize)
        readBlock(source, offset, length, uncompressedSize) { it.readFully(out) }
        return out
    }

    /** Unity can omit the end marker. Some packers include one even though the
     * block table already gives the exact length. On retry the reader starts
     * at byte zero again, so callers must overwrite the same destination. */
    internal fun readBlock(source: ByteArray, offset: Int, length: Int, size: Int, read: (DataInputStream) -> Unit) {
        if (length < 5 || offset < 0 || offset > source.size - length || size < 0) {
            throw UnityFormatException("Invalid LZMA block bounds")
        }
        readBlock({ ByteArrayInputStream(source, offset, length) }, size, read)
    }

    internal fun readBlock(open: () -> InputStream, size: Int, read: (DataInputStream) -> Unit) {
        fun decode(expected: Long) {
            val input = DataInputStream(open())
            val props = input.readByte()
            val dictionary = Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
            // A match cannot reach further back than this block's entire output.
            val window = minOf(dictionary, size.toLong()).toInt()
            DataInputStream(LZMAInputStream(input, expected, props, window)).use { stream ->
                read(stream)
                if (stream.read() != -1) throw UnityFormatException("LZMA block exceeds declared size")
            }
        }
        try {
            decode(size.toLong())
        } catch (e: CorruptedInputException) {
            // Keep strict validation: the alternative must end with a valid
            // end marker immediately after the advertised number of bytes.
            try {
                decode(-1L)
            } catch (failure: java.io.IOException) {
                throw UnityFormatException("Invalid LZMA data", failure)
            }
        }
    }
}

/**
 * LZ4 block codec. [ak] selects the Arknights variant: the token nibbles are swapped
 * (low nibble = literal length) and match offsets are big-endian.
 */
object Lz4 {
    /** Some packers put an entire resource in a single block. Retain only
     * the 16-bit match history and one output chunk, including for LZ4AK. */
    internal fun readLargeBlock(
        input: InputStream, size: Int, ak: Boolean, write: (ByteArray, Int, Int) -> Unit,
    ) {
        val stream = DataInputStream(input)
        val window = 65536
        val buffer = ByteArray(2 * window)
        var at = window
        var produced = 0
        fun flush() {
            write(buffer, window, window)
            System.arraycopy(buffer, window, buffer, 0, window)
            at = window
        }
        fun length(nibble: Int, extra: Int = 0): Int {
            var n = nibble.toLong() + extra
            if (nibble == 15) do {
                val next = stream.readUnsignedByte()
                n += next
            } while (next == 255)
            if (n > size - produced) throw UnityFormatException("LZ4 block overrun")
            return n.toInt()
        }
        while (true) {
            val token = stream.read()
            if (token < 0) break
            var literals = length(if (ak) token and 15 else token ushr 4)
            while (literals > 0) {
                val count = minOf(literals, buffer.size - at)
                stream.readFully(buffer, at, count)
                at += count
                produced += count
                literals -= count
                if (at == buffer.size) flush()
            }
            val first = stream.read()
            if (first < 0) break
            val second = stream.readUnsignedByte()
            val offset = if (ak) first * 256 + second else second * 256 + first
            if (offset == 0 || offset > produced) throw UnityFormatException("Invalid LZ4 offset")
            var match = length(if (ak) token ushr 4 else token and 15, 4)
            while (match > 0) {
                val start = at - offset
                val stop = minOf(buffer.size - at, match)
                var copied = 0
                while (copied < stop) {
                    val count = minOf(stop - copied, offset + copied)
                    System.arraycopy(buffer, start, buffer, at + copied, count)
                    copied += count
                }
                at += stop
                produced += stop
                match -= stop
                if (at == buffer.size) flush()
            }
        }
        if (produced != size) throw UnityFormatException("LZ4 produced $produced of $size bytes")
        if (at > window) write(buffer, window, at - window)
    }

    fun decompress(src: ByteArray, offset: Int, length: Int, outputSize: Int, ak: Boolean = false): ByteArray {
        return decompressInto(src, offset, length, ByteArray(outputSize), ak)
    }

    internal fun decompressInto(src: ByteArray, offset: Int, length: Int, dst: ByteArray, ak: Boolean): ByteArray {
        val outputSize = dst.size
        if (outputSize >= 4096 && org.qaqrevival.amr.unity.NativeKernels.available) {
            if (!org.qaqrevival.amr.unity.NativeKernels.decodeBlock(src, offset, length, dst, ak))
                throw UnityFormatException("Invalid LZ4 block")
            return dst
        }
        var ip = offset
        val end = offset + length
        var op = 0
        while (ip < end) {
            val token = src[ip++].toInt() and 0xFF
            var literal = if (ak) token and 0x0F else token ushr 4
            if (literal == 15) {
                var b: Int
                do {
                    if (ip >= end) throw UnityFormatException("LZ4 literal length overrun")
                    b = src[ip++].toInt() and 0xFF
                    literal += b
                } while (b == 255)
            }
            if (literal > 0) {
                if (ip + literal > end || op + literal > outputSize) throw UnityFormatException("LZ4 literal overrun")
                System.arraycopy(src, ip, dst, op, literal)
                ip += literal
                op += literal
            }
            if (ip >= end) break
            if (ip + 2 > end) throw UnityFormatException("LZ4 offset overrun")
            val matchOffset = if (ak) {
                ((src[ip].toInt() and 0xFF) shl 8) or (src[ip + 1].toInt() and 0xFF)
            } else {
                (src[ip].toInt() and 0xFF) or ((src[ip + 1].toInt() and 0xFF) shl 8)
            }
            ip += 2
            if (matchOffset == 0 || matchOffset > op) throw UnityFormatException("LZ4 bad match offset $matchOffset at $op")
            var match = if (ak) token ushr 4 else token and 0x0F
            if (match == 15) {
                var b: Int
                do {
                    if (ip >= end) throw UnityFormatException("LZ4 match length overrun")
                    b = src[ip++].toInt() and 0xFF
                    match += b
                } while (b == 255)
            }
            match += 4
            if (op + match > outputSize) throw UnityFormatException("LZ4 match overrun")
            var from = op - matchOffset
            if (matchOffset >= match) {
                System.arraycopy(dst, from, dst, op, match)
                op += match
            } else {
                repeat(match) { dst[op++] = dst[from++] }
            }
        }
        if (op != outputSize) throw UnityFormatException("LZ4 produced $op of $outputSize bytes")
        return dst
    }

    private const val MIN_MATCH = 4
    private const val MF_LIMIT = 12
    private const val LAST_LITERALS = 5
    private const val HASH_LOG = 16
    private const val MAX_DISTANCE = 65535

    fun maxCompressedLength(length: Int): Int = length + length / 255 + 16

    /** Standard LZ4 block compression (greedy, hash table). */
    fun compress(src: ByteArray, offset: Int = 0, length: Int = src.size - offset): ByteArray =
        Encoder(length).compress(src, offset, length)

    /** One workspace per writer. Blocks have independent dictionaries. */
    internal class Encoder(capacity: Int) {
        private val dst by lazy(LazyThreadSafetyMode.NONE) { ByteArray(maxCompressedLength(capacity)) }
        private val table by lazy(LazyThreadSafetyMode.NONE) { IntArray(if (capacity > MF_LIMIT) 1 shl HASH_LOG else 0) }

        fun compress(src: ByteArray, offset: Int, length: Int): ByteArray =
            dst.copyOf(encode(src, offset, length, dst, table))

        fun compressIfSmaller(src: ByteArray, offset: Int, length: Int): ByteArray? {
            if (length in 65536..131072 && org.qaqrevival.amr.unity.NativeKernels.available) {
                return org.qaqrevival.amr.unity.NativeKernels.compressBlock(src, offset, length)
            }
            val count = encode(src, offset, length, dst, table)
            return if (count < length) dst.copyOf(count) else null
        }
    }

    private fun encode(src: ByteArray, offset: Int, length: Int, dst: ByteArray, table: IntArray): Int {
        var op = 0
        val end = offset + length
        var anchor = offset
        if (length >= MF_LIMIT + 1) {
            table.fill(-1)
            val mfLimit = end - MF_LIMIT
            val matchLimit = end - LAST_LITERALS
            var ip = offset
            var searches = 0
            while (ip < mfLimit) {
                val sequence = readIntLe(src, ip)
                val h = hash(sequence)
                var ref = table[h]
                table[h] = ip
                if (ref >= 0 && ip - ref <= MAX_DISTANCE && readIntLe(src, ref) == sequence) {
                    searches = 0
                    var start = ip
                    while (start > anchor && ref > offset && src[start - 1] == src[ref - 1]) {
                        start--
                        ref--
                    }
                    var matchLength = MIN_MATCH + (ip - start)
                    while (start + matchLength < matchLimit && src[ref + matchLength] == src[start + matchLength]) {
                        matchLength++
                    }
                    op = writeSequence(src, anchor, start - anchor, start - ref, matchLength, dst, op)
                    ip = start + matchLength
                    anchor = ip
                    if (ip - 2 >= offset && ip - 2 < mfLimit) table[hash(readIntLe(src, ip - 2))] = ip - 2
                } else {
                    ip += 1 + (searches++ ushr 6)
                }
            }
        }
        return writeLastLiterals(src, anchor, end - anchor, dst, op)
    }

    private fun hash(sequence: Int): Int = (sequence * -1640531535) ushr (32 - HASH_LOG)

    private fun readIntLe(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or
            ((b[p + 2].toInt() and 0xFF) shl 16) or ((b[p + 3].toInt() and 0xFF) shl 24)

    private fun writeLength(value: Int, dst: ByteArray, start: Int): Int {
        var op = start
        var rest = value
        while (rest >= 255) {
            dst[op++] = 255.toByte()
            rest -= 255
        }
        dst[op++] = rest.toByte()
        return op
    }

    private fun writeSequence(src: ByteArray, literalStart: Int, literalLength: Int, distance: Int, matchLength: Int, dst: ByteArray, start: Int): Int {
        var op = start
        val tokenAt = op++
        val litToken = if (literalLength >= 15) 15 else literalLength
        val matchRest = matchLength - MIN_MATCH
        val matchToken = if (matchRest >= 15) 15 else matchRest
        dst[tokenAt] = ((litToken shl 4) or matchToken).toByte()
        if (literalLength >= 15) op = writeLength(literalLength - 15, dst, op)
        System.arraycopy(src, literalStart, dst, op, literalLength)
        op += literalLength
        dst[op++] = distance.toByte()
        dst[op++] = (distance ushr 8).toByte()
        if (matchRest >= 15) op = writeLength(matchRest - 15, dst, op)
        return op
    }

    private fun writeLastLiterals(src: ByteArray, literalStart: Int, literalLength: Int, dst: ByteArray, start: Int): Int {
        var op = start
        val litToken = if (literalLength >= 15) 15 else literalLength
        dst[op++] = (litToken shl 4).toByte()
        if (literalLength >= 15) op = writeLength(literalLength - 15, dst, op)
        System.arraycopy(src, literalStart, dst, op, literalLength)
        op += literalLength
        return op
    }
}
