package org.qaqrevival.amr.unity.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A sound of an FMOD sample bank. */
class Fsb5Sample(
    val name: String?,
    val frequency: Int,
    val channels: Int,
    val sampleCount: Long,
    val data: ByteArray,
    /** CRC32 of the Vorbis setup header the encoder used; null for other codecs. */
    val vorbisCrc: Int?,
)

/** FMOD sample bank, version 5: what Unity stores AudioClips in. */
class Fsb5(val mode: Int, val samples: List<Fsb5Sample>) {
    companion object {
        const val MODE_PCM8 = 1
        const val MODE_PCM16 = 2
        const val MODE_PCM32 = 4
        const val MODE_PCMFLOAT = 5
        const val MODE_MPEG = 11
        const val MODE_VORBIS = 15

        private val FREQUENCIES = intArrayOf(0, 8000, 11000, 11025, 16000, 22050, 24000, 32000, 44100, 48000)

        fun isFsb5(bytes: ByteArray): Boolean =
            bytes.size >= 4 && bytes[0] == 'F'.code.toByte() && bytes[1] == 'S'.code.toByte() && bytes[2] == 'B'.code.toByte() && bytes[3] == '5'.code.toByte()

        fun read(bytes: ByteArray): Fsb5 {
            require(isFsb5(bytes)) { "Not an FSB5 bank" }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val version = buf.getInt(4)
            val count = buf.getInt(8)
            val headersSize = buf.getInt(12)
            val nameTableSize = buf.getInt(16)
            val dataSize = buf.getInt(20)
            val mode = buf.getInt(24)
            val headerSize = if (version == 0) 64 else 60
            buf.position(headerSize)

            class Header(val frequency: Int, val channels: Int, val offset: Int, val samples: Long, val crc: Int?)
            val headers = ArrayList<Header>(count)
            repeat(count) {
                val raw = buf.long
                var next = (raw and 1L) != 0L
                var frequency = FREQUENCIES.getOrElse(((raw ushr 1) and 0xF).toInt()) { 44100 }
                var channels = ((raw ushr 5) and 1L).toInt() + 1
                val offset = (((raw ushr 6) and 0xFFFFFFFL) * 16).toInt()
                val samples = (raw ushr 34) and 0x3FFFFFFFL
                var crc: Int? = null
                while (next) {
                    val chunk = buf.int
                    next = (chunk and 1) != 0
                    val size = (chunk ushr 1) and 0xFFFFFF
                    val type = (chunk ushr 25) and 0x7F
                    val start = buf.position()
                    when (type) {
                        1 -> channels = buf.get().toInt() and 0xFF
                        2 -> frequency = buf.int
                        11 -> crc = buf.int
                    }
                    buf.position(start + size)
                }
                headers += Header(frequency, channels, offset, samples, crc)
            }

            val names = arrayOfNulls<String>(count)
            val nameStart = headerSize + headersSize
            if (nameTableSize > 0) {
                for (i in 0 until count) {
                    val at = nameStart + buf.getInt(nameStart + i * 4)
                    var end = at
                    while (end < bytes.size && bytes[end] != 0.toByte()) end++
                    names[i] = String(bytes, at, end - at, Charsets.UTF_8)
                }
            }

            val dataStart = nameStart + nameTableSize
            val samples = headers.mapIndexed { i, h ->
                val end = if (i < count - 1) headers[i + 1].offset else dataSize
                val from = (dataStart + h.offset).coerceAtMost(bytes.size)
                val to = (dataStart + end).coerceIn(from, bytes.size)
                Fsb5Sample(names[i], h.frequency, h.channels, h.samples, bytes.copyOfRange(from, to), h.crc)
            }
            return Fsb5(mode, samples)
        }
    }
}
