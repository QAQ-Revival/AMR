package org.qaqrevival.amr.unity

import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.unity.spine.*

class SpineColorTest {
    @Test
    fun laterDeformTrackResetsTheEarlierPathBeforeItsFirstKey() {
        val data = SkeletonData("3.8")
        data.bones += BoneData(0, "root", null)
        data.slots += SlotData(0, "line", data.bones.first())
        val skeleton = Skeleton(data)
        val path = PathAttachment("line").apply { vertices = floatArrayOf(1f, 2f) }
        val slot = skeleton.slots.first()
        slot.setAttachment(path)
        val timeline = DeformTimeline(1, 0, path)
        timeline.setFrame(0, 0f, floatArrayOf(3f, 4f))
        timeline.apply(skeleton, 1f, 1f, false)
        assertEquals(2, slot.deformSize)
        val second = DeformTimeline(1, 0, path)
        second.setFrame(0, 2f, floatArrayOf(5f, 6f))
        second.apply(skeleton, 1f, 1f, false)
        assertEquals(0, slot.deformSize)
        second.apply(skeleton, 2f, 1f, false)
        assertEquals(5f, slot.deform[0])
    }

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
