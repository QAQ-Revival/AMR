package org.qaqrevival.amr.unity.spine

/**
 * Reads Spine 3.8 binary skeletons (`.skel`), the format Arknights ships. Region and mesh
 * attachments take their pictures from [atlas]; an attachment whose picture is missing is
 * left out, as the Spine runtimes do.
 */
class SkeletonBinary(private val atlas: SpineAtlas?) {

    class UnsupportedVersion(val version: String) : Exception("Spine $version is not supported")

    private class LinkedMesh(val mesh: MeshAttachment, val skin: String?, val slotIndex: Int, val parent: String, val inheritDeform: Boolean)

    private lateinit var input: Input
    private val linkedMeshes = ArrayList<LinkedMesh>()

    fun read(bytes: ByteArray): SkeletonData {
        input = Input(bytes)
        linkedMeshes.clear()
        eventAudio.clear()
        val hash = input.string().orEmpty()
        val version = input.string().orEmpty()
        if (!version.startsWith("3.8")) throw UnsupportedVersion(version.ifEmpty { "?" })
        val data = SkeletonData(version)
        data.hash = hash
        data.x = input.float()
        data.y = input.float()
        data.width = input.float()
        data.height = input.float()
        val nonessential = input.boolean()
        if (nonessential) {
            data.fps = input.float()
            input.string()
            input.string()
        }

        repeat(input.varint()) { input.strings += input.string().orEmpty() }

        repeat(input.varint()) { i ->
            val name = input.string().orEmpty()
            val parent = if (i == 0) null else data.bones[input.varint()]
            val bone = BoneData(i, name, parent)
            bone.rotation = input.float()
            bone.x = input.float()
            bone.y = input.float()
            bone.scaleX = input.float()
            bone.scaleY = input.float()
            bone.shearX = input.float()
            bone.shearY = input.float()
            bone.length = input.float()
            bone.transformMode = TransformMode.entries[input.varint().coerceIn(0, TransformMode.entries.size - 1)]
            bone.skinRequired = input.boolean()
            if (nonessential) input.int()
            data.bones += bone
        }

        repeat(input.varint()) { i ->
            val name = input.string().orEmpty()
            val bone = data.bones[input.varint()]
            val slot = SlotData(i, name, bone)
            rgba(input.int(), slot.color)
            val dark = input.int()
            if (dark != -1) slot.darkColor = floatArrayOf(((dark ushr 16) and 0xFF) / 255f, ((dark ushr 8) and 0xFF) / 255f, (dark and 0xFF) / 255f)
            slot.attachmentName = input.stringRef()
            slot.blendMode = BlendMode.entries[input.varint().coerceIn(0, BlendMode.entries.size - 1)]
            data.slots += slot
        }

        repeat(input.varint()) {
            val c = IkConstraintData(input.string().orEmpty())
            c.order = input.varint()
            c.skinRequired = input.boolean()
            repeat(input.varint()) { c.bones += data.bones[input.varint()] }
            c.target = data.bones[input.varint()]
            c.mix = input.float()
            c.softness = input.float()
            c.bendDirection = input.byte()
            c.compress = input.boolean()
            c.stretch = input.boolean()
            c.uniform = input.boolean()
            data.ikConstraints += c
        }

        repeat(input.varint()) {
            val c = TransformConstraintData(input.string().orEmpty())
            c.order = input.varint()
            c.skinRequired = input.boolean()
            repeat(input.varint()) { c.bones += data.bones[input.varint()] }
            c.target = data.bones[input.varint()]
            c.local = input.boolean()
            c.relative = input.boolean()
            c.offsetRotation = input.float()
            c.offsetX = input.float()
            c.offsetY = input.float()
            c.offsetScaleX = input.float()
            c.offsetScaleY = input.float()
            c.offsetShearY = input.float()
            c.rotateMix = input.float()
            c.translateMix = input.float()
            c.scaleMix = input.float()
            c.shearMix = input.float()
            data.transformConstraints += c
        }

        repeat(input.varint()) {
            val c = PathConstraintData(input.string().orEmpty())
            c.order = input.varint()
            c.skinRequired = input.boolean()
            repeat(input.varint()) { c.bones += data.bones[input.varint()] }
            c.target = data.slots[input.varint()]
            c.positionMode = PositionMode.entries[input.varint().coerceIn(0, 1)]
            c.spacingMode = SpacingMode.entries[input.varint().coerceIn(0, 2)]
            c.rotateMode = RotateMode.entries[input.varint().coerceIn(0, 2)]
            c.offsetRotation = input.float()
            c.position = input.float()
            c.spacing = input.float()
            c.rotateMix = input.float()
            c.translateMix = input.float()
            data.pathConstraints += c
        }

        readSkin(data, true, nonessential)?.let {
            data.defaultSkin = it
            data.skins += it
        }
        repeat(input.varint()) { readSkin(data, false, nonessential)?.let { data.skins += it } }

        for (linked in linkedMeshes) {
            val skin = if (linked.skin == null) data.defaultSkin else data.findSkin(linked.skin)
            val parent = skin?.get(linked.slotIndex, linked.parent) as? MeshAttachment ?: continue
            linked.mesh.deformAttachment = if (linked.inheritDeform) parent else linked.mesh
            linked.mesh.parentMesh = parent
            linked.mesh.updateUVs()
        }
        linkedMeshes.clear()

        repeat(input.varint()) {
            val event = EventData(input.stringRef().orEmpty())
            input.varint(false)
            input.float()
            input.string()
            val audio = input.string()
            if (audio != null) {
                eventAudio += event.name
                input.float()
                input.float()
            }
            data.events += event
        }

        repeat(input.varint()) {
            val name = input.string().orEmpty()
            data.animations += readAnimation(name, data)
        }
        return data
    }

