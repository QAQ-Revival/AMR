package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.BundleParts
import org.qaqrevival.amr.unity.merge.MergeLayer
import org.qaqrevival.amr.unity.serialized.ObjectInfo
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.UnityString
import org.qaqrevival.amr.unity.serialized.list
import org.qaqrevival.amr.unity.serialized.long
import org.qaqrevival.amr.unity.serialized.map
import org.qaqrevival.amr.unity.serialized.string
import java.io.File

class BundlePartsTest {
    @Test
    fun followsSplitMaskAcrossGameLayoutsWithAStoredColourOnlyDelta() {
        val sample = System.getProperty("amr.samples")?.let { File(it, "skinpack__char_1012_skadi2.ab") }
        assumeTrue(sample?.isFile == true)
        val bytes = sample!!.readBytes()
        val key = "battle:char_1012_skadi2_boc#4"
        val split = BundleFile.read(bytes)
        val sf = SerializedFile.read(split.serializedNodes.single().data)
        val ids = BundleParts.read(sf)!!.objects.getValue(key)
        val material = sf.objects.single { it.pathId in ids && it.classId == ClassId.MATERIAL &&
            ParsedObject(sf, it).name == "char_1012_skadi2_boc#4_Material" }
        @Suppress("UNCHECKED_CAST")
        fun pointer(parsed: ParsedObject, slot: String): MutableMap<String, Any?> =
            parsed.value.map("m_SavedProperties")!!.list("m_TexEnvs")!!.map { it as Map<String, Any?> }
                .single { it.string("first") == slot }.map("second")!!.map("m_Texture")!!
        val parsed = ParsedObject(sf, material)
        val colour = pointer(parsed, "_MainTex").long("m_PathID")
        val mask = pointer(parsed, "_AlphaTex").long("m_PathID")
        assertTrue(mask != 0L && mask in ids)
        // Model a game revision without the separate texture.
        pointer(parsed, "_AlphaTex")["m_PathID"] = 0L
        material.data = parsed.encode()
        sf.objects.removeAll { it.pathId == mask }
        val table = ParsedObject(sf, sf.objects.single { it.classId == ClassId.ASSET_BUNDLE })
        for (p in table.value.list("m_PreloadTable")!!) {
            @Suppress("UNCHECKED_CAST")
            val ref = p as MutableMap<String, Any?>
            if (ref.long("m_PathID") == mask) ref["m_PathID"] = 0L
        }
        table.info.data = table.encode()
        fun embedded() = BundleFile.read(bytes).also { it.serializedNodes.single().data = sf.write() }
        for (parts in listOf(setOf(key), null)) {
            for (add in listOf(true, false)) {
                val base = if (add) embedded() else BundleFile.read(bytes)
                val mod = if (add) BundleFile.read(bytes) else embedded()
                val result = BundleMerger.merge(base, listOf(MergeLayer("old", mod, setOf(colour), parts)))
                val file = SerializedFile.read(BundleFile.read(result.bytes!!).serializedNodes.single().data)
                val merged = ParsedObject(file, file.objectByPathId(material.pathId)!!)
                assertEquals(if (add) mask else 0L, pointer(merged, "_AlphaTex").long("m_PathID"))
                if (add) {
                    assertNotNull(file.objectByPathId(mask))
                    assertTrue(mask in BundleParts.read(file)!!.objects.getValue(key))
                }
                assertEquals(setOf(colour), result.layers.single().completeDelta)
            }
        }
    }


    @Test
    fun groupsCompanionPrefabsAndAllTheirDependencies() {
        val paths = listOf("dyn/arts/characters/c/illust_char_001_x_1.prefab",
            "dyn/arts/characters/c/illust_char_001_x_1b.prefab", "dyn/arts/characters/c/illust_char_001_x_1_material.mat",
            "dyn/battle/prefabs/skins/character/c/defaultskin.prefab", "dyn/building/vault/characters/build_char_001_x.prefab")
        val containers = paths.mapIndexed { i, path -> AssetBundleInfo.ContainerEntry(path, i * 2, 2, 0, i + 1L) }
        val preload = paths.indices.flatMap { listOf(0 to it + 101L, 1 to 999L) }
        val parts = BundleParts.from(AssetBundleInfo("chararts/char_001_x.ab", containers, preload, emptyList()))
        assertEquals(3, parts.objects.size)
        assertEquals(setOf(1L, 2L, 3L, 101L, 102L, 103L), parts.objects["art:char_001_x_1"])
        assertEquals(setOf("battle:char_001_x"), parts.available(setOf(104L)).keys)
    }

