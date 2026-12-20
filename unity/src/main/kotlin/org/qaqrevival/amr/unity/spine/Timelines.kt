package org.qaqrevival.amr.unity.spine

import kotlin.math.abs
import kotlin.math.sign

/**
 * Keyframed changes. The player resets the skeleton to its setup pose every frame and then
 * applies animations on top, so each timeline only blends from the current pose toward its keyed
 * value by [alpha] ("replace" in Spine's terms). Keys before the first frame leave the pose alone.
 */
sealed interface Timeline {
    val lastTime: Float
    fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean)
}

/** Index (into [frames]) of the first key after [time], for keys of [step] values. */
internal fun search(frames: FloatArray, time: Float, step: Int): Int {
    var low = 0
    var high = frames.size / step - 2
    if (high <= 0) return step
    var current = high ushr 1
    while (true) {
        if (frames[(current + 1) * step] <= time) low = current + 1 else high = current
        if (low == high) return (low + 1) * step
        current = (low + high) ushr 1
    }
}

sealed class CurveTimeline(frameCount: Int) : Timeline {
    private val curves = FloatArray(((frameCount - 1).coerceAtLeast(0)) * BEZIER_SIZE)

    fun setStepped(frame: Int) {
        curves[frame * BEZIER_SIZE] = STEPPED
    }

    fun setCurve(frame: Int, cx1: Float, cy1: Float, cx2: Float, cy2: Float) {
        val tmpx = (-cx1 * 2 + cx2) * 0.03f
        val tmpy = (-cy1 * 2 + cy2) * 0.03f
        val dddfx = ((cx1 - cx2) * 3 + 1) * 0.006f
        val dddfy = ((cy1 - cy2) * 3 + 1) * 0.006f
        var ddfx = tmpx * 2 + dddfx
        var ddfy = tmpy * 2 + dddfy
        var dfx = cx1 * 0.3f + tmpx + dddfx * 0.16666667f
        var dfy = cy1 * 0.3f + tmpy + dddfy * 0.16666667f
        var i = frame * BEZIER_SIZE
        curves[i++] = BEZIER
        var x = dfx
        var y = dfy
        val n = i + BEZIER_SIZE - 1
        while (i < n) {
            curves[i] = x
            curves[i + 1] = y
            dfx += ddfx
            dfy += ddfy
            ddfx += dddfx
            ddfy += dddfy
            x += dfx
            y += dfy
            i += 2
        }
    }

    fun curvePercent(frame: Int, percentIn: Float): Float {
        val percent = percentIn.coerceIn(0f, 1f)
        var i = frame * BEZIER_SIZE
        if (i >= curves.size) return percent
        val type = curves[i]
        if (type == LINEAR) return percent
        if (type == STEPPED) return 0f
        i++
        var x = 0f
        val start = i
        val n = i + BEZIER_SIZE - 1
        while (i < n) {
            x = curves[i]
            if (x >= percent) {
                if (i == start) return curves[i + 1] * percent / x
                val prevX = curves[i - 2]
                val prevY = curves[i - 1]
                return prevY + (curves[i + 1] - prevY) * (percent - prevX) / (x - prevX)
            }
            i += 2
        }
        val y = curves[i - 1]
        return y + (1 - y) * (percent - x) / (1 - x)
    }

    companion object {
        const val LINEAR = 0f
        const val STEPPED = 1f
        const val BEZIER = 2f
        const val BEZIER_SIZE = 10 * 2 - 1
    }
}

class RotateTimeline(frameCount: Int, val boneIndex: Int) : CurveTimeline(frameCount) {
    val frames = FloatArray(frameCount * 2)
    override val lastTime get() = frames[frames.size - 2]

    fun setFrame(frame: Int, time: Float, degrees: Float) {
        frames[frame * 2] = time
        frames[frame * 2 + 1] = degrees
    }

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val bone = skeleton.bones[boneIndex]
        if (!bone.active) return
        val frames = frames
        if (time < frames[0]) return
        var r: Float
        if (time >= frames[frames.size - 2]) {
            r = frames[frames.size - 1]
        } else {
            val frame = search(frames, time, 2)
            val prevRotation = frames[frame - 1]
            val frameTime = frames[frame]
            val percent = curvePercent((frame shr 1) - 1, 1 - (time - frameTime) / (frames[frame - 2] - frameTime))
            r = frames[frame + 1] - prevRotation
            r = prevRotation + wrapDegrees(r) * percent
        }
        r += bone.data.rotation - bone.rotation
        bone.rotation += wrapDegrees(r) * alpha
    }
}

