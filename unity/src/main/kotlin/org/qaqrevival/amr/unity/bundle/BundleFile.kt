package org.qaqrevival.amr.unity.bundle

import org.qaqrevival.amr.unity.compress.Codecs
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.compress.Lz4
import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.io.ByteWriter
import org.qaqrevival.amr.unity.io.UnityFormatException

/** One file stored inside a UnityFS archive (a SerializedFile, `.resS` or `.resource`). */
class BundleNode(
    var path: String,
    var flags: Int,
    var data: ByteArray,
) {
    /** Flag 4 marks SerializedFiles. */
    val isSerializedFile: Boolean get() = flags and 4 != 0

    override fun toString(): String = "BundleNode($path, flags=$flags, ${data.size} bytes)"
}

/** UnityFS AssetBundle archive. Everything is kept in memory. */
class BundleFile(
    val formatVersion: Int,
    val playerVersion: String,
    val engineVersion: String,
    /** Header flags of the source archive. */
    val flags: Int,
    val nodes: MutableList<BundleNode>,
    /** Compression the source used for its data blocks (first block). */
    val dataCompression: Int,
) {
    fun node(path: String): BundleNode? = nodes.firstOrNull { it.path == path }

    val serializedNodes: List<BundleNode> get() = nodes.filter { it.isSerializedFile }

    /** True when the engine version uses the 2020.3.34+/2021.3.2+/2022.1.1+ flag layout. */
    val usesNewFlags: Boolean get() = isNewFlagLayout(engineVersion)

    fun write(compression: Int = CompressionType.LZ4, blockSize: Int = DEFAULT_BLOCK_SIZE): ByteArray {
        require(compression == CompressionType.NONE || compression == CompressionType.LZ4 || compression == CompressionType.LZ4HC) {
            "Only uncompressed or LZ4 output is supported"
        }
        val total = nodes.sumOf { it.data.size.toLong() }
        if (total > Int.MAX_VALUE - 64) throw UnityFormatException("Bundle too large")
        val stream = ByteArray(total.toInt())
        var cursor = 0
        val directory = ArrayList<Triple<Long, Long, BundleNode>>()
        for (node in nodes) {
            System.arraycopy(node.data, 0, stream, cursor, node.data.size)
            directory += Triple(cursor.toLong(), node.data.size.toLong(), node)
            cursor += node.data.size
        }

        data class Block(val uncompressed: Int, val payload: ByteArray, val flags: Int)
        val blocks = ArrayList<Block>()
        var offset = 0
        while (offset < stream.size || blocks.isEmpty()) {
            val length = minOf(blockSize, stream.size - offset)
            if (compression == CompressionType.NONE || length == 0) {
                blocks += Block(length, stream.copyOfRange(offset, offset + length), 0)
            } else {
                val packed = Lz4.compress(stream, offset, length)
                blocks += if (packed.size < length) {
                    Block(length, packed, compression)
                } else {
                    Block(length, stream.copyOfRange(offset, offset + length), 0)
                }
            }
            offset += length
            if (length == 0) break
        }

        val info = ByteWriter(256 + nodes.size * 64, bigEndian = true)
        info.zeros(16)
        info.i32(blocks.size)
        for (block in blocks) {
            info.u32(block.uncompressed.toLong())
            info.u32(block.payload.size.toLong())
            info.u16(block.flags)
        }
        info.i32(directory.size)
        for ((nodeOffset, nodeSize, node) in directory) {
            info.i64(nodeOffset)
            info.i64(nodeSize)
            info.i32(node.flags)
            info.cstring(node.path)
        }
        val infoRaw = info.toByteArray()
        val infoCompression = if (compression == CompressionType.NONE) CompressionType.NONE else CompressionType.LZ4
        val infoPacked = if (infoCompression == CompressionType.NONE) infoRaw else Lz4.compress(infoRaw)

        val newFlags = isNewFlagLayout(engineVersion)
        val padAtStart = newFlags && (flags and FLAG_PADDING_AT_START) != 0
        var headerFlags = infoCompression or FLAG_COMBINED
        if (padAtStart) headerFlags = headerFlags or FLAG_PADDING_AT_START

        val out = ByteWriter(64 + infoPacked.size + blocks.sumOf { it.payload.size } + 32, bigEndian = true)
        out.cstring(SIGNATURE)
        out.i32(formatVersion)
        out.cstring(playerVersion)
        out.cstring(engineVersion)
        val sizeAt = out.size
        out.i64(0)
        out.u32(infoPacked.size.toLong())
        out.u32(infoRaw.size.toLong())
        out.i32(headerFlags)
        if (formatVersion >= 7) out.align(16)
        out.bytes(infoPacked)
        if (padAtStart) out.align(16)
        for (block in blocks) out.bytes(block.payload)
        out.patchI64(sizeAt, out.size.toLong())
        return out.toByteArray()
    }

    companion object {
        const val SIGNATURE = "UnityFS"
        const val DEFAULT_BLOCK_SIZE = 0x20000
        const val FLAG_COMBINED = 0x40
        const val FLAG_INFO_AT_END = 0x80
        const val FLAG_PADDING_AT_START = 0x200

        fun isUnityFs(head: ByteArray): Boolean =
            head.size >= 8 && String(head, 0, 7, Charsets.US_ASCII) == SIGNATURE && head[7] == 0.toByte()

        /** Unity changed the meaning of 0x200 in 2020.3.34, 2021.3.2 and 2022.1.1. */
        fun isNewFlagLayout(engineVersion: String): Boolean {
            val match = Regex("""^(\d+)\.(\d+)\.(\d+)""").find(engineVersion) ?: return false
            val (major, minor, patch) = match.destructured.toList().map { it.toInt() }
            return when {
                major < 2020 -> false
                major == 2020 -> minor > 3 || (minor == 3 && patch >= 34)
                major == 2021 -> minor > 3 || (minor == 3 && patch >= 2)
                major == 2022 -> minor > 1 || (minor == 1 && patch >= 1)
                else -> true
            }
        }

        /** Reads only the directory (node names), without decompressing data blocks. */
        fun readNodeNames(bytes: ByteArray): List<String> {
            val reader = ByteReader(bytes, bigEndian = true)
            if (reader.cstring(16) != SIGNATURE) throw UnityFormatException("Not a UnityFS bundle")
            val format = reader.i32()
            reader.cstring(64)
            reader.cstring(64)
            reader.i64()
            val infoCompressedSize = reader.i32()
            val infoSize = reader.i32()
            val flags = reader.i32()
            if (format >= 7) reader.align(16)
            val infoOffset = if (flags and FLAG_INFO_AT_END != 0) bytes.size - infoCompressedSize else reader.position
            val info = Codecs.decompress(flags and 0x3F, bytes, infoOffset, infoCompressedSize, infoSize)
            val infoReader = ByteReader(info, bigEndian = true)
            infoReader.skip(16)
            val blockCount = infoReader.i32()
            infoReader.skip(blockCount * 10)
            val nodeCount = infoReader.i32()
            return List(nodeCount) {
                infoReader.skip(20)
                infoReader.cstring()
            }
        }

        fun read(bytes: ByteArray): BundleFile {
            val reader = ByteReader(bytes, bigEndian = true)
            val signature = reader.cstring(16)
            if (signature != SIGNATURE) throw UnityFormatException("Not a UnityFS bundle ($signature)")
            val format = reader.i32()
            val player = reader.cstring(64)
            val engine = reader.cstring(64)
            reader.i64() // declared size
            val infoCompressedSize = reader.i32()
            val infoSize = reader.i32()
            val flags = reader.i32()
            if (format >= 7) reader.align(16)
            val newFlags = isNewFlagLayout(engine)
            // UnityCN-encrypted archives: 0x1400 in the new layout, 0x200 in the old one.
            val encrypted = if (newFlags) flags and 0x1400 != 0 else flags and FLAG_PADDING_AT_START != 0
            if (encrypted) throw UnityFormatException("Encrypted bundles are not supported")
            val infoBytes: ByteArray
            val infoOffset: Int
            if (flags and FLAG_INFO_AT_END != 0) {
                infoOffset = bytes.size - infoCompressedSize
                infoBytes = bytes
            } else {
                infoOffset = reader.position
                infoBytes = bytes
                reader.skip(infoCompressedSize)
            }
            val info = Codecs.decompress(flags and 0x3F, infoBytes, infoOffset, infoCompressedSize, infoSize)
            val infoReader = ByteReader(info, bigEndian = true)
            infoReader.skip(16)
            val blockCount = infoReader.i32()
            if (blockCount < 0 || blockCount > 1_000_000) throw UnityFormatException("Bad block count $blockCount")
            val uncompressedSizes = IntArray(blockCount)
            val compressedSizes = IntArray(blockCount)
            val blockFlags = IntArray(blockCount)
            for (i in 0 until blockCount) {
                uncompressedSizes[i] = infoReader.i32()
                compressedSizes[i] = infoReader.i32()
                blockFlags[i] = infoReader.u16()
            }
            val nodeCount = infoReader.i32()
            if (nodeCount < 0 || nodeCount > 100_000) throw UnityFormatException("Bad node count $nodeCount")
            data class Entry(val offset: Long, val size: Long, val flags: Int, val path: String)
            val entries = List(nodeCount) {
                Entry(infoReader.i64(), infoReader.i64(), infoReader.i32(), infoReader.cstring())
            }
            if (newFlags && (flags and FLAG_PADDING_AT_START) != 0) reader.align(16)

            val total = uncompressedSizes.sumOf { it.toLong() and 0xFFFFFFFFL }
            if (total > Int.MAX_VALUE - 64) throw UnityFormatException("Bundle data too large ($total)")
            val stream = ByteArray(total.toInt())
            var out = 0
            for (i in 0 until blockCount) {
                val packed = compressedSizes[i]
                val size = uncompressedSizes[i]
                if (packed < 0 || reader.position + packed > bytes.size) throw UnityFormatException("Truncated block $i")
                val type = blockFlags[i] and 0x3F
                if (type == CompressionType.NONE) {
                    System.arraycopy(bytes, reader.position, stream, out, size)
                } else {
                    val block = Codecs.decompress(type, bytes, reader.position, packed, size)
                    System.arraycopy(block, 0, stream, out, size)
                }
                reader.skip(packed)
                out += size
            }
            val nodes = entries.map { entry ->
                if (entry.offset < 0 || entry.size < 0 || entry.offset + entry.size > stream.size) {
                    throw UnityFormatException("Node ${entry.path} outside data")
                }
                BundleNode(entry.path, entry.flags, stream.copyOfRange(entry.offset.toInt(), (entry.offset + entry.size).toInt()))
            }.toMutableList()
            val dataCompression = if (blockCount > 0) blockFlags[0] and 0x3F else CompressionType.NONE
            return BundleFile(format, player, engine, flags, nodes, dataCompression)
        }
    }
}
