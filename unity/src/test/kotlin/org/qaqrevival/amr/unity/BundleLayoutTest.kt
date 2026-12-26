package org.qaqrevival.amr.unity

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.unity.bundle.StreamRange
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.io.ByteWriter
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.ByteRegion
import org.qaqrevival.amr.unity.compress.Lzma
import java.nio.ByteBuffer
import java.io.File

class BundleLayoutTest {
    @Test fun previewRangesCrossBlocksAndRespectResourceOffsets() {
        val n = BundleFile.DEFAULT_BLOCK_SIZE
        val data = kotlin.random.Random(86).nextBytes(3 * n)
        data.fill(42, n, 2 * n)
        val nodes = mutableListOf(BundleNode("CAB", 4, ByteArray(83)), BundleNode("b.resS", 0, data))
        val file = BundleFile(7, "5.x.x", "2021.3.39f1", BundleFile.FLAG_PADDING_AT_START, nodes, 2)
        val ranges = listOf(StreamRange("b.resS", n - 155L, n + 233L), StreamRange("b.resS", 0, 25))
        for (type in listOf(CompressionType.NONE, CompressionType.LZ4)) {
            val archive = file.write(type)
            val result = BundleFile.readRanges(archive, ranges, 83)
            for (range in ranges) {
                assertArrayEquals(data.copyOfRange(range.offset.toInt(), (range.offset + range.size).toInt()), result[range])
            }
            org.junit.Assert.assertThrows(UnityFormatException::class.java) {
                BundleFile.readRanges(archive, listOf(StreamRange("b.resS", data.size - 2L, 3)), 83)
            }
        }
    }

    @Test fun slicedWriterAndReadbackPreserveBoundariesAndDetectCorruption() {
        val n = BundleFile.DEFAULT_BLOCK_SIZE
        val bytes = kotlin.random.Random(3).nextBytes(4 * n + 71)
        bytes.fill(31, n, 3 * n)
        val node = BundleNode("CAB", 4, bytes)
        val file = BundleFile(7, "5.x.x", "2021.3.39f1", 0, mutableListOf(node), 2)
        val parts = listOf(ByteRegion(bytes, 0, 7), ByteRegion(ByteArray(0)), ByteRegion(bytes, 7, 3 * n),
            ByteRegion(bytes, 3 * n + 7))
        for (type in listOf(CompressionType.NONE, CompressionType.LZ4)) {
            val packed = file.writeSegments(type, mapOf(node to parts))
            assertArrayEquals(file.write(type), packed)
            assertEquals(1, BundleFile.verifyNodes(packed, mapOf("CAB" to parts)))
            for (i in listOf(0, n - 1, n, 2 * n + 50, bytes.lastIndex)) {
                val saved = bytes[i]
                bytes[i] = (saved.toInt() xor 1).toByte()
                org.junit.Assert.assertThrows(UnityFormatException::class.java) {
                    BundleFile.verifyNodes(packed, mapOf("CAB" to parts))
                }
                bytes[i] = saved
            }
        }
    }

    private fun fromDisk(bytes: ByteArray, skip: ((String, Int) -> Boolean)? = null): BundleFile {
        val source = File.createTempFile("unityfs-", ".ab")
        try {
            source.writeBytes(bytes)
            return BundleFile.read(source, skip)
        } finally {
            source.delete()
        }
    }

    @Test fun storedAndCompressedBlocksReadIdenticallyAcrossNodeBoundaries() {
        val noise = kotlin.random.Random(24).nextBytes(2_100_001)
        val repeated = ByteArray(2_200_001) { (it % 251).toByte() }
        val nodes = mutableListOf(BundleNode("a", 4, noise), BundleNode("b", 0, repeated), BundleNode("c", 0, noise))
        val bundle = BundleFile(7, "5.x.x", "2021.3.39f1", BundleFile.FLAG_PADDING_AT_START, nodes, 2)
        for (block in listOf(131072, 3_000_000)) {
            val packed = bundle.write(blockSize = block)
            val read = fromDisk(packed)
            for (i in nodes.indices) assertArrayEquals(nodes[i].data, read.nodes[i].data)
            val partial = fromDisk(packed) { _, flags -> flags == 4 }
            assertEquals(0, partial.nodes.first().data.size)
            assertArrayEquals(repeated, partial.nodes[1].data)
        }
    }

