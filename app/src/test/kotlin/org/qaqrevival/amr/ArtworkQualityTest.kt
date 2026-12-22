package org.qaqrevival.amr

import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.core.AppSettings
import org.qaqrevival.amr.core.ArtworkQuality
import org.qaqrevival.amr.core.QualityScope

class ArtworkQualityTest {
    @Test fun nestedSwitchesNeverOverwriteChildExceptions() {
        val master = QualityScope()
        val operator = QualityScope(setOf("char_1016_agoat2", "char_180_amgoat"))
        val file = "chararts/char_1016_agoat2.ab"
        val outfit = QualityScope(logical = file)
        val default = outfit.copy(part = "art:char_1016_agoat2_1")
        val elite = outfit.copy(part = "art:char_1016_agoat2_2")
        val other = QualityScope(logical = "skinpack/char_003_kalts.ab")
        var settings = AppSettings().quality
        for (scope in listOf(master, operator, outfit, default, elite, other)) assertTrue(settings.active(scope))
        settings = settings.with(elite, false)
        assertTrue(settings.active(default))
        assertFalse(settings.active(elite))
        settings = settings.with(operator, false).with(master, false)
        assertFalse(settings.active(other))
        assertFalse(settings.parentEnabled(elite))
        settings = settings.with(master, true)
        assertTrue(settings.active(other))
        assertFalse(settings.active(default))
        assertFalse(settings.permits("arts/dynchars/char_180_amgoat_1.ab"))
        settings = settings.with(operator, true).with(outfit, false).with(outfit, true)
        assertTrue(settings.active(default))
        assertFalse(settings.active(elite))
        assertEquals(setOf(elite.part), settings.excluded(file))
        assertTrue(settings.with(elite, true).active(elite))
    }

    @Test fun storyAliasAndFormAreOwnedByTheirOperator() {
        val scope = QualityScope(setOf("char_003_kalts"))
        val settings = ArtworkQuality().with(scope, false)
        assertTrue(scope.matches("avg/characters/char_003_kaltsn07_1.ab"))
        assertFalse(settings.permits("avg/characters/char_003_kaltsn07_1.ab"))
        assertFalse(settings.permits("skinpack/char_003_kalts.ab"))
        assertTrue(settings.permits("chararts/char_003_kalts2.ab"))
    }
}
