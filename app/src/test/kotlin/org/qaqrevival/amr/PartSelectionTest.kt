package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.library.*

class PartSelectionTest {
    private val logical = "skinpack/char_377_gdglow.ab"
    private val art = "art:char_377_gdglow_summer#12"
    private val battle = "battle:char_377_gdglow_summer#12"
    private val base = "base:char_377_gdglow_summer#12"

    private fun mod(id: String, vararg parts: String, inUse: Boolean = false, file: String = logical) =
        LibraryMod(ModInfo(id, id, file = ModFile("$id.ab", file, sha1 = "abc"), parts = parts.toList()), inUse)

    @Test
    fun aVersionTakesItsPartAndLeavesTheOthersAlone() {
        val mods = listOf(mod("a", art, inUse = true), mod("b", art), mod("c", battle, inUse = true), mod("d", art, file = "skinpack/other.ab", inUse = true))
        assertEquals(setOf("b", "c", "d"), choose(mods, listOf("b")))
        assertEquals(setOf("c", "d"), choose(mods, emptyList(), listOf("a")))
        // Of two for the same part the later one stays.
        assertEquals(setOf("b", "c", "d"), choose(mods, listOf("a", "b")))
    }

    @Test
    fun partsThatShareWhatAVersionChangesSwitchTogether() {
        val mods = listOf(mod("both", base, battle), mod("battle", battle, inUse = true), mod("base", base, inUse = true), mod("art", art, inUse = true))
        assertEquals(setOf("both", "art"), choose(mods, listOf("both")))
        val used = mods.map { it.copy(inUse = it.id == "both") }
        // Taking one of the two parts back gives up the pair: half of it is never left in the game.
        assertEquals(setOf("battle"), choose(used, listOf("battle")))
        val slots = partSlots(used)
        assertEquals(listOf("both", "battle"), slots.single { it.key == battle }.offers.map { it.id })
        assertEquals("both", slots.single { it.key == base }.chosen?.id)
        assertNull(slots.single { it.key == art }.chosen)
    }

    @Test
    fun aWholeFileAndItsPartsExcludeEachOther() {
        val mods = listOf(mod("whole", inUse = true), mod("a", art), mod("b", battle))
        assertEquals(setOf("a"), choose(mods, listOf("a")))
        assertEquals(setOf("whole"), choose(mods.map { it.copy(inUse = it.id != "whole") }, listOf("whole")))
    }

    @Test
    fun everyPartTheGameHasIsListedWithWhatThereIsForIt() {
        val known = listOf(PartRef(logical, art), PartRef(logical, battle), PartRef(logical, base))
        val slots = partSlots(listOf(mod("a", art), mod("raw")), known)
        assertEquals(setOf(art, battle, base), slots.map { it.key }.toSet())
        // One that could not be told apart yet is offered by every part of its file.
        assertEquals(listOf("a", "raw"), slots.single { it.key == art }.offers.map { it.id })
        assertEquals(listOf("raw"), slots.single { it.key == base }.offers.map { it.id })
        assertTrue(slots.none { it.key == WHOLE_FILE })
    }
}