    private fun lzmaBlock(data: ByteArray, eos: Boolean): ByteArray {
        val options = org.tukaani.xz.LZMA2Options(1)
        val packed = java.io.ByteArrayOutputStream()
        val stream = org.tukaani.xz.LZMAOutputStream(packed, options, eos)
        val properties = stream.props.toByte()
        stream.use { it.write(data) }
        return ByteBuffer.allocate(5 + packed.size()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put(properties).putInt(options.dictSize).put(packed.toByteArray()).array()
    }

    @Test
    fun acceptsBothUnityLzmaEndingsAndChecksDeclaredSize() {
        val stock = sample()
        val first = stock.nodes.first().data
        val last = stock.nodes.last().data
        val data = first + last
        for (eos in listOf(false, true)) {
            val packed = lzmaBlock(data, eos)
            val info = ByteWriter()
            info.zeros(16)
            info.i32(1)
            info.i32(data.size)
            info.i32(packed.size)
            info.u16(CompressionType.LZMA)
            info.i32(2)
            for ((i, node) in stock.nodes.withIndex()) {
                info.i64(if (i == 0) 0L else first.size.toLong())
                info.i64(node.data.size.toLong())
                info.i32(node.flags)
                info.cstring(node.path)
            }
            val table = lzmaBlock(info.toByteArray(), eos)
            val file = ByteWriter()
            file.cstring("UnityFS")
            file.i32(6)
            file.cstring("5.x.x")
            file.cstring("2019.4.0f1")
            val at = file.size
            file.i64(0)
            file.i32(table.size)
            file.i32(info.size)
            file.i32(0x41)
            file.bytes(table)
            file.bytes(packed)
            file.patchI64(at, file.size.toLong())
            val bytes = file.toByteArray()
            val read = BundleFile.read(bytes)
            assertArrayEquals(last, fromDisk(bytes).nodes.last().data)
            assertArrayEquals(first, read.nodes.first().data)
            assertArrayEquals(last, read.nodes.last().data)
            val partial = BundleFile.read(bytes) { _, flags -> flags == 4 }
            assertEquals(0, partial.nodes.first().data.size)
            assertArrayEquals(last, partial.nodes.last().data)
            for (length in listOf(data.size - 1, data.size + 1)) {
                org.junit.Assert.assertThrows(Exception::class.java) {
                    Lzma.decompress(packed, 0, packed.size, length)
                }
            }
            org.junit.Assert.assertThrows(Exception::class.java) {
                Lzma.decompress(packed, 0, packed.size / 2, data.size)
            }
        }
    }

    private fun sample(): BundleFile {
        val small = ByteArray(5_000) { (it * 7).toByte() }
        // Longer than one block, so nodes and blocks do not line up.
        val large = ByteArray(300_000) { (it / 3).toByte() }
        return BundleFile(6, "5.x.x", "2019.4.0f1", 0x43, mutableListOf(BundleNode("CAB-test", 4, small), BundleNode("CAB-test.resS", 0, large)), CompressionType.LZ4)
    }

    @Test
    fun writesAndReadsNodesThatSpanBlocks() {
        val bundle = sample()
        val reread = BundleFile.read(bundle.write())
        assertEquals(bundle.nodes.map { it.path }, reread.nodes.map { it.path })
        bundle.nodes.zip(reread.nodes).forEach { (a, b) -> assertArrayEquals(a.data, b.data) }
        // Skipped nodes come back empty and the others intact.
        val partial = BundleFile.read(bundle.write()) { _, flags -> flags and 4 == 0 }
        assertArrayEquals(bundle.nodes[0].data, partial.nodes[0].data)
        assertEquals(0, partial.nodes[1].data.size)
    }

    /**
     * A mod met in the wild: its directory sits "at the end", and the file goes on for as long
     * again after the size its header declares. Unity finds the directory at the declared end.
     */
    @Test
    fun findsADirectoryAtTheDeclaredEndWhenTheFileRunsOn() {
        val bundle = sample()
        val written = bundle.write()
        val reader = ByteReader(written, bigEndian = true)
        reader.cstring(16); reader.i32(); reader.cstring(64); reader.cstring(64)
        val sizeAt = reader.position
        reader.i64()
        val infoSize = reader.i32()
        reader.i32()
        val flagsAt = reader.position
        val flags = reader.i32()
        val header = reader.position
        val info = written.copyOfRange(header, header + infoSize)
        val blocks = written.copyOfRange(header + infoSize, written.size)
        val moved = written.copyOfRange(0, header) + blocks + info
        ByteBuffer.wrap(moved).putLong(sizeAt, moved.size.toLong()).putInt(flagsAt, flags or BundleFile.FLAG_INFO_AT_END)
        val trailing = moved + ByteArray(moved.size) { 0x5A }

        for (file in listOf(moved, trailing)) {
            val reread = BundleFile.read(file)
            assertArrayEquals(bundle.nodes.last().data, fromDisk(file).nodes.last().data)
            bundle.nodes.zip(reread.nodes).forEach { (a, b) -> assertArrayEquals(a.data, b.data) }
            assertEquals(listOf("CAB-test", "CAB-test.resS"), BundleFile.readNodeNames(file))
        }
    }
}
