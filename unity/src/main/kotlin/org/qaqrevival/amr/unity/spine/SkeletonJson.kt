package org.qaqrevival.amr.unity.spine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Reads Spine 3.8 skeletons exported as JSON; some Arknights artwork ships this way instead of
 * as binary. Produces the same [SkeletonData] as [SkeletonBinary].
 */
class SkeletonJson(private val atlas: SpineAtlas?) {

    private class LinkedMesh(val mesh: MeshAttachment, val skin: String?, val slotIndex: Int, val parent: String, val inheritDeform: Boolean)

    private val linkedMeshes = ArrayList<LinkedMesh>()

    fun read(text: String): SkeletonData {
        linkedMeshes.clear()
        val root = Json.parseToJsonElement(text).jsonObj ?: error("Not a skeleton")
        val skeleton = root.obj("skeleton")
        val version = skeleton?.str("spine").orEmpty()
        if (version.isNotEmpty() && !version.startsWith("3.8")) throw SkeletonBinary.UnsupportedVersion(version)
        val data = SkeletonData(version.ifEmpty { "3.8" })
        skeleton?.let {
            data.hash = it.str("hash").orEmpty()
            data.x = it.float("x")
            data.y = it.float("y")
            data.width = it.float("width")
            data.height = it.float("height")
            data.fps = it.float("fps", 30f)
        }

        for (map in root.arr("bones")) {
            val m = map.jsonObj ?: continue
            val parent = m.str("parent")?.let { name -> data.bones.firstOrNull { it.name == name } ?: error("Parent bone not found: $name") }
            val bone = BoneData(data.bones.size, m.str("name").orEmpty(), parent)
            bone.length = m.float("length")
            bone.x = m.float("x")
            bone.y = m.float("y")
            bone.rotation = m.float("rotation")
            bone.scaleX = m.float("scaleX", 1f)
            bone.scaleY = m.float("scaleY", 1f)
            bone.shearX = m.float("shearX")
            bone.shearY = m.float("shearY")
            bone.transformMode = when (m.str("transform")) {
                "onlyTranslation" -> TransformMode.ONLY_TRANSLATION
                "noRotationOrReflection" -> TransformMode.NO_ROTATION_OR_REFLECTION
                "noScale" -> TransformMode.NO_SCALE
                "noScaleOrReflection" -> TransformMode.NO_SCALE_OR_REFLECTION
                else -> TransformMode.NORMAL
            }
            bone.skinRequired = m.bool("skin")
            data.bones += bone
        }
        val bonesByName = data.bones.associateBy { it.name }
        fun bone(name: String?): BoneData = bonesByName[name] ?: error("Bone not found: $name")

        for (map in root.arr("slots")) {
            val m = map.jsonObj ?: continue
            val slot = SlotData(data.slots.size, m.str("name").orEmpty(), bone(m.str("bone")))
            m.str("color")?.let { hex(it, slot.color) }
            m.str("dark")?.let { slot.darkColor = FloatArray(4).also { c -> hex(it + "ff", c) }.copyOf(3) }
            slot.attachmentName = m.str("attachment")
            slot.blendMode = when (m.str("blend")) {
                "additive" -> BlendMode.ADDITIVE
                "multiply" -> BlendMode.MULTIPLY
                "screen" -> BlendMode.SCREEN
                else -> BlendMode.NORMAL
            }
            data.slots += slot
        }
        val slotsByName = data.slots.associateBy { it.name }

        for (map in root.arr("ik")) {
            val m = map.jsonObj ?: continue
            val c = IkConstraintData(m.str("name").orEmpty())
            c.order = m.int("order")
            c.skinRequired = m.bool("skin")
            m.arr("bones").forEach { c.bones += bone(it.string) }
            c.target = bone(m.str("target"))
            c.mix = m.float("mix", 1f)
            c.softness = m.float("softness")
            c.bendDirection = if (m.bool("bendPositive", true)) 1 else -1
            c.compress = m.bool("compress")
            c.stretch = m.bool("stretch")
            c.uniform = m.bool("uniform")
            data.ikConstraints += c
        }

        for (map in root.arr("transform")) {
            val m = map.jsonObj ?: continue
            val c = TransformConstraintData(m.str("name").orEmpty())
            c.order = m.int("order")
            c.skinRequired = m.bool("skin")
            m.arr("bones").forEach { c.bones += bone(it.string) }
            c.target = bone(m.str("target"))
            c.local = m.bool("local")
            c.relative = m.bool("relative")
            c.offsetRotation = m.float("rotation")
            c.offsetX = m.float("x")
            c.offsetY = m.float("y")
            c.offsetScaleX = m.float("scaleX")
            c.offsetScaleY = m.float("scaleY")
            c.offsetShearY = m.float("shearY")
            c.rotateMix = m.float("rotateMix", 1f)
            c.translateMix = m.float("translateMix", 1f)
            c.scaleMix = m.float("scaleMix", 1f)
            c.shearMix = m.float("shearMix", 1f)
            data.transformConstraints += c
        }

        for (map in root.arr("path")) {
            val m = map.jsonObj ?: continue
            val c = PathConstraintData(m.str("name").orEmpty())
            c.order = m.int("order")
            c.skinRequired = m.bool("skin")
            m.arr("bones").forEach { c.bones += bone(it.string) }
            c.target = slotsByName[m.str("target")] ?: error("Path target slot not found")
            c.positionMode = if (m.str("positionMode") == "fixed") PositionMode.FIXED else PositionMode.PERCENT
            c.spacingMode = when (m.str("spacingMode")) {
                "fixed" -> SpacingMode.FIXED
                "percent" -> SpacingMode.PERCENT
                else -> SpacingMode.LENGTH
            }
            c.rotateMode = when (m.str("rotateMode")) {
                "chain" -> RotateMode.CHAIN
                "chainScale" -> RotateMode.CHAIN_SCALE
                else -> RotateMode.TANGENT
            }
            c.offsetRotation = m.float("rotation")
            c.position = m.float("position")
            c.spacing = m.float("spacing")
            c.rotateMix = m.float("rotateMix", 1f)
            c.translateMix = m.float("translateMix", 1f)
            data.pathConstraints += c
        }

        val skins: List<Pair<String, JsonObject>> = when (val s = root["skins"]) {
            is JsonArray -> s.mapNotNull { it.jsonObj }.map { (it.str("name") ?: "default") to it }
            // Before 3.8 skins were a map of name → attachments.
            is JsonObject -> s.map { (name, attachments) -> name to JsonObject(mapOf("attachments" to attachments)) }
            else -> emptyList()
        }
        for ((name, m) in skins) {
            val skin = Skin(name)
            m.arr("bones").forEach { skin.bones += bone(it.string) }
            m.arr("ik").forEach { n -> data.ikConstraints.firstOrNull { it.name == n.string }?.let(skin.constraints::add) }
            m.arr("transform").forEach { n -> data.transformConstraints.firstOrNull { it.name == n.string }?.let(skin.constraints::add) }
            m.arr("path").forEach { n -> data.pathConstraints.firstOrNull { it.name == n.string }?.let(skin.constraints::add) }
            m.obj("attachments")?.forEach { (slotName, entries) ->
                val slot = slotsByName[slotName] ?: return@forEach
                entries.jsonObj?.forEach { (attachmentName, value) ->
                    val a = value.jsonObj ?: return@forEach
                    readAttachment(a, data, slot.index, attachmentName, slotsByName)?.let { skin.set(slot.index, attachmentName, it) }
                }
            }
            data.skins += skin
            if (name == "default") data.defaultSkin = skin
        }

        for (linked in linkedMeshes) {
            val skin = if (linked.skin == null) data.defaultSkin else data.findSkin(linked.skin)
            val parent = skin?.get(linked.slotIndex, linked.parent) as? MeshAttachment ?: continue
            linked.mesh.deformAttachment = if (linked.inheritDeform) parent else linked.mesh
            linked.mesh.parentMesh = parent
            linked.mesh.updateUVs()
        }
        linkedMeshes.clear()

        root.obj("events")?.keys?.forEach { data.events += EventData(it) }

        root.obj("animations")?.forEach { (name, value) ->
            value.jsonObj?.let { data.animations += readAnimation(name, it, data, slotsByName, bonesByName) }
        }
        return data
    }

