package org.qaqrevival.amr.unity.bundle

import org.qaqrevival.amr.unity.compress.Codecs
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.compress.Lz4
import org.qaqrevival.amr.unity.compress.Lzma
import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.io.ByteWriter
import org.qaqrevival.amr.unity.io.UnityFormatException
import java.io.File
import java.io.RandomAccessFile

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

/** UnityFS archive. Only requested nodes are retained after a read. */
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
        require(blockSize > 0)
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
        data class Block(val uncompressed: Int, val payload: ByteArray, val flags: Int, val offset: Int = 0) {
            val size get() = if (flags == 0) uncompressed else payload.size
        }
        val blocks = ArrayList<Block>()
        val capacity = minOf(blockSize, total.toInt())
        val encoder = if (compression == CompressionType.NONE) null else Lz4.Encoder(capacity)
        val buffer by lazy(LazyThreadSafetyMode.NONE) { ByteArray(capacity) }
        var filled = 0
        fun emit(data: ByteArray, start: Int, size: Int, staged: Boolean = false) {
            val packed = encoder?.compressIfSmaller(data, start, size)
            blocks += when {
                packed != null -> Block(size, packed, compression)
                staged -> Block(size, data.copyOf(size), 0)
                else -> Block(size, data, 0, start)
            }
        }
        for ((index, node) in nodes.withIndex()) {
            var at = 0
            while (at < node.data.size) {
                val count = minOf(blockSize - filled, node.data.size - at)
                // Only a block spanning multiple nodes needs a staging copy.
                if (filled == 0 && (count == blockSize || index == nodes.lastIndex)) {
                    emit(node.data, at, count)
                } else {
                    System.arraycopy(node.data, at, buffer, filled, count)
                    filled += count
                    if (filled == blockSize) {
                        emit(buffer, 0, filled, staged = true)
                        filled = 0
                    }
                }
                at += count
            }
        }
        if (filled != 0) emit(buffer, 0, filled, staged = true)
        if (blocks.isEmpty()) blocks += Block(0, ByteArray(0), 0)

        val info = ByteWriter(256 + nodes.size * 64, bigEndian = true)
        info.zeros(16)
        info.i32(blocks.size)
        for (block in blocks) {
            info.u32(block.uncompressed.toLong())
            info.u32(block.size.toLong())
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
        val infoPacked = when {
            encoder == null -> infoRaw
            infoRaw.size <= capacity -> encoder.compress(infoRaw, 0, infoRaw.size)
            else -> Lz4.compress(infoRaw)
        }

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
        val size = head.size.toLong() + blocks.sumOf { it.size.toLong() }
        if (size > Int.MAX_VALUE - 64) throw UnityFormatException("Bundle too large")
        head.patchI64(sizeAt, size)
        val out = ByteArray(size.toInt())
        val prefix = head.toByteArray()
        System.arraycopy(prefix, 0, out, 0, prefix.size)
        var at = prefix.size
        for (block in blocks) {
            System.arraycopy(block.payload, block.offset, out, at, block.size)
            at += block.size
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
        private fun endOf(size: Int, declared: Long): Int = if (declared in 1..size.toLong()) declared.toInt() else size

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
            val infoOffset = if (flags and FLAG_INFO_AT_END != 0) endOf(bytes.size, declared) - infoCompressedSize else reader.position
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
        fun read(bytes: ByteArray, skip: ((path: String, flags: Int) -> Boolean)? = null): BundleFile =
            read(BundleInput(bytes), skip)

        /** Seek past skipped resources. The packed archive never has to fit beside the nodes. */
        fun read(file: File, skip: ((path: String, flags: Int) -> Boolean)? = null): BundleFile =
            RandomAccessFile(file, "r").use { read(BundleInput(it), skip) }

        private fun read(input: BundleInput, skip: ((String, Int) -> Boolean)?): BundleFile {
            val reader = input.header()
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
            val atEnd = flags and FLAG_INFO_AT_END != 0
            val infoOffset = if (atEnd) endOf(input.size, declared) - infoCompressedSize else reader.position
            if (infoSize.toLong() + infoCompressedSize > Runtime.getRuntime().maxMemory() / 3)
                throw UnityFormatException("Bundle directory exceeds memory budget")
            val info = input.decode(flags and 0x3F, infoOffset, infoCompressedSize, infoSize)
            var position = if (atEnd) reader.position else infoOffset + infoCompressedSize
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
            if (newFlags && (flags and FLAG_PADDING_AT_START) != 0) position = (position + 15) and -16

            val total = uncompressedSizes.sumOf { it.toLong() and 0xFFFFFFFFL }
            if (total > Int.MAX_VALUE - 64) throw UnityFormatException("Bundle data too large ($total)")
            var requested = 0L
            val sizes = IntArray(entries.size) { i ->
                val entry = entries[i]
                if (entry.offset < 0 || entry.size < 0 || entry.offset > total - entry.size) {
                    throw UnityFormatException("Node ${entry.path} outside data")
                }
                if (skip?.invoke(entry.path, entry.flags) == true) 0 else {
                    requested += entry.size
                    entry.size.toInt()
                }
            }
            // Check expanded size, including overlapping nodes, before allocating any payload.
            if (requested > Runtime.getRuntime().maxMemory() * 7 / 8)
                throw UnityFormatException("Bundle nodes exceed memory budget ($requested bytes)")
            val nodes = entries.mapIndexed { i, entry ->
                BundleNode(entry.path, entry.flags, ByteArray(sizes[i]))
            }.toMutableList()
            // Every block goes straight into the nodes it belongs to; the data is never held as one stream beside them.
            var out = 0L
            for (i in 0 until blockCount) {
                val packed = compressedSizes[i]
                val size = uncompressedSizes[i]
                if (position < 0 || packed < 0 || size < 0 || packed > input.size - position) throw UnityFormatException("Truncated block $i")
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
                            for (k in wanted) {
                                val entry = entries[k]
                                val from = maxOf(entry.offset, out)
                                val to = minOf(entry.offset + entry.size, end)
                                input.copy(position + (from - out).toInt(), nodes[k].data,
                                    (from - entry.offset).toInt(), (to - from).toInt())
                            }
                        }
                        CompressionType.LZMA -> {
                            // Legacy bundles may put every node in a single large block.
                            val scratch = ByteArray(minOf(size, DEFAULT_BLOCK_SIZE))
                            Lzma.readBlock({ input.stream(position, packed) }, size) { stream ->
                                var at = 0
                                while (at < size) {
                                    val count = minOf(scratch.size, size - at)
                                    stream.readFully(scratch, 0, count)
                                    copyRange(scratch, 0, out + at, count)
                                    at += count
                                }
                            }
                        }
                        CompressionType.LZ4, CompressionType.LZ4HC, CompressionType.LZ4AK, CompressionType.LZ4AK_ALT -> {
                            val ak = type == CompressionType.LZ4AK || type == CompressionType.LZ4AK_ALT
                            if (maxOf(packed, size) <= 1024 * 1024) {
                                copyRange(input.lz4(position, packed, size, ak), 0, out, size)
                            } else {
                                var offset = out
                                Lz4.readLargeBlock(input.stream(position, packed), size, ak) { chunk, start, count ->
                                    copyRange(chunk, start, offset, count)
                                    offset += count
                                }
                            }
                        }
                        else -> throw UnityFormatException("Unsupported compression type $type")
                    }
                }
                position += packed
                out = end
            }
            val dataCompression = if (blockCount > 0) blockFlags[0] and 0x3F else CompressionType.NONE
            return BundleFile(format, player, engine, flags, nodes, dataCompression)
        }
    }
}
