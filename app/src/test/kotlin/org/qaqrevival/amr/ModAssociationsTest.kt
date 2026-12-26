package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.game.AbInfo
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.library.*
import org.qaqrevival.amr.work.ApplySelections
import org.qaqrevival.amr.work.Choice
import java.io.File
import kotlin.io.path.createTempDirectory

class ModAssociationsTest {
    private val chen = Operator("char_1013_chen2", "假日威龙陈")
    private val skadi = Operator("char_1012_skadi2", "浊心斯卡蒂")
    private val roster = listOf(chen, skadi)
    private val fallback = ResourceCatalog()

    private fun portrait(key: String, name: String, stale: String) = ModInfo(
        key, key, characters = listOf(stale),
        file = ModFile("$name.ab", logical = "avg/characters/$name.ab"),
    )

    @Test
    fun catalogEditsTargetOnlyDependentsAndReplaceOldOwners() {
        val lookup = ModAssociations()
        lookup.configure(roster, fallback, null)
        val a = lookup.attach(portrait("chen", "avg_1013_spchen_1", skadi.id))
        val b = lookup.attach(portrait("b", "avg_npc_083", skadi.id))
        assertEquals(listOf(chen.id), a.characters)
        assertTrue(b.characters.isEmpty())
        val mapped = ResourceCatalog(portraitOwners = mapOf("avg_npc_083" to chen.id))
        assertEquals(setOf("b"), lookup.configure(roster, mapped, null))
        val updated = lookup.attach(b)
        assertEquals(listOf(chen.id), updated.characters)
        assertTrue(lookup.configure(roster, mapped, null).isEmpty())
        assertEquals(setOf("b"), lookup.configure(roster, fallback, null))
        assertTrue(lookup.attach(updated).characters.isEmpty())
        lookup.forget("chen")
        assertTrue(lookup.configure(listOf(skadi), fallback, null).isEmpty())
    }

    @Test
    fun absentPortraitStaysInLibraryAndFollowsEachClientsList() = runBlocking {
        val dir = createTempDirectory("amr-availability").toFile()
        try {
            val library = ModLibrary(File(dir, "library"), File(dir, "state.json"))
            val selections = ApplySelections(library)
            val present = portrait("ok", "avg_npc_1644_1", "")
            val missing = portrait("gone", "avg_npc_761_1", "")
            val path = present.file.logical!!
            val second = missing.file.logical!!
            val known = mapOf(path to AbInfo(path.replace(".ab", ".735776.ab"), "m", 5))
            val current = GameIndex("v", null, known)
            library.add(missing)
            assertFalse(library.get("gone")!!.absent)
            library.configure(roster, fallback, current)
            library.add(present)
            assertTrue(library.get("gone")!!.absent)
            val ids = listOf("gone", "ok")
            assertEquals(listOf("ok"), usableIds(library.mods.value, ids))
            assertEquals(setOf(path), selections.save(Choice(ids)) { "unexpected pending" })
            assertEquals(listOf("ok"), library.chosen().map { it.id })
            assertTrue(selections.save(Choice(listOf("gone"))) { "unexpected pending" }.isEmpty())
            library.configure(roster, fallback, null)
            assertFalse(library.get("gone")!!.absent)
            library.configure(roster, fallback, current)
            library.load()
            assertTrue(library.get("gone")!!.absent)
            library.configure(roster, fallback, GameIndex("next", null, known + (second to AbInfo(second, "b", 6))))
            assertEquals(ids, usableIds(library.mods.value, ids))
            assertFalse(library.get("gone")!!.inUse)
            library.configure(roster, fallback, GameIndex("other", null, mapOf(second to AbInfo(second, "b", 6))))
            assertTrue(library.get("ok")!!.absent)
            selections.save(Choice(emptyList(), listOf("ok"))) { "unexpected pending" }
            assertTrue(library.chosen().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unresolvedFilesBecomeReachableOnNewListingWithoutReadingBundles() = runBlocking {
        val dir = createTempDirectory("amr-lookup").toFile()
        try {
            val library = ModLibrary(File(dir, "library"), File(dir, "state.json"))
            val mod = ModInfo("later", "Later", file = ModFile("missing.ab", origin = "pack/avg_1013_spchen_1.ab"),
                warnings = listOf(ModWarning(ModWarning.UNRESOLVED)))
            val listed = "avg/characters/avg_1012_skadisp_1.ab"
            val entries = mapOf(listed to AbInfo(listed, "s", 4))
            library.configure(roster, fallback, GameIndex("v", null, entries))
            library.add(mod)
            library.add(portrait("other", "avg_1012_skadisp_1", chen.id))
            library.choose(listOf("other"))
            val other = library.get("other")
            val path = "avg/characters/avg_1013_spchen_1.ab"
            val next = GameIndex("v2", null, entries + (path to AbInfo(path, "m", 3)))
            assertEquals(1, library.configure(roster, fallback, next))
            assertSame(other, library.get("other"))
            val fixed = library.get("later")!!.info
            assertEquals(listOf(chen.id), fixed.characters)
            assertEquals(listOf(ContentTypes.STORY), fixed.tags)
            assertEquals(path, fixed.file.logical)
            assertTrue(fixed.warnings.isEmpty())
            assertEquals(0, library.configure(roster, fallback, next))
        } finally {
            dir.deleteRecursively()
        }
    }
}