    private fun readAttachment(m: JsonObject, data: SkeletonData, slotIndex: Int, key: String, slots: Map<String, SlotData>): Attachment? {
        val name = m.str("name") ?: key
        return when (m.str("type") ?: "region") {
            "region" -> {
                val path = m.str("path") ?: name
                val region = RegionAttachment(name, path)
                region.x = m.float("x")
                region.y = m.float("y")
                region.scaleX = m.float("scaleX", 1f)
                region.scaleY = m.float("scaleY", 1f)
                region.rotation = m.float("rotation")
                region.width = m.float("width")
                region.height = m.float("height")
                m.str("color")?.let { hex(it, region.color) }
                region.setRegion(atlas?.find(path) ?: return null)
                region
            }
            "boundingbox" -> BoundingBoxAttachment(name).also { readVertices(m, it, m.int("vertexCount") shl 1) }
            "mesh", "linkedmesh" -> {
                val path = m.str("path") ?: name
                val mesh = MeshAttachment(name, path)
                m.str("color")?.let { hex(it, mesh.color) }
                mesh.region = atlas?.find(path) ?: return null
                val parent = m.str("parent")
                if (parent != null) {
                    linkedMeshes += LinkedMesh(mesh, m.str("skin"), slotIndex, parent, m.bool("deform", true))
                    return mesh
                }
                val uvs = m.floats("uvs")
                readVertices(m, mesh, uvs.size)
                mesh.triangles = m.arr("triangles").map { (it.int ?: 0).toShort() }.toShortArray()
                mesh.regionUVs = uvs
                mesh.updateUVs()
                mesh.hullLength = m.int("hull") * 2
                mesh
            }
            "path" -> {
                val path = PathAttachment(name)
                path.closed = m.bool("closed")
                path.constantSpeed = m.bool("constantSpeed", true)
                val vertexCount = m.int("vertexCount")
                readVertices(m, path, vertexCount shl 1)
                path.lengths = m.floats("lengths")
                path
            }
            "point" -> PointAttachment(name).apply {
                x = m.float("x")
                y = m.float("y")
                rotation = m.float("rotation")
            }
            "clipping" -> ClippingAttachment(name).apply {
                endSlot = m.str("end")?.let { slots[it] }
                readVertices(m, this, m.int("vertexCount") shl 1)
            }
            else -> null
        }
    }

