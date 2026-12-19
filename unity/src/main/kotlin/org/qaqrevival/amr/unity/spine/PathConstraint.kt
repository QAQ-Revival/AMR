package org.qaqrevival.amr.unity.spine

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class PathConstraint(val data: PathConstraintData, skeleton: Skeleton) : Updatable {
    val bones: List<Bone> = data.bones.map { skeleton.bones[it.index] }
    val target: Slot = skeleton.slots[data.target.index]
    var position = data.position
    var spacing = data.spacing
    var rotateMix = data.rotateMix
    var translateMix = data.translateMix
    var active = false

    private var spaces = FloatArray(0)
    private var positions = FloatArray(0)
    private var world = FloatArray(0)
    private var curves = FloatArray(0)
    private var lengths = FloatArray(0)
    private val segments = FloatArray(10)

    fun setToSetupPose() {
        position = data.position; spacing = data.spacing; rotateMix = data.rotateMix; translateMix = data.translateMix
    }

    private fun sized(array: FloatArray, size: Int): FloatArray = if (array.size >= size) array else FloatArray(size)

    override fun update() {
        val attachment = target.attachment as? PathAttachment ?: return
        val rotateMix = rotateMix
        val translateMix = translateMix
        val translate = translateMix > 0
        val rotate = rotateMix > 0
        if (!translate && !rotate) return
        val data = data
        val percentSpacing = data.spacingMode == SpacingMode.PERCENT
        val rotateMode = data.rotateMode
        val tangents = rotateMode == RotateMode.TANGENT
        val scale = rotateMode == RotateMode.CHAIN_SCALE
        val boneCount = bones.size
        val spacesCount = if (tangents) boneCount else boneCount + 1
        spaces = sized(spaces, spacesCount)
        val spaces = spaces
        spaces[0] = 0f
        var lengths: FloatArray? = null
        val spacing = spacing
        if (scale || !percentSpacing) {
            if (scale) {
                this.lengths = sized(this.lengths, boneCount)
                lengths = this.lengths
            }
            val lengthSpacing = data.spacingMode == SpacingMode.LENGTH
            var i = 0
            val n = spacesCount - 1
            while (i < n) {
                val bone = bones[i]
                val setupLength = bone.data.length
                if (setupLength < EPSILON) {
                    if (scale) lengths!![i] = 0f
                    spaces[++i] = 0f
                } else if (percentSpacing) {
                    if (scale) {
                        val x = setupLength * bone.a
                        val y = setupLength * bone.c
                        lengths!![i] = sqrt(x * x + y * y)
                    }
                    spaces[++i] = spacing
                } else {
                    val x = setupLength * bone.a
                    val y = setupLength * bone.c
                    val length = sqrt(x * x + y * y)
                    if (scale) lengths!![i] = length
                    spaces[++i] = (if (lengthSpacing) setupLength + spacing else spacing) * length / setupLength
                }
            }
        } else {
            for (i in 1 until spacesCount) spaces[i] = spacing
        }

        val positions = computeWorldPositions(attachment, spacesCount, tangents, data.positionMode == PositionMode.PERCENT, percentSpacing)
        var boneX = positions[0]
        var boneY = positions[1]
        var offsetRotation = data.offsetRotation
        val tip: Boolean
        if (offsetRotation == 0f) {
            tip = rotateMode == RotateMode.CHAIN
        } else {
            tip = false
            val p = target.bone
            offsetRotation *= if (p.a * p.d - p.b * p.c > 0) DEG_RAD else -DEG_RAD
        }
        var p = 3
        for (i in 0 until boneCount) {
            val bone = bones[i]
            bone.worldX += (boneX - bone.worldX) * translateMix
            bone.worldY += (boneY - bone.worldY) * translateMix
            val x = positions[p]
            val y = positions[p + 1]
            val dx = x - boneX
            val dy = y - boneY
            if (scale) {
                val length = lengths!![i]
                if (length >= EPSILON) {
                    val s = (sqrt(dx * dx + dy * dy) / length - 1) * rotateMix + 1
                    bone.a *= s
                    bone.c *= s
                }
            }
            boneX = x
            boneY = y
            if (rotate) {
                val a = bone.a
                val b = bone.b
                val c = bone.c
                val d = bone.d
                var r: Float = when {
                    tangents -> positions[p - 1]
                    spaces[i + 1] < EPSILON -> positions[p + 2]
                    else -> atan2(dy, dx)
                }
                r -= atan2(c, a)
                if (tip) {
                    val cos = cos(r)
                    val sin = sin(r)
                    val length = bone.data.length
                    boneX += (length * (cos * a - sin * c) - dx) * rotateMix
                    boneY += (length * (sin * a + cos * c) - dy) * rotateMix
                } else {
                    r += offsetRotation
                }
                if (r > PI_F) r -= PI2_F else if (r < -PI_F) r += PI2_F
                r *= rotateMix
                val cos = cos(r)
                val sin = sin(r)
                bone.a = cos * a - sin * c
                bone.b = cos * b - sin * d
                bone.c = sin * a + cos * c
                bone.d = sin * b + cos * d
            }
            bone.appliedValid = false
            p += 3
        }
    }

    private fun computeWorldPositions(path: PathAttachment, spacesCount: Int, tangents: Boolean, percentPosition: Boolean, percentSpacing: Boolean): FloatArray {
        val target = target
        var position = position
        val spaces = spaces
        positions = sized(positions, spacesCount * 3 + 2)
        val out = positions
        val closed = path.closed
        var verticesLength = path.worldVerticesLength
        var curveCount = verticesLength / 6
        var prevCurve = NONE

        if (!path.constantSpeed) {
            val lengths = path.lengths
            curveCount -= if (closed) 1 else 2
            val pathLength = lengths[curveCount]
            if (percentPosition) position *= pathLength
            if (percentSpacing) for (i in 1 until spacesCount) spaces[i] *= pathLength
            world = sized(world, 8)
            val world = world
            var o = 0
            var curve = 0
            for (i in 0 until spacesCount) {
                val space = spaces[i]
                position += space
                var p = position
                if (closed) {
                    p %= pathLength
                    if (p < 0) p += pathLength
                    curve = 0
                } else if (p < 0) {
                    if (prevCurve != BEFORE) {
                        prevCurve = BEFORE
                        path.computeWorldVertices(target, 2, 4, world, 0, 2)
                    }
                    addBeforePosition(p, world, 0, out, o)
                    o += 3
                    continue
                } else if (p > pathLength) {
                    if (prevCurve != AFTER) {
                        prevCurve = AFTER
                        path.computeWorldVertices(target, verticesLength - 6, 4, world, 0, 2)
                    }
                    addAfterPosition(p - pathLength, world, 0, out, o)
                    o += 3
                    continue
                }
                while (true) {
                    val length = lengths[curve]
                    if (p > length) {
                        curve++
                        continue
                    }
                    if (curve == 0) {
                        p /= length
                    } else {
                        val prev = lengths[curve - 1]
                        p = (p - prev) / (length - prev)
                    }
                    break
                }
                if (curve != prevCurve) {
                    prevCurve = curve
                    if (closed && curve == curveCount) {
                        path.computeWorldVertices(target, verticesLength - 4, 4, world, 0, 2)
                        path.computeWorldVertices(target, 0, 4, world, 4, 2)
                    } else {
                        path.computeWorldVertices(target, curve * 6 + 2, 8, world, 0, 2)
                    }
                }
                addCurvePosition(p, world[0], world[1], world[2], world[3], world[4], world[5], world[6], world[7], out, o, tangents || (i > 0 && space < EPSILON))
                o += 3
            }
            return out
        }

        val world: FloatArray
        if (closed) {
            verticesLength += 2
            this.world = sized(this.world, verticesLength)
            world = this.world
            path.computeWorldVertices(target, 2, verticesLength - 4, world, 0, 2)
            path.computeWorldVertices(target, 0, 2, world, verticesLength - 4, 2)
            world[verticesLength - 2] = world[0]
            world[verticesLength - 1] = world[1]
        } else {
            curveCount--
            verticesLength -= 4
            this.world = sized(this.world, verticesLength)
            world = this.world
            path.computeWorldVertices(target, 2, verticesLength, world, 0, 2)
        }

        curves = sized(curves, curveCount)
        val curves = curves
        var pathLength = 0f
        var x1 = world[0]
        var y1 = world[1]
        var cx1 = 0f
        var cy1 = 0f
        var cx2 = 0f
        var cy2 = 0f
        var x2 = 0f
        var y2 = 0f
        var tmpx: Float
        var tmpy: Float
        var dddfx: Float
        var dddfy: Float
        var ddfx: Float
        var ddfy: Float
        var dfx: Float
        var dfy: Float
        var w = 2
        for (i in 0 until curveCount) {
            cx1 = world[w]; cy1 = world[w + 1]; cx2 = world[w + 2]; cy2 = world[w + 3]; x2 = world[w + 4]; y2 = world[w + 5]
            tmpx = (x1 - cx1 * 2 + cx2) * 0.1875f
            tmpy = (y1 - cy1 * 2 + cy2) * 0.1875f
            dddfx = ((cx1 - cx2) * 3 - x1 + x2) * 0.09375f
            dddfy = ((cy1 - cy2) * 3 - y1 + y2) * 0.09375f
            ddfx = tmpx * 2 + dddfx
            ddfy = tmpy * 2 + dddfy
            dfx = (cx1 - x1) * 0.75f + tmpx + dddfx * 0.16666667f
            dfy = (cy1 - y1) * 0.75f + tmpy + dddfy * 0.16666667f
            pathLength += sqrt(dfx * dfx + dfy * dfy)
            dfx += ddfx; dfy += ddfy; ddfx += dddfx; ddfy += dddfy
            pathLength += sqrt(dfx * dfx + dfy * dfy)
            dfx += ddfx; dfy += ddfy
            pathLength += sqrt(dfx * dfx + dfy * dfy)
            dfx += ddfx + dddfx; dfy += ddfy + dddfy
            pathLength += sqrt(dfx * dfx + dfy * dfy)
            curves[i] = pathLength
            x1 = x2
            y1 = y2
            w += 6
        }
        if (percentPosition) position *= pathLength
        else position *= pathLength / path.lengths[curveCount - 1]
        if (percentSpacing) for (i in 1 until spacesCount) spaces[i] *= pathLength

        val segments = segments
        var curveLength = 0f
        var o = 0
        var curve = 0
        var segment = 0
        for (i in 0 until spacesCount) {
            val space = spaces[i]
            position += space
            var p = position
            if (closed) {
                p %= pathLength
                if (p < 0) p += pathLength
                curve = 0
            } else if (p < 0) {
                addBeforePosition(p, world, 0, out, o)
                o += 3
                continue
            } else if (p > pathLength) {
                addAfterPosition(p - pathLength, world, verticesLength - 4, out, o)
                o += 3
                continue
            }
            while (true) {
                val length = curves[curve]
                if (p > length) {
                    curve++
                    continue
                }
                if (curve == 0) {
                    p /= length
                } else {
                    val prev = curves[curve - 1]
                    p = (p - prev) / (length - prev)
                }
                break
            }
            if (curve != prevCurve) {
                prevCurve = curve
                var ii = curve * 6
                x1 = world[ii]; y1 = world[ii + 1]; cx1 = world[ii + 2]; cy1 = world[ii + 3]
                cx2 = world[ii + 4]; cy2 = world[ii + 5]; x2 = world[ii + 6]; y2 = world[ii + 7]
                tmpx = (x1 - cx1 * 2 + cx2) * 0.03f
                tmpy = (y1 - cy1 * 2 + cy2) * 0.03f
                dddfx = ((cx1 - cx2) * 3 - x1 + x2) * 0.006f
                dddfy = ((cy1 - cy2) * 3 - y1 + y2) * 0.006f
                ddfx = tmpx * 2 + dddfx
                ddfy = tmpy * 2 + dddfy
                dfx = (cx1 - x1) * 0.3f + tmpx + dddfx * 0.16666667f
                dfy = (cy1 - y1) * 0.3f + tmpy + dddfy * 0.16666667f
                curveLength = sqrt(dfx * dfx + dfy * dfy)
                segments[0] = curveLength
                ii = 1
                while (ii < 8) {
                    dfx += ddfx; dfy += ddfy; ddfx += dddfx; ddfy += dddfy
                    curveLength += sqrt(dfx * dfx + dfy * dfy)
                    segments[ii] = curveLength
                    ii++
                }
                dfx += ddfx; dfy += ddfy
                curveLength += sqrt(dfx * dfx + dfy * dfy)
                segments[8] = curveLength
                dfx += ddfx + dddfx; dfy += ddfy + dddfy
                curveLength += sqrt(dfx * dfx + dfy * dfy)
                segments[9] = curveLength
                segment = 0
            }
            p *= curveLength
            while (true) {
                val length = segments[segment]
                if (p > length) {
                    segment++
                    continue
                }
                if (segment == 0) {
                    p /= length
                } else {
                    val prev = segments[segment - 1]
                    p = segment + (p - prev) / (length - prev)
                }
                break
            }
            addCurvePosition(p * 0.1f, x1, y1, cx1, cy1, cx2, cy2, x2, y2, out, o, tangents || (i > 0 && space < EPSILON))
            o += 3
        }
        return out
    }

    private fun addBeforePosition(p: Float, temp: FloatArray, i: Int, out: FloatArray, o: Int) {
        val x1 = temp[i]
        val y1 = temp[i + 1]
        val dx = temp[i + 2] - x1
        val dy = temp[i + 3] - y1
        val r = atan2(dy, dx)
        out[o] = x1 + p * cos(r)
        out[o + 1] = y1 + p * sin(r)
        out[o + 2] = r
    }

    private fun addAfterPosition(p: Float, temp: FloatArray, i: Int, out: FloatArray, o: Int) {
        val x1 = temp[i + 2]
        val y1 = temp[i + 3]
        val dx = x1 - temp[i]
        val dy = y1 - temp[i + 1]
        val r = atan2(dy, dx)
        out[o] = x1 + p * cos(r)
        out[o + 1] = y1 + p * sin(r)
        out[o + 2] = r
    }

    private fun addCurvePosition(
        p: Float, x1: Float, y1: Float, cx1: Float, cy1: Float, cx2: Float, cy2: Float, x2: Float, y2: Float,
        out: FloatArray, o: Int, tangents: Boolean,
    ) {
        if (p < EPSILON || p.isNaN()) {
            out[o] = x1
            out[o + 1] = y1
            out[o + 2] = atan2(cy1 - y1, cx1 - x1)
            return
        }
        val tt = p * p
        val ttt = tt * p
        val u = 1 - p
        val uu = u * u
        val uuu = uu * u
        val ut = u * p
        val ut3 = ut * 3
        val uut3 = u * ut3
        val utt3 = ut3 * p
        val x = x1 * uuu + cx1 * uut3 + cx2 * utt3 + x2 * ttt
        val y = y1 * uuu + cy1 * uut3 + cy2 * utt3 + y2 * ttt
        out[o] = x
        out[o + 1] = y
        if (tangents) {
            out[o + 2] = if (p < 0.001f) atan2(cy1 - y1, cx1 - x1)
            else atan2(y - (y1 * uu + cy1 * ut * 2 + cy2 * tt), x - (x1 * uu + cx1 * ut * 2 + cx2 * tt))
        }
    }

    private companion object {
        const val NONE = -1
        const val BEFORE = -2
        const val AFTER = -3
        const val EPSILON = 0.00001f
    }
}
