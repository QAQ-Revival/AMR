package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.*

class SerializedViewTest {
    private fun textureTree(vector: Boolean): TypeTree {
        val strings = "Texture2D\u0000Base\u0000TypelessData\u0000image data\u0000int\u0000m_Width\u0000vector\u0000Array\u0000size\u0000UInt8\u0000data\u0000"
        fun node(level: Int, type: String, name: String, aligned: Boolean = false) =
            TypeTreeNode(1, level, if (type == "Array") 1 else 0, strings.indexOf(type), strings.indexOf(name),
                -1, 0, if (aligned) 0x4000 else 0, 0L, type, name)
        return TypeTree(buildList {
            add(node(0, "Texture2D", "Base"))
            if (vector) {
                add(node(1, "vector", "image data"))
                add(node(2, "Array", "Array", aligned = true))
                add(node(3, "int", "size"))
                add(node(3, "UInt8", "data"))
            } else add(node(1, "TypelessData", "image data", aligned = true))
            add(node(1, "int", "m_Width"))
        }, strings.toByteArray())
    }

    @Test fun viewingAndRewritingInlineTexturesKeepsOneSharedNode() {
        for (vector in listOf(false, true)) {
            val tree = textureTree(vector)
            val pixels = ByteArray(65_537) { it.toByte() }
            val payload = TypeTreeValues.write(tree, mapOf("image data" to pixels, "m_Width" to 256), false)
            val type = SerializedType(ClassId.TEXTURE_2D, typeTree = tree)
            val bytes = SerializedFile(
                22, false, "2021.3", 13, true, mutableListOf(type), 0,
                mutableListOf(ObjectInfo(1, 0, type.classId, payload), ObjectInfo(2, 0, type.classId, payload)),
                mutableListOf(), mutableListOf(), mutableListOf(), "", ByteArray(3), 0L, 16,
            ).write()
            val file = SerializedFile.view(bytes)
            val obj = file.objects.last()
            val parsed = ParsedObject(file, obj)
            val metadata = parsed.metadata
            assertEquals(256, metadata.int("m_Width"))
            val region = metadata["image data"] as ByteRegion
            assertSame(bytes, region.bytes)
            assertEquals(pixels.size, region.size)
            assertEquals(bytes.size.toLong(), file.retainedBytes)
            assertArrayEquals(payload, TypeTreeValues.write(parsed.tree!!, metadata, false))
            assertArrayEquals(bytes, file.editableCopy().write())
            assertTrue(obj.contentEquals(file.objects.first()))
            assertTrue(obj.contentEquals(payload, 0, payload.size))
            assertArrayEquals(pixels, parsed.value["image data"] as ByteArray)
            assertSame(bytes, obj.payload.bytes)
            val editable = obj.editableCopy()
            editable.data[4] = 99
            assertFalse(obj.contentEquals(editable))
            assertArrayEquals(payload, obj.data)
            assertNotSame(bytes, obj.payload.bytes)
            assertThrows(UnityFormatException::class.java) { SerializedFile.view(bytes.copyOf(bytes.size - 1)) }
        }
    }

    @Test fun alignmentAndBoundsAreRelativeToTheObject() {
        val tree = textureTree(false)
        val bytes = byteArrayOf(7, 1,0,0,0, 9,0,0,0, 16,0,0,0, 7)
        val obj = ObjectInfo(1, 0, ClassId.TEXTURE_2D, ByteRegion(bytes, 1, 12))
        assertEquals(16, TypeTreeValues.read(tree, obj, false).int("m_Width"))
        bytes[1] = 10
        assertThrows(UnityFormatException::class.java) { TypeTreeValues.read(tree, obj, false, borrowImageData = true) }
    }
}
