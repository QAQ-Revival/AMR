package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModState
import org.qaqrevival.amr.ui.Category
import org.qaqrevival.amr.ui.CategoryCount
import org.qaqrevival.amr.ui.categoryCount
import org.qaqrevival.amr.ui.subjectOf
import org.qaqrevival.amr.ui.subjectsOf

class CategoriesTest {
    @Test
    fun staleOperatorIdsDoNotHideResources() {
        val path = "skinpack/char_99999_unknown.ab"
        val mod = LibraryMod(ModInfo("old", "Old", characters = listOf("char_99999_unknown"), files = listOf(ModFile(path, logical = path))), ModState())
        val known = setOf("char_002_amiya")
        assertEquals(CategoryCount(0, 0), categoryCount(listOf(mod), Category.OPERATORS, known))
        assertEquals(CategoryCount(1, 1), categoryCount(listOf(mod), Category.OTHER, known))
        assertEquals(path, subjectsOf(listOf(mod), Category.OTHER, known).single().logical)
    }

    @Test
    fun sharedLegacyModsCountOnceAndExposeEveryFile() {
        val paths = listOf("avg/characters/avg_002_amiya_1.ab", "avg/characters/avg_002_amiya_2.ab", "avg/imgs/story.ab")
        val mods = listOf(LibraryMod(
            ModInfo("shared", "Shared", characters = listOf("char_002_amiya", "char_002_amiya", "char_103_angel", "unknown"),
                files = paths.map { ModFile(it, logical = it) }),
            ModState(),
        ))
        assertEquals(CategoryCount(2, 1), categoryCount(mods, Category.OPERATORS, setOf("char_002_amiya", "char_103_angel")))
        assertEquals(CategoryCount(2, 1), categoryCount(mods, Category.STORY, emptySet()))
        assertEquals(CategoryCount(1, 1), categoryCount(mods, Category.CG, emptySet()))
        assertEquals(paths[1], subjectOf(mods, paths[1])?.logical)
        assertEquals(ContentTypes.CG, subjectOf(mods, paths[2])?.type)
    }

    @Test
    fun resourcesWithoutAKnownOperatorRemainReachable() {
        val path = "skinpack/char_99999_unknown.ab"
        val mod = LibraryMod(ModInfo("unknown", "Unknown", files = listOf(ModFile(path, logical = path))), ModState())
        assertEquals(path, subjectsOf(listOf(mod), Category.OTHER).single().logical)
        assertTrue(subjectsOf(listOf(mod.copy(info = mod.info.copy(characters = listOf("char_99999_unknown")))), Category.OTHER).isEmpty())
    }

    @Test
    fun legacyRawPortraitKeepsItsKnownGamePathInListsAndDetails() {
        val path = "avg/characters/avg_1037_amiya3_1.ab"
        val mods = listOf(
            LibraryMod(
                ModInfo("legacy", "Portrait", files = listOf(ModFile(path, logical = path, kind = FileKind.RAW))),
                ModState(enabled = true),
            ),
        )

        val listed = subjectsOf(mods, Category.STORY).single()
        assertEquals(path, listed.key)
        assertEquals(path, listed.logical)
        assertEquals(ContentTypes.STORY, listed.type)
        assertTrue(subjectsOf(mods, Category.OTHER).isEmpty())

        val detail = subjectOf(mods, listed.key)!!
        assertEquals(path, detail.logical)
        assertEquals(ContentTypes.STORY, detail.type)
        assertEquals(1, detail.enabled)
    }
}
