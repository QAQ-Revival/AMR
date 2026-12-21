package org.qaqrevival.amr.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.qaqrevival.amr.unity.assets.TextureQuality
import org.qaqrevival.amr.unity.merge.LooseArtwork
import org.qaqrevival.amr.core.Hashes
import java.security.MessageDigest
import java.io.File
import java.io.IOException

/** Matches only the complete, composited RGBA pixels for the exact outfit and role. */
internal class PngStock(data: ByteArray) {
    private val keys = (0 until data.size / 16).mapTo(hashSetOf()) {
        Hashes.hex(data.copyOfRange(it * 16, it * 16 + 16))
    }

    fun matches(bundle: String, name: String, pixels: LooseArtwork.Pixels): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val row = ByteArray(pixels.width * 4)
        var i = 0
        repeat(pixels.height) {
            var pos = 0
            repeat(pixels.width) {
                val p = pixels.argb[i++]
                row[pos++] = (p ushr 16).toByte()
                row[pos++] = (p ushr 8).toByte()
                row[pos++] = p.toByte()
                row[pos++] = (p ushr 24).toByte()
            }
            digest.update(row)
        }
        val signature = "${pixels.width}x${pixels.height}:${Hashes.hex(digest.digest())}"
        return Hashes.sha256("$bundle\u0000$name\u0000$signature").take(32) in keys
    }
}

/** A group is confined to one folder (or one multi-select from the same provider). */
internal object LoosePng {
    private val suffix = Regex("""(?i)\.(png|skel|atlas|json)(?:\.(?:bytes|txt))?$""")

    fun key(file: File): String? {
        val match = suffix.find(file.name) ?: return null
        return LooseArtwork.key(file.name.take(match.range.first))
    }

    fun isColor(file: File) = file.extension.equals("png", true) && key(file) != null &&
        !LooseArtwork.isMask(file.nameWithoutExtension)

    fun group(key: String, files: List<File>): LooseArtwork.Input {
        val pngs = files.filter { it.extension.equals("png", true) }
        val color = pngs.singleOrNull(::isColor) ?: throw IOException("Missing or duplicate colour PNG: $key")
        val alpha = pngs.filter { it != color }
        val direct = alpha.filterNot { LooseArtwork.indirect(it.nameWithoutExtension) }
        val masks = direct.ifEmpty { alpha }
        if (masks.size > 1) throw IOException("Ambiguous alpha PNG: $key")
        val mask = masks.singleOrNull()
        fun sidecar(vararg extensions: String): (() -> ByteArray)? {
            val matches = files.filter { suffix.find(it.name)?.groupValues?.get(1)?.lowercase() in extensions }
            if (matches.size > 1) throw IOException("Ambiguous Spine data: $key")
            val file = matches.singleOrNull() ?: return null
            return {
                if (file.length() > 16L * 1024 * 1024) throw IOException("Spine data too large: ${file.name}")
                file.readBytes()
            }
        }
        return LooseArtwork.Input(key, { decode(color) }, mask?.let { { decode(it) } },
            inferred = mask != null && direct.isEmpty(), skeleton = sidecar("skel", "json"), atlas = sidecar("atlas"))
    }

    private fun decode(file: File): LooseArtwork.Pixels {
        val path = file.absolutePath
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (bounds.outMimeType != "image/png" || width !in 1..8192 || height !in 1..8192 ||
            width.toLong() * height > TextureQuality.MAX_PIXELS) throw IOException("Unsupported PNG: ${file.name}")
        val options = BitmapFactory.Options().apply {
            inScaled = false
            inPremultiplied = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeFile(path, options) ?: throw IOException("Invalid PNG: ${file.name}")
        try {
            val data = IntArray(width * height)
            bitmap.getPixels(data, 0, width, 0, 0, width, height)
            return LooseArtwork.Pixels(width, height, data, bitmap.hasAlpha())
        } finally {
            bitmap.recycle()
        }
    }
}
