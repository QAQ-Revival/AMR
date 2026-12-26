package org.qaqrevival.amr.unity.spine

import kotlin.math.cos
import kotlin.math.sin

/*
 * The setup data of a Spine 3.8 skeleton, as SkeletonBinary reads it. Field meanings follow the
 * Spine runtimes; this is a reimplementation from the file format, not a port of their code.
 */

enum class TransformMode { NORMAL, ONLY_TRANSLATION, NO_ROTATION_OR_REFLECTION, NO_SCALE, NO_SCALE_OR_REFLECTION }
enum class BlendMode { NORMAL, ADDITIVE, MULTIPLY, SCREEN }
enum class PositionMode { FIXED, PERCENT }
enum class SpacingMode { LENGTH, FIXED, PERCENT }
enum class RotateMode { TANGENT, CHAIN, CHAIN_SCALE }

class BoneData(val index: Int, val name: String, val parent: BoneData?) {
    var length = 0f
    var x = 0f
    var y = 0f
    var rotation = 0f
    var scaleX = 1f
    var scaleY = 1f
    var shearX = 0f
    var shearY = 0f
    var transformMode = TransformMode.NORMAL
    var skinRequired = false
}

class SlotData(val index: Int, val name: String, val boneData: BoneData) {
    /** r, g, b, a in 0..1. */
    val color = floatArrayOf(1f, 1f, 1f, 1f)
    var darkColor: FloatArray? = null
    var attachmentName: String? = null
    var blendMode = BlendMode.NORMAL
}

sealed class ConstraintData(val name: String) {
    var order = 0
    var skinRequired = false
}

class IkConstraintData(name: String) : ConstraintData(name) {
    val bones = ArrayList<BoneData>()
    lateinit var target: BoneData
    var mix = 1f
    var softness = 0f
    var bendDirection = 1
    var compress = false
    var stretch = false
    var uniform = false
}

class TransformConstraintData(name: String) : ConstraintData(name) {
    val bones = ArrayList<BoneData>()
    lateinit var target: BoneData
    var rotateMix = 0f
    var translateMix = 0f
    var scaleMix = 0f
    var shearMix = 0f
    var offsetRotation = 0f
    var offsetX = 0f
    var offsetY = 0f
    var offsetScaleX = 0f
    var offsetScaleY = 0f
    var offsetShearY = 0f
    var relative = false
    var local = false
}

class PathConstraintData(name: String) : ConstraintData(name) {
    val bones = ArrayList<BoneData>()
    lateinit var target: SlotData
    var positionMode = PositionMode.FIXED
    var spacingMode = SpacingMode.LENGTH
    var rotateMode = RotateMode.TANGENT
    var offsetRotation = 0f
    var position = 0f
    var spacing = 0f
    var rotateMix = 0f
    var translateMix = 0f
}

class EventData(val name: String)

// ---- attachments ---------------------------------------------------------------------------

sealed class Attachment(val name: String)

/** Scratch shared by the meshes of one skeleton reader. Bone counts vary
 * per vertex, so grow as we read instead of boxing every index and weight. */
internal class VertexWeights {
    private var bones = IntArray(64)
    private var weights = FloatArray(192)

    inline fun read(attachment: VertexAttachment, count: Int, int: () -> Int, float: () -> Float) {
        var bi = 0
        var wi = 0
        repeat(count) {
            val influences = int()
            if (bi == bones.size) bones = bones.copyOf(bi * 2)
            bones[bi++] = influences
            repeat(influences) {
                if (bi == bones.size) bones = bones.copyOf(bi * 2)
                if (wi == weights.size) weights = weights.copyOf(wi * 2)
                bones[bi++] = int()
                weights[wi++] = float()
                weights[wi++] = float()
                weights[wi++] = float()
            }
        }
        attachment.vertices = weights.copyOf(wi)
        attachment.bones = bones.copyOf(bi)
    }
}

sealed class VertexAttachment(name: String) : Attachment(name) {
    /** Per vertex: bone count, then that many bone indices; null when the vertices are not weighted. */
    var bones: IntArray? = null
    /** Unweighted: x, y per vertex. Weighted: x, y, weight per bone of each vertex. */
    var vertices: FloatArray = FloatArray(0)
    var worldVerticesLength = 0
    /** Deform keys of this attachment's slot apply when the slot shows an attachment with this one. */
    var deformAttachment: VertexAttachment = this