/** Translate, scale and shear share one layout: time, x, y. */
class BoneTimeline(frameCount: Int, val boneIndex: Int, val kind: Kind) : CurveTimeline(frameCount) {
    enum class Kind { TRANSLATE, SCALE, SHEAR }

    val frames = FloatArray(frameCount * 3)
    override val lastTime get() = frames[frames.size - 3]

    fun setFrame(frame: Int, time: Float, x: Float, y: Float) {
        frames[frame * 3] = time
        frames[frame * 3 + 1] = x
        frames[frame * 3 + 2] = y
    }

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val bone = skeleton.bones[boneIndex]
        if (!bone.active) return
        val frames = frames
        if (time < frames[0]) return
        var x: Float
        var y: Float
        if (time >= frames[frames.size - 3]) {
            x = frames[frames.size - 2]
            y = frames[frames.size - 1]
        } else {
            val frame = search(frames, time, 3)
            x = frames[frame - 2]
            y = frames[frame - 1]
            val frameTime = frames[frame]
            val percent = curvePercent(frame / 3 - 1, 1 - (time - frameTime) / (frames[frame - 3] - frameTime))
            x += (frames[frame + 1] - x) * percent
            y += (frames[frame + 2] - y) * percent
        }
        val data = bone.data
        when (kind) {
            Kind.TRANSLATE -> {
                bone.x += (data.x + x - bone.x) * alpha
                bone.y += (data.y + y - bone.y) * alpha
            }
            Kind.SHEAR -> {
                bone.shearX += (data.shearX + x - bone.shearX) * alpha
                bone.shearY += (data.shearY + y - bone.shearY) * alpha
            }
            Kind.SCALE -> {
                x *= data.scaleX
                y *= data.scaleY
                if (alpha == 1f) {
                    bone.scaleX = x
                    bone.scaleY = y
                } else if (mixingOut) {
                    val bx = bone.scaleX
                    val by = bone.scaleY
                    bone.scaleX = bx + (abs(x) * sign(bx) - bx) * alpha
                    bone.scaleY = by + (abs(y) * sign(by) - by) * alpha
                } else {
                    val bx = abs(bone.scaleX) * sign(x)
                    val by = abs(bone.scaleY) * sign(y)
                    bone.scaleX = bx + (x - bx) * alpha
                    bone.scaleY = by + (y - by) * alpha
                }
            }
        }
    }
}

class ColorTimeline(frameCount: Int, val slotIndex: Int, val twoColor: Boolean) : CurveTimeline(frameCount) {
    private val entries = if (twoColor) 8 else 5
    val frames = FloatArray(frameCount * entries)
    override val lastTime get() = frames[frames.size - entries]

    fun setFrame(frame: Int, time: Float, light: Int, dark: Int) {
        val i = frame * entries
        frames[i] = time
        frames[i + 1] = ((light ushr 24) and 0xFF) / 255f
        frames[i + 2] = ((light ushr 16) and 0xFF) / 255f
        frames[i + 3] = ((light ushr 8) and 0xFF) / 255f
        frames[i + 4] = (light and 0xFF) / 255f
        if (twoColor) {
            frames[i + 5] = ((dark ushr 16) and 0xFF) / 255f
            frames[i + 6] = ((dark ushr 8) and 0xFF) / 255f
            frames[i + 7] = (dark and 0xFF) / 255f
        }
    }

    private val values = FloatArray(7)

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val slot = skeleton.slots[slotIndex]
        if (!slot.bone.active) return
        val frames = frames
        if (time < frames[0]) {
            // A second colour timeline on the same slot overrides an earlier
            // one even before its first key. Keep the source pose during fades.
            if (alpha == 1f) {
                slot.data.color.copyInto(slot.color)
                if (twoColor) slot.data.darkColor?.copyInto(slot.darkColor!!)
            }
            return
        }
        val count = entries - 1
        if (time >= frames[frames.size - entries]) {
            val i = frames.size - entries
            for (k in 0 until count) values[k] = frames[i + 1 + k]
        } else {
            val frame = search(frames, time, entries)
            val frameTime = frames[frame]
            val percent = curvePercent(frame / entries - 1, 1 - (time - frameTime) / (frames[frame - entries] - frameTime))
            for (k in 0 until count) {
                val prev = frames[frame - entries + 1 + k]
                values[k] = prev + (frames[frame + 1 + k] - prev) * percent
            }
        }
        val color = slot.color
        if (alpha == 1f) {
            for (k in 0 until 4) color[k] = values[k]
        } else {
            for (k in 0 until 4) color[k] += (values[k] - color[k]) * alpha
        }
        val dark = slot.darkColor
        if (twoColor && dark != null) {
            for (k in 0 until 3) dark[k] = if (alpha == 1f) values[4 + k] else dark[k] + (values[4 + k] - dark[k]) * alpha
        }
    }
}