    private fun rgba(value: Int, out: FloatArray) {
        out[0] = ((value ushr 24) and 0xFF) / 255f
        out[1] = ((value ushr 16) and 0xFF) / 255f
        out[2] = ((value ushr 8) and 0xFF) / 255f
        out[3] = (value and 0xFF) / 255f
    }

    private fun readSkin(data: SkeletonData, defaultSkin: Boolean, nonessential: Boolean): Skin? {
        val skin: Skin
        val slotCount: Int
        if (defaultSkin) {
            slotCount = input.varint()
            if (slotCount == 0) return null
            skin = Skin("default")
        } else {
            skin = Skin(input.stringRef().orEmpty())
            repeat(input.varint()) { skin.bones += data.bones[input.varint()] }
            repeat(input.varint()) { skin.constraints += data.ikConstraints[input.varint()] }
            repeat(input.varint()) { skin.constraints += data.transformConstraints[input.varint()] }
            repeat(input.varint()) { skin.constraints += data.pathConstraints[input.varint()] }
            slotCount = input.varint()
        }
        repeat(slotCount) {
            val slotIndex = input.varint()
            repeat(input.varint()) {
                val name = input.stringRef().orEmpty()
                readAttachment(data, skin, slotIndex, name, nonessential)?.let { skin.set(slotIndex, name, it) }
            }
        }
        return skin
    }