    fun computeWorldVertices(slot: Slot, start: Int, count: Int, out: FloatArray, offset: Int, stride: Int) {
        val end = offset + (count shr 1) * stride
        val deform = slot.deform
        val deformSize = slot.deformSize
        val bones = this.bones
        if (bones == null) {
            val vertices = if (deformSize > 0) deform else this.vertices
            val bone = slot.bone
            val x = bone.worldX
            val y = bone.worldY
            val a = bone.a
            val b = bone.b
            val c = bone.c
            val d = bone.d
            var v = start
            var w = offset
            while (w < end) {
                val vx = vertices[v]
                val vy = vertices[v + 1]
                out[w] = vx * a + vy * b + x
                out[w + 1] = vx * c + vy * d + y
                v += 2
                w += stride
            }
            return
        }
        var v = 0
        var skip = 0
        var i = 0
        while (i < start) {
            val n = bones[v]
            v += n + 1
            skip += n
            i += 2
        }
        val skeletonBones = slot.bone.skeleton.bones
        var w = offset
        var b = skip * 3
        var f = skip shl 1
        val vertices = this.vertices
        while (w < end) {
            var wx = 0f
            var wy = 0f
            var n = bones[v++]
            n += v
            while (v < n) {
                val bone = skeletonBones[bones[v]]
                var vx = vertices[b]
                var vy = vertices[b + 1]
                val weight = vertices[b + 2]
                if (deformSize > 0) {
                    vx += deform[f]
                    vy += deform[f + 1]
                }
                wx += (vx * bone.a + vy * bone.b + bone.worldX) * weight
                wy += (vx * bone.c + vy * bone.d + bone.worldY) * weight
                v++
                b += 3
                f += 2
            }
            out[w] = wx
            out[w + 1] = wy
            w += stride
        }
    }
}

class RegionAttachment(name: String, val path: String) : Attachment(name) {
    var x = 0f
    var y = 0f
    var scaleX = 1f
    var scaleY = 1f
    var rotation = 0f
    var width = 0f
    var height = 0f
    val color = floatArrayOf(1f, 1f, 1f, 1f)
    var region: AtlasRegion? = null
        private set

    /** Corner offsets from the bone, in the order bottom-right, bottom-left, top-left, top-right. */
    val offset = FloatArray(8)
    /** Texture coordinates of the same corners, 0..1 with v going down the page. */
    val uvs = FloatArray(8)

    fun setRegion(region: AtlasRegion) {
        this.region = region
        val u = region.u
        val v = region.v
        val u2 = region.u2
        val v2 = region.v2
        when (region.degrees) {
            90 -> {
                uvs[0] = u2; uvs[1] = v
                uvs[2] = u2; uvs[3] = v2
                uvs[4] = u; uvs[5] = v2
                uvs[6] = u; uvs[7] = v
            }
            180 -> {
                uvs[0] = u; uvs[1] = v
                uvs[2] = u2; uvs[3] = v
                uvs[4] = u2; uvs[5] = v2
                uvs[6] = u; uvs[7] = v2
            }
            270 -> {
                uvs[0] = u; uvs[1] = v2
                uvs[2] = u; uvs[3] = v
                uvs[4] = u2; uvs[5] = v
                uvs[6] = u2; uvs[7] = v2
            }
            else -> {
                uvs[0] = u2; uvs[1] = v2
                uvs[2] = u; uvs[3] = v2
                uvs[4] = u; uvs[5] = v
                uvs[6] = u2; uvs[7] = v
            }
        }
        updateOffset()
    }

    fun updateOffset() {
        val region = region ?: return
        val regionScaleX = width / region.originalWidth * scaleX
        val regionScaleY = height / region.originalHeight * scaleY
        val localX = -width / 2 * scaleX + region.offsetX * regionScaleX
        val localY = -height / 2 * scaleY + region.offsetY * regionScaleY
        val localX2 = localX + region.width * regionScaleX
        val localY2 = localY + region.height * regionScaleY
        val radians = rotation * DEG_RAD
        val cos = cos(radians)
        val sin = sin(radians)
        val localXCos = localX * cos + x
        val localXSin = localX * sin
        val localYCos = localY * cos + y
        val localYSin = localY * sin
        val localX2Cos = localX2 * cos + x
        val localX2Sin = localX2 * sin
        val localY2Cos = localY2 * cos + y
        val localY2Sin = localY2 * sin
        // bottom-right, bottom-left, top-left, top-right
        offset[0] = localX2Cos - localYSin; offset[1] = localYCos + localX2Sin
        offset[2] = localXCos - localYSin; offset[3] = localYCos + localXSin
        offset[4] = localXCos - localY2Sin; offset[5] = localY2Cos + localXSin
        offset[6] = localX2Cos - localY2Sin; offset[7] = localY2Cos + localX2Sin
    }

    fun computeWorldVertices(bone: Bone, out: FloatArray, offset: Int, stride: Int) {
        val o = this.offset
        val x = bone.worldX
        val y = bone.worldY
        val a = bone.a
        val b = bone.b
        val c = bone.c
        val d = bone.d
        var w = offset
        for (i in 0 until 4) {
            val ox = o[i * 2]
            val oy = o[i * 2 + 1]
            out[w] = ox * a + oy * b + x
            out[w + 1] = ox * c + oy * d + y
            w += stride
        }
    }
}

class MeshAttachment(name: String, val path: String) : VertexAttachment(name) {
    var regionUVs = FloatArray(0)
    var uvs = FloatArray(0)
    var triangles = ShortArray(0)
    var hullLength = 0
    val color = floatArrayOf(1f, 1f, 1f, 1f)
    var region: AtlasRegion? = null
    var parentMesh: MeshAttachment? = null
        set(value) {
            field = value
            if (value != null) {
                bones = value.bones
                vertices = value.vertices
                regionUVs = value.regionUVs
                triangles = value.triangles
                hullLength = value.hullLength
                worldVerticesLength = value.worldVerticesLength
            }
        }

