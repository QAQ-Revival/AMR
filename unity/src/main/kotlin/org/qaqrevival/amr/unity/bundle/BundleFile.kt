package org.qaqrevival.amr.unity.bundle

import org.qaqrevival.amr.unity.compress.Codecs
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.compress.Lz4
import org.qaqrevival.amr.unity.compress.Lzma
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
        val directory = ArrayList<Triple<Long, Long, BundleNode>>()
        var cursor = 0L
        for (node in nodes) {
            directory += Triple(cursor, node.data.size.toLong(), node)
            cursor += node.data.size
        }

        // Blocks are cut straight from the nodes, one block's worth at a time: joining the nodes
        // first would hold a large bundle (a voice mod runs to a hundred megabytes) twice.
        data class Block(val uncompressed: Int, val payload: ByteArray, val flags: Int)
        val blocks = ArrayList<Block>()
        val buffer = ByteArray(blockSize)
        var filled = 0
        fun flush() {
            if (filled == 0) return
            val packed = if (compression == CompressionType.NONE) null else Lz4.compress(buffer, 0, filled)
            blocks += if (packed != null && packed.size < filled) Block(filled, packed, compression) else Block(filled, buffer.copyOf(filled), 0)
            filled = 0
        }
        for (node in nodes) {
            var at = 0
            while (at < node.data.size) {
                val count = minOf(blockSize - filled, node.data.size - at)
                System.arraycopy(node.data, at, buffer, filled, count)
                filled += count
                at += count
                if (filled == blockSize) flush()
            }
        }
        flush()
        if (blocks.isEmpty()) blocks += Block(0, ByteArray(0), 0)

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

        val head = ByteWriter(128 + infoPacked.size, bigEndian = true)
        head.cstring(SIGNATURE)
        head.i32(formatVersion)
        head.cstring(playerVersion)
        head.cstring(engineVersion)
        val sizeAt = head.size
        head.i64(0)
        head.u32(infoPacked.size.toLong())
        head.u32(infoRaw.size.toLong())
        head.i32(headerFlags)
        if (formatVersion >= 7) head.align(16)
        head.bytes(infoPacked)
        if (padAtStart) head.align(16)
        // The output is allocated once at its final size.
        val size = head.size.toLong() + blocks.sumOf { it.payload.size.toLong() }
        if (size > Int.MAX_VALUE - 64) throw UnityFormatException("Bundle too large")
        head.patchI64(sizeAt, size)
        val out = ByteArray(size.toInt())
        val prefix = head.toByteArray()
        System.arraycopy(prefix, 0, out, 0, prefix.size)
        var at = prefix.size
        for (block in blocks) {
            System.arraycopy(block.payload, 0, out, at, block.payload.size)
            at += block.payload.size
        }
        return out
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

        /**
         * Where the archive ends inside [bytes]: at the size its header declares. Files met in the
         * wild carry more after that (a mod saved over a longer file), and an archive that keeps
         * its directory "at the end" keeps it at the declared end, where Unity looks for it.
         */
        private fun endOf(bytes: ByteArray, declared: Long): Int = if (declared in 1..bytes.size.toLong()) declared.toInt() else bytes.size

        /** Reads only the directory (node names), without decompressing data blocks. */
        fun readNodeNames(bytes: ByteArray): List<String> {
            val reader = ByteReader(bytes, bigEndian = true)
            if (reader.cstring(16) != SIGNATURE) throw UnityFormatException("Not a UnityFS bundle")
            val format = reader.i32()
            reader.cstring(64)
            reader.cstring(64)
            val declared = reader.i64()
            val infoCompressedSize = reader.i32()
            val infoSize = reader.i32()
            val flags = reader.i32()
            if (format >= 7) reader.align(16)
            val infoOffset = if (flags and FLAG_INFO_AT_END != 0) endOf(bytes, declared) - infoCompressedSize else reader.position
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

        /**
         * @param skip nodes to leave empty, by path and flags: a check that only needs the
         *   serialized files of a large bundle does not have to unpack its resources.
         */
        fun read(bytes: ByteArray, skip: ((path: String, flags: Int) -> Boolean)? = null): BundleFile {
            val reader = ByteReader(bytes, bigEndian = true)
            val signature = reader.cstring(16)
            if (signature != SIGNATURE) throw UnityFormatException("Not a UnityFS bundle ($signature)")
            val format = reader.i32()
            val player = reader.cstring(64)
            val engine = reader.cstring(64)
            val declared = reader.i64()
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
                infoOffset = endOf(bytes, declared) - infoCompressedSize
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
            val nodes = entries.map { entry ->
                if (entry.offset < 0 || entry.size < 0 || entry.offset > total - entry.size) {
                    throw UnityFormatException("Node ${entry.path} outside data")
                }
                BundleNode(entry.path, entry.flags, if (skip?.invoke(entry.path, entry.flags) == true) ByteArray(0) else ByteArray(entry.size.toInt()))
            }.toMutableList()
            // Every block goes straight into the nodes it belongs to; the data is never held as one stream beside them.
            var out = 0L
            for (i in 0 until blockCount) {
                val packed = compressedSizes[i]
                val size = uncompressedSizes[i]
                if (packed < 0 || size < 0 || packed > reader.remaining) throw UnityFormatException("Truncated block $i")
                val end = out + size
                val wanted = entries.indices.filter { nodes[it].data.isNotEmpty() && entries[it].offset < end && entries[it].offset + entries[it].size > out }
                if (wanted.isNotEmpty()) {
                    val type = blockFlags[i] and 0x3F
                    fun copyRange(block: ByteArray, start: Int, position: Long, count: Int) {
                        for (k in wanted) {
                            val from = maxOf(entries[k].offset, position)
                            val to = minOf(entries[k].offset + entries[k].size, position + count)
                            if (from < to) System.arraycopy(block, start + (from - position).toInt(), nodes[k].data,
                                (from - entries[k].offset).toInt(), (to - from).toInt())
                        }
                    }
                    when (type) {
                        CompressionType.NONE -> {
                            if (packed != size) throw UnityFormatException("Stored block size mismatch")
                            copyRange(bytes, reader.position, out, size)
                        }
                        CompressionType.LZMA -> {
                            // Legacy bundles may put every node in a single large block.
                            val scratch = ByteArray(minOf(size, DEFAULT_BLOCK_SIZE))
                            Lzma.readBlock(bytes, reader.position, packed, size) { stream ->
                                var at = 0
                                while (at < size) {
                                    val count = minOf(scratch.size, size - at)
                                    stream.readFully(scratch, 0, count)
                                    copyRange(scratch, 0, out + at, count)
                                    at += count
                                }
                            }
                        }
                        else -> copyRange(Codecs.decompress(type, bytes, reader.position, packed, size), 0, out, size)
                    }
                }
                reader.skip(packed)
                out = end
            }
            val dataCompression = if (blockCount > 0) blockFlags[0] and 0x3F else CompressionType.NONE
            return BundleFile(format, player, engine, flags, nodes, dataCompression)
        }
    }
}
