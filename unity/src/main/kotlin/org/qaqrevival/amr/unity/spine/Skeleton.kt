package org.qaqrevival.amr.unity.spine

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal fun cosDeg(degrees: Float): Float = cos(degrees * DEG_RAD)
internal fun sinDeg(degrees: Float): Float = sin(degrees * DEG_RAD)

/** Wraps an angle in degrees to -180..180 the way the Spine runtimes do. */
internal fun wrapDegrees(r: Float): Float = r - (16384 - (16384.499999999996 - r / 360).toInt()) * 360

interface Updatable {
    fun update()
}

class Bone(val data: BoneData, val skeleton: Skeleton, val parent: Bone?) : Updatable {
    val children = ArrayList<Bone>()
    var x = 0f
    var y = 0f
    var rotation = 0f
    var scaleX = 0f
    var scaleY = 0f
    var shearX = 0f
    var shearY = 0f
    var ax = 0f
    var ay = 0f
    var arotation = 0f
    var ascaleX = 0f
    var ascaleY = 0f
    var ashearX = 0f
    var ashearY = 0f
    var appliedValid = false
    var a = 0f
    var b = 0f
    var c = 0f
    var d = 0f
    var worldX = 0f
    var worldY = 0f
    var sorted = false
    var active = false

    init {
        setToSetupPose()
    }

    override fun update() = updateWorldTransform(x, y, rotation, scaleX, scaleY, shearX, shearY)

    fun updateWorldTransform() = update()

    fun updateWorldTransform(x: Float, y: Float, rotation: Float, scaleX: Float, scaleY: Float, shearX: Float, shearY: Float) {
        ax = x; ay = y; arotation = rotation; ascaleX = scaleX; ascaleY = scaleY; ashearX = shearX; ashearY = shearY
        appliedValid = true
        val skeleton = skeleton
        val parent = parent
        if (parent == null) {
            val rotationY = rotation + 90 + shearY
            val sx = skeleton.scaleX
            val sy = skeleton.scaleY
            a = cosDeg(rotation + shearX) * scaleX * sx
            b = cosDeg(rotationY) * scaleY * sx
            c = sinDeg(rotation + shearX) * scaleX * sy
            d = sinDeg(rotationY) * scaleY * sy
            worldX = x * sx + skeleton.x
            worldY = y * sy + skeleton.y
            return
        }
        var pa = parent.a
        var pb = parent.b
        var pc = parent.c
        var pd = parent.d
        worldX = pa * x + pb * y + parent.worldX
        worldY = pc * x + pd * y + parent.worldY
        when (data.transformMode) {
            TransformMode.NORMAL -> {
                val rotationY = rotation + 90 + shearY
                val la = cosDeg(rotation + shearX) * scaleX
                val lb = cosDeg(rotationY) * scaleY
                val lc = sinDeg(rotation + shearX) * scaleX
                val ld = sinDeg(rotationY) * scaleY
                a = pa * la + pb * lc
                b = pa * lb + pb * ld
                c = pc * la + pd * lc
                d = pc * lb + pd * ld
                return
            }
            TransformMode.ONLY_TRANSLATION -> {
                val rotationY = rotation + 90 + shearY
                a = cosDeg(rotation + shearX) * scaleX
                b = cosDeg(rotationY) * scaleY
                c = sinDeg(rotation + shearX) * scaleX
                d = sinDeg(rotationY) * scaleY
            }
            TransformMode.NO_ROTATION_OR_REFLECTION -> {
                var s = pa * pa + pc * pc
                val prx: Float
                if (s > 0.0001f) {
                    s = abs(pa * pd - pb * pc) / s
                    pa /= skeleton.scaleX
                    pc /= skeleton.scaleY
                    pb = pc * s
                    pd = pa * s
                    prx = atan2(pc, pa) * RAD_DEG
                } else {
                    pa = 0f
                    pc = 0f
                    prx = 90 - atan2(pd, pb) * RAD_DEG
                }
                val rx = rotation + shearX - prx
                val ry = rotation + shearY - prx + 90
                val la = cosDeg(rx) * scaleX
                val lb = cosDeg(ry) * scaleY
                val lc = sinDeg(rx) * scaleX
                val ld = sinDeg(ry) * scaleY
                a = pa * la - pb * lc
                b = pa * lb - pb * ld
                c = pc * la + pd * lc
                d = pc * lb + pd * ld
            }
            TransformMode.NO_SCALE, TransformMode.NO_SCALE_OR_REFLECTION -> {
                val cos = cosDeg(rotation)
                val sin = sinDeg(rotation)
                var za = (pa * cos + pb * sin) / skeleton.scaleX
                var zc = (pc * cos + pd * sin) / skeleton.scaleY
                var s = sqrt(za * za + zc * zc)
                if (s > 0.00001f) s = 1 / s
                za *= s
                zc *= s
                s = sqrt(za * za + zc * zc)
                if (data.transformMode == TransformMode.NO_SCALE &&
                    (pa * pd - pb * pc < 0) != (skeleton.scaleX < 0 != skeleton.scaleY < 0)
                ) s = -s
                val r = PI_F / 2 + atan2(zc, za)
                val zb = cos(r) * s
                val zd = sin(r) * s
                val la = cosDeg(shearX) * scaleX
                val lb = cosDeg(90 + shearY) * scaleY
                val lc = sinDeg(shearX) * scaleX
                val ld = sinDeg(90 + shearY) * scaleY
                a = za * la + zb * lc
                b = za * lb + zb * ld
                c = zc * la + zd * lc
                d = zc * lb + zd * ld
            }
        }
        a *= skeleton.scaleX
        b *= skeleton.scaleX
        c *= skeleton.scaleY
        d *= skeleton.scaleY
    }