class AttachmentTimeline(frameCount: Int, val slotIndex: Int) : Timeline {
    val frames = FloatArray(frameCount)
    val names = arrayOfNulls<String>(frameCount)
    override val lastTime get() = frames[frames.size - 1]

    fun setFrame(frame: Int, time: Float, name: String?) {
        frames[frame] = time
        names[frame] = name
    }

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val slot = skeleton.slots[slotIndex]
        if (!slot.bone.active || mixingOut) return
        val frames = frames
        if (time < frames[0]) return
        val index = if (time >= frames[frames.size - 1]) frames.size - 1 else search(frames, time, 1) - 1
        val name = names[index]
        slot.setAttachment(name?.let { skeleton.getAttachment(slotIndex, it) })
    }
}

class DeformTimeline(frameCount: Int, val slotIndex: Int, val attachment: VertexAttachment) : CurveTimeline(frameCount) {
    val frames = FloatArray(frameCount)
    val vertices = arrayOfNulls<FloatArray>(frameCount)
    override val lastTime get() = frames[frames.size - 1]

    fun setFrame(frame: Int, time: Float, deform: FloatArray) {
        frames[frame] = time
        vertices[frame] = deform
    }

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val slot = skeleton.slots[slotIndex]
        if (!slot.bone.active) return
        val current = slot.attachment as? VertexAttachment ?: return
        if (current.deformAttachment !== attachment) return
        val frames = frames
        if (time < frames[0]) {
            // Binary exports can key the same path twice. The later timeline
            // owns its setup shape until its first key, except during a mix.
            if (alpha == 1f) slot.deformSize = 0
            return
        }
        val vertexCount = vertices[0]!!.size
        val hadDeform = slot.deformSize == vertexCount
        val deform = slot.ensureDeform(vertexCount)
        if (!hadDeform) {
            // Blend from the setup shape: unweighted vertices start at the setup positions, weighted offsets at zero.
            val setup = if (attachment.bones == null) attachment.vertices else null
            for (i in 0 until vertexCount) deform[i] = setup?.get(i) ?: 0f
        }
        if (time >= frames[frames.size - 1]) {
            val last = vertices[frames.size - 1]!!
            if (alpha == 1f) last.copyInto(deform, 0, 0, vertexCount)
            else for (i in 0 until vertexCount) deform[i] += (last[i] - deform[i]) * alpha
            return
        }
        val frame = search(frames, time, 1)
        val prevVertices = vertices[frame - 1]!!
        val nextVertices = vertices[frame]!!
        val frameTime = frames[frame]
        val percent = curvePercent(frame - 1, 1 - (time - frameTime) / (frames[frame - 1] - frameTime))
        if (alpha == 1f) {
            for (i in 0 until vertexCount) {
                val prev = prevVertices[i]
                deform[i] = prev + (nextVertices[i] - prev) * percent
            }
        } else {
            for (i in 0 until vertexCount) {
                val prev = prevVertices[i]
                deform[i] += (prev + (nextVertices[i] - prev) * percent - deform[i]) * alpha
            }
        }
    }
}

class DrawOrderTimeline(frameCount: Int) : Timeline {
    val frames = FloatArray(frameCount)
    val drawOrders = arrayOfNulls<IntArray>(frameCount)
    override val lastTime get() = frames[frames.size - 1]

    fun setFrame(frame: Int, time: Float, drawOrder: IntArray?) {
        frames[frame] = time
        drawOrders[frame] = drawOrder
    }

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        if (mixingOut) return
        val frames = frames
        if (time < frames[0]) return
        val frame = if (time >= frames[frames.size - 1]) frames.size - 1 else search(frames, time, 1) - 1
        val order = drawOrders[frame]
        val drawOrder = skeleton.drawOrder
        val slots = skeleton.slots
        if (order == null) {
            for (i in slots.indices) drawOrder[i] = slots[i]
        } else {
            for (i in order.indices) drawOrder[i] = slots[order[i]]
        }
    }
}

class IkConstraintTimeline(frameCount: Int, val constraintIndex: Int) : CurveTimeline(frameCount) {
    val frames = FloatArray(frameCount * 6)
    override val lastTime get() = frames[frames.size - 6]

