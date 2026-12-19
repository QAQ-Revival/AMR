package org.qaqrevival.amr.unity.audio

import java.io.ByteArrayOutputStream

/**
 * Rebuilds an Ogg Vorbis stream from FMOD's headerless Vorbis packets: writes the identification
 * and comment headers, adds the setup header, and computes each packet's granule position from
 * the block sizes the setup header's modes give.
 */
object VorbisOgg {
    private const val BLOCK_SHORT = 256
    private const val BLOCK_LONG = 2048

    fun rebuild(sample: Fsb5Sample, setup: ByteArray): ByteArray {
        val modeLong = readModes(setup, sample.channels)
        val modeBits = ilog(modeLong.size - 1)
        val writer = OggWriter(serial = 1)

        writer.packet(identification(sample.channels, sample.frequency), 0, endsPage = true)
        writer.packet(comment(), 0, endsPage = false)
        writer.packet(setup, 0, endsPage = true)

        val data = sample.data
        var pos = 0
        var granule = 0L
        var previous = 0
        fun nextSize(): Int = if (pos + 2 <= data.size) (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8) else 0
        var size = nextSize()
        while (size > 0 && pos + 2 + size <= data.size) {
            val packet = data.copyOfRange(pos + 2, pos + 2 + size)
            pos += 2 + size
            size = nextSize()
            val last = size == 0 || pos + 2 + size > data.size
            val mode = if (modeBits == 0) 0 else ((packet[0].toInt() and 0xFF) ushr 1) and ((1 shl modeBits) - 1)
            val block = if (modeLong.getOrElse(mode) { false }) BLOCK_LONG else BLOCK_SHORT
            granule = if (previous != 0) granule + (block + previous) / 4 else 0
            previous = block
            // The last page carries the true length, which trims the final block.
            val position = if (last && sample.sampleCount in 1 until granule) sample.sampleCount else granule
            writer.packet(packet, position, endsPage = last, endOfStream = last)
        }
        return writer.bytes()
    }

    private fun identification(channels: Int, rate: Int): ByteArray {
        val out = ByteArrayOutputStream(30)
        out.write(1)
        out.write("vorbis".toByteArray())
        writeInt(out, 0)
        out.write(channels)
        writeInt(out, rate)
        writeInt(out, 0)
        writeInt(out, 0)
        writeInt(out, 0)
        out.write(8 or (11 shl 4)) // blocks of 256 and 2048
        out.write(1)
        return out.toByteArray()
    }

    private fun comment(): ByteArray {
        val vendor = "AMR".toByteArray()
        val out = ByteArrayOutputStream()
        out.write(3)
        out.write("vorbis".toByteArray())
        writeInt(out, vendor.size)
        out.write(vendor)
        writeInt(out, 0)
        out.write(1)
        return out.toByteArray()
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v ushr 8) and 0xFF); out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
    }

    internal fun ilog(v: Int): Int {
        var x = v
        var n = 0
        while (x > 0) { n++; x = x ushr 1 }
        return n
    }

    private class Bits(private val data: ByteArray, start: Int) {
        private var byte = start
        private var bit = 0

        fun read(count: Int): Long {
            var result = 0L
            for (i in 0 until count) {
                if (byte >= data.size) throw IllegalStateException("Setup header ended early")
                val b = (data[byte].toInt() ushr bit) and 1
                result = result or (b.toLong() shl i)
                bit++
                if (bit == 8) { bit = 0; byte++ }
            }
            return result
        }

        fun int(count: Int): Int = read(count).toInt()
    }

    private fun lookup1Values(entries: Int, dimensions: Int): Int {
        var r = Math.pow(entries.toDouble(), 1.0 / dimensions).toInt()
        while (Math.pow((r + 1).toDouble(), dimensions.toDouble()) <= entries) r++
        while (r > 0 && Math.pow(r.toDouble(), dimensions.toDouble()) > entries) r--
        return r
    }

    /** Walks the setup header to its mode list; true for modes with long blocks. */
    internal fun readModes(setup: ByteArray, channels: Int): BooleanArray {
        val b = Bits(setup, 7)
        // codebooks
        repeat(b.int(8) + 1) {
            check(b.int(24) == 0x564342) { "Bad codebook sync" }
            val dimensions = b.int(16)
            val entries = b.int(24)
            if (b.int(1) == 0) {
                val sparse = b.int(1) == 1
                repeat(entries) {
                    if (!sparse || b.int(1) == 1) b.read(5)
                }
            } else {
                var current = 0
                b.read(5)
                while (current < entries) current += b.int(ilog(entries - current))
            }
            val lookupType = b.int(4)
            when (lookupType) {
                0 -> Unit
                1, 2 -> {
                    b.read(32)
                    b.read(32)
                    val valueBits = b.int(4) + 1
                    b.read(1)
                    // Type 1 stores a lattice, type 2 one value per entry and dimension.
                    val values = if (lookupType == 1) lookup1Values(entries, dimensions) else entries * dimensions
                    repeat(values) { b.read(valueBits) }
                }
                else -> error("Bad lookup type")
            }
        }
        // time domain transforms
        repeat(b.int(6) + 1) { b.read(16) }
        // floors
        repeat(b.int(6) + 1) {
            when (b.int(16)) {
                0 -> {
                    b.read(8); b.read(16); b.read(16); b.read(6); b.read(8)
                    repeat(b.int(4) + 1) { b.read(8) }
                }
                1 -> {
                    val partitions = b.int(5)
                    val classes = IntArray(partitions) { b.int(4) }
                    val maxClass = classes.maxOrNull() ?: -1
                    val dims = IntArray(maxClass + 1)
                    for (c in 0..maxClass) {
                        dims[c] = b.int(3) + 1
                        val subclasses = b.int(2)
                        if (subclasses != 0) b.read(8)
                        repeat(1 shl subclasses) { b.read(8) }
                    }
                    b.read(2)
                    val rangeBits = b.int(4)
                    for (p in 0 until partitions) repeat(dims[classes[p]]) { b.read(rangeBits) }
                }
                else -> error("Bad floor type")
            }
        }
        // residues
        repeat(b.int(6) + 1) {
            b.read(16)
            b.read(24); b.read(24); b.read(24)
            val classifications = b.int(6) + 1
            b.read(8)
            val cascade = IntArray(classifications) {
                val low = b.int(3)
                val high = if (b.int(1) == 1) b.int(5) else 0
                high * 8 + low
            }
            for (c in cascade) for (j in 0 until 8) if (c and (1 shl j) != 0) b.read(8)
        }
        // mappings
        repeat(b.int(6) + 1) {
            b.read(16)
            val submaps = if (b.int(1) == 1) b.int(4) + 1 else 1
            if (b.int(1) == 1) {
                val bits = ilog(channels - 1)
                repeat(b.int(8) + 1) { b.read(bits); b.read(bits) }
            }
            b.read(2)
            if (submaps > 1) repeat(channels) { b.read(4) }
            repeat(submaps) { b.read(8); b.read(8); b.read(8) }
        }
        // modes
        val count = b.int(6) + 1
        return BooleanArray(count) {
            val long = b.int(1) == 1
            b.read(16); b.read(16); b.read(8)
            long
        }
    }

}