    private fun readAttachment(data: SkeletonData, skin: Skin, slotIndex: Int, attachmentName: String, nonessential: Boolean): Attachment? {
        val name = input.stringRef() ?: attachmentName
        when (input.byte()) {
            0 -> { // region
                val path = input.stringRef() ?: name
                val region = RegionAttachment(name, path)
                region.rotation = input.float()
                region.x = input.float()
                region.y = input.float()
                region.scaleX = input.float()
                region.scaleY = input.float()
                region.width = input.float()
                region.height = input.float()
                rgba(input.int(), region.color)
                val picture = atlas?.find(path) ?: return null
                region.setRegion(picture)
                return region
            }
            1 -> { // bounding box
                val vertexCount = input.varint()
                val box = BoundingBoxAttachment(name)
                readVertices(box, vertexCount)
                if (nonessential) input.int()
                return box
            }
            2 -> { // mesh
                val path = input.stringRef() ?: name
                val mesh = MeshAttachment(name, path)
                rgba(input.int(), mesh.color)
                val vertexCount = input.varint()
                mesh.regionUVs = FloatArray(vertexCount shl 1) { input.float() }
                mesh.triangles = ShortArray(input.varint()) { input.short() }
                readVertices(mesh, vertexCount)
                mesh.hullLength = input.varint() shl 1
                if (nonessential) {
                    repeat(input.varint()) { input.short() }
                    input.float()
                    input.float()
                }
                mesh.region = atlas?.find(path) ?: return null
                mesh.updateUVs()
                return mesh
            }
            3 -> { // linked mesh
                val path = input.stringRef() ?: name
                val mesh = MeshAttachment(name, path)
                rgba(input.int(), mesh.color)
                val skinName = input.stringRef()
                val parent = input.stringRef().orEmpty()
                val inheritDeform = input.boolean()
                if (nonessential) {
                    input.float()
                    input.float()
                }
                mesh.region = atlas?.find(path) ?: return null
                linkedMeshes += LinkedMesh(mesh, skinName, slotIndex, parent, inheritDeform)
                return mesh
            }
            4 -> { // path
                val path = PathAttachment(name)
                path.closed = input.boolean()
                path.constantSpeed = input.boolean()
                val vertexCount = input.varint()
                readVertices(path, vertexCount)
                path.lengths = FloatArray(vertexCount / 3) { input.float() }
                if (nonessential) input.int()
                return path
            }
            5 -> { // point
                val point = PointAttachment(name)
                point.rotation = input.float()
                point.x = input.float()
                point.y = input.float()
                if (nonessential) input.int()
                return point
            }
            6 -> { // clipping
                val clip = ClippingAttachment(name)
                val endSlot = input.varint()
                val vertexCount = input.varint()
                readVertices(clip, vertexCount)
                if (nonessential) input.int()
                clip.endSlot = data.slots.getOrNull(endSlot)
                return clip
            }
            else -> throw IllegalStateException("Unknown attachment type")
        }
    }

    private fun readVertices(attachment: VertexAttachment, vertexCount: Int) {
        val length = vertexCount shl 1
        attachment.worldVerticesLength = length
        if (!input.boolean()) {
            attachment.vertices = FloatArray(length) { input.float() }
            attachment.bones = null
            return
        }
        val weights = ArrayList<Float>(length * 3 * 3)
        val bones = ArrayList<Int>(length * 3)
        repeat(vertexCount) {
            val boneCount = input.varint()
            bones += boneCount
            repeat(boneCount) {
                bones += input.varint()
                weights += input.float()
                weights += input.float()
                weights += input.float()
            }
        }
        attachment.vertices = weights.toFloatArray()
        attachment.bones = bones.toIntArray()
    }

    private fun readCurve(timeline: CurveTimeline, frame: Int) {
        when (input.byte()) {
            1 -> timeline.setStepped(frame)
            2 -> timeline.setCurve(frame, input.float(), input.float(), input.float(), input.float())
        }
    }

