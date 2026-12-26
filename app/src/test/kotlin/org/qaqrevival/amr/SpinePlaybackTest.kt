package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.core.AppSettings
import org.qaqrevival.amr.ui.viewer.SpinePlayback
import org.qaqrevival.amr.unity.assets.ObjectRef
import org.qaqrevival.amr.unity.assets.SpineEntry
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.spine.Animation
import org.qaqrevival.amr.unity.spine.BoneData
import org.qaqrevival.amr.unity.spine.BoneTimeline
import org.qaqrevival.amr.unity.spine.SkeletonData
import org.qaqrevival.amr.viewer.LoadedSpine

class SpinePlaybackTest {
    private fun playback(looping: Boolean = false): SpinePlayback {
        val data = SkeletonData("3.8")
        data.bones += BoneData(0, "root", null)
        fun animation(name: String, duration: Float, from: Float, to: Float) {
            val timeline = BoneTimeline(2, 0, BoneTimeline.Kind.TRANSLATE).apply {
                setFrame(0, 0f, from, 0f)
                setFrame(1, duration, to, 0f)
            }
            data.animations += Animation(name, listOf(timeline), duration)
        }
        animation("Move", 1f, 0f, 100f)
        animation("Short", 0.05f, 200f, 200f)
        data.animations += Animation("Still", emptyList(), 0f)
        val entry = SpineEntry("sample", SpineRole.OTHER, ObjectRef(0, 1), ObjectRef(0, 2), emptyList(), "Move")
        return SpinePlayback(LoadedSpine(entry, data, emptyList()), looping)
    }

    @Test
    fun reopeningSharesFramingButNotAnimationState() {
        val first = playback()
        val framing = first.spine.measureBounds()
        first.tick(0.5f)
        first.pause()
        val second = SpinePlayback(first.spine)
        assertTrue(framing === second.bounds)
        assertTrue(second.playing)
        assertEquals(0f, second.time, 0f)
        second.tick(0.25f)
        assertEquals(50f, first.animator.skeleton.bones.single().x, 0.001f)
        assertEquals(25f, second.animator.skeleton.bones.single().x, 0.001f)
    }

    @Test
    fun defaultStopsOnTheLastPoseAndPlayRestartsIt() {
        assertFalse(AppSettings().repeatAnimations)
        val playback = playback()
        playback.tick(2f)
        assertFalse(playback.playing)
        assertEquals(1f, playback.time, 0f)
        assertEquals(100f, playback.animator.skeleton.bones.single().x, 0.001f)
        val frame = playback.frame
        playback.tick(1f)
        assertEquals(frame, playback.frame)

        playback.resume()
        playback.tick(0.25f)
        assertTrue(playback.playing)
        assertEquals(0.25f, playback.time, 0.001f)
        assertEquals(25f, playback.animator.skeleton.bones.single().x, 0.001f)
    }

    @Test
    fun repeatCanBeChangedWithoutLosingTheVisiblePositionOrManualPause() {
        val playback = playback(looping = true)
        playback.tick(2.25f)
        assertTrue(playback.playing)
        assertEquals(0.25f, playback.time, 0.001f)
        playback.updateLooping(false)
        playback.tick(0.75f)
        assertFalse(playback.playing)
        assertEquals(1f, playback.time, 0f)
        assertEquals(100f, playback.animator.skeleton.bones.single().x, 0.001f)

        playback.updateLooping(true)
        playback.tick(0.25f)
        assertTrue(playback.playing)
        assertEquals(0.25f, playback.time, 0.001f)
        playback.pause()
        playback.updateLooping(false)
        playback.tick(0.5f)
        assertFalse(playback.playing)
        assertEquals(0.25f, playback.time, 0.001f)
    }

    @Test
    fun switchingAfterTheEndBlendsFromTheFinalPoseAndFinishesShortAnimations() {
        val playback = playback()
        playback.tick(1f)
        playback.play("Short")
        playback.tick(0f)
        assertEquals(100f, playback.animator.skeleton.bones.single().x, 0.001f)
        playback.tick(0.06f)
        assertFalse(playback.playing)
        assertEquals(0.05f, playback.time, 0f)
        assertEquals(200f, playback.animator.skeleton.bones.single().x, 0.001f)
    }

    @Test
    fun zeroDurationPoseStopsWithoutInvalidProgress() {
        val playback = playback(looping = true)
        playback.play("Still")
        playback.tick(1f)
        assertFalse(playback.playing)
        assertEquals(0f, playback.time, 0f)
    }
}
