package org.qaqrevival.amr.unity

import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.unity.spine.*

class SpineColorTest {
    @Test
    fun laterTimelineUsesSetupColourBeforeItsFirstFrame() {
        val data = SkeletonData("3.8")
        data.bones += BoneData(0, "root", null)
        data.slots += SlotData(0, "bag", data.bones.first())
        val skeleton = Skeleton(data)
        val fade = ColorTimeline(1, 0, false).apply { setFrame(0, 0f, 0xffffff00.toInt(), 0) }
        val restore = ColorTimeline(1, 0, false).apply { setFrame(0, 1f, -1, 0) }
        fade.apply(skeleton, .5f, 1f, false)
        restore.apply(skeleton, .5f, .4f, false)
        assertEquals(0f, skeleton.slots.first().color[3])
        restore.apply(skeleton, .5f, 1f, false)
        assertEquals(1f, skeleton.slots.first().color[3])
    }
}