    fun setToSetupPose() {
        x = data.x; y = data.y; rotation = data.rotation; scaleX = data.scaleX; scaleY = data.scaleY
        shearX = data.shearX; shearY = data.shearY
    }

    /** Computes the applied transform from the world transform, after a constraint changed the latter. */
    fun updateAppliedTransform() {
        appliedValid = true
        val parent = parent
        if (parent == null) {
            ax = worldX
            ay = worldY
            arotation = atan2(c, a) * RAD_DEG
            ascaleX = sqrt(a * a + c * c)
            ascaleY = sqrt(b * b + d * d)
            ashearX = 0f
            ashearY = atan2(a * b + c * d, a * d - b * c) * RAD_DEG
            return
        }
        val pa = parent.a
        val pb = parent.b
        val pc = parent.c
        val pd = parent.d
        val pid = 1 / (pa * pd - pb * pc)
        if (!pid.isFinite()) {
            ax = x; ay = y; arotation = rotation
            ascaleX = scaleX; ascaleY = scaleY; ashearX = shearX; ashearY = shearY
            return
        }
        val dx = worldX - parent.worldX
        val dy = worldY - parent.worldY
        ax = dx * pd * pid - dy * pb * pid
        ay = dy * pa * pid - dx * pc * pid
        val ia = pid * pd
        val id = pid * pa
        val ib = pid * pb
        val ic = pid * pc
        val ra = ia * a - ib * c
        val rb = ia * b - ib * d
        val rc = id * c - ic * a
        val rd = id * d - ic * b
        ashearX = 0f
        ascaleX = sqrt(ra * ra + rc * rc)
        if (ascaleX > 0.0001f) {
            val det = ra * rd - rb * rc
            ascaleY = det / ascaleX
            ashearY = atan2(ra * rb + rc * rd, det) * RAD_DEG
            arotation = atan2(rc, ra) * RAD_DEG
        } else {
            ascaleX = 0f
            ascaleY = sqrt(rb * rb + rd * rd)
            ashearY = 0f
            arotation = 90 - atan2(rd, rb) * RAD_DEG
        }
    }

    fun localToWorldX(lx: Float, ly: Float): Float = lx * a + ly * b + worldX
    fun localToWorldY(lx: Float, ly: Float): Float = lx * c + ly * d + worldY
}

class Slot(val data: SlotData, val bone: Bone) {
    val color = FloatArray(4)
    val darkColor: FloatArray? = data.darkColor?.let { FloatArray(3) }
    var attachment: Attachment? = null
        private set
    var deform = FloatArray(0)
    var deformSize = 0

