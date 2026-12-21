package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.assets.StreamRefs
import org.qaqrevival.amr.unity.assets.resourceMap
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.FileIdentifier
import org.qaqrevival.amr.unity.serialized.LocalObjectIdentifier
import org.qaqrevival.amr.unity.serialized.ObjectInfo
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.SerializedType
import org.qaqrevival.amr.unity.serialized.TypeTree
import org.qaqrevival.amr.unity.serialized.TypeTreeNode
import org.qaqrevival.amr.unity.serialized.TypeTreeValues
import org.qaqrevival.amr.unity.serialized.UnityString
import org.qaqrevival.amr.unity.serialized.list
import org.qaqrevival.amr.unity.serialized.long
import org.qaqrevival.amr.unity.serialized.map
import org.qaqrevival.amr.unity.serialized.string
import java.security.MessageDigest

/** A mod bundle to lay over the current original. */
class MergeLayer(
    val id: String,
    val open: () -> BundleFile,
    /** Complete mod delta, independent of the current UI selection. */
    val delta: Set<Long>? = null,
    val parts: Set<String>? = null,
) {
    constructor(id: String, bundle: BundleFile, delta: Set<Long>? = null, parts: Set<String>? = null) :
        this(id, { bundle }, delta, parts)
}

class LayerReport(
    val id: String,
    /** Objects that replaced an object of the original. */
    val replaced: Int,
    /** Objects the original does not have. */
    val added: Int,
    /** Objects of the mod that equal the original and were left alone. */
    val identical: Int,
    /** Objects rewritten from an older type layout. */
    val converted: Int,
    val delta: Set<Long>,
    val warnings: List<String>,
    val completeDelta: Set<Long> = delta,
)

class Conflict(val pathId: Long, val name: String, val classId: Int, val layers: List<String>)

class MergeResult(
    /** Output bundle, or null when no layer changes anything. */
    val bytes: ByteArray?,
    val layers: List<LayerReport>,
    val conflicts: List<Conflict>,
    /** Layers that still own at least one output object after all overrides. */
    val activeLayers: Set<String> = emptySet(),
) {
    val changed: Boolean get() = bytes != null
}

/** Delta of one mod against an original. */
class DeltaResult(val delta: Set<Long>, val replaced: Int, val added: Int, val identical: Int, val matchedFile: Boolean)

/**
 * Builds a game bundle from the **current** original and the objects mods change.
 *
 * Objects are moved as serialized bytes, so textures keep whatever compressed format the mod used.
 * Objects the game added after the mod was made stay in place, which is what repairs a mod after
 * an update adds e.g. a new skin to the same bundle.
 */
object BundleMerger {
    private val STREAM_ALIGNMENT = 16

    fun delta(base: BundleFile, mod: BundleFile): DeltaResult {
        val pairs = pairFiles(base, mod)
        if (pairs.isEmpty()) return DeltaResult(emptySet(), 0, 0, 0, false)
        val baseResources = base.resourceMap()
        val modResources = mod.resourceMap()
        val result = HashSet<Long>()
        var replaced = 0
        var added = 0
        var identical = 0
        for ((baseNode, modNode) in pairs) {
            val baseSf = SerializedFile.read(baseNode.data)
            val modSf = SerializedFile.read(modNode.data)
            val d = diff(modSf, modResources, baseSf, baseResources)
            result += d.changed
            replaced += d.replaced
            added += d.added
            identical += d.identical
        }
        return DeltaResult(result, replaced, added, identical, true)
    }

