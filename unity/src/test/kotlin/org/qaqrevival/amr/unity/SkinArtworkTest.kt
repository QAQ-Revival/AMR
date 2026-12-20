package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.ObjectInfo
import org.qaqrevival.amr.unity.serialized.UnityString
import org.qaqrevival.amr.unity.serialized.int
import org.qaqrevival.amr.unity.serialized.list
import org.qaqrevival.amr.unity.serialized.map
import org.qaqrevival.amr.unity.serialized.string
import java.io.File

class SkinArtworkTest {
    private val artwork = "char_1012_skadi2_boc#4"

    private fun editedSkadi(edit: (SerializedFile) -> Unit): BundleContents {
        val file = System.getProperty("amr.samples")?.let { File(it, "skinpack__char_1012_skadi2.ab") }
        assumeTrue("set -Pamr.samples to the skin samples", file?.isFile == true)
        val bundle = BundleFile.read(file!!.readBytes())
        for (node in bundle.serializedNodes) {
            val sf = SerializedFile.read(node.data)
            edit(sf)
            node.data = sf.write()
        }
        return BundleContents.read(bundle)
    }

    private fun SerializedFile.texture(name: String, width: Int) = objects.first {
        it.classId == ClassId.TEXTURE_2D && ParsedObject(this, it).let { p -> p.name == name && p.value.int("m_Width") == width }
    }

    @Test
    fun matchesExportedIllustrationToItsSeparateMask() {
        var id = 0L
        val contents = editedSkadi { sf ->
            sf.objects.removeAll { it.classId in setOf(ClassId.MATERIAL, ClassId.MONO_BEHAVIOUR, ClassId.TEXT_ASSET) }
            val colour = sf.texture(artwork, 2200)
            val mask = sf.texture("$artwork[alpha]", 512)
            id = mask.pathId
            for ((obj, name) in listOf(colour to "illust_$artwork", mask to "char_1012_skadi2__texture_$artwork[alpha]")) {
                val data = ParsedObject(sf, obj)
                data.value["m_Name"] = UnityString.of(name)
                obj.data = data.encode()
            }
        }
        val picture = contents.images.single { it.name == artwork && it.width == 2200 }
        assertTrue(picture.texture.fallbackAlpha)
        assertEquals(id, picture.texture.alpha?.pathId)
    }

    @Test
    fun considersEveryAlphaSuffixBeforeMatching() {
        for (reserveFirst in listOf(false, true)) {
            var alternative = 0L
            val contents = editedSkadi { sf ->
                sf.objects.removeAll { it.classId in setOf(ClassId.MATERIAL, ClassId.MONO_BEHAVIOUR, ClassId.TEXT_ASSET) }
                val original = sf.texture("$artwork[alpha]", 512)
                val mask = ParsedObject(sf, original)
                mask.value["m_Width"] = 2200L
                mask.value["m_Height"] = 2200L
                original.data = mask.encode()
                mask.value["m_Name"] = UnityString.of("${artwork}_alpha")
                alternative = sf.objects.maxOf { it.pathId } + 1
                sf.objects += ObjectInfo(alternative, original.typeIndex, original.classId, mask.encode())
                if (reserveFirst) {
                    val other = sf.objects.first { it.classId == ClassId.SPRITE && ParsedObject(sf, it).name != artwork }
                    val parsed = ParsedObject(sf, other)
                    @Suppress("UNCHECKED_CAST")
                    val rd = parsed.value["m_RD"] as MutableMap<String, Any?>
                    rd["alphaTexture"] = mapOf("m_FileID" to 0L, "m_PathID" to original.pathId)
                    other.data = parsed.encode()
                }
            }
            val picked = contents.images.single { it.name == artwork && it.width == 2200 }.texture.alpha?.pathId
            if (reserveFirst) assertEquals(alternative, picked) else assertNull(picked)
        }
    }

    @Test
    fun doesNotChooseBetweenConflictingMaterialMasks() {
        for (withSprite in listOf(false, true)) {
            var firstMask = 0L
            val contents = editedSkadi { sf ->
                val color = sf.texture(artwork, 2200).pathId
                firstMask = sf.texture("$artwork[alpha]", 512).pathId
                val originalMask = sf.objects.single { it.pathId == firstMask }
                val secondMask = sf.objects.maxOf { it.pathId } + 1
                sf.objects += ObjectInfo(secondMask, originalMask.typeIndex, originalMask.classId, originalMask.data.copyOf())
                val info = sf.objects.first { it.classId == ClassId.MATERIAL && ParsedObject(sf, it).name == "${artwork}_Material" }
                val parsed = ParsedObject(sf, info)
                @Suppress("UNCHECKED_CAST")
                val entries = parsed.value.map("m_SavedProperties")!!.list("m_TexEnvs")!! as List<Map<String, Any?>>
                fun bind(name: String, id: Long) {
                    @Suppress("UNCHECKED_CAST")
                    val ptr = entries.single { it.string("first") == name }.map("second")!!.map("m_Texture")!! as MutableMap<String, Any?>
                    ptr["m_PathID"] = id
                }
                bind("_MainTex", color)
                info.data = parsed.encode()
                bind("_AlphaTex", secondMask)
                sf.objects += ObjectInfo(sf.objects.maxOf { it.pathId } + 1, info.typeIndex, info.classId, parsed.encode())
                sf.objects.removeAll { it.classId in setOf(ClassId.MONO_BEHAVIOUR, ClassId.TEXT_ASSET) }
                if (withSprite) {
                    val sprite = sf.objects.first { it.classId == ClassId.SPRITE && ParsedObject(sf, it).name == artwork }
                    val p = ParsedObject(sf, sprite)
                    @Suppress("UNCHECKED_CAST")
                    val rd = p.value["m_RD"] as MutableMap<String, Any?>
                    rd["alphaTexture"] = mapOf("m_FileID" to 0L, "m_PathID" to firstMask)
                    sprite.data = p.encode()
                }
            }
            val picked = contents.images.single { it.name == artwork && it.width == 2200 }.texture.alpha?.pathId
            if (withSprite) assertEquals(firstMask, picked) else assertNull(picked)
        }
    }