    private fun readAnimation(name: String, data: SkeletonData): Animation {
        val timelines = ArrayList<Timeline>()

        repeat(input.varint()) {
            val slotIndex = input.varint()
            repeat(input.varint()) {
                val type = input.byte()
                val frameCount = input.varint()
                when (type) {
                    0 -> {
                        val t = AttachmentTimeline(frameCount, slotIndex)
                        for (f in 0 until frameCount) t.setFrame(f, input.float(), input.stringRef())
                        timelines += t
                    }
                    1, 2 -> {
                        val two = type == 2
                        val t = ColorTimeline(frameCount, slotIndex, two)
                        for (f in 0 until frameCount) {
                            val time = input.float()
                            val light = input.int()
                            val dark = if (two) input.int() else 0
                            t.setFrame(f, time, light, dark)
                            if (f < frameCount - 1) readCurve(t, f)
                        }
                        timelines += t
                    }
                    else -> throw IllegalStateException("Unknown slot timeline $type")
                }
            }
        }

        repeat(input.varint()) {
            val boneIndex = input.varint()
            repeat(input.varint()) {
                val type = input.byte()
                val frameCount = input.varint()
                when (type) {
                    0 -> {
                        val t = RotateTimeline(frameCount, boneIndex)
                        for (f in 0 until frameCount) {
                            t.setFrame(f, input.float(), input.float())
                            if (f < frameCount - 1) readCurve(t, f)
                        }
                        timelines += t
                    }
                    1, 2, 3 -> {
                        val kind = when (type) {
                            1 -> BoneTimeline.Kind.TRANSLATE
                            2 -> BoneTimeline.Kind.SCALE
                            else -> BoneTimeline.Kind.SHEAR
                        }
                        val t = BoneTimeline(frameCount, boneIndex, kind)
                        for (f in 0 until frameCount) {
                            t.setFrame(f, input.float(), input.float(), input.float())
                            if (f < frameCount - 1) readCurve(t, f)
                        }
                        timelines += t
                    }
                    else -> throw IllegalStateException("Unknown bone timeline $type")
                }
            }
        }

        repeat(input.varint()) {
            val index = input.varint()
            val frameCount = input.varint()
            val t = IkConstraintTimeline(frameCount, index)
            for (f in 0 until frameCount) {
                t.setFrame(f, input.float(), input.float(), input.float(), input.byte(), input.boolean(), input.boolean())
                if (f < frameCount - 1) readCurve(t, f)
            }
            timelines += t
        }

        repeat(input.varint()) {
            val index = input.varint()
            val frameCount = input.varint()
            val t = TransformConstraintTimeline(frameCount, index)
            for (f in 0 until frameCount) {
                t.setFrame(f, input.float(), input.float(), input.float(), input.float(), input.float())
                if (f < frameCount - 1) readCurve(t, f)
            }
            timelines += t
        }

        repeat(input.varint()) {
            val index = input.varint()
            repeat(input.varint()) {
                val type = input.byte()
                val frameCount = input.varint()
                val kind = when (type) {
                    0 -> PathConstraintTimeline.Kind.POSITION
                    1 -> PathConstraintTimeline.Kind.SPACING
                    2 -> PathConstraintTimeline.Kind.MIX
                    else -> throw IllegalStateException("Unknown path timeline $type")
                }
                val t = PathConstraintTimeline(frameCount, index, kind)
                for (f in 0 until frameCount) {
                    if (kind == PathConstraintTimeline.Kind.MIX) t.setFrame(f, input.float(), input.float(), input.float())
                    else t.setFrame(f, input.float(), input.float())
                    if (f < frameCount - 1) readCurve(t, f)
                }
                timelines += t
            }
        }

        repeat(input.varint()) {
            val skin = data.skins[input.varint()]
            repeat(input.varint()) {
                val slotIndex = input.varint()
                repeat(input.varint()) {
                    val attachmentName = input.stringRef().orEmpty()
                    val attachment = skin.get(slotIndex, attachmentName) as? VertexAttachment
                    val frameCount = input.varint()
                    val weighted = attachment?.bones != null
                    val setup = attachment?.vertices ?: FloatArray(0)
                    val deformLength = if (weighted) setup.size / 3 * 2 else setup.size
                    val t = if (attachment != null) DeformTimeline(frameCount, slotIndex, attachment) else null
                    for (f in 0 until frameCount) {
                        val time = input.float()
                        var end = input.varint()
                        val deform: FloatArray
                        if (end == 0) {
                            deform = if (weighted) FloatArray(deformLength) else setup
                        } else {
                            deform = FloatArray(deformLength)
                            val start = input.varint()
                            end += start
                            for (v in start until end) {
                                val value = input.float()
                                if (v < deform.size) deform[v] = value
                            }
                            if (!weighted) for (v in deform.indices) deform[v] += setup[v]
                        }
                        t?.setFrame(f, time, deform)
                        if (f < frameCount - 1) {
                            if (t != null) readCurve(t, f) else skipCurve()
                        }
                    }
                    // A missing attachment (its picture is not in the atlas) still had its keys read.
                    if (t != null && deformLength > 0) timelines += t
                }
            }
        }

        val drawOrderCount = input.varint()
        if (drawOrderCount > 0) {
            val t = DrawOrderTimeline(drawOrderCount)
            val slotCount = data.slots.size
            for (i in 0 until drawOrderCount) {
                val time = input.float()
                val offsetCount = input.varint()
                val drawOrder = IntArray(slotCount) { -1 }
                val unchanged = IntArray((slotCount - offsetCount).coerceAtLeast(0))
                var originalIndex = 0
                var unchangedIndex = 0
                repeat(offsetCount) {
                    val slotIndex = input.varint()
                    while (originalIndex != slotIndex) unchanged[unchangedIndex++] = originalIndex++
                    drawOrder[originalIndex + input.varint()] = originalIndex++
                }
                while (originalIndex < slotCount) unchanged[unchangedIndex++] = originalIndex++
                for (ii in slotCount - 1 downTo 0) if (drawOrder[ii] == -1) drawOrder[ii] = unchanged[--unchangedIndex]
                t.setFrame(i, time, drawOrder)
            }
            timelines += t
        }

        val eventCount = input.varint()
        if (eventCount > 0) {
            val t = EventTimeline(eventCount)
            for (i in 0 until eventCount) {
                t.frames[i] = input.float()
                val event = data.events[input.varint()]
                input.varint(false)
                input.float()
                if (input.boolean()) input.string()
                // Events with audio carry volume and balance; the event data was read without its audio path kept.
                if (eventAudio.contains(event.name)) {
                    input.float()
                    input.float()
                }
            }
            timelines += t
        }

        val duration = timelines.maxOfOrNull { it.lastTime } ?: 0f
        return Animation(name, timelines, duration)
    }