    /**
     * @param consume empties the layers' bundles once their data has been taken over, so a large
     *   mod is not held beside the output while that is written. The layers are useless afterwards.
     */
    fun merge(base: BundleFile, layers: List<MergeLayer>, compression: Int = CompressionType.LZ4, consume: Boolean = false): MergeResult {
        val baseResources = base.resourceMap()
        val reports = ArrayList<LayerReport>()
        val owners = HashMap<Pair<String, Long>, MutableList<String>>()
        val targets = LinkedHashMap<String, Target>()
        val layerWarnings = HashMap<String, MutableList<String>>()

        for (layer in layers) {
            val warnings = layerWarnings.getOrPut(layer.id) { ArrayList() }
            val bundle = layer.open()
            val pairs = pairFiles(base, bundle)
            if (layer.parts != null && (pairs.size != 1 || base.serializedNodes.size != 1 ||
                    bundle.serializedNodes.size != 1 || bundle.formatVersion != base.formatVersion)) {
                throw UnityFormatException("Incompatible part bundle layout")
            }
            if (pairs.isEmpty()) {
                warnings += "no-matching-file"
                reports += LayerReport(layer.id, 0, 0, 0, 0, emptySet(), warnings)
                continue
            }
            val modResources = bundle.resourceMap()
            val complete = HashSet<Long>()
            var replaced = 0
            var added = 0
            var identical = 0
            var converted = 0
            val used = HashSet<Long>()
            for ((baseNode, modNode) in pairs) {
                if (baseNode.path != modNode.path) warnings += "renamed-file:${modNode.path}->${baseNode.path}"
                val target = targets.getOrPut(baseNode.path) { Target(baseNode, SerializedFile.read(baseNode.data), baseResources) }
                val modSf = SerializedFile.read(modNode.data)
                // The serialized objects now own their payloads. The resource
                // nodes still supply streams and are released after the layer.
                if (consume) modNode.data = ByteArray(0)
                if (modSf.unityVersion != target.original.unityVersion) warnings += "unity-version:${modSf.unityVersion}->${target.original.unityVersion}"
                if (modSf.targetPlatform != target.original.targetPlatform) warnings += "platform:${modSf.targetPlatform}->${target.original.targetPlatform}"
                val measured = layer.delta?.let { wanted ->
                    val byPid = modSf.objects.associateBy { it.pathId }
                    val selected = wanted.filter { byPid[it] != null && byPid[it]!!.classId != ClassId.ASSET_BUNDLE }.toSet()
                    val baseIds = target.original.objects.associateBy { it.pathId }
                    Diff(selected, selected.count { baseIds.containsKey(it) }, selected.count { !baseIds.containsKey(it) }, modSf.objects.size - selected.size)
                } ?: diff(modSf, modResources, target.original, baseResources)
                complete += measured.changed
                val links = textureDependencies(target.original, modSf, measured.changed)
                val masks = links.values.filterTo(mutableSetOf()) { it != 0L }
                val expanded = measured.changed + links.keys + masks
                val selected = if (layer.parts == null) expanded else {
                    val modParts = BundleParts.read(modSf) ?: throw UnityFormatException("Missing mod containers")
                    val baseParts = target.parts ?: throw UnityFormatException("Missing game containers")
                    modParts.select(baseParts, target.original, modSf, layer.parts, expanded, masks)
                }
                val additions = if (layer.parts == null && links.isEmpty()) measured.added
                    else selected.count { it !in target.originalIds }
                val changes = Diff(selected, selected.size - additions, additions, measured.identical - (selected - measured.changed).size)
                replaced += changes.replaced
                added += changes.added
                identical += changes.identical
                if (changes.changed.isEmpty()) continue
                val transplant = Transplant(target, modSf, modResources, layer.parts != null)
                for (obj in modSf.objects) {
                    if (obj.pathId !in changes.changed) continue
                    if (transplant.apply(obj)) converted++
                    owners.getOrPut(baseNode.path to obj.pathId) { ArrayList() } += layer.id
                    used += obj.pathId
                }
                val addedMasks = masks.filterTo(mutableSetOf()) { it in selected && target.original.objectByPathId(it) == null }
                if (layer.parts == null || addedMasks.isNotEmpty()) transplant.mergeAssetBundle(changes.changed, warnings, addedMasks)
                warnings += transplant.warnings
            }
            reports += LayerReport(layer.id, replaced, added, identical, converted, used, warnings.distinct(), complete)
            if (consume) bundle.nodes.clear()
        }

        val conflicts = owners.filter { it.value.distinct().size > 1 }.map { (key, ids) ->
            val target = targets[key.first]
            val obj = target?.sf?.objects?.firstOrNull { it.pathId == key.second }
            val name = obj?.let { runCatching { ParsedObject(target.sf, it).name }.getOrNull() }.orEmpty()
            Conflict(key.second, name, obj?.classId ?: 0, ids.distinct())
        }

        val changedTargets = targets.values.filter { it.changed }
        if (changedTargets.isEmpty()) return MergeResult(null, reports, conflicts)

        val outNodes = base.nodes.map { BundleNode(it.path, it.flags, it.data) }.toMutableList()
        for (target in changedTargets) {
            val resources = target.finish()
            val sfNode = outNodes.first { it.path == target.node.path }
            sfNode.data = target.sf.write()
            for ((name, data) in resources) {
                val existing = outNodes.firstOrNull { it.path == name }
                if (existing != null) existing.data = data else outNodes += BundleNode(name, 0, data)
            }
        }
        // The output holds its own data now; what pointed into the layers is dropped before the write, the heaviest step.
        targets.values.forEach { it.overrides.clear() }
        val output = BundleFile(base.formatVersion, base.playerVersion, base.engineVersion, base.flags, outNodes, compression)
        val bytes = output.write(compression)
        verify(bytes, base, targets.values.toList())
        return MergeResult(bytes, reports, conflicts, owners.values.mapNotNull { it.lastOrNull() }.toSet())
    }