    init {
        setToSetupPose()
    }

    fun setAttachment(attachment: Attachment?) {
        if (this.attachment === attachment) return
        val old = this.attachment
        if (attachment !is VertexAttachment || old !is VertexAttachment || attachment.deformAttachment !== old.deformAttachment) deformSize = 0
        this.attachment = attachment
    }

    fun ensureDeform(size: Int): FloatArray {
        if (deform.size < size) deform = FloatArray(size)
        deformSize = size
        return deform
    }

    fun setToSetupPose() {
        data.color.copyInto(color)
        data.darkColor?.copyInto(darkColor!!)
        val name = data.attachmentName
        if (name == null) {
            setAttachment(null)
        } else {
            attachment = null
            setAttachment(bone.skeleton.getAttachment(data.index, name))
        }
        deformSize = 0
    }
}

class IkConstraint(val data: IkConstraintData, skeleton: Skeleton) : Updatable {
    val bones: List<Bone> = data.bones.map { skeleton.bones[it.index] }
    val target: Bone = skeleton.bones[data.target.index]
    var mix = data.mix
    var softness = data.softness
    var bendDirection = data.bendDirection
    var compress = data.compress
    var stretch = data.stretch
    var active = false

    fun setToSetupPose() {
        mix = data.mix; softness = data.softness; bendDirection = data.bendDirection; compress = data.compress; stretch = data.stretch
    }

    override fun update() {
        when (bones.size) {
            1 -> apply1(bones[0], target.worldX, target.worldY, compress, stretch, data.uniform, mix)
            2 -> apply2(bones[0], bones[1], target.worldX, target.worldY, bendDirection, stretch, softness, mix)
        }
    }

    private fun apply1(bone: Bone, targetX: Float, targetY: Float, compress: Boolean, stretch: Boolean, uniform: Boolean, alpha: Float) {
        if (!bone.appliedValid) bone.updateAppliedTransform()
        val p = bone.parent ?: return
        var pa = p.a
        var pb = p.b
        val pc = p.c
        var pd = p.d
        var rotationIK = -bone.ashearX - bone.arotation
        var tx: Float
        var ty: Float
        when (bone.data.transformMode) {
            TransformMode.ONLY_TRANSLATION -> {
                tx = targetX - bone.worldX
                ty = targetY - bone.worldY
            }
            else -> {
                if (bone.data.transformMode == TransformMode.NO_ROTATION_OR_REFLECTION) {
                    val s = abs(pa * pd - pb * pc) / (pa * pa + pc * pc)
                    val sa = pa / bone.skeleton.scaleX
                    val sc = pc / bone.skeleton.scaleY
                    pb = -sc * s * bone.skeleton.scaleX
                    pd = sa * s * bone.skeleton.scaleY
                    rotationIK += atan2(sc, sa) * RAD_DEG
                    pa = sa * bone.skeleton.scaleX
                }
                val x = targetX - p.worldX
                val y = targetY - p.worldY
                val d = pa * pd - pb * pc
                if (d == 0f || !d.isFinite()) return
                tx = (x * pd - y * pb) / d - bone.ax
                ty = (y * pa - x * pc) / d - bone.ay
            }
        }
        rotationIK += atan2(ty, tx) * RAD_DEG
        if (bone.ascaleX < 0) rotationIK += 180f
        if (rotationIK > 180) rotationIK -= 360f else if (rotationIK < -180) rotationIK += 360f
        var sx = bone.ascaleX
        var sy = bone.ascaleY
        if (compress || stretch) {
            if (bone.data.transformMode == TransformMode.NO_SCALE || bone.data.transformMode == TransformMode.NO_SCALE_OR_REFLECTION) {
                tx = targetX - bone.worldX
                ty = targetY - bone.worldY
            }
            val b = bone.data.length * sx
            val dd = sqrt(tx * tx + ty * ty)
            if ((compress && dd < b) || (stretch && dd > b) && b > 0.0001f) {
                val s = (dd / b - 1) * alpha + 1
                sx *= s
                if (uniform) sy *= s
            }
        }
        bone.updateWorldTransform(bone.ax, bone.ay, bone.arotation + rotationIK * alpha, sx, sy, bone.ashearX, bone.ashearY)
    }