    private fun readVertices(m: JsonObject, attachment: VertexAttachment, verticesLength: Int) {
        attachment.worldVerticesLength = verticesLength
        val vertices = m.floats("vertices")
        if (verticesLength == vertices.size) {
            attachment.vertices = vertices
            attachment.bones = null
            return
        }
        val weights = ArrayList<Float>(verticesLength * 3 * 3)
        val bones = ArrayList<Int>(verticesLength * 3)
        var i = 0
        while (i < vertices.size) {
            val boneCount = vertices[i++].toInt()
            bones += boneCount
            val end = i + boneCount * 4
            while (i < end) {
                bones += vertices[i].toInt()
                weights += vertices[i + 1]
                weights += vertices[i + 2]
                weights += vertices[i + 3]
                i += 4
            }
        }
        attachment.vertices = weights.toFloatArray()
        attachment.bones = bones.toIntArray()
    }

    private fun readCurve(m: JsonObject, timeline: CurveTimeline, frame: Int) {
        when (val curve = m["curve"]) {
            null, JsonNull -> Unit
            is JsonPrimitive -> if (curve.isString) {
                if (curve.content == "stepped") timeline.setStepped(frame)
            } else {
                timeline.setCurve(frame, curve.floatOrNull ?: 0f, m.float("c2"), m.float("c3", 1f), m.float("c4", 1f))
            }
            is JsonArray -> if (curve.size >= 4) {
                val v = curve.map { it.float ?: 0f }
                timeline.setCurve(frame, v[0], v[1], v[2], v[3])
            }
            else -> Unit
        }
    }

