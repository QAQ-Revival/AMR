package org.qaqrevival.amr.unity.spine

/**
 * Triangles to draw, all from one atlas page with one blend mode. Positions are in skeleton
 * units with y pointing down (screen order); texture coordinates are in pixels of the page
 * picture the mesh was built for.
 */
class SpineBatch {
    var page = 0
    var dark = 0
    var light = 0
    var blend = BlendMode.NORMAL
    /** Index into [SpineMesh.clips] of the polygon this batch is clipped to, or -1. */
    var clip = -1
    var positions = FloatArray(512)
    var uvs = FloatArray(512)
    /** Per vertex, ARGB, not premultiplied. */
    var colors = IntArray(256)
    var indices = ShortArray(768)
    var vertexCount = 0
    var indexCount = 0

    /** For a two-colour slot, filter the unpremultiplied source from dark
     * to light. Android uses byte offsets, Skia uses normalized offsets. */
    fun tintMatrix(unit: Float): FloatArray {
        val matrix = FloatArray(20)
        for (i in 0..2) {
            val shift = (2 - i) * 8
            val low = (dark ushr shift) and 255
            val high = (light ushr shift) and 255
            matrix[i * 6] = (high - low) / 255f
            matrix[i * 5 + 4] = low * (unit / 255f)
        }
        matrix[18] = 1f
        return matrix
    }

    internal fun reset(page: Int, blend: BlendMode, clip: Int, light: Int, dark: Int) {
        this.dark = dark
        this.light = light
        this.page = page
        this.blend = blend
        this.clip = clip
        vertexCount = 0
        indexCount = 0
    }

    internal fun reserve(vertices: Int, indices: Int) {
        val needV = (vertexCount + vertices) * 2
        if (positions.size < needV) {
            val size = maxOf(needV, positions.size * 2)
            positions = positions.copyOf(size)
            uvs = uvs.copyOf(size)
            colors = colors.copyOf(size / 2)
        }
        val needI = indexCount + indices
        if (this.indices.size < needI) this.indices = this.indices.copyOf(maxOf(needI, this.indices.size * 2))
    }
}

/** Turns a posed skeleton into [SpineBatch]es, reusing its buffers from frame to frame. */
class SpineMesh {
    val batches = ArrayList<SpineBatch>()
    var batchCount = 0
        private set
    var minX = 0f
        private set
    var minY = 0f
        private set
    var maxX = 0f
        private set
    var maxY = 0f
        private set

    /** Clipping polygons of this frame: x, y pairs in the batches' space; [clipSizes] gives each one's float count. */
    val clips = ArrayList<FloatArray>()
    var clipSizes = IntArray(8)
        private set
    var clipCount = 0
        private set

    private var world = FloatArray(1024)

    /**
     * [pageWidths] and [pageHeights] give the size of each page's picture in pixels; a page whose
     * picture is missing (size 0) is skipped.
     */
    fun build(skeleton: Skeleton, pageWidths: IntArray, pageHeights: IntArray) {
        batchCount = 0
        minX = Float.MAX_VALUE
        minY = Float.MAX_VALUE
        maxX = -Float.MAX_VALUE
        maxY = -Float.MAX_VALUE
        clipCount = 0
        clip = -1
        clipEnd = null
        for (slot in skeleton.drawOrder) {
            addSlot(skeleton, slot, pageWidths, pageHeights)
            // The end slot is clipped too; clipping stops after it.
            if (clip >= 0 && slot.data === clipEnd) {
                clip = -1
                clipEnd = null
            }
        }
        if (minX > maxX) {
            minX = 0f; minY = 0f; maxX = 0f; maxY = 0f
        }
    }

    private var clip = -1
    private var clipEnd: SlotData? = null