    private fun apply2(parent: Bone, child: Bone, targetX: Float, targetY: Float, bendDir: Int, stretch: Boolean, softnessIn: Float, alpha: Float) {
        if (alpha == 0f) {
            child.updateWorldTransform()
            return
        }
        if (!parent.appliedValid) parent.updateAppliedTransform()
        if (!child.appliedValid) child.updateAppliedTransform()
        val px = parent.ax
        val py = parent.ay
        var psx = parent.ascaleX
        var sx = psx
        var psy = parent.ascaleY
        var csx = child.ascaleX
        val os1: Int
        var s2: Int
        val os2: Int
        if (psx < 0) { psx = -psx; os1 = 180; s2 = -1 } else { os1 = 0; s2 = 1 }
        if (psy < 0) { psy = -psy; s2 = -s2 }
        if (csx < 0) { csx = -csx; os2 = 180 } else os2 = 0
        val cx = child.ax
        val cy: Float
        val cwx: Float
        val cwy: Float
        var a = parent.a
        var b = parent.b
        var c = parent.c
        var d = parent.d
        val u = abs(psx - psy) <= 0.0001f
        if (!u) {
            cy = 0f
            cwx = a * cx + parent.worldX
            cwy = c * cx + parent.worldY
        } else {
            cy = child.ay
            cwx = a * cx + b * cy + parent.worldX
            cwy = c * cx + d * cy + parent.worldY
        }
        val pp = parent.parent ?: return
        a = pp.a; b = pp.b; c = pp.c; d = pp.d
        val id = 1 / (a * d - b * c)
        if (!id.isFinite()) { child.update(); return }
        var x = cwx - pp.worldX
        var y = cwy - pp.worldY
        val dx = (x * d - y * b) * id - px
        val dy = (y * a - x * c) * id - py
        val l1 = sqrt(dx * dx + dy * dy)
        var l2 = child.data.length * csx
        var a1: Float
        var a2: Float
        if (l1 < 0.0001f) {
            apply1(parent, targetX, targetY, false, stretch, false, alpha)
            child.updateWorldTransform(cx, cy, 0f, child.ascaleX, child.ascaleY, child.ashearX, child.ashearY)
            return
        }
        x = targetX - pp.worldX
        y = targetY - pp.worldY
        var tx = (x * d - y * b) * id - px
        var ty = (y * a - x * c) * id - py
        var dd = tx * tx + ty * ty
        var softness = softnessIn
        if (softness != 0f) {
            softness *= psx * (csx + 1) / 2
            val td = sqrt(dd)
            val sd = td - l1 - l2 * psx + softness
            if (sd > 0) {
                var p = min(1f, sd / (softness * 2)) - 1
                p = (sd - softness * (1 - p * p)) / td
                tx -= p * tx
                ty -= p * ty
                dd = tx * tx + ty * ty
            }
        }
        outer@ do {
            if (u) {
                l2 *= psx
                var cos = (dd - l1 * l1 - l2 * l2) / (2 * l1 * l2)
                if (cos < -1) cos = -1f
                else if (cos > 1) {
                    cos = 1f
                    if (stretch) sx *= (sqrt(dd) / (l1 + l2) - 1) * alpha + 1
                }
                a2 = acos(cos) * bendDir
                a = l1 + l2 * cos
                b = l2 * sin(a2)
                a1 = atan2(ty * a - tx * b, tx * a + ty * b)
            } else {
                a = psx * l2
                b = psy * l2
                val aa = a * a
                val bb = b * b
                val ta = atan2(ty, tx)
                c = bb * l1 * l1 + aa * dd - aa * bb
                val c1 = -2 * bb * l1
                val c2 = bb - aa
                d = c1 * c1 - 4 * c2 * c
                if (d >= 0) {
                    var q = sqrt(d)
                    if (c1 < 0) q = -q
                    q = -(c1 + q) / 2
                    val r0 = q / c2
                    val r1 = c / q
                    val r = if (abs(r0) < abs(r1)) r0 else r1
                    if (r * r <= dd) {
                        y = sqrt(dd - r * r) * bendDir
                        a1 = ta - atan2(y, r)
                        a2 = atan2(y / psy, (r - l1) / psx)
                        break@outer
                    }
                }
                var minAngle = PI_F
                var minX = l1 - a
                var minDist = minX * minX
                var minY = 0f
                var maxAngle = 0f
                var maxX = l1 + a
                var maxDist = maxX * maxX
                var maxY = 0f
                c = -a * l1 / (aa - bb)
                if (c >= -1 && c <= 1) {
                    c = acos(c)
                    x = a * cos(c) + l1
                    y = b * sin(c)
                    d = x * x + y * y
                    if (d < minDist) { minAngle = c; minDist = d; minX = x; minY = y }
                    if (d > maxDist) { maxAngle = c; maxDist = d; maxX = x; maxY = y }
                }
                if (dd <= (minDist + maxDist) / 2) {
                    a1 = ta - atan2(minY * bendDir, minX)
                    a2 = minAngle * bendDir
                } else {
                    a1 = ta - atan2(maxY * bendDir, maxX)
                    a2 = maxAngle * bendDir
                }
            }
        } while (false)
        if (!a1.isFinite() || !a2.isFinite()) { child.update(); return }
        val os = atan2(cy, cx) * s2
        var rotation = parent.arotation
        a1 = (a1 - os) * RAD_DEG + os1 - rotation
        if (a1 > 180) a1 -= 360f else if (a1 < -180) a1 += 360f
        parent.updateWorldTransform(px, py, rotation + a1 * alpha, sx, parent.ascaleY, 0f, 0f)
        rotation = child.arotation
        a2 = ((a2 + os) * RAD_DEG - child.ashearX) * s2 + os2 - rotation
        if (a2 > 180) a2 -= 360f else if (a2 < -180) a2 += 360f
        child.updateWorldTransform(cx, cy, rotation + a2 * alpha, child.ascaleX, child.ascaleY, child.ashearX, child.ashearY)
    }
}