    /** Re-reads the output and checks every untouched object survived byte for byte. */
    private fun verify(bytes: ByteArray, base: BundleFile, targets: List<Target>) {
        // Only the serialized files are compared; resources stay packed.
        val reread = BundleFile.read(bytes) { _, flags -> flags and 4 == 0 }
        for (target in targets) {
            val node = reread.node(target.node.path) ?: throw UnityFormatException("Merged bundle lost ${target.node.path}")
            val remaining = target.original.objects.associateByTo(HashMap()) { it.pathId }
            var count = 0
            SerializedFile.readSelected(node.data) { _, id, start, size ->
                count++
                val obj = remaining.remove(id)
                if (obj != null && id !in target.touched && id !in target.restreamed) {
                    if (size != obj.data.size || java.nio.ByteBuffer.wrap(node.data, start, size) != java.nio.ByteBuffer.wrap(obj.data)) {
                        throw UnityFormatException("Object $id changed unexpectedly")
                    }
                }
                false // Compare ranges in place, without copying every texture again.
            }
            if (remaining.isNotEmpty()) throw UnityFormatException("Merged bundle lost object ${remaining.keys.first()}")
            if (count != target.sf.objects.size) throw UnityFormatException("Object count mismatch after merge")
        }
        if (reread.nodes.size < base.nodes.size) throw UnityFormatException("Merged bundle lost files")
    }

    /** Android Mods carry the actual Material/Sprite as well as the texture.
     * A saved delta may predate a game update that added or removed a split
     * mask. Move the linked objects together without decoding ETC or ASTC. */
    private fun textureDependencies(base: SerializedFile, mod: SerializedFile, changed: Set<Long>): Map<Long, Long> {
        if (changed.isEmpty() || mod.objects.none { it.classId == ClassId.TEXTURE_2D && it.pathId in changed }) return emptyMap()
        fun binding(parsed: ParsedObject): Pair<Long, Long>? {
            if (parsed.tree == null) return null
            fun local(p: Map<String, Any?>?): Long? = if (p == null) 0L else p.long("m_PathID").takeIf { p.long("m_FileID") == 0L }
            if (parsed.info.classId == ClassId.SPRITE) {
                val rd = parsed.value.map("m_RD") ?: return null
                return (local(rd.map("texture")) ?: return null) to (local(rd.map("alphaTexture")) ?: return null)
            }
            val envs = parsed.value.map("m_SavedProperties")?.list("m_TexEnvs") ?: return null
            var colour = 0L
            var mask = 0L
            for (item in envs) {
                @Suppress("UNCHECKED_CAST")
                val pair = item as? Map<String, Any?> ?: continue
                val texture = pair.map("second")?.map("m_Texture")
                when (pair.string("first")) {
                    "_MainTex" -> colour = local(texture) ?: return null
                    "_AlphaTex" -> mask = local(texture) ?: return null
                }
            }
            return colour to mask
        }
        val byId = base.objects.associateBy { it.pathId }
        val links = mutableMapOf<Long, Long>()
        for (obj in mod.objects) {
            if (obj.classId != ClassId.MATERIAL && obj.classId != ClassId.SPRITE) continue
            val src = ParsedObject(mod, obj)
            val (colour, mask) = binding(src) ?: continue
            if (colour == 0L || colour !in changed) continue
            val original = byId[obj.pathId] ?: continue
            if (original.classId != obj.classId) continue
            val dst = ParsedObject(base, original)
            val (oldColour, oldMask) = binding(dst) ?: continue
            if (colour != oldColour || oldMask == mask || src.name != dst.name) continue
            if (mask != 0L && mod.objectByPathId(mask)?.classId != ClassId.TEXTURE_2D) continue
            links[obj.pathId] = mask
        }
        return links
    }