    /** Adds the triangles of what [slot] shows, or starts the clipping it shows. */
    private fun addSlot(skeleton: Skeleton, slot: Slot, pageWidths: IntArray, pageHeights: IntArray) {
        val sc = skeleton.color
        run {
            if (!slot.bone.active) return
            val attachment = slot.attachment ?: return
            val vertexCount: Int
            val uvSource: FloatArray
            val triangles: ShortArray
            val ac: FloatArray
            val page: Int
            when (attachment) {
                is RegionAttachment -> {
                    val region = attachment.region ?: return
                    page = region.page
                    vertexCount = 4
                    ensureWorld(8)
                    attachment.computeWorldVertices(slot.bone, world, 0, 2)
                    uvSource = attachment.uvs
                    triangles = QUAD
                    ac = attachment.color
                }
                is MeshAttachment -> {
                    val region = attachment.region ?: return
                    page = region.page
                    vertexCount = attachment.worldVerticesLength shr 1
                    ensureWorld(attachment.worldVerticesLength)
                    attachment.computeWorldVertices(slot, 0, attachment.worldVerticesLength, world, 0, 2)
                    uvSource = attachment.uvs
                    triangles = attachment.triangles
                    ac = attachment.color
                }
                is ClippingAttachment -> {
                    if (clip >= 0) return
                    val n = attachment.worldVerticesLength
                    if (n < 6) return
                    if (clipCount == clips.size) clips += FloatArray(n)
                    if (clips[clipCount].size < n) clips[clipCount] = FloatArray(n)
                    if (clipSizes.size <= clipCount) clipSizes = clipSizes.copyOf(clipSizes.size * 2)
                    val polygon = clips[clipCount]
                    attachment.computeWorldVertices(slot, 0, n, polygon, 0, 2)
                    for (i in 1 until n step 2) polygon[i] = -polygon[i]
                    clipSizes[clipCount] = n
                    clip = clipCount++
                    clipEnd = attachment.endSlot
                    return
                }
                else -> return
            }
            if (page >= pageWidths.size || pageWidths[page] <= 0) return
            val sl = slot.color
            val a = sc[3] * sl[3] * ac[3]
            if (a <= 0f) return
            val color = (channel(a) shl 24) or
                (channel(sc[0] * sl[0] * ac[0]) shl 16) or
                (channel(sc[1] * sl[1] * ac[1]) shl 8) or
                channel(sc[2] * sl[2] * ac[2])
            val dark = slot.darkColor?.let { (channel(it[0]) shl 16) or (channel(it[1]) shl 8) or channel(it[2]) } ?: 0
            val light = if (dark == 0) 0 else color and 0xffffff
            val blend = slot.data.blendMode
            var batch = if (batchCount > 0) batches[batchCount - 1] else null
            if (batch == null || batch.page != page || batch.blend != blend || batch.clip != clip || batch.dark != dark || batch.light != light || batch.vertexCount + vertexCount > 32767) {
                if (batchCount == batches.size) batches += SpineBatch()
                batch = batches[batchCount++]
                batch.reset(page, blend, clip, light, dark)
            }
            batch.reserve(vertexCount, triangles.size)
            val base = batch.vertexCount
            val pw = pageWidths[page].toFloat()
            val ph = pageHeights[page].toFloat()
            val positions = batch.positions
            val uvs = batch.uvs
            val colors = batch.colors
            for (i in 0 until vertexCount) {
                val x = world[i * 2]
                val y = -world[i * 2 + 1]
                val o = (base + i) * 2
                positions[o] = x
                positions[o + 1] = y
                uvs[o] = uvSource[i * 2] * pw
                uvs[o + 1] = uvSource[i * 2 + 1] * ph
                colors[base + i] = if (dark == 0) color else color or 0xffffff
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            val indices = batch.indices
            var n = batch.indexCount
            for (t in triangles) indices[n++] = (base + t).toShort()
            batch.indexCount = n
            batch.vertexCount = base + vertexCount
        }
    }

    private fun ensureWorld(size: Int) {
        if (world.size < size) world = FloatArray(maxOf(size, world.size * 2))
    }

    private fun channel(value: Float): Int = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    companion object {
        private val QUAD = shortArrayOf(0, 1, 2, 2, 3, 0)

        /**
         * The area [animation] covers over its length, sampled, so a view can frame the whole
         * motion without following it. Returns minX, minY, maxX, maxY in screen orientation.
         */
        fun bounds(data: SkeletonData, skin: String?, animation: String?, samples: Int = 12): FloatArray {
            val animator = SpineAnimator(data)
            animator.setSkin(skin)
            animator.play(animation, loop = true, crossfade = false)
            val mesh = SpineMesh()
            val sizes = IntArray(256) { 1 }
            val out = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            val duration = animator.current?.duration ?: 0f
            val steps = if (duration > 0f) samples else 1
            for (i in 0 until steps) {
                animator.seek(duration * i / steps)
                animator.apply()
                mesh.build(animator.skeleton, sizes, sizes)
                if (mesh.batchCount == 0) continue
                out[0] = minOf(out[0], mesh.minX)
                out[1] = minOf(out[1], mesh.minY)
                out[2] = maxOf(out[2], mesh.maxX)
                out[3] = maxOf(out[3], mesh.maxY)
            }
            if (out[0] > out[2]) return floatArrayOf(-100f, -100f, 100f, 100f)
            return out
        }
    }
}