    @Test
    fun actualSkinMixPreservesUnselectedGameAdditionsAndRejectsIncompatibilities() {
        val dir = System.getProperty("amr.samples")?.let(::File)
        val file = File(dir, "skinpack/char_377_gdglow.ab")
        assumeTrue(dir != null && file.isFile)
        val bytes = file.readBytes()
        val parts = BundleParts.inspect(bytes)!!.objects
        println(parts.mapValues { it.value.size })
        val battle = "battle:char_377_gdglow_summer#12"
        val art = "art:char_377_gdglow_summer#12"
        assertEquals(9, parts.size)
        val base = BundleFile.read(bytes)
        val node = base.serializedNodes.single()
        val sf = SerializedFile.read(node.data)
        val existing = sf.objects.first { it.classId == ClassId.TEXTURE_2D }
        val extra = ObjectInfo(99999L, existing.typeIndex, existing.classId, existing.data.copyOf())
        sf.objects += extra
        // Simulate the updated client's extra outfit root. No mod in this test knows the new path.
        val addedPath = "dyn/arts/characters/char_377_gdglow/illust_char_377_gdglow_new#4.prefab"
        val asset = ParsedObject(sf, sf.objects.single { it.classId == ClassId.ASSET_BUNDLE })
        val preload = asset.value.list("m_PreloadTable")!!
        val pointer = linkedMapOf("m_FileID" to 0L, "m_PathID" to extra.pathId)
        asset.value.list("m_Container")!!.add(linkedMapOf(
            "first" to UnityString.of(addedPath),
            "second" to linkedMapOf("preloadIndex" to preload.size.toLong(), "preloadSize" to 1L, "asset" to pointer),
        ))
        preload.add(pointer)
        asset.info.data = asset.encode()
        node.data = sf.write()
        val all = parts.values.flatten().toSet()
        val result = BundleMerger.merge(base, listOf(
            MergeLayer("a", BundleFile.read(bytes), all, setOf(battle)),
            MergeLayer("b", BundleFile.read(bytes), all, setOf(art)),
        ))
        assertTrue(result.conflicts.isEmpty())
        assertEquals(setOf("a", "b"), result.activeLayers)
        assertEquals(parts[battle], result.layers[0].delta)
        assertEquals(parts[art], result.layers[1].delta)
        assertEquals(all.intersect(sf.objects.map { it.pathId }.toSet()) - 99999L, result.layers[0].completeDelta)
        val now = SerializedFile.read(BundleFile.read(result.bytes!!).serializedNodes.single().data)
        assertNotNull(now.objectByPathId(extra.pathId))
        assertTrue(AssetBundleInfo.read(now)!!.containers.any { it.path == addedPath && it.pathId == extra.pathId })
        assertEquals(AssetBundleInfo.read(sf)!!.containers.map { it.path }, AssetBundleInfo.read(now)!!.containers.map { it.path })
        val wrong = BundleFile.read(bytes)
        val modFile = SerializedFile.read(wrong.serializedNodes.single().data)
        modFile.targetPlatform = 19
        wrong.serializedNodes.single().data = modFile.write()
        assertThrows(UnityFormatException::class.java) {
            BundleMerger.merge(base, listOf(MergeLayer("bad", wrong, all, setOf(battle))))
        }
        assertThrows(UnityFormatException::class.java) {
            BundleMerger.merge(base, listOf(MergeLayer("bad", BundleFile.read(bytes), all, setOf("unknown"))))
        }
    }
}