    private fun pairFiles(base: BundleFile, mod: BundleFile): List<Pair<BundleNode, BundleNode>> {
        val baseFiles = base.serializedNodes
        val modFiles = mod.serializedNodes
        val pairs = ArrayList<Pair<BundleNode, BundleNode>>()
        for (modNode in modFiles) {
            val match = baseFiles.firstOrNull { it.path.equals(modNode.path, ignoreCase = true) }
            if (match != null) pairs += match to modNode
        }
        if (pairs.isEmpty() && baseFiles.size == 1 && modFiles.size == 1) pairs += baseFiles[0] to modFiles[0]
        return pairs
    }

    private class Diff(val changed: Set<Long>, val replaced: Int, val added: Int, val identical: Int)

    private fun diff(mod: SerializedFile, modResources: Map<String, ByteArray>, base: SerializedFile, baseResources: Map<String, ByteArray>): Diff {
        val baseIds = base.objects.associateBy { it.pathId }
        val changed = LinkedHashSet<Long>()
        var replaced = 0
        var added = 0
        var identical = 0
        for (obj in mod.objects) {
            if (obj.classId == ClassId.ASSET_BUNDLE) continue
            val original = baseIds[obj.pathId]
            when {
                original == null -> {
                    changed += obj.pathId
                    added++
                }
                original.classId != obj.classId -> {
                    changed += obj.pathId
                    replaced++
                }
                StreamRefs.mayHaveStreams(obj.classId) -> {
                    // Equal headers can still point at different pixels.
                    if (sameContent(mod, obj, modResources, base, original, baseResources)) {
                        identical++
                    } else {
                        changed += obj.pathId
                        replaced++
                    }
                }
                original.data.contentEquals(obj.data) -> identical++
                else -> {
                    changed += obj.pathId
                    replaced++
                }
            }
        }
        return Diff(changed, replaced, added, identical)
    }

    private fun sameContent(
        modFile: SerializedFile, mod: ObjectInfo, modResources: Map<String, ByteArray>,
        baseFile: SerializedFile, base: ObjectInfo, baseResources: Map<String, ByteArray>,
    ): Boolean = runCatching {
        digest(modFile, mod, modResources).contentEquals(digest(baseFile, base, baseResources))
    }.getOrDefault(false)

    private fun digest(file: SerializedFile, obj: ObjectInfo, resources: Map<String, ByteArray>): ByteArray {
        val parsed = ParsedObject(file, obj)
        val tree = parsed.tree ?: return MessageDigest.getInstance("SHA-1").digest(obj.data)
        val value = TypeTreeValues.read(tree, obj.data, file.bigEndian)
        val md = MessageDigest.getInstance("SHA-1")
        val refs = StreamRefs.find(tree.root, value)
        if (refs.all { it.offset == 0L && it.path.isEmpty() && it.size == 0L }) return md.digest(obj.data)
        for (ref in refs) {
            val data = resources[ref.nodeName]
            if (ref.size > 0 && data != null && ref.offset + ref.size <= data.size) {
                md.update(data, ref.offset.toInt(), ref.size.toInt())
            }
            ref.offset = 0
            ref.path = ""
        }
        md.update(TypeTreeValues.write(tree, value, file.bigEndian, obj.data.size))
        return md.digest()
    }

    /** A run of bytes inside a resource file, pointed at rather than copied: a voice bundle's audio runs to a hundred megabytes. */
    private class Slice(val data: ByteArray, val offset: Int, val size: Int)

    /** Pending stream payload of an object, written when resources are rebuilt. */
    private class Streams(val payloads: List<Slice?>)

    private class Override(val tree: TypeTree, val value: MutableMap<String, Any?>, val streams: Streams?)

    /** One SerializedFile of the output, collecting changes from all layers. */
    private class Target(val node: BundleNode, val original: SerializedFile, val baseResources: Map<String, ByteArray>) {
        val parts by lazy { BundleParts.read(original) }
        val originalIds by lazy { original.objects.mapTo(hashSetOf()) { it.pathId } }
        val sf: SerializedFile = original.editableCopy()
        val cabName: String = node.path
        val touched = HashSet<Long>()
        val restreamed = HashSet<Long>()
        val overrides = HashMap<Long, Override>()
        var changed = false

        fun put(info: ObjectInfo) {
            val index = sf.objects.indexOfFirst { it.pathId == info.pathId }
            if (index >= 0) {
                sf.objects[index] = info
            } else {
                // Keep the table sorted the way Unity writes it.
                val sorted = sf.objects.zipWithNext().all { (a, b) -> a.pathId <= b.pathId }
                if (sorted) {
                    val at = sf.objects.indexOfFirst { it.pathId > info.pathId }.let { if (it < 0) sf.objects.size else it }
                    sf.objects.add(at, info)
                } else {
                    sf.objects += info
                }
            }
            touched += info.pathId
            changed = true
        }