class TransformConstraint(val data: TransformConstraintData, skeleton: Skeleton) : Updatable {
    val bones: List<Bone> = data.bones.map { skeleton.bones[it.index] }
    val target: Bone = skeleton.bones[data.target.index]
    var rotateMix = data.rotateMix
    var translateMix = data.translateMix
    var scaleMix = data.scaleMix
    var shearMix = data.shearMix
    var active = false

    fun setToSetupPose() {
        rotateMix = data.rotateMix; translateMix = data.translateMix; scaleMix = data.scaleMix; shearMix = data.shearMix
    }

    override fun update() {
        if (data.local) {
            if (data.relative) applyRelativeLocal() else applyAbsoluteLocal()
        } else {
            if (data.relative) applyRelativeWorld() else applyAbsoluteWorld()
        }
    }

    private fun rotate(bone: Bone, r: Float) {
        val cos = cos(r)
        val sin = sin(r)
        val a = bone.a
        val b = bone.b
        val c = bone.c
        val d = bone.d
        bone.a = cos * a - sin * c
        bone.b = cos * b - sin * d
        bone.c = sin * a + cos * c
        bone.d = sin * b + cos * d
    }

    private fun wrapRadians(r: Float): Float = if (r > PI_F) r - PI2_F else if (r < -PI_F) r + PI2_F else r