    private fun readAnimation(name: String, map: JsonObject, data: SkeletonData, slots: Map<String, SlotData>, bones: Map<String, BoneData>): Animation {
        val timelines = ArrayList<Timeline>()

        map.obj("slots")?.forEach { (slotName, value) ->
            val slot = slots[slotName] ?: return@forEach
            value.jsonObj?.forEach { (type, framesValue) ->
                val frames = framesValue.array
                if (frames.isEmpty()) return@forEach
                when (type) {
                    "attachment" -> {
                        val t = AttachmentTimeline(frames.size, slot.index)
                        frames.forEachIndexed { i, f -> f.jsonObj?.let { t.setFrame(i, it.float("time"), it.str("name")) } }
                        timelines += t
                    }
                    "color", "twoColor" -> {
                        val two = type == "twoColor"
                        val t = ColorTimeline(frames.size, slot.index, two)
                        frames.forEachIndexed { i, f ->
                            val o = f.jsonObj ?: return@forEachIndexed
                            val light = rgba(o.str(if (two) "light" else "color") ?: "ffffffff")
                            val dark = if (two) rgba((o.str("dark") ?: "000000") + "ff") ushr 8 else 0
                            t.setFrame(i, o.float("time"), light, dark)
                            if (i < frames.size - 1) readCurve(o, t, i)
                        }
                        timelines += t
                    }
                }
            }
        }

        map.obj("bones")?.forEach { (boneName, value) ->
            val bone = bones[boneName] ?: return@forEach
            value.jsonObj?.forEach { (type, framesValue) ->
                val frames = framesValue.array
                if (frames.isEmpty()) return@forEach
                when (type) {
                    "rotate" -> {
                        val t = RotateTimeline(frames.size, bone.index)
                        frames.forEachIndexed { i, f ->
                            val o = f.jsonObj ?: return@forEachIndexed
                            t.setFrame(i, o.float("time"), o.float("angle"))
                            if (i < frames.size - 1) readCurve(o, t, i)
                        }
                        timelines += t
                    }
                    "translate", "scale", "shear" -> {
                        val kind = when (type) {
                            "translate" -> BoneTimeline.Kind.TRANSLATE
                            "scale" -> BoneTimeline.Kind.SCALE
                            else -> BoneTimeline.Kind.SHEAR
                        }
                        val default = if (kind == BoneTimeline.Kind.SCALE) 1f else 0f
                        val t = BoneTimeline(frames.size, bone.index, kind)
                        frames.forEachIndexed { i, f ->
                            val o = f.jsonObj ?: return@forEachIndexed
                            t.setFrame(i, o.float("time"), o.float("x", default), o.float("y", default))
                            if (i < frames.size - 1) readCurve(o, t, i)
                        }
                        timelines += t
                    }
                }
            }
        }

        map.obj("ik")?.forEach { (constraintName, value) ->
            val index = data.ikConstraints.indexOfFirst { it.name == constraintName }
            val frames = value.array
            if (index < 0 || frames.isEmpty()) return@forEach
            val t = IkConstraintTimeline(frames.size, index)
            frames.forEachIndexed { i, f ->
                val o = f.jsonObj ?: return@forEachIndexed
                t.setFrame(i, o.float("time"), o.float("mix", 1f), o.float("softness"), if (o.bool("bendPositive", true)) 1 else -1, o.bool("compress"), o.bool("stretch"))
                if (i < frames.size - 1) readCurve(o, t, i)
            }
            timelines += t
        }

        map.obj("transform")?.forEach { (constraintName, value) ->
            val index = data.transformConstraints.indexOfFirst { it.name == constraintName }
            val frames = value.array
            if (index < 0 || frames.isEmpty()) return@forEach
            val t = TransformConstraintTimeline(frames.size, index)
            frames.forEachIndexed { i, f ->
                val o = f.jsonObj ?: return@forEachIndexed
                t.setFrame(i, o.float("time"), o.float("rotateMix", 1f), o.float("translateMix", 1f), o.float("scaleMix", 1f), o.float("shearMix", 1f))
                if (i < frames.size - 1) readCurve(o, t, i)
            }
            timelines += t
        }

        map.obj("path")?.forEach { (constraintName, value) ->
            val index = data.pathConstraints.indexOfFirst { it.name == constraintName }
            if (index < 0) return@forEach
            value.jsonObj?.forEach { (type, framesValue) ->
                val frames = framesValue.array
                if (frames.isEmpty()) return@forEach
                val kind = when (type) {
                    "position" -> PathConstraintTimeline.Kind.POSITION
                    "spacing" -> PathConstraintTimeline.Kind.SPACING
                    "mix" -> PathConstraintTimeline.Kind.MIX
                    else -> return@forEach
                }
                val t = PathConstraintTimeline(frames.size, index, kind)
                frames.forEachIndexed { i, f ->
                    val o = f.jsonObj ?: return@forEachIndexed
                    when (kind) {
                        PathConstraintTimeline.Kind.MIX -> t.setFrame(i, o.float("time"), o.float("rotateMix", 1f), o.float("translateMix", 1f))
                        PathConstraintTimeline.Kind.POSITION -> t.setFrame(i, o.float("time"), o.float("position"))
                        PathConstraintTimeline.Kind.SPACING -> t.setFrame(i, o.float("time"), o.float("spacing"))
                    }
                    if (i < frames.size - 1) readCurve(o, t, i)
                }
                timelines += t
            }
        }

        map.obj("deform")?.forEach { (skinName, skinValue) ->
            val skin = data.findSkin(skinName) ?: return@forEach
            skinValue.jsonObj?.forEach { (slotName, slotValue) ->
                val slot = slots[slotName] ?: return@forEach
                slotValue.jsonObj?.forEach { (attachmentName, framesValue) ->
                    val attachment = skin.get(slot.index, attachmentName) as? VertexAttachment ?: return@forEach
                    val frames = framesValue.array
                    if (frames.isEmpty()) return@forEach
                    val weighted = attachment.bones != null
                    val setup = attachment.vertices
                    val deformLength = if (weighted) setup.size / 3 * 2 else setup.size
                    if (deformLength == 0) return@forEach
                    val t = DeformTimeline(frames.size, slot.index, attachment)
                    frames.forEachIndexed { i, f ->
                        val o = f.jsonObj ?: return@forEachIndexed
                        val values = o["vertices"]
                        val deform: FloatArray
                        if (values == null || values is JsonNull) {
                            deform = if (weighted) FloatArray(deformLength) else setup
                        } else {
                            deform = FloatArray(deformLength)
                            val start = o.int("offset")
                            values.array.forEachIndexed { k, v -> if (start + k < deform.size) deform[start + k] = v.float ?: 0f }
                            if (!weighted) for (v in deform.indices) deform[v] += setup[v]
                        }
                        t.setFrame(i, o.float("time"), deform)
                        if (i < frames.size - 1) readCurve(o, t, i)
                    }
                    timelines += t
                }
            }
        }

        val drawOrders = (map["drawOrder"] ?: map["draworder"])?.array.orEmpty()
        if (drawOrders.isNotEmpty()) {
            val t = DrawOrderTimeline(drawOrders.size)
            val slotCount = data.slots.size
            drawOrders.forEachIndexed { i, f ->
                val o = f.jsonObj ?: return@forEachIndexed
                val offsets = o.arr("offsets")
                var order: IntArray? = null
                if (offsets.isNotEmpty()) {
                    val drawOrder = IntArray(slotCount) { -1 }
                    val unchanged = IntArray((slotCount - offsets.size).coerceAtLeast(0))
                    var originalIndex = 0
                    var unchangedIndex = 0
                    for (offsetValue in offsets) {
                        val offset = offsetValue.jsonObj ?: continue
                        val slotIndex = slots[offset.str("slot")]?.index ?: continue
                        while (originalIndex != slotIndex) unchanged[unchangedIndex++] = originalIndex++
                        drawOrder[originalIndex + offset.int("offset")] = originalIndex++
                    }
                    while (originalIndex < slotCount) unchanged[unchangedIndex++] = originalIndex++
                    for (ii in slotCount - 1 downTo 0) if (drawOrder[ii] == -1) drawOrder[ii] = unchanged[--unchangedIndex]
                    order = drawOrder
                }
                t.setFrame(i, o.float("time"), order)
            }
            timelines += t
        }

        val events = map["events"]?.array.orEmpty()
        if (events.isNotEmpty()) {
            val t = EventTimeline(events.size)
            events.forEachIndexed { i, f -> t.frames[i] = f.jsonObj?.float("time") ?: 0f }
            timelines += t
        }

        return Animation(name, timelines, timelines.maxOfOrNull { it.lastTime } ?: 0f)
    }