        /**
         * Rewrites stream data. When every stream-bearing object can be parsed the resource files are
         * rebuilt from the objects that still use them; otherwise new data is appended.
         */
        fun finish(): Map<String, ByteArray> {
            val streamObjects = sf.objects.filter { StreamRefs.mayHaveStreams(it.classId) }
            val needsWork = overrides.values.any { it.streams != null } || streamObjects.any { it.pathId in overrides }
            if (!needsWork) {
                for ((pid, override) in overrides) encodeOverride(pid, override)
                return emptyMap()
            }
            val compact = streamObjects.all { sf.typeOf(it)?.typeTree != null }
            // Each resource file is laid out first and filled once its size is known: a buffer that
            // grows piece by piece would hold the data two or three times over while it does.
            class Layout(var size: Long = 0, val parts: ArrayList<Pair<Long, Slice>> = ArrayList())
            val layouts = LinkedHashMap<String, Layout>()
            if (!compact) {
                for ((name, data) in baseResources) {
                    layouts.getOrPut(name) { Layout() }.apply {
                        parts += size to Slice(data, 0, data.size)
                        size += data.size
                    }
                }
            }
            fun place(ext: String, payload: Slice): Pair<String, Long> {
                val name = resourceName(ext)
                val layout = layouts.getOrPut(name) { Layout() }
                val offset = (layout.size + STREAM_ALIGNMENT - 1) / STREAM_ALIGNMENT * STREAM_ALIGNMENT
                layout.parts += offset to payload
                layout.size = offset + payload.size
                return name to offset
            }
            for (obj in streamObjects) {
                val override = overrides[obj.pathId]
                if (override != null) {
                    val refs = StreamRefs.find(override.tree.root, override.value)
                    val payloads = override.streams?.payloads.orEmpty()
                    refs.forEachIndexed { i, ref ->
                        if (ref.size <= 0) return@forEachIndexed
                        val payload = payloads.getOrNull(i)
                            ?: throw UnityFormatException("Stream data of object ${obj.pathId} is missing")
                        val (name, offset) = place(extensionOf(ref.nodeName), payload)
                        ref.offset = offset
                        ref.path = "archive:/$cabName/$name"
                    }
                    continue
                }
                if (!compact) continue
                val type = sf.typeOf(obj)?.typeTree ?: continue
                val value = TypeTreeValues.read(type, obj.data, sf.bigEndian)
                val refs = StreamRefs.find(type.root, value)
                if (refs.none { it.size > 0 }) continue
                for (ref in refs) {
                    if (ref.size <= 0) continue
                    val source = baseResources[ref.nodeName] ?: continue
                    if (ref.offset + ref.size > source.size) throw UnityFormatException("Stream outside ${ref.nodeName}")
                    val (name, offset) = place(extensionOf(ref.nodeName), Slice(source, ref.offset.toInt(), ref.size.toInt()))
                    ref.offset = offset
                    ref.path = "archive:/$cabName/$name"
                }
                val encoded = TypeTreeValues.write(type, value, sf.bigEndian, obj.data.size + 16)
                if (!encoded.contentEquals(obj.data)) {
                    obj.data = encoded
                    restreamed += obj.pathId
                }
            }
            for ((pid, override) in overrides) encodeOverride(pid, override)
            val result = LinkedHashMap<String, ByteArray>()
            if (compact) {
                // Keep every original resource file, emptied if nothing points into it any more.
                for (name in baseResources.keys) result[name] = ByteArray(0)
            }
            for ((name, layout) in layouts) {
                if (layout.size > Int.MAX_VALUE - 64) throw UnityFormatException("Resource file $name too large")
                val data = ByteArray(layout.size.toInt())
                for ((offset, part) in layout.parts) System.arraycopy(part.data, part.offset, data, offset.toInt(), part.size)
                result[name] = data
            }
            return result
        }

        private fun encodeOverride(pid: Long, override: Override) {
            val obj = sf.objects.first { it.pathId == pid }
            obj.data = TypeTreeValues.write(override.tree, override.value, sf.bigEndian, obj.data.size + 64)
        }

        private fun extensionOf(nodeName: String): String {
            val dot = nodeName.lastIndexOf('.')
            return if (dot >= 0) nodeName.substring(dot) else ".resS"
        }

        private fun resourceName(ext: String): String {
            val existing = baseResources.keys.firstOrNull { it.endsWith(ext, ignoreCase = true) && it.startsWith(cabName, ignoreCase = true) }
            return existing ?: "$cabName$ext"
        }
    }

