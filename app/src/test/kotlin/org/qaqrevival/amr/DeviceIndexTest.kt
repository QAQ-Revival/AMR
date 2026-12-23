package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.catalog.*
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.game.GameIndex
import java.io.File

class DeviceIndexTest {
    @Test fun bundleTitleAndMemberNamesAreIndependentOfOrder() {
        val key = "pkgrps/btl_pfb_tokens_0.ab"
        val catalog = ResourceCatalog(
            entities = mapOf("trap_084_aidkit" to "急救包", "token_10001_deepcl_tentac" to "触手",
                "token_10027_ironmn_pile1" to "平台", "token_10027_ironmn_pile3" to "原型机"),
            members = mapOf(key to listOf("触手", "急救包")),
        )
        assertEquals(1, catalog.packNumber(key))
        assertEquals(null, catalog.gameName(key))
        assertEquals("急救包", catalog.memberName("trap_084_aidkit"))
        assertEquals("触手", catalog.memberName("token_10001_deepcl_tentacle"))
        assertEquals("原型机", catalog.memberName("token_10027_ironmn_pile3"))
        assertEquals(null, catalog.memberName("token_10027_unknown"))
    }

    @Test
    fun referencesIgnoreDialogueAndExpressionsButPreservePortraitVariants() {
        val refs = ScriptRefs.parse("a", """
            [Character(name="avg_1013_spchen_1#2",name2="avg_npc_083$2")]
            [CharSlot(name="char_002_amiya_2")]
            [Image(image="PIC_ROGUE_6_17")]
            // [Character(name="avg_npc_012")]
        """.trimIndent())
        assertEquals(setOf("avg_1013_spchen_1", "avg_npc_083", "char_002_amiya_2"), refs.portraits)
        assertEquals(setOf("pic_rogue_6_17"), refs.pictures)
    }

    @Test
    fun replacingOrRemovingAScriptDropsOldAssociations() {
        val plan = CatalogPlan("rev", emptyMap(), mapOf("album" to listOf("pic")), emptyMap())
        val table = GameTable(names = mapOf("main_2" to "Chapter", "act1" to "Event"),
            scripts = mapOf("a" to "main_2", "b" to "act1"))
        val refs = ScriptRefs("old", setOf("avg_npc_083"), setOf("pic"))
        fun build(scripts: Map<String, ScriptRefs>): ResourceCatalog {
            val pack = CatalogPack("pack", mapOf("story_review_table" to table), scripts)
            return DeviceIndex("v", plan, mapOf("test" to pack)).materialize(ResourceCatalog(), emptyList()).first
        }
        val old = build(mapOf("a" to refs, "b" to refs))
        assertEquals(listOf("act1", "main_2"), old.albums["album"])
        val next = build(mapOf("b" to refs.copy(portraits = setOf("avg_npc_044"))))
        assertFalse("avg_npc_083" in next.portraits)
        assertEquals(listOf("act1"), next.albums["album"])
        assertEquals(listOf("act1"), next.portraits["avg_npc_044"])
    }

    /** Optional device fixture with the two lists, manifest.idx and the referenced bins. */
    @Test
    fun androidBundlesAndWarmCache() {
        val dir = File("../build/device-index")
        assumeTrue(File(dir, "manifest.idx").isFile)
        val listing = File(dir, "hot_update_list.json").readText()
        val stored = File(dir, "persistent_res_list.json").readText()
        val game = GameIndex.parse(listing, stored)
        val stats = IndexStats()
        val first = DeviceIndexer.update(game, null, stats) { info ->
            File(dir, if (info.name.endsWith(".idx")) "manifest.idx" else info.stored.substringAfterLast('/')).readBytes()
        }
        val restored = AppJson.decodeFromString(DeviceIndex.serializer(), AppJson.encodeToString(DeviceIndex.serializer(), first))
        val (catalog, ops) = restored.materialize(ResourceCatalog(), emptyList())
        println("packs=${stats.bundles}, scripts=${stats.parsed}, portraits=${catalog.portraits.size}, pictures=${catalog.pictures.size}, titles=${catalog.titles.size}, operators=${ops.size}, skins=${ops.sumOf { it.skins.size }}")
        assertTrue(ops.size > 300)
        val manifest = org.qaqrevival.amr.unity.ark.ResourceManifest.parse(File(dir,"manifest.idx").readBytes())
        val inventory = org.qaqrevival.amr.library.operatorInventory(ops, catalog.portraitOwners, game.logicalPaths, manifest)
        assertTrue(inventory.size > 300)
        for ((id, minimum) in mapOf("char_209_ardign" to 9, "char_130_doberm" to 7, "char_450_necras" to 12)) {
            val entries = inventory.getValue(id)
            println("inventory $id: ${entries.size}")
            assertTrue(entries.size >= minimum)
            assertEquals(entries.size, entries.distinct().size)
            assertTrue(entries.any { it.kind == "battle" } && entries.any { it.kind == "base" })
        }
        assertEquals("流形", catalog.gameName("skinpack/token_10030_mlyss_wtrman.ab"))
        assertEquals("沙地兽", catalog.gameName("skinpack/token_10034_ray_sndbst.ab"))
        assertTrue(catalog.gameName("scenes/obt/main/level_main_00-01/level_main_00-01.ab")!!.contains("坍塌"))
        assertTrue(catalog.members.getValue("battle/enm_pfb_0.ab").size > 1)
        assertTrue(ops.first { it.id == "char_1013_chen2" }.skins.isNotEmpty())
        assertEquals("char_002_amiya", indexOperators(ops)["char_1037_amiya3"]?.id)
        assertTrue(catalog.portraits.getValue("avg_1013_spchen_1").contains("act12side"))
        assertTrue(catalog.portraits.getValue("avg_npc_083").contains("main_14"))
        assertEquals(listOf("act47side"), catalog.albums.getValue("asp_68_0"))
        assertTrue(catalog.pictures.getValue("pic_rogue_6_17").contains("rogue_6"))
        assertTrue(catalog.music.isNotEmpty() && catalog.themes.isNotEmpty() && catalog.enemies.isNotEmpty())
        assertTrue(DeviceIndexer.update(game, restored, IndexStats()) { error("Warm cache read $it") } === restored)
        val scriptKey = restored.packs.entries.first { it.value.scripts.isNotEmpty() }.key
        val changed = game.dataFiles.getValue(scriptKey).copy(md5 = "changed")
        val patch = GameIndex("new", game.manifestName, emptyMap(), game.dataFiles + (scriptKey to changed))
        val delta = IndexStats()
        DeviceIndexer.update(patch, restored, delta) { info ->
            assertEquals(changed, info)
            File(dir, info.stored.substringAfterLast('/')).readBytes()
        }
        println("changed packs=${delta.bundles}, parsed=${delta.parsed}, reused=${delta.reused}")
        assertEquals(1, delta.bundles)
        assertEquals(0, delta.parsed)
        assertTrue(delta.reused > 0)
    }
}
