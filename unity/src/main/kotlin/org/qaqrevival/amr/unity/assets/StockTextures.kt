package org.qaqrevival.amr.unity.assets

import java.nio.ByteBuffer
import java.security.MessageDigest
import org.qaqrevival.amr.unity.ark.LogicalPath

/** A sorted table of truncated SHA-256s, no texture data. A different mip, resolution,
 * path, format or object identity invalidates the match. Loaded on first comparison. */
class StockTextures(private val data: ByteArray) {
    fun contains(bundle: String, texture: TextureData) = find(digest(bundle, texture))

    /** A known PC encoding with a changed payload is positive evidence of an edit,
     * even when that edit falls below the cross-codec visual noise threshold. */
    fun covers(bundle: String, texture: TextureData) = find(identity(bundle, texture))

    private fun find(key: ByteArray): Boolean {
        var lo = 0
        var hi = data.size / RECORD_SIZE
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            val order = compare(key, data, mid * RECORD_SIZE)
            if (order == 0) return true
            if (order < 0) hi = mid else lo = mid + 1
        }
        return false
    }

    companion object {
        private const val RECORD_SIZE = 24

        internal fun compare(key: ByteArray, data: ByteArray, offset: Int = 0): Int {
            for (i in key.indices) {
                val diff = key[i].toInt() - data[offset + i].toInt()
                if (diff != 0) return diff
            }
            return 0
        }

        private fun identity(bundle: String, texture: TextureData): ByteArray {
            val hash = MessageDigest.getInstance("SHA-256")
            hash.update(LogicalPath.of(bundle).lowercase().toByteArray())
            hash.update(0)
            hash.update(texture.name.toByteArray())
            hash.update(ByteBuffer.allocate(20).putLong(texture.pathId).putInt(texture.format)
                .putInt(texture.width).putInt(texture.height).array())
            return hash.digest().copyOf(8)
        }

        internal fun digest(bundle: String, texture: TextureData): ByteArray {
            val hash = MessageDigest.getInstance("SHA-256")
            val region = texture.region
            hash.update(region.bytes, region.offset, region.size)
            return identity(bundle, texture) + hash.digest().copyOf(16)
        }
    }
}
