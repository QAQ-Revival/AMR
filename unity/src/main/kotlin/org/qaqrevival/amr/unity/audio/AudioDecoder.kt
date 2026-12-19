package org.qaqrevival.amr.unity.audio

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Turns Unity audio into files a player can open: FMOD Vorbis into Ogg Vorbis, PCM into WAV,
 * MPEG as it is. FMOD leaves out the Vorbis setup header and names it by CRC; the headers come
 * from a table (`vorbis_setups.bin`, from python-fsb5, MIT).
 */
class AudioDecoder(setupTable: () -> InputStream?) {
    private val setups: Map<Int, ByteArray> by lazy {
        val input = setupTable() ?: return@lazy emptyMap()
        DataInputStream(GZIPInputStream(input).buffered()).use { data ->
            val magic = ByteArray(4)
            data.readFully(magic)
            require(String(magic, Charsets.US_ASCII) == "VSH1") { "Bad setup table" }
            val count = Integer.reverseBytes(data.readInt())
            buildMap(count) {
                repeat(count) {
                    val crc = Integer.reverseBytes(data.readInt())
                    val length = Integer.reverseBytes(data.readInt())
                    val header = ByteArray(length)
                    data.readFully(header)
                    put(crc, header)
                }
            }
        }
    }

    class Decoded(val bytes: ByteArray, val extension: String, val mime: String)

    /** Decodes the first sound of [clip] (an AudioClip's data); null when its codec is not handled. */
    fun decode(clip: ByteArray): Decoded? {
        if (!Fsb5.isFsb5(clip)) return sniff(clip)
        val bank = Fsb5.read(clip)
        val sample = bank.samples.firstOrNull() ?: return null
        return when (bank.mode) {
            Fsb5.MODE_VORBIS -> {
                val setup = sample.vorbisCrc?.let { setups[it] } ?: return null
                Decoded(VorbisOgg.rebuild(sample, setup), "ogg", "audio/ogg")
            }
            Fsb5.MODE_PCM16 -> Decoded(wav(sample, 16), "wav", "audio/wav")
            Fsb5.MODE_PCM8 -> Decoded(wav(sample, 8), "wav", "audio/wav")
            Fsb5.MODE_MPEG -> Decoded(sample.data, "mp3", "audio/mpeg")
            else -> null
        }
    }

    /** Clips some tools write as plain files. */
    private fun sniff(data: ByteArray): Decoded? {
        fun starts(text: String) = data.size >= text.length && String(data, 0, text.length, Charsets.ISO_8859_1) == text
        return when {
            starts("OggS") -> Decoded(data, "ogg", "audio/ogg")
            starts("RIFF") -> Decoded(data, "wav", "audio/wav")
            starts("ID3") || (data.size > 1 && data[0] == 0xFF.toByte() && (data[1].toInt() and 0xE0) == 0xE0) -> Decoded(data, "mp3", "audio/mpeg")
            else -> null
        }
    }

    private fun wav(sample: Fsb5Sample, bits: Int): ByteArray {
        val out = ByteArrayOutputStream(sample.data.size + 44)
        fun int(v: Int) { out.write(v and 0xFF); out.write((v ushr 8) and 0xFF); out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF) }
        fun short(v: Int) { out.write(v and 0xFF); out.write((v ushr 8) and 0xFF) }
        val blockAlign = sample.channels * bits / 8
        out.write("RIFF".toByteArray())
        int(36 + sample.data.size)
        out.write("WAVEfmt ".toByteArray())
        int(16)
        short(1)
        short(sample.channels)
        int(sample.frequency)
        int(sample.frequency * blockAlign)
        short(blockAlign)
        short(bits)
        out.write("data".toByteArray())
        int(sample.data.size)
        out.write(sample.data)
        return out.toByteArray()
    }
}