    fun updateUVs() {
        val region = region
        val regionUVs = regionUVs
        if (uvs.size != regionUVs.size) uvs = FloatArray(regionUVs.size)
        val uvs = uvs
        if (region == null) {
            regionUVs.copyInto(uvs)
            return
        }
        // Region coordinates describe the picture before whitespace was stripped.
        val tw = region.pageWidth.toFloat()
        val th = region.pageHeight.toFloat()
        var u = region.u
        var v = region.v
        when (region.degrees) {
            90 -> {
                u -= (region.originalHeight - region.offsetY - region.height) / tw
                v -= (region.originalWidth - region.offsetX - region.width) / th
                val width = region.originalHeight / tw
                val height = region.originalWidth / th
                var i = 0
                while (i < uvs.size) {
                    uvs[i] = u + regionUVs[i + 1] * width
                    uvs[i + 1] = v + (1 - regionUVs[i]) * height
                    i += 2
                }
                return
            }
            180 -> {
                u -= (region.originalWidth - region.offsetX - region.width) / tw
                v -= region.offsetY / th
                val width = region.originalWidth / tw
                val height = region.originalHeight / th
                var i = 0
                while (i < uvs.size) {
                    uvs[i] = u + (1 - regionUVs[i]) * width
                    uvs[i + 1] = v + (1 - regionUVs[i + 1]) * height
                    i += 2
                }
                return
            }
            270 -> {
                u -= region.offsetY / tw
                v -= region.offsetX / th
                val width = region.originalHeight / tw
                val height = region.originalWidth / th
                var i = 0
                while (i < uvs.size) {
                    uvs[i] = u + (1 - regionUVs[i + 1]) * width
                    uvs[i + 1] = v + regionUVs[i] * height
                    i += 2
                }
                return
            }
        }
        u -= region.offsetX / tw
        v -= (region.originalHeight - region.offsetY - region.height) / th
        val width = region.originalWidth / tw
        val height = region.originalHeight / th
        var i = 0
        while (i < uvs.size) {
            uvs[i] = u + regionUVs[i] * width
            uvs[i + 1] = v + regionUVs[i + 1] * height
            i += 2
        }
    }
}

class BoundingBoxAttachment(name: String) : VertexAttachment(name)

class PathAttachment(name: String) : VertexAttachment(name) {
    var closed = false
    var constantSpeed = false
    var lengths = FloatArray(0)
}

class PointAttachment(name: String) : Attachment(name) {
    var x = 0f
    var y = 0f
    var rotation = 0f
}

class ClippingAttachment(name: String) : VertexAttachment(name) {
    var endSlot: SlotData? = null
}

// ---- skins, animations, skeleton data ------------------------------------------------------

class Skin(val name: String) {
    private val attachments = HashMap<Int, LinkedHashMap<String, Attachment>>()
    val bones = ArrayList<BoneData>()
    val constraints = ArrayList<ConstraintData>()

    fun set(slotIndex: Int, name: String, attachment: Attachment) {
        attachments.getOrPut(slotIndex) { LinkedHashMap() }[name] = attachment
    }

    fun get(slotIndex: Int, name: String): Attachment? = attachments[slotIndex]?.get(name)

    fun attachmentsOf(slotIndex: Int): Collection<Attachment> = attachments[slotIndex]?.values.orEmpty()

    fun forEach(action: (slotIndex: Int, name: String, attachment: Attachment) -> Unit) {
        attachments.forEach { (slot, map) -> map.forEach { (name, attachment) -> action(slot, name, attachment) } }
    }
}

class Animation(val name: String, val timelines: List<Timeline>, val duration: Float) {
    fun apply(skeleton: Skeleton, time: Float, loop: Boolean, alpha: Float, mixingOut: Boolean) {
        var t = time
        if (loop && duration > 0f) t %= duration
        for (timeline in timelines) timeline.apply(skeleton, t, alpha, mixingOut)
    }
}

class SkeletonData(val version: String) {
    var hash = ""
    var x = 0f
    var y = 0f
    var width = 0f
    var height = 0f
    var fps = 30f
    val bones = ArrayList<BoneData>()
    val slots = ArrayList<SlotData>()
    val skins = ArrayList<Skin>()
    var defaultSkin: Skin? = null
    val events = ArrayList<EventData>()
    val animations = ArrayList<Animation>()
    val ikConstraints = ArrayList<IkConstraintData>()
    val transformConstraints = ArrayList<TransformConstraintData>()
    val pathConstraints = ArrayList<PathConstraintData>()

    fun findSkin(name: String?): Skin? = skins.firstOrNull { it.name == name }
    fun findAnimation(name: String?): Animation? = animations.firstOrNull { it.name == name }
}

internal const val DEG_RAD = (Math.PI / 180).toFloat()
internal const val RAD_DEG = (180 / Math.PI).toFloat()
internal const val PI_F = Math.PI.toFloat()
internal const val PI2_F = (Math.PI * 2).toFloat()