    private fun skipCurve() {
        if (input.byte() == 2) repeat(4) { input.float() }
    }

    /** Names of events that have an audio path, whose keys carry two more values. */
    private val eventAudio = HashSet<String>()

    private inner class Input(private val bytes: ByteArray) {
        var pos = 0
        val strings = ArrayList<String>()

        fun byte(): Int {
            if (pos >= bytes.size) throw IllegalStateException("Unexpected end of skeleton")
            return bytes[pos++].toInt()
        }

        private fun u8(): Int = byte() and 0xFF

        fun boolean(): Boolean = byte() != 0

        fun short(): Short = ((u8() shl 8) or u8()).toShort()

        fun int(): Int = (u8() shl 24) or (u8() shl 16) or (u8() shl 8) or u8()

        fun float(): Float = Float.fromBits(int())

        fun varint(optimizePositive: Boolean = true): Int {
            var b = u8()
            var result = b and 0x7F
            if (b and 0x80 != 0) {
                b = u8()
                result = result or ((b and 0x7F) shl 7)
                if (b and 0x80 != 0) {
                    b = u8()
                    result = result or ((b and 0x7F) shl 14)
                    if (b and 0x80 != 0) {
                        b = u8()
                        result = result or ((b and 0x7F) shl 21)
                        if (b and 0x80 != 0) {
                            b = u8()
                            result = result or ((b and 0x7F) shl 28)
                        }
                    }
                }
            }
            return if (optimizePositive) result else (result ushr 1) xor -(result and 1)
        }

        fun string(): String? {
            var count = varint()
            when (count) {
                0 -> return null
                1 -> return ""
            }
            count--
            if (pos + count > bytes.size) throw IllegalStateException("Unexpected end of skeleton")
            val s = String(bytes, pos, count, Charsets.UTF_8)
            pos += count
            return s
        }

        fun stringRef(): String? {
            val index = varint()
            return if (index == 0) null else strings.getOrNull(index - 1)
        }
    }
}
