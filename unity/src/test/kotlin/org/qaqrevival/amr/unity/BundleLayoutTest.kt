package org.qaqrevival.amr.unity

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.io.ByteReader
import java.nio.ByteBuffer

class BundleLayoutTest {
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
            bundle.nodes.zip(reread.nodes).forEach { (a, b) -> assertArrayEquals(a.data, b.data) }
            assertEquals(listOf("CAB-test", "CAB-test.resS"), BundleFile.readNodeNames(file))
        }
    }
}
