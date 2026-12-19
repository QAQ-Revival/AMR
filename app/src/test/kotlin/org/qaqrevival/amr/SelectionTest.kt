package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.ui.toggleVisibleSelection

class SelectionTest {
    @Test
    fun equalCountsAcrossFiltersDoNotMeanEverythingIsSelected() {
        val selected = setOf("old-a", "old-b")
        val visible = setOf("new-a", "new-b")
        val all = toggleVisibleSelection(selected, visible)
        assertEquals(selected + visible, all)
        assertEquals(selected, toggleVisibleSelection(all, visible))
        assertEquals(selected, toggleVisibleSelection(selected, emptySet()))
    }
}
