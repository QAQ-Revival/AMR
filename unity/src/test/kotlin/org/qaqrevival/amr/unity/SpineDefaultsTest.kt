package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.unity.merge.SpineDefaults

class SpineDefaultsTest {
    @Test fun onlyAbsentDefaultsMatch() {
        val before = mapOf("mix" to listOf(mapOf("fade" to .2f)), "_front" to emptyMap<String, Any>())
        val after = mapOf("mix" to listOf(mapOf("fade" to .2f, "illegalSourceAnimName" to "")),
            "_front" to mapOf("specialPoint16" to mapOf("m_FileID" to 0, "m_PathID" to 0L)),
            "_baseMultiAlpha" to .5f, "useAppliedLocalScale" to false)
        assertTrue(SpineDefaults.same(before, after))
        assertTrue(SpineDefaults.same(after, before))
        assertFalse(SpineDefaults.same(before, after + ("_baseMultiAlpha" to .6f)))
        assertFalse(SpineDefaults.same(before, after + ("tintBlack" to false)))
        assertFalse(SpineDefaults.same(before, after + ("_front" to mapOf("specialPoint16" to mapOf("m_FileID" to 0, "m_PathID" to 2L)))))
        assertFalse(SpineDefaults.same(before, after + ("mix" to listOf(mapOf("fade" to .25f)))))
    }
}