    private fun applyAbsoluteWorld() {
        val target = target
        val ta = target.a
        val tb = target.b
        val tc = target.c
        val td = target.d
        val degRadReflect = if (ta * td - tb * tc > 0) DEG_RAD else -DEG_RAD
        val offsetRotation = data.offsetRotation * degRadReflect
        val offsetShearY = data.offsetShearY * degRadReflect
        for (bone in bones) {
            var modified = false
            if (rotateMix != 0f) {
                val r = wrapRadians(atan2(tc, ta) - atan2(bone.c, bone.a) + offsetRotation) * rotateMix
                rotate(bone, r)
                modified = true
            }
            if (translateMix != 0f) {
                val wx = target.localToWorldX(data.offsetX, data.offsetY)
                val wy = target.localToWorldY(data.offsetX, data.offsetY)
                bone.worldX += (wx - bone.worldX) * translateMix
                bone.worldY += (wy - bone.worldY) * translateMix
                modified = true
            }
            if (scaleMix > 0) {
                var s = sqrt(bone.a * bone.a + bone.c * bone.c)
                var ts = sqrt(ta * ta + tc * tc)
                if (s != 0f) s = (s + (ts - s + data.offsetScaleX) * scaleMix) / s
                bone.a *= s
                bone.c *= s
                s = sqrt(bone.b * bone.b + bone.d * bone.d)
                ts = sqrt(tb * tb + td * td)
                if (s != 0f) s = (s + (ts - s + data.offsetScaleY) * scaleMix) / s
                bone.b *= s
                bone.d *= s
                modified = true
            }
            if (shearMix > 0) {
                val b = bone.b
                val d = bone.d
                val by = atan2(d, b)
                var r = wrapRadians(atan2(td, tb) - atan2(tc, ta) - (by - atan2(bone.c, bone.a)))
                r = by + (r + offsetShearY) * shearMix
                val s = sqrt(b * b + d * d)
                bone.b = cos(r) * s
                bone.d = sin(r) * s
                modified = true
            }
            if (modified) bone.appliedValid = false
        }
    }

    private fun applyRelativeWorld() {
        val target = target
        val ta = target.a
        val tb = target.b
        val tc = target.c
        val td = target.d
        val degRadReflect = if (ta * td - tb * tc > 0) DEG_RAD else -DEG_RAD
        val offsetRotation = data.offsetRotation * degRadReflect
        val offsetShearY = data.offsetShearY * degRadReflect
        for (bone in bones) {
            var modified = false
            if (rotateMix != 0f) {
                rotate(bone, wrapRadians(atan2(tc, ta) + offsetRotation) * rotateMix)
                modified = true
            }
            if (translateMix != 0f) {
                val wx = target.localToWorldX(data.offsetX, data.offsetY)
                val wy = target.localToWorldY(data.offsetX, data.offsetY)
                bone.worldX += wx * translateMix
                bone.worldY += wy * translateMix
                modified = true
            }
            if (scaleMix > 0) {
                var s = (sqrt(ta * ta + tc * tc) - 1 + data.offsetScaleX) * scaleMix + 1
                bone.a *= s
                bone.c *= s
                s = (sqrt(tb * tb + td * td) - 1 + data.offsetScaleY) * scaleMix + 1
                bone.b *= s
                bone.d *= s
                modified = true
            }
            if (shearMix > 0) {
                var r = wrapRadians(atan2(td, tb) - atan2(tc, ta))
                val b = bone.b
                val d = bone.d
                r = atan2(d, b) + (r - PI_F / 2 + offsetShearY) * shearMix
                val s = sqrt(b * b + d * d)
                bone.b = cos(r) * s
                bone.d = sin(r) * s
                modified = true
            }
            if (modified) bone.appliedValid = false
        }
    }

    private fun applyAbsoluteLocal() {
        val target = target
        if (!target.appliedValid) target.updateAppliedTransform()
        for (bone in bones) {
            if (!bone.appliedValid) bone.updateAppliedTransform()
            var rotation = bone.arotation
            if (rotateMix != 0f) rotation += wrapDegrees(target.arotation - rotation + data.offsetRotation) * rotateMix
            var x = bone.ax
            var y = bone.ay
            if (translateMix != 0f) {
                x += (target.ax - x + data.offsetX) * translateMix
                y += (target.ay - y + data.offsetY) * translateMix
            }
            var scaleX = bone.ascaleX
            var scaleY = bone.ascaleY
            if (scaleMix != 0f) {
                if (scaleX > 0.00001f) scaleX = (scaleX + (target.ascaleX - scaleX + data.offsetScaleX) * scaleMix) / scaleX
                if (scaleY > 0.00001f) scaleY = (scaleY + (target.ascaleY - scaleY + data.offsetScaleY) * scaleMix) / scaleY
            }
            var shearY = bone.ashearY
            if (shearMix != 0f) shearY += wrapDegrees(target.ashearY - shearY + data.offsetShearY) * shearMix
            bone.updateWorldTransform(x, y, rotation, scaleX, scaleY, bone.ashearX, shearY)
        }
    }