    private fun rgba(hex: String): Int {
        val h = hex.padEnd(8, 'f')
        return h.substring(0, 8).toLong(16).toInt()
    }

    private fun hex(hex: String, out: FloatArray) {
        val v = rgba(hex)
        out[0] = ((v ushr 24) and 0xFF) / 255f
        out[1] = ((v ushr 16) and 0xFF) / 255f
        out[2] = ((v ushr 8) and 0xFF) / 255f
        if (out.size > 3) out[3] = (v and 0xFF) / 255f
    }

    private companion object {
        val JsonElement.jsonObj: JsonObject? get() = this as? JsonObject
        val JsonElement.array: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()
        val JsonElement.string: String? get() = (this as? JsonPrimitive)?.contentOrNull
        val JsonElement.float: Float? get() = (this as? JsonPrimitive)?.floatOrNull
        val JsonElement.int: Int? get() = (this as? JsonPrimitive)?.let { it.intOrNull ?: it.floatOrNull?.toInt() }

        fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
        fun JsonObject.arr(key: String): List<JsonElement> = (this[key] as? JsonArray) ?: emptyList()
        fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.float(key: String, default: Float = 0f): Float = (this[key] as? JsonPrimitive)?.floatOrNull ?: default
        fun JsonObject.int(key: String, default: Int = 0): Int = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.floatOrNull?.toInt() } ?: default
        fun JsonObject.bool(key: String, default: Boolean = false): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: default
        fun JsonObject.floats(key: String): FloatArray = arr(key).map { it.float ?: 0f }.toFloatArray()
    }
}