    /** Copies objects of one mod file into a [Target]. */
    private class Transplant(val target: Target, val mod: SerializedFile, val modResources: Map<String, ByteArray>, val partial: Boolean) {
        val warnings = ArrayList<String>()
        private val externalMap = IntArray(mod.externals.size + 1)
        private var externalsDiffer = false
        private val scriptMap = HashMap<Int, Int>()

        init {
            for ((i, external) in mod.externals.withIndex()) {
                val found = target.sf.externals.indexOfFirst { it.key == external.key }
                // Selected objects have already had every external reference checked.
                // Do not add dependencies used exclusively by unselected prefabs.
                if (partial && found < 0) continue
                val index = if (found >= 0) {
                    found
                } else {
                    target.sf.externals += FileIdentifier(external.tempEmpty, external.guid.copyOf(), external.type, external.pathName)
                    target.changed = true
                    target.sf.externals.lastIndex
                }
                externalMap[i + 1] = index + 1
                if (index != i) externalsDiffer = true
            }
        }

        private fun mapFile(fileId: Int): Int = if (fileId <= 0 || fileId >= externalMap.size) fileId else externalMap[fileId]

        private fun scriptIndex(modIndex: Int): Int {
            if (modIndex < 0) return modIndex
            return scriptMap.getOrPut(modIndex) {
                val script = mod.scriptTypes.getOrNull(modIndex) ?: return@getOrPut -1
                val file = mapFile(script.fileIndex)
                val found = target.sf.scriptTypes.indexOfFirst { it.fileIndex == file && it.pathId == script.pathId }
                if (found >= 0) {
                    found
                } else {
                    target.sf.scriptTypes += LocalObjectIdentifier(file, script.pathId)
                    target.sf.scriptTypes.lastIndex
                }
            }
        }

        /** Returns true when the object was converted between type layouts. */
        fun apply(obj: ObjectInfo): Boolean {
            val modType = mod.typeOf(obj) ?: throw UnityFormatException("Object ${obj.pathId} has no type")
            val types = target.sf.types
            var converted = false
            val exact = types.indexOfFirst { it.signature() == modType.signature() }
            val typeIndex: Int
            var targetTree: TypeTree? = modType.typeTree
            if (exact >= 0) {
                typeIndex = exact
                targetTree = types[exact].typeTree ?: modType.typeTree
            } else {
                val similar = types.indexOfFirst {
                    it.classId == modType.classId && (modType.classId != ClassId.MONO_BEHAVIOUR || it.scriptId.contentEqualsNullable(modType.scriptId))
                }
                if (similar >= 0 && types[similar].typeTree != null && modType.typeTree != null) {
                    typeIndex = similar
                    targetTree = types[similar].typeTree
                    converted = true
                } else {
                    val copy = modType.copy()
                    copy.scriptTypeIndex = scriptIndex(modType.scriptTypeIndex)
                    if (!target.sf.enableTypeTree) copy.typeTree = null
                    types += copy
                    typeIndex = types.lastIndex
                    target.changed = true
                }
            }

            val hasStreams = StreamRefs.mayHaveStreams(obj.classId)
            val needsParse = converted || hasStreams || externalsDiffer
            val info = ObjectInfo(obj.pathId, if (mod.version >= 16 && target.sf.version >= 16) typeIndex else obj.typeIndex, modType.classId, obj.data)
            if (target.sf.version < 16) info.classId = obj.classId
            val sourceTree = modType.typeTree
            var value: MutableMap<String, Any?>? = null
            if (needsParse && sourceTree != null) {
                value = try {
                    TypeTreeValues.read(sourceTree, obj.data, mod.bigEndian)
                } catch (e: UnityFormatException) {
                    if (converted || hasStreams) throw e
                    null
                }
            }
            if (value == null || sourceTree == null) {
                if (converted) throw UnityFormatException("Cannot convert ${ClassId.name(obj.classId)} without a type tree")
                if (hasStreams && needsParse) throw UnityFormatException("${ClassId.name(obj.classId)} ${obj.pathId} needs a type tree")
                if (externalsDiffer) warnings += "unmapped-references:${obj.pathId}"
                target.overrides.remove(obj.pathId)
                target.put(info)
                return false
            }
            if (externalsDiffer) TypeTreeValues.remapPointers(sourceTree.root, value) { f, p -> mapFile(f) to p }
            var payloads: List<Slice?> = emptyList()
            if (hasStreams) {
                payloads = StreamRefs.find(sourceTree.root, value).map { ref ->
                    if (ref.size <= 0) {
                        null
                    } else {
                        val data = modResources[ref.nodeName]
                            ?: throw UnityFormatException("Mod stream file ${ref.nodeName} is missing")
                        if (ref.offset < 0 || ref.offset + ref.size > data.size) throw UnityFormatException("Mod stream outside ${ref.nodeName}")
                        val offset = ref.offset.toInt()
                        val length = ref.size.toInt()
                        // A small selected texture must not pin the other outfits' entire .resS.
                        if (partial && length < data.size / 2) Slice(data.copyOfRange(offset, offset + length), 0, length)
                        else Slice(data, offset, length)
                    }
                }
            }
            var tree: TypeTree = sourceTree
            if (converted && targetTree != null) {
                @Suppress("UNCHECKED_CAST")
                value = TypeConverter.convert(sourceTree.root, value, targetTree.root) as MutableMap<String, Any?>
                tree = targetTree
                val refs = StreamRefs.find(tree.root, value)
                if (refs.size != payloads.size) {
                    throw UnityFormatException("Stream layout of ${ClassId.name(obj.classId)} changed between versions")
                }
            }
            val streams = if (payloads.any { it != null }) Streams(payloads) else null
            // Embedded textures without a stream need no deferred offset patch.
            // Keep only the serialized form instead of retaining their decoded tree.
            if (streams == null) {
                if (converted || externalsDiffer) info.data = TypeTreeValues.write(tree, value, target.sf.bigEndian, obj.data.size)
                target.overrides.remove(obj.pathId)
            } else {
                target.overrides[obj.pathId] = Override(tree, value, streams)
            }
            target.put(info)
            return converted
        }