    private fun applyRelativeLocal() {
        val target = target
        if (!target.appliedValid) target.updateAppliedTransform()
        for (bone in bones) {
            if (!bone.appliedValid) bone.updateAppliedTransform()
            var rotation = bone.arotation
            if (rotateMix != 0f) rotation += (target.arotation + data.offsetRotation) * rotateMix
            var x = bone.ax
            var y = bone.ay
            if (translateMix != 0f) {
                x += (target.ax + data.offsetX) * translateMix
                y += (target.ay + data.offsetY) * translateMix
            }
            var scaleX = bone.ascaleX
            var scaleY = bone.ascaleY
            if (scaleMix != 0f) {
                if (scaleX > 0.00001f) scaleX *= (target.ascaleX - 1 + data.offsetScaleX) * scaleMix + 1
                if (scaleY > 0.00001f) scaleY *= (target.ascaleY - 1 + data.offsetScaleY) * scaleMix + 1
            }
            var shearY = bone.ashearY
            if (shearMix != 0f) shearY += (target.ashearY + data.offsetShearY) * shearMix
            bone.updateWorldTransform(x, y, rotation, scaleX, scaleY, bone.ashearX, shearY)
        }
    }
}

class Skeleton(val data: SkeletonData) {
    val bones: List<Bone>
    val slots: List<Slot>
    val drawOrder: ArrayList<Slot>
    val ikConstraints: List<IkConstraint>
    val transformConstraints: List<TransformConstraint>
    val pathConstraints: List<PathConstraint>
    var skin: Skin? = null
        private set
    val color = floatArrayOf(1f, 1f, 1f, 1f)
    var x = 0f
    var y = 0f
    var scaleX = 1f
    var scaleY = 1f
    private val updateCache = ArrayList<Updatable>()
    private val updateCacheReset = ArrayList<Bone>()

    init {
        val created = ArrayList<Bone>(data.bones.size)
        for (boneData in data.bones) {
            val parent = boneData.parent?.let { created[it.index] }
            val bone = Bone(boneData, this, parent)
            parent?.children?.add(bone)
            created += bone
        }
        bones = created
        slots = data.slots.map { Slot(it, bones[it.boneData.index]) }
        drawOrder = ArrayList(slots)
        ikConstraints = data.ikConstraints.map { IkConstraint(it, this) }
        transformConstraints = data.transformConstraints.map { TransformConstraint(it, this) }
        pathConstraints = data.pathConstraints.map { PathConstraint(it, this) }
        updateCache()
    }

    fun getAttachment(slotIndex: Int, name: String): Attachment? =
        skin?.get(slotIndex, name) ?: data.defaultSkin?.get(slotIndex, name)

    fun setSkin(newSkin: Skin?) {
        if (newSkin === skin) return
        if (newSkin != null) {
            for ((i, slot) in slots.withIndex()) {
                val name = slot.data.attachmentName ?: continue
                newSkin.get(i, name)?.let { slot.setAttachment(it) }
            }
        }
        skin = newSkin
        updateCache()
    }

    fun setToSetupPose() {
        setBonesToSetupPose()
        setSlotsToSetupPose()
    }

    fun setBonesToSetupPose() {
        for (bone in bones) bone.setToSetupPose()
        for (c in ikConstraints) c.setToSetupPose()
        for (c in transformConstraints) c.setToSetupPose()
        for (c in pathConstraints) c.setToSetupPose()
    }

    fun setSlotsToSetupPose() {
        drawOrder.clear()
        drawOrder.addAll(slots)
        for (slot in slots) slot.setToSetupPose()
    }

    fun updateWorldTransform() {
        for (bone in updateCacheReset) {
            bone.ax = bone.x; bone.ay = bone.y; bone.arotation = bone.rotation; bone.ascaleX = bone.scaleX
            bone.ascaleY = bone.scaleY; bone.ashearX = bone.shearX; bone.ashearY = bone.shearY
            bone.appliedValid = true
        }
        for (u in updateCache) u.update()
    }

