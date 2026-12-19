package org.qaqrevival.amr.unity

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.BundleInspector
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.assets.StreamRefs
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.assets.resourceMap
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.MergeLayer
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.TypeTreeValues
import java.io.File

/** Runs against real Arknights bundles when `-Pamr.bundles=<dir>` is given. */
class RealBundleTest {
    private val root: File? = System.getProperty("amr.bundles")?.let(::File)?.takeIf { it.isDirectory }

    private fun samples(): List<File> {
        val dir = root ?: return emptyList()
        val named = listOf("chararts/char_002_amiya.ab", "skinpack/char_002_amiya.ab")
            .map { File(dir, it) }.filter { it.isFile }
        val dyn = File(dir, "arts/dynchars").listFiles()?.filter { it.name.endsWith(".ab") }?.sortedBy { it.length() }?.take(2).orEmpty()
        val avg = File(dir, "avg/characters").listFiles()?.filter { it.name.endsWith(".ab") }?.take(1).orEmpty()
        return named + dyn + avg
    }

    @Test
    fun readsAndRewritesRealBundles() {
        assumeTrue("set -Pamr.bundles to run", root != null)
        for (file in samples()) {
            val bytes = file.readBytes()
            val bundle = BundleFile.read(bytes)
            println("${file.name}: format=${bundle.formatVersion} engine=${bundle.engineVersion} flags=0x${bundle.flags.toString(16)} data=${bundle.dataCompression} nodes=${bundle.nodes}")
            for (node in bundle.serializedNodes) {
                val sf = SerializedFile.read(node.data)
                val sorted = sf.objects.zipWithNext().all { (a, b) -> a.pathId <= b.pathId }
                println("  ${node.path}: v${sf.version} ${sf.unityVersion} platform=${sf.targetPlatform} tree=${sf.enableTypeTree} objects=${sf.objects.size} sorted=$sorted externals=${sf.externals.map { it.pathName }}")
                var parsed = 0
                for (obj in sf.objects) {
                    val tree = sf.typeOf(obj)?.typeTree ?: continue
                    val value = TypeTreeValues.read(tree, obj.data, sf.bigEndian)
                    val again = TypeTreeValues.write(tree, value, sf.bigEndian)
                    assertArrayEquals("round trip of ${ClassId.name(obj.classId)} ${obj.pathId} in ${file.name}", obj.data, again)
                    if (StreamRefs.mayHaveStreams(obj.classId)) {
                        StreamRefs.find(tree.root, value).filter { it.size > 0 }.forEach { println("    stream ${ClassId.name(obj.classId)} -> ${it.path} @${it.offset}+${it.size}") }
                    }
                    parsed++
                }
                val rewritten = SerializedFile.read(sf.write())
                assertEquals(sf.objects.size, rewritten.objects.size)
                sf.objects.zip(rewritten.objects).forEach { (a, b) ->
                    assertEquals(a.pathId, b.pathId)
                    assertArrayEquals(a.data, b.data)
                }
                println("    parsed $parsed objects; original ${node.data.size} bytes, rewritten ${sf.write().size}")
            }
            val written = BundleFile.read(bundle.write())
            assertEquals(bundle.nodes.size, written.nodes.size)
            bundle.nodes.zip(written.nodes).forEach { (a, b) ->
                assertEquals(a.path, b.path)
                assertArrayEquals(a.data, b.data)
            }
            val summary = BundleInspector.summarize(bundle)
            println("  name=${summary.assetBundleName} chars=${summary.characterIds} textures=${summary.textures.map { "${it.name}:${it.width}x${it.height}/${it.format}" }.take(6)} containers=${summary.containers.take(4)}")
        }
    }

    @Test
    fun mergeKeepsGameAdditionsAndTakesModChanges() {
        assumeTrue("set -Pamr.bundles to run", root != null)
        val file = File(root, "skinpack/char_002_amiya.ab")
        assumeTrue(file.isFile)
        val base = BundleFile.read(file.readBytes())
        val sfNode = base.serializedNodes.single()
        val sf = SerializedFile.read(sfNode.data)
        val resources = base.resourceMap()

        // Pick a streamed texture and change its pixels in a copy of the resource file.
        val texture = sf.objects.first { obj ->
            obj.classId == ClassId.TEXTURE_2D && run {
                val p = ParsedObject(sf, obj)
                StreamRefs.find(p.tree!!.root, p.value).any { it.size > 0 }
            }
        }
        val ref = ParsedObject(sf, texture).let { p -> StreamRefs.find(p.tree!!.root, p.value).first { it.size > 0 } }
        val modResources = resources.mapValues { it.value.copyOf() }.toMutableMap()
        val res = modResources.getValue(ref.nodeName)
        for (i in 0 until minOf(4096, ref.size.toInt())) res[ref.offset.toInt() + i] = (res[ref.offset.toInt() + i].toInt() xor 0x5A).toByte()

        // The "older" mod bundle lacks a few objects the game has now.
        val modSf = SerializedFile.read(sfNode.data)
        val dropped = modSf.objects.filter { it.classId != ClassId.ASSET_BUNDLE && it.pathId != texture.pathId && it.classId != ClassId.TEXTURE_2D }
            .takeLast(3).map { it.pathId }.toSet()
        modSf.objects.removeAll { it.pathId in dropped }
        val modNodes = base.nodes.map { node ->
            when {
                node.isSerializedFile -> BundleNode(node.path, node.flags, modSf.write())
                else -> BundleNode(node.path, node.flags, modResources.getValue(node.path))
            }
        }.toMutableList()
        val mod = BundleFile.read(BundleFile(base.formatVersion, base.playerVersion, base.engineVersion, base.flags, modNodes, 2).write())

        val delta = BundleMerger.delta(base, mod)
        assertEquals(setOf(texture.pathId), delta.delta)

        val result = BundleMerger.merge(base, listOf(MergeLayer("mod", mod)))
        val merged = BundleFile.read(assertNotNull(result.bytes).let { result.bytes!! })
        val mergedSf = SerializedFile.read(merged.serializedNodes.single().data)
        assertEquals(sf.objects.size, mergedSf.objects.size)
        assertTrue(dropped.all { id -> mergedSf.objects.any { it.pathId == id } })
        val mergedTexture = Textures.extract(mergedSf, texture.pathId, merged.resourceMap())!!
        val expected = res.copyOfRange(ref.offset.toInt(), (ref.offset + ref.size).toInt())
        assertArrayEquals(expected, mergedTexture.data)
        System.getProperty("amr.dump")?.let { File(it).writeBytes(result.bytes!!) }
        println("merged ${file.name}: ${file.length()} -> ${result.bytes!!.size} bytes; report ${result.layers.map { "${it.replaced}/${it.added}/${it.identical} ${it.warnings}" }}")
    }
}
