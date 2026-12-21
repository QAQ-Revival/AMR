package org.qaqrevival.amr.unity.io

/** Thrown when a Unity file does not have the structure the reader expects. */
class UnityFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Cursor over a byte array with switchable endianness. */
class ByteReader(
    val buffer: ByteArray,
    var position: Int = 0,
    val limit: Int = buffer.size,
    var bigEndian: Boolean = true,
) {
    val remaining: Int get() = limit - position

    private fun need(count: Int) {
        if (count < 0 || position + count > limit) {
            throw UnityFormatException("Unexpected end of data at $position (+$count of $limit)")
        }
    }

    fun u8(): Int {
        need(1)
        return buffer[position++].toInt() and 0xFF
    }

    fun i8(): Int {
        need(1)
        return buffer[position++].toInt()
    }

    fun bool(): Boolean = u8() != 0

    fun u16(): Int {
        need(2)
        val a = buffer[position].toInt() and 0xFF
        val b = buffer[position + 1].toInt() and 0xFF
        position += 2
        return if (bigEndian) (a shl 8) or b else (b shl 8) or a
    }

    fun i16(): Int = u16().toShort().toInt()

    fun i32(): Int {
        need(4)
        val p = position
        position += 4
        return if (bigEndian) {
            ((buffer[p].toInt() and 0xFF) shl 24) or ((buffer[p + 1].toInt() and 0xFF) shl 16) or
                ((buffer[p + 2].toInt() and 0xFF) shl 8) or (buffer[p + 3].toInt() and 0xFF)
        } else {
            ((buffer[p + 3].toInt() and 0xFF) shl 24) or ((buffer[p + 2].toInt() and 0xFF) shl 16) or
                ((buffer[p + 1].toInt() and 0xFF) shl 8) or (buffer[p].toInt() and 0xFF)
        }
    }

    fun u32(): Long = i32().toLong() and 0xFFFFFFFFL

    fun i64(): Long {
        val first = i32().toLong() and 0xFFFFFFFFL
        val second = i32().toLong() and 0xFFFFFFFFL
        return if (bigEndian) (first shl 32) or second else (second shl 32) or first
    }

    fun f32(): Float = Float.fromBits(i32())

    fun f64(): Double = Double.fromBits(i64())

    fun bytes(count: Int): ByteArray {
        need(count)
        val out = buffer.copyOfRange(position, position + count)
        position += count
        return out
    }

    fun skip(count: Int) {
        need(count)
        position += count
    }

    /** Zero-terminated UTF-8 string. */
    fun cstring(maxLength: Int = 32768): String {
        val start = position
        var end = start
        while (end < limit && buffer[end] != 0.toByte()) {
            end++
            if (end - start > maxLength) throw UnityFormatException("String too long at $start")
        }
        if (end >= limit) throw UnityFormatException("Unterminated string at $start")
        position = end + 1
        return String(buffer, start, end - start, Charsets.UTF_8)
    }

    /** Length-prefixed (int32) UTF-8 string without alignment. */
    fun lengthString(): String {
        val length = i32()
        if (length < 0 || length > remaining) throw UnityFormatException("Bad string length $length at $position")
        val text = String(buffer, position, length, Charsets.UTF_8)
        position += length
        return text
    }

    /** Aligns relative to [origin]. */
    fun align(alignment: Int, origin: Int = 0) {
        val offset = (position - origin) % alignment
        if (offset != 0) {
            val pad = alignment - offset
            position = minOf(limit, position + pad)
        }
    }
}

/** Growable output buffer with switchable endianness. */
class ByteWriter(initialCapacity: Int = 4096, var bigEndian: Boolean = true) {
    private var data = ByteArray(maxOf(16, initialCapacity))
    var size: Int = 0
        private set

    private fun ensure(extra: Int) {
        val needed = size + extra
        if (needed > data.size) {
            var next = data.size.toLong() * 2
            while (next < needed) next *= 2
            if (next > Int.MAX_VALUE - 16) next = (Int.MAX_VALUE - 16).toLong()
            if (next < needed) throw UnityFormatException("Output too large")
            data = data.copyOf(next.toInt())
        }
    }

    fun u8(value: Int) {
        ensure(1)
        data[size++] = value.toByte()
    }

    fun bool(value: Boolean) = u8(if (value) 1 else 0)

    fun u16(value: Int) {
        ensure(2)
        if (bigEndian) {
            data[size] = (value ushr 8).toByte(); data[size + 1] = value.toByte()
        } else {
            data[size] = value.toByte(); data[size + 1] = (value ushr 8).toByte()
        }
        size += 2
    }

    fun i32(value: Int) {
        ensure(4)
        if (bigEndian) {
            data[size] = (value ushr 24).toByte(); data[size + 1] = (value ushr 16).toByte()
            data[size + 2] = (value ushr 8).toByte(); data[size + 3] = value.toByte()
        } else {
            data[size] = value.toByte(); data[size + 1] = (value ushr 8).toByte()
            data[size + 2] = (value ushr 16).toByte(); data[size + 3] = (value ushr 24).toByte()
        }
        size += 4
    }

    fun u32(value: Long) = i32(value.toInt())

    fun i64(value: Long) {
        if (bigEndian) {
            i32((value ushr 32).toInt()); i32(value.toInt())
        } else {
            i32(value.toInt()); i32((value ushr 32).toInt())
        }
    }

    fun f32(value: Float) = i32(value.toRawBits())

    fun f64(value: Double) = i64(value.toRawBits())

    fun bytes(value: ByteArray, offset: Int = 0, length: Int = value.size - offset) {
        ensure(length)
        System.arraycopy(value, offset, data, size, length)
        size += length
    }

    fun zeros(count: Int) {
        ensure(count)
        java.util.Arrays.fill(data, size, size + count, 0)
        size += count
    }

    fun cstring(value: String) {
        bytes(value.toByteArray(Charsets.UTF_8))
        u8(0)
    }

    fun lengthString(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        i32(encoded.size)
        bytes(encoded)
    }

    fun align(alignment: Int, origin: Int = 0) {
        val offset = (size - origin) % alignment
        if (offset != 0) zeros(alignment - offset)
    }

    /** Overwrites four bytes at [at] using the current endianness. */
    fun patchI32(at: Int, value: Int) {
        val saved = size
        size = at
        i32(value)
        size = saved
    }

    fun patchI64(at: Int, value: Long) {
        val saved = size
        size = at
        i64(value)
        size = saved
    }

    fun toByteArray(): ByteArray = data.copyOf(size)

    /** Transfer a finished, exactly sized buffer without another whole-file copy. */
    internal fun finish(): ByteArray {
        val result = if (size == data.size) data else toByteArray()
        data = ByteArray(16)
        size = 0
        return result
    }
}