    @Test
    fun doesNotAssignOneFreeMaskToDuplicateColorTextures() {
        for (reverse in listOf(false, true)) {
            val contents = editedSkadi { sf ->
                // Remove explicit bindings, then make both same-named colours 512 x 512.
                sf.objects.removeAll { it.classId in setOf(ClassId.MATERIAL, ClassId.MONO_BEHAVIOUR, ClassId.TEXT_ASSET) }
                val info = sf.texture(artwork, 2200)
                val parsed = ParsedObject(sf, info)
                parsed.value["m_Width"] = 512L
                parsed.value["m_Height"] = 512L
                info.data = parsed.encode()
                if (reverse) sf.objects.reverse()
            }
            val images = contents.images.filter { it.name == artwork }
            assertEquals(2, images.size)
            assertTrue(images.all { it.texture.alpha == null })
        }
    }

    @Test
    fun reservesExplicitSpriteMasksEvenWhenTheirSizeDiffers() {
        var mask = 0L
        val contents = editedSkadi { sf ->
            sf.objects.removeAll { it.classId == ClassId.MATERIAL }
            mask = sf.texture("$artwork[alpha]", 512).pathId
            val info = sf.objects.first { it.classId == ClassId.SPRITE && ParsedObject(sf, it).name == artwork }
            val parsed = ParsedObject(sf, info)
            @Suppress("UNCHECKED_CAST")
            val render = parsed.value["m_RD"] as MutableMap<String, Any?>
            render["alphaTexture"] = mapOf("m_FileID" to 0L, "m_PathID" to mask)
            info.data = parsed.encode()
        }
        assertEquals(mask, contents.images.single { it.name == artwork && it.width == 2200 }.texture.alpha?.pathId)
        assertNull(contents.images.single { it.name == artwork && it.width == 512 }.texture.alpha)
    }

    @Test
    fun preservesExplicitMaterialMasksEvenWhenTheirSizeDiffers() {
        var mask = 0L
        val contents = editedSkadi { sf ->
            val color = sf.texture(artwork, 2200).pathId
            mask = sf.texture("$artwork[alpha]", 512).pathId
            val info = sf.objects.first { it.classId == ClassId.MATERIAL && ParsedObject(sf, it).name == "${artwork}_Material" }
            val parsed = ParsedObject(sf, info)
            @Suppress("UNCHECKED_CAST")
            val entries = parsed.value.map("m_SavedProperties")!!.list("m_TexEnvs")!! as List<Map<String, Any?>>
            @Suppress("UNCHECKED_CAST")
            val main = entries.single { it.string("first") == "_MainTex" }.map("second")!!.map("m_Texture")!! as MutableMap<String, Any?>
            main["m_PathID"] = color
            info.data = parsed.encode()
            sf.objects.removeAll { it.classId in setOf(ClassId.MONO_BEHAVIOUR, ClassId.TEXT_ASSET) }
        }
        assertEquals(mask, contents.images.single { it.name == artwork && it.width == 2200 }.texture.alpha?.pathId)
    }

    @Test
    fun doesNotPromoteMaterialAtlasesWhenSpineMetadataIsMissing() {
        val contents = editedSkadi { sf ->
            sf.objects.removeAll { it.classId in setOf(ClassId.MONO_BEHAVIOUR, ClassId.TEXT_ASSET) }
        }
        assertTrue(contents.images.single { it.name == artwork && it.width == 2200 }.primary)
        assertFalse(contents.images.single { it.name == artwork && it.width == 512 }.primary)
    }

    @Test
    fun keepsBattleMasksOutOfSameNamedArtwork() {
        val root = System.getProperty("amr.samples")?.let(::File)
        val samples = listOf(
            "skinpack__char_1012_skadi2.ab" to "char_1012_skadi2_boc#4",
            "skinpack__char_1014_nearl2.ab" to "char_1014_nearl2_epoque#17",
        )
        assumeTrue("set -Pamr.samples to the skin samples", root != null && samples.all { File(root, it.first).isFile })
        for ((file, name) in samples) {
            val contents = BundleContents.read(BundleFile.read(File(root, file).readBytes()))
            val image = contents.images.single { it.name == name }
            assertNull("$name is a complete RGBA image, not the battle atlas", image.texture.alpha)
            assertTrue(image.primary)
            assertTrue(image.width >= 2000 && image.height >= 2000)
            val battle = contents.spines.filter { it.role in setOf(SpineRole.FRONT, SpineRole.BACK, SpineRole.BATTLE) }
            assertTrue(battle.isNotEmpty())
            assertTrue(contents.spines.none { it.role == SpineRole.OTHER })
            assertTrue("battle atlas masks must still be retained", battle.flatMap { it.pages }.any { it?.alpha != null })
            println("$file: artwork has its own alpha; battle roles=${battle.map { it.role }}")
        }
    }
}
