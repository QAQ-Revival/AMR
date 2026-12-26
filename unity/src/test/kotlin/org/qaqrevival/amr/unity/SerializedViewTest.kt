package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ObjectRef
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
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

    @Test fun previewIndexBorrowsTheBinaryScriptButNotItsName() {
        fun field(type: String, name: String, level: Int) =
            TypeTreeNode(1, level, 0, 0, 0, -1, 0, 0x4000, 0L, type, name)
        val tree = TypeTree(listOf(field("TextAsset", "Base", 0), field("string", "m_Name", 1),
            field("string", "m_Script", 1)), ByteArray(0))
        val script = byteArrayOf(0, -1, 42)
        val raw = TypeTreeValues.write(tree, mapOf("m_Name" to "unit.skel", "m_Script" to script), false)
        val source = byteArrayOf(1) + raw
        val obj = ObjectInfo(2, 0, ClassId.TEXT_ASSET, ByteRegion(source, 1))
        val metadata = TypeTreeValues.read(tree, obj, false, borrowedField = "m_Script")
        assertEquals("unit.skel", metadata.string("m_Name"))
        val region = metadata["m_Script"] as ByteRegion
        assertSame(source, region.bytes)
        assertEquals(script.size, region.size)
        val value = TypeTreeValues.read(tree, obj, false)["m_Script"] as UnityString
        assertArrayEquals(script, value.bytes)
    }

    @Test fun previewsKeepSharedTextureRangesOnceButPreserveAudioAndUnknownStreams() {
        val data = ByteArray(4096) { it.toByte() }
        val wanted = data.copyOfRange(253, 549)
        fun preview(audio: Boolean, missing: Boolean = false): BundleContents {
            val strings = StringBuilder()
            fun id(s: String) = strings.length.also { strings.append(s).append('\u0000') }
            fun field(level: Int, type: String, name: String) =
                TypeTreeNode(1, level, 0, id(type), id(name), -1, 0, 0, 0L, type, name)
            val stream = if (audio) "m_Resource" else "m_StreamData"
            val source = if (audio) "m_Source" else "path"
            val offset = if (audio) "m_Offset" else "offset"
            val size = if (audio) "m_Size" else "size"
            val nodes = listOf(field(0, if (audio) "AudioClip" else "Texture2D", "Base"),
                field(1, if (audio) "StreamedResource" else "StreamingInfo", stream),
                field(2, "string", source), field(2, "UInt64", offset), field(2, "UInt64", size))
            val tree = TypeTree(nodes, strings.toString().toByteArray())
            val type = SerializedType(if (audio) ClassId.AUDIO_CLIP else ClassId.TEXTURE_2D, typeTree = tree)
            val value = mapOf(stream to mapOf(source to "pack.resS", offset to 253L, size to wanted.size))
            val bytes = TypeTreeValues.write(tree, value, false)
            val objects = mutableListOf(ObjectInfo(1, 0, type.classId, bytes), ObjectInfo(2, 0, type.classId, bytes))
            val file = SerializedFile(22, false, "2021.3", 13, true, mutableListOf(type), 0, objects,
                mutableListOf(), mutableListOf(), mutableListOf(), "", ByteArray(3), 0L, 16)
            val bundle = BundleFile(7, "5.x.x", "2021.3.39f1", 0, mutableListOf(BundleNode("CAB", 4, file.write()),
                BundleNode(if (missing) "other" else "pack.resS", 0, data)), 2)
            return BundleContents.preview(bundle.write(blockSize = 256))
        }
        val images = preview(audio = false)
        assertEquals(1, images.slices.size)
        assertTrue(images.resources.isEmpty())
        for (id in 1L..2L) assertArrayEquals(wanted, images.texture(ObjectRef(0, id))!!.data)
        val clips = preview(audio = true)
        assertArrayEquals(wanted, clips.audioData(ObjectRef(0, 1)))
        assertArrayEquals(data, preview(audio = false, missing = true).resources["other"])
    }
}