        /** Adds container entries for new objects and refreshes preload slices of changed ones. */
        fun mergeAssetBundle(changed: Set<Long>, layerWarnings: MutableList<String>, addedMasks: Set<Long>) {
            val modAbObj = mod.objects.firstOrNull { it.classId == ClassId.ASSET_BUNDLE } ?: return
            val baseAbObj = target.sf.objects.firstOrNull { it.classId == ClassId.ASSET_BUNDLE } ?: return
            val modTree = mod.typeOf(modAbObj)?.typeTree
            val baseTree = target.sf.typeOf(baseAbObj)?.typeTree
            if (modTree == null || baseTree == null) {
                if (changed.any { id -> target.original.objects.none { it.pathId == id } }) layerWarnings += "new-objects-without-type-tree"
                return
            }
            val modValue = TypeTreeValues.read(modTree, modAbObj.data, mod.bigEndian)
            val modInfo = AssetBundleInfo.fromValue(modValue)
            val override = target.overrides[baseAbObj.pathId]
            val baseValue = override?.value ?: TypeTreeValues.read(baseTree, baseAbObj.data, target.sf.bigEndian)
            val containers = baseValue.list("m_Container") ?: return
            val preload = baseValue.list("m_PreloadTable") ?: return
            var modified = false

            fun pptr(file: Int, path: Long): MutableMap<String, Any?> = linkedMapOf("m_FileID" to file.toLong(), "m_PathID" to path)
            fun preloadSlice(index: Int, size: Int): List<Pair<Int, Long>> =
                (index until minOf(preload.size, index + size)).mapNotNull { i ->
                    @Suppress("UNCHECKED_CAST")
                    (preload[i] as? Map<String, Any?>)?.let { (it["m_FileID"] as Number).toInt() to it.long("m_PathID") }
                }

            for (entry in modInfo.containers) {
                if (entry.fileId != 0) continue
                val extendOnly = partial || entry.pathId !in changed
                if (extendOnly && addedMasks.isEmpty()) continue
                var slice = modInfo.preloadOf(entry).map { (f, p) -> mapFile(f) to p }
                if (extendOnly && slice.none { (f, p) -> f == 0 && p in addedMasks }) continue
                @Suppress("UNCHECKED_CAST")
                val existing = containers.firstOrNull { item ->
                    val pair = item as? Map<String, Any?> ?: return@firstOrNull false
                    pair.string("first") == entry.path && pair.map("second")?.map("asset")?.long("m_PathID") == entry.pathId
                } as MutableMap<String, Any?>?
                if (existing != null) {
                    val second = existing.map("second") ?: continue
                    val current = preloadSlice((second["preloadIndex"] as Number).toInt(), (second["preloadSize"] as Number).toInt())
                    // Never replace a partial merge's container or pull in unrelated dependencies.
                    if (extendOnly) slice = current + slice.filter { (f, p) -> f == 0 && p in addedMasks && (f to p) !in current }
                    if (current.toSet() == slice.toSet() || slice.isEmpty()) continue
                    second["preloadIndex"] = preload.size.toLong()
                    second["preloadSize"] = slice.size.toLong()
                } else {
                    if (extendOnly) continue
                    containers += linkedMapOf(
                        "first" to UnityString.of(entry.path),
                        "second" to linkedMapOf(
                            "preloadIndex" to preload.size.toLong(),
                            "preloadSize" to slice.size.toLong(),
                            "asset" to pptr(0, entry.pathId),
                        ),
                    )
                }
                slice.forEach { (f, p) -> preload += pptr(f, p) }
                modified = true
            }
            val deps = baseValue.list("m_Dependencies")
            if (!partial && deps != null) {
                val present = deps.map { it.toString() }.toMutableSet()
                for (dep in modInfo.dependencies) {
                    if (present.add(dep)) {
                        deps += UnityString.of(dep)
                        modified = true
                    }
                }
            }
            if (!modified) return
            @Suppress("UNCHECKED_CAST")
            containers.sortWith(compareBy { ((it as Map<String, Any?>)["first"] as? UnityString)?.text ?: "" })
            target.overrides[baseAbObj.pathId] = Override(baseTree, baseValue, null)
            target.touched += baseAbObj.pathId
            target.changed = true
        }
    }
}