    fun setFrame(frame: Int, time: Float, mix: Float, softness: Float, bendDirection: Int, compress: Boolean, stretch: Boolean) {
        val i = frame * 6
        frames[i] = time
        frames[i + 1] = mix
        frames[i + 2] = softness
        frames[i + 3] = bendDirection.toFloat()
        frames[i + 4] = if (compress) 1f else 0f
        frames[i + 5] = if (stretch) 1f else 0f
    }

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val c = skeleton.ikConstraints[constraintIndex]
        if (!c.active) return
        val frames = frames
        if (time < frames[0]) return
        val i: Int
        var mix: Float
        var softness: Float
        if (time >= frames[frames.size - 6]) {
            i = frames.size - 6
            mix = frames[i + 1]
            softness = frames[i + 2]
        } else {
            val frame = search(frames, time, 6)
            i = frame - 6
            mix = frames[i + 1]
            softness = frames[i + 2]
            val frameTime = frames[frame]
            val percent = curvePercent(frame / 6 - 1, 1 - (time - frameTime) / (frames[frame - 6] - frameTime))
            mix += (frames[frame + 1] - mix) * percent
            softness += (frames[frame + 2] - softness) * percent
        }
        c.mix += (mix - c.mix) * alpha
        c.softness += (softness - c.softness) * alpha
        if (!mixingOut) {
            c.bendDirection = frames[i + 3].toInt()
            c.compress = frames[i + 4] != 0f
            c.stretch = frames[i + 5] != 0f
        }
    }
}

class TransformConstraintTimeline(frameCount: Int, val constraintIndex: Int) : CurveTimeline(frameCount) {
    val frames = FloatArray(frameCount * 5)
    override val lastTime get() = frames[frames.size - 5]

    fun setFrame(frame: Int, time: Float, rotate: Float, translate: Float, scale: Float, shear: Float) {
        val i = frame * 5
        frames[i] = time; frames[i + 1] = rotate; frames[i + 2] = translate; frames[i + 3] = scale; frames[i + 4] = shear
    }

    private val values = FloatArray(4)

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val c = skeleton.transformConstraints[constraintIndex]
        if (!c.active) return
        if (!interpolate(frames, 5, time, values)) return
        c.rotateMix += (values[0] - c.rotateMix) * alpha
        c.translateMix += (values[1] - c.translateMix) * alpha
        c.scaleMix += (values[2] - c.scaleMix) * alpha
        c.shearMix += (values[3] - c.shearMix) * alpha
    }
}

class PathConstraintTimeline(frameCount: Int, val constraintIndex: Int, val kind: Kind) : CurveTimeline(frameCount) {
    enum class Kind { POSITION, SPACING, MIX }

    private val entries = if (kind == Kind.MIX) 3 else 2
    val frames = FloatArray(frameCount * entries)
    override val lastTime get() = frames[frames.size - entries]

    fun setFrame(frame: Int, time: Float, a: Float, b: Float = 0f) {
        val i = frame * entries
        frames[i] = time
        frames[i + 1] = a
        if (entries == 3) frames[i + 2] = b
    }

    private val values = FloatArray(2)

    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) {
        val c = skeleton.pathConstraints[constraintIndex]
        if (!c.active) return
        if (!interpolate(frames, entries, time, values)) return
        when (kind) {
            Kind.POSITION -> c.position += (values[0] - c.position) * alpha
            Kind.SPACING -> c.spacing += (values[0] - c.spacing) * alpha
            Kind.MIX -> {
                c.rotateMix += (values[0] - c.rotateMix) * alpha
                c.translateMix += (values[1] - c.translateMix) * alpha
            }
        }
    }
}

/** Linear-in-curve interpolation of every value after the time; false before the first key. */
private fun CurveTimeline.interpolate(frames: FloatArray, entries: Int, time: Float, out: FloatArray): Boolean {
    if (time < frames[0]) return false
    val count = entries - 1
    if (time >= frames[frames.size - entries]) {
        val i = frames.size - entries
        for (k in 0 until count) out[k] = frames[i + 1 + k]
        return true
    }
    val frame = search(frames, time, entries)
    val frameTime = frames[frame]
    val percent = curvePercent(frame / entries - 1, 1 - (time - frameTime) / (frames[frame - entries] - frameTime))
    for (k in 0 until count) {
        val prev = frames[frame - entries + 1 + k]
        out[k] = prev + (frames[frame + 1 + k] - prev) * percent
    }
    return true
}

/** Events are read so the rest of the file lines up; the viewer does not act on them. */
class EventTimeline(frameCount: Int) : Timeline {
    val frames = FloatArray(frameCount)
    override val lastTime get() = frames[frames.size - 1]
    override fun apply(skeleton: Skeleton, time: Float, alpha: Float, mixingOut: Boolean) = Unit
}