/** Writes Ogg pages; packets longer than a page are split across pages. */
private class OggWriter(private val serial: Int) {
    private val out = ByteArrayOutputStream()
    private var sequence = 0
    private val body = ByteArrayOutputStream()
    private val lacing = ArrayList<Int>()
    private var pageGranule = -1L
    private var first = true
    private var continued = false

    fun packet(packet: ByteArray, granule: Long, endsPage: Boolean, endOfStream: Boolean = false) {
        var offset = 0
        var remaining = packet.size
        while (true) {
            if (lacing.size == 255) flush(false, continuesNext = true)
            val take = minOf(remaining, 255)
            lacing += take
            body.write(packet, offset, take)
            offset += take
            remaining -= take
            if (take < 255) break
            if (remaining == 0) {
                // A packet that is a multiple of 255 ends with a zero lacing value.
                if (lacing.size == 255) flush(false, continuesNext = true)
                lacing += 0
                break
            }
        }
        pageGranule = granule
        if (endsPage || endOfStream || body.size() >= 4096) flush(endOfStream, continuesNext = false)
    }

    private fun flush(endOfStream: Boolean, continuesNext: Boolean) {
        if (lacing.isEmpty()) return
        val header = ByteArrayOutputStream(27 + lacing.size)
        header.write("OggS".toByteArray())
        header.write(0)
        var type = 0
        if (continued) type = type or 1
        if (first) type = type or 2
        if (endOfStream) type = type or 4
        header.write(type)
        val granule = if (continuesNext) -1L else pageGranule
        for (i in 0 until 8) header.write(((granule ushr (8 * i)) and 0xFF).toInt())
        for (v in intArrayOf(serial, sequence++, 0)) for (i in 0 until 4) header.write((v ushr (8 * i)) and 0xFF)
        header.write(lacing.size)
        lacing.forEach { header.write(it) }
        val page = header.toByteArray() + body.toByteArray()
        val crc = crc(page)
        page[22] = (crc and 0xFF).toByte()
        page[23] = ((crc ushr 8) and 0xFF).toByte()
        page[24] = ((crc ushr 16) and 0xFF).toByte()
        page[25] = ((crc ushr 24) and 0xFF).toByte()
        out.write(page)
        body.reset()
        lacing.clear()
        first = false
        continued = continuesNext
    }

    fun bytes(): ByteArray {
        flush(true, continuesNext = false)
        return out.toByteArray()
    }

    companion object {
        private val TABLE = IntArray(256) { i ->
            var r = i shl 24
            repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
            r
        }

        fun crc(data: ByteArray): Int {
            var crc = 0
            for (b in data) crc = (crc shl 8) xor TABLE[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
            return crc
        }
    }
}