private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
    if (this == null || other == null) this == null && other == null else this.contentEquals(other)

/** Rewrites a value read with one type layout into another layout, matching fields by name. */
object TypeConverter {
    private val primitives = setOf(
        "SInt8", "UInt8", "char", "bool", "SInt16", "short", "UInt16", "unsigned short", "SInt32", "int", "Type*",
        "UInt32", "unsigned int", "SInt64", "long long", "UInt64", "unsigned long long", "FileSize", "float", "double",
    )

    private fun isArrayContainer(node: TypeTreeNode) = node.children.isNotEmpty() && (node.children[0].isArray || node.children[0].type == "Array")

    @Suppress("UNCHECKED_CAST")
    fun convert(from: TypeTreeNode, value: Any?, to: TypeTreeNode): Any? {
        if (to.type in primitives) {
            return when (to.type) {
                "float" -> (value as? Number)?.toFloat() ?: 0f
                "double" -> (value as? Number)?.toDouble() ?: 0.0
                "bool" -> value as? Boolean ?: ((value as? Number)?.toLong() ?: 0L) != 0L
                else -> when (value) {
                    is Number -> value.toLong()
                    is Boolean -> if (value) 1L else 0L
                    else -> 0L
                }
            }
        }
        if (to.type == "string") return value as? UnityString ?: UnityString(ByteArray(0))
        if (to.type == "TypelessData") return value as? ByteArray ?: ByteArray(0)
        if (isArrayContainer(to) || to.isArray) {
            val toArray = if (to.isArray) to else to.children[0]
            val toElement = toArray.children.getOrNull(1) ?: return mutableListOf<Any?>()
            if (value is ByteArray) return value
            val fromArray = when {
                from.isArray -> from
                isArrayContainer(from) -> from.children[0]
                else -> null
            }
            val fromElement = fromArray?.children?.getOrNull(1)
            val list = value as? List<*> ?: return mutableListOf<Any?>()
            return list.map { item -> if (fromElement != null) convert(fromElement, item, toElement) else defaultValue(toElement) }.toMutableList()
        }
        val source = value as? Map<String, Any?>
        val result = LinkedHashMap<String, Any?>()
        for (child in to.children) {
            val fromChild = from.children.firstOrNull { it.name == child.name }
            result[child.name] = if (fromChild != null && source != null && source.containsKey(child.name)) {
                convert(fromChild, source[child.name], child)
            } else {
                defaultValue(child)
            }
        }
        return result
    }

    fun defaultValue(node: TypeTreeNode): Any? = when {
        node.type == "float" -> 0f
        node.type == "double" -> 0.0
        node.type == "bool" -> false
        node.type in primitives -> 0L
        node.type == "string" -> UnityString(ByteArray(0))
        node.type == "TypelessData" -> ByteArray(0)
        isArrayContainer(node) || node.isArray -> mutableListOf<Any?>()
        else -> LinkedHashMap<String, Any?>().also { map -> node.children.forEach { map[it.name] = defaultValue(it) } }
    }
}
