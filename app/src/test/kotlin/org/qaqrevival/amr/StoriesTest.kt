package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.catalog.StoryPortraits
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.storyInventory
import org.qaqrevival.amr.unity.ark.ResourceManifest
import org.qaqrevival.amr.ui.Category
import org.qaqrevival.amr.ui.CategoryCount
import org.qaqrevival.amr.ui.StoryKind
import org.qaqrevival.amr.ui.categoryCount
import org.qaqrevival.amr.ui.storyGroups
import org.qaqrevival.amr.ui.storyIds
import org.qaqrevival.amr.ui.subjectsOf
import org.qaqrevival.amr.viewer.gameBundlePatterns
import java.io.File

class StoriesTest {
    private val catalog = AppJson.decodeFromString(ResourceCatalog.serializer(), File("src/main/assets/catalog/resources.json").readText())

    private fun mod(id: String, path: String) = LibraryMod(ModInfo(id, id, file = ModFile(path, logical = path)), inUse = true)

    @Test fun inventoryKeepsPictureScopeAndFallsBackToTheAlbumOnlyForUnknownImages() {
        val portrait = "avg/characters/p.ab"
        val album = "avg/imgs/a.ab"
        val refs = ResourceCatalog(
            portraits = mapOf("p" to listOf("s1", "s2")),
            pictures = mapOf("known" to listOf("s1")),
            albums = mapOf("a" to listOf("s2")),
        )
        val manifest = ResourceManifest(emptyList(), linkedMapOf(
            portrait to emptyList(),
            album to listOf("avg/imgs/Known.png", "dyn/avg/imgs/known.asset", "avg/imgs/extra.png", "other/skip.png"),
            "avg/images/absent.ab" to listOf("avg/images/known.png"),
        ))
        val parts = storyInventory(refs, setOf(portrait, album), manifest)
        val shared = PartRef(portrait, "story:p")
        assertEquals(listOf(shared, PartRef(album, "cg:known")), parts["s1"])
        assertEquals(listOf(shared, PartRef(album, "cg:extra")), parts["s2"])
    }

    @Test
    fun portraitsKeepTheirExactStoriesAndTheirOperator() {
        for ((stem, operator, story) in listOf(
            Triple("avg_1012_skadisp_1", "char_1012_skadi2", "覆潮之下"),
            Triple("avg_1013_spchen_1", "char_1013_chen2", "多索雷斯假日"),
            Triple("avg_007_closre_1", "char_4228_closur", "同舟"),
        )) {
            val path = "avg/characters/$stem.ab"
            assertEquals(operator, StoryPortraits.operatorId(path))
            assertTrue(gameBundlePatterns(setOf(operator)).any { it.matches(path) })
            assertTrue(catalog.storyIds(path).map { catalog.titles.getValue(it) }.any { story in it })
        }
        assertFalse(gameBundlePatterns(setOf("char_1011_lava2")).any { it.matches("avg/characters/char_1011_wizard_1.ab") })
        assertNull(StoryPortraits.operatorId("avg_npc_083"))
        assertTrue(catalog.storyIds("avg/characters/avg_npc_083_99.ab").isEmpty())
        assertTrue(catalog.storyIds("avg/characters/avg_npc_083.ab").containsAll(listOf("main_14", "act25side", "act33side")))
    }

    @Test
    fun oneStoryForLooseAndPackedPictures() {
        val mods = listOf(17, 19, 2).map { mod("$it", "avg/images/pic_rogue_6_$it.ab") }
        val group = storyGroups(subjectsOf(mods, Category.STORY), catalog).single()
        assertEquals("沉沦者的黑流树海", catalog.titles[group.id])
        assertEquals(listOf("2", "17", "19"), group.mods.map { it.id })
        assertEquals(listOf("act47side"), catalog.storyIds("avg/imgs/asp_68_0.a1b2c3.ab"))
        assertEquals("未许之地", catalog.titles["act47side"])
        assertEquals(listOf("rogue_4"), catalog.storyIds("avg/imgs/asp_rl4_6_0.ab"))
    }

    @Test
    fun changedTexturesNarrowSharedAtlasWhenAllIdsAreKnown() {
        val logical = "avg/imgs/avg_img_20_0.ab"
        val album = catalog.textures.getValue("avg_img_20_0")
        val delta = listOf(album.entries.first { it.value == "20_i06" }.key)
        assertEquals(listOf("act12side"), catalog.storyIds(logical, delta))
        assertEquals(catalog.storyIds(logical), catalog.storyIds(logical, delta + 0L))
        val specific = mod("one", logical).let {
            it.copy(info = it.info.copy(file = it.info.file.copy(delta = delta)))
        }
        val mods = listOf(specific, mod("full", logical))
        val groups = storyGroups(subjectsOf(mods, Category.STORY), catalog)
        assertEquals(setOf("one", "full"), groups.single { it.id == "act12side" }.mods.map { it.id }.toSet())
        assertEquals(listOf("full"), groups.single { it.id == "act32side" }.mods.map { it.id })
        assertEquals(CategoryCount(groups.size, 2), categoryCount(mods, Category.STORY, emptySet(), catalog))
    }

    @Test
    fun picturesAndPortraitsOfAStoryMeetInItAndUnknownOnesStayReachable() {
        val portrait = mod("portrait", "avg/characters/avg_1013_spchen_1.ab")
        val mods = listOf(portrait, mod("picture", "avg/imgs/avg_img_20_0.ab").copy(inUse = false), mod("unknown", "avg/characters/avg_npc_999999.ab"))
        val groups = storyGroups(subjectsOf(mods, Category.STORY), catalog)
        val story = groups.single { it.id == "act12side" }
        assertEquals(setOf(ContentTypes.CG, ContentTypes.STORY), story.types.keys)
        assertEquals(1, story.used)
        assertEquals("unknown", groups.single { it.kind == StoryKind.OTHER }.mods.single().id)
        assertEquals(catalog.storyIds(portrait.info), groups.filter { portrait in it.mods }.map { it.id })
        assertEquals(CategoryCount(groups.size, 3), categoryCount(mods, Category.STORY, emptySet(), catalog))
    }
}