    fun updateCache() {
        updateCache.clear()
        updateCacheReset.clear()
        for (bone in bones) {
            bone.sorted = bone.data.skinRequired
            bone.active = !bone.sorted
        }
        skin?.let { skin ->
            for (boneData in skin.bones) {
                var bone: Bone? = bones[boneData.index]
                while (bone != null) {
                    bone.sorted = false
                    bone.active = true
                    bone = bone.parent
                }
            }
        }
        val constraintCount = ikConstraints.size + transformConstraints.size + pathConstraints.size
        outer@ for (i in 0 until constraintCount) {
            for (c in ikConstraints) if (c.data.order == i) { sortIk(c); continue@outer }
            for (c in transformConstraints) if (c.data.order == i) { sortTransform(c); continue@outer }
            for (c in pathConstraints) if (c.data.order == i) { sortPath(c); continue@outer }
        }
        for (bone in bones) sortBone(bone)
    }

    private fun constraintActive(data: ConstraintData): Boolean =
        !data.skinRequired || skin?.constraints?.contains(data) == true

    private fun sortIk(constraint: IkConstraint) {
        constraint.active = constraint.target.active && constraintActive(constraint.data)
        if (!constraint.active) return
        sortBone(constraint.target)
        val constrained = constraint.bones
        val parent = constrained.first()
        sortBone(parent)
        if (constrained.size > 1) {
            val child = constrained.last()
            if (!updateCache.contains(child)) updateCacheReset += child
        }
        updateCache += constraint
        sortReset(parent.children)
        constrained.last().sorted = true
    }

    private fun sortTransform(constraint: TransformConstraint) {
        constraint.active = constraint.target.active && constraintActive(constraint.data)
        if (!constraint.active) return
        sortBone(constraint.target)
        val constrained = constraint.bones
        if (constraint.data.local) {
            for (child in constrained) {
                child.parent?.let { sortBone(it) }
                if (!updateCache.contains(child)) updateCacheReset += child
            }
        } else {
            for (bone in constrained) sortBone(bone)
        }
        updateCache += constraint
        for (bone in constrained) sortReset(bone.children)
        for (bone in constrained) bone.sorted = true
    }

    private fun sortPath(constraint: PathConstraint) {
        constraint.active = constraint.target.bone.active && constraintActive(constraint.data)
        if (!constraint.active) return
        val slot = constraint.target
        val slotIndex = slot.data.index
        val slotBone = slot.bone
        skin?.let { sortPathAttachments(it, slotIndex, slotBone) }
        data.defaultSkin?.takeIf { it !== skin }?.let { sortPathAttachments(it, slotIndex, slotBone) }
        sortPathAttachment(slot.attachment, slotBone)
        val constrained = constraint.bones
        for (bone in constrained) sortBone(bone)
        updateCache += constraint
        for (bone in constrained) sortReset(bone.children)
        for (bone in constrained) bone.sorted = true
    }

    private fun sortPathAttachments(skin: Skin, slotIndex: Int, slotBone: Bone) {
        for (attachment in skin.attachmentsOf(slotIndex)) sortPathAttachment(attachment, slotBone)
    }

    private fun sortPathAttachment(attachment: Attachment?, slotBone: Bone) {
        if (attachment !is PathAttachment) return
        val pathBones = attachment.bones
        if (pathBones == null) {
            sortBone(slotBone)
        } else {
            var i = 0
            while (i < pathBones.size) {
                var nn = pathBones[i++]
                nn += i
                while (i < nn) sortBone(bones[pathBones[i++]])
            }
        }
    }

    private fun sortBone(bone: Bone) {
        if (bone.sorted) return
        bone.parent?.let { sortBone(it) }
        bone.sorted = true
        updateCache += bone
    }

    private fun sortReset(children: List<Bone>) {
        for (bone in children) {
            if (!bone.active) continue
            if (bone.sorted) sortReset(bone.children)
            bone.sorted = false
        }
    }
}
