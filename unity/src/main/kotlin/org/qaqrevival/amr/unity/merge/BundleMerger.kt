package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.assets.StreamRefs
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.assets.TextureFormat
import org.qaqrevival.amr.unity.assets.TextureQuality
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.serialized.int
import org.qaqrevival.amr.unity.assets.resourceMap
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.unity.compress.CompressionType
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.ByteRegion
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
    /** A locally prepared PNG snapshot is only ever a source of these texture IDs. */
    val textureOnly: Boolean = false,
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
    val enhancedPages: Int = 0,
    /** Counts final edited objects once per file, including HD and excluding stream relocation. */
    val changedTypes: Map<String, Int> = emptyMap(),
) {
    val changed: Boolean get() = bytes != null
}

/** Delta of one mod against an original. */
class DeltaResult(val delta: Set<Long>, val replaced: Int, val added: Int, val identical: Int, val matchedFile: Boolean)

/**
 * Builds a game bundle from the **current** original and the objects mods change.
 *
 * Native objects keep their encoding. Windows textures are decoded into the target layout.
 * Objects the game added after the mod was made stay in place, which is what repairs a mod after
 * an update adds e.g. a new skin to the same bundle.
 */
object BundleMerger {
    private val STREAM_ALIGNMENT = 16

    fun delta(base: BundleFile, mod: BundleFile, codec: TextureCodec = TextureCodec()): DeltaResult {
        val pairs = pairFiles(base, mod)
        if (pairs.isEmpty()) return DeltaResult(emptySet(), 0, 0, 0, false)
        val baseResources = base.resourceMap()
        val modResources = mod.resourceMap()
        val result = HashSet<Long>()
        var replaced = 0
        var added = 0
        var identical = 0
        for ((baseNode, modNode) in pairs) {
            val baseSf = SerializedFile.view(baseNode.data)
            val modSf = SerializedFile.view(modNode.data)
            if (crossPlatform(baseSf, modSf)) {
                if (pairs.size != 1 || mod.serializedNodes.size != 1 || base.serializedNodes.size != 1)
                    throw UnityFormatException("Multiple serialized PC files")
                val changes = TextureTransfer(baseSf, baseResources, modSf, modResources, codec).transfer(null, null, null)
                result += changes
                replaced += changes.size
                identical += modSf.objects.count { it.classId == ClassId.TEXTURE_2D } - changes.size
                continue
            }
            val d = diff(modSf, modResources, baseSf, baseResources, codec)
            result += d.changed
            replaced += d.replaced
            added += d.added
            identical += d.identical
        }
        return DeltaResult(result, replaced, added, identical, true)
    }

    private fun crossPlatform(base: SerializedFile, mod: SerializedFile): Boolean {
        if (base.targetPlatform != 13 || mod.targetPlatform == 13) return false
        if (mod.targetPlatform !in setOf(5, 19)) throw UnityFormatException("Unsupported platform ${mod.targetPlatform}")
        return true
    }

    /**
     * @param consume empties the layers' bundles once their data has been taken over, so a large
     *   mod is not held beside the output while that is written. The layers are useless afterwards.
     */
    fun merge(base: BundleFile, layers: List<MergeLayer>, compression: Int = CompressionType.LZ4, consume: Boolean = false,
              codec: TextureCodec = TextureCodec(), enhance: Boolean = false, excludedParts: Set<String> = emptySet()): MergeResult {
        val baseResources = base.resourceMap()
        val reports = ArrayList<LayerReport>()
        val owners = HashMap<Pair<String, Long>, MutableList<String>>()
        val targets = LinkedHashMap<String, Target>()
        val layerWarnings = HashMap<String, MutableList<String>>()
        val budget = TextureBudget()

        for (layer in layers) {
            val warnings = layerWarnings.getOrPut(layer.id) { ArrayList() }
            val bundle = layer.open()
            val pairs = pairFiles(base, bundle)
            if (layer.parts != null && (pairs.size != 1 || base.serializedNodes.size != 1 || bundle.serializedNodes.size != 1)) {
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
                val target = targets.getOrPut(baseNode.path) { Target(baseNode, SerializedFile.view(baseNode.data), baseResources) }
                val modSf = SerializedFile.view(modNode.data)
                // The serialized objects now own their payloads. The resource
                // nodes still supply streams and are released after the layer.
                if (consume) modNode.data = ByteArray(0)
                if (modSf.unityVersion != target.original.unityVersion) warnings += "unity-version:${modSf.unityVersion}->${target.original.unityVersion}"
                if (modSf.targetPlatform != target.original.targetPlatform) warnings += "platform:${modSf.targetPlatform}->${target.original.targetPlatform}"
                if (crossPlatform(target.original, modSf) || layer.textureOnly) {
                    if (layer.textureOnly && (layer.delta.isNullOrEmpty() || modSf.targetPlatform != 13 || target.original.targetPlatform != 13))
                        throw UnityFormatException("Missing PNG texture selection")
                    if (pairs.size != 1 || bundle.serializedNodes.size != 1 || base.serializedNodes.size != 1)
                        throw UnityFormatException("Multiple serialized PC files")
                    val transfer = TextureTransfer(target.original, baseResources, modSf, modResources, codec)
                    // A new partial selection may not have measured its complete delta yet.
                    val all = layer.delta ?: if (layer.parts != null) transfer.transfer(null, null, null) else null
                    val changed = transfer.transfer(all, layer.parts) { page, surface ->
                        budget.reserve(surface.data.size * (if (page.mask == null) 4 else 5))
                        target.install(page, surface)
                        for (id in page.ids) {
                            owners.getOrPut(baseNode.path to id) { ArrayList() } += layer.id
                            used += id
                        }
                        converted += page.ids.size
                        replaced += page.ids.size
                    }
                    complete += all ?: changed
                    identical += modSf.objects.count { it.classId == ClassId.TEXTURE_2D } - changed.size
                    continue
                }
                val measured = layer.delta?.let { wanted ->
                    val byPid = modSf.objects.associateBy { it.pathId }
                    val selected = wanted.filter { byPid[it] != null && byPid[it]!!.classId != ClassId.ASSET_BUNDLE }.toSet()
                    val baseIds = target.original.objects.associateBy { it.pathId }
                    Diff(selected, selected.count { baseIds.containsKey(it) }, selected.count { !baseIds.containsKey(it) }, modSf.objects.size - selected.size)
                } ?: diff(modSf, modResources, target.original, baseResources, codec)
                complete += measured.changed
                val links = textureDependencies(target.original, modSf, measured.changed)
                val masks = links.values.filterTo(mutableSetOf()) { it != 0L }
                val expanded = measured.changed + links.keys + masks
                val selected = if (layer.parts == null) expanded else {
                    val modParts = BundleParts.read(modSf) ?: throw UnityFormatException("Missing mod containers")
                    val baseParts = target.parts ?: throw UnityFormatException("Missing game containers")
                    modParts.select(baseParts, target.original, modSf, layer.parts, expanded)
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
                // The game loads what a part's containers list, so an object it does not have is listed with them.
                val listed = (if (layer.parts == null) masks else selected).filterTo(mutableSetOf()) { it in selected && it !in target.originalIds }
                if (layer.parts == null || listed.isNotEmpty()) transplant.mergeAssetBundle(changes.changed, warnings, listed)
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

        var enhanced = 0
        if (enhance) {
            val node = base.serializedNodes.singleOrNull() ?: throw UnityFormatException("Expected a single artwork file")
            val target = targets.getOrPut(node.path) { Target(node, SerializedFile.view(node.data), baseResources) }
            enhanced = target.enhance(codec, budget, excludedParts)
        }
        for (target in targets.values) target.convertDesktopBlocks(codec, budget)
        val changedTargets = targets.values.filter { it.changed }
        if (changedTargets.isEmpty()) return MergeResult(null, reports, conflicts)

        // Serialization releases the object table, so collect the small summary before writing.
        val types = changedTargets.asSequence().flatMap { target ->
            target.sf.objects.asSequence().filter { it.pathId in target.touched }
        }.groupingBy { ClassId.name(it.classId) }.eachCount()
        val bytes = write(base, changedTargets, compression)
        return MergeResult(bytes, reports, conflicts, owners.values.mapNotNull { it.lastOrNull() }.toSet(), enhanced, types)
    }

    /** Build a local, previewable MOD. Never open a writable game handle during import. */
    fun prepareArtwork(
        base: BundleFile, logical: String, inputs: List<LooseArtwork.Input>, codec: TextureCodec,
        rejected: ((String, Exception) -> Unit)? = null,
    ): Pair<ByteArray, Set<Long>>? {
        val node = base.serializedNodes.singleOrNull() ?: throw UnityFormatException("Expected one serialized file")
        val file = SerializedFile.view(node.data)
        val resources = base.resourceMap()
        val pages = Pages(file, resources)
        if (file.targetPlatform != 13 || logical.lowercase() != pages.name) throw UnityFormatException("Unexpected Android artwork bundle")
        val target = Target(node, file, resources)
        val budget = TextureBudget()
        val keys = LooseArtwork.keys(pages)
        val claimed = mutableSetOf<Long>()
        for (input in inputs.sortedBy { it.key }) {
            val page: Page
            val surface: Surface
            try {
                page = keys[input.key]?.singleOrNull() ?: throw UnityFormatException("Missing or ambiguous texture ${input.key}")
                if (page.ids.any { !claimed.add(it) }) throw UnityFormatException("Shared texture ${input.key}")
                surface = LooseArtwork.prepare(pages, page, input, codec) ?: continue
                budget.reserve(surface.data.size * (if (page.mask == null) 4 else 5))
            } catch (e: Exception) {
                if (rejected == null || e is java.util.concurrent.CancellationException) throw e
                rejected(input.key, e)
                continue
            }
            target.install(page, surface)
        }
        if (!target.changed) return null
        return write(base, listOf(target), CompressionType.LZ4) to target.touched
    }

    /**
     * Cuts the parts [keys] out of [source]: a bundle of the same name holding every object of
     * theirs, what those objects refer to and the streams they use, and nothing of another part.
     * Laid over the game's file it gives what [source] gives with only [keys] taken from it.
     */
    fun cut(source: BundleFile, keys: Set<String>, compression: Int = CompressionType.LZ4): ByteArray = Cutter(source).cut(keys, compression)

    /** With [consume] the caller gives the serialized node to the cutter's read-only view. */
    class Cutter(private val source: BundleFile, consume: Boolean = false) {
        private val node = source.serializedNodes.singleOrNull() ?: throw UnityFormatException("Expected one serialized file")
        private val file = SerializedFile.view(node.data).also { if (consume) node.data = ByteArray(0) }
        private val resources = source.resourceMap()
        private val byId = file.objects.associateBy { it.pathId }
        val parts = BundleParts.read(file) ?: throw UnityFormatException("Missing containers")

        fun cut(keys: Set<String>, compression: Int = CompressionType.LZ4): ByteArray {
            val kept = hashSetOf<Long>()
            val open = ArrayDeque<Long>()
            for (key in keys) open += parts.objects[key] ?: throw UnityFormatException("Missing part $key")
            while (open.isNotEmpty()) {
                val id = open.removeLast()
                val obj = byId[id] ?: continue
                if (obj.classId == ClassId.ASSET_BUNDLE || !kept.add(id)) continue
                val parsed = ParsedObject(file, obj)
                val root = (parsed.tree ?: throw UnityFormatException("Missing type tree $id")).root
                if (!TypeTreeValues.containsPointer(root)) continue
                val refs = mutableListOf<Pair<Int, Long>>()
                TypeTreeValues.collectPointers(root, parsed.metadata, refs)
                for ((at, ref) in refs) if (at == 0 && ref != 0L && ref !in kept) open += ref
            }
            val target = Target(node, file, resources)
            target.keepOnly(kept, parts.name, keys)
            val streams = target.finish()
            val nodes = source.nodes.mapTo(ArrayList()) { BundleNode(it.path, it.flags, streams[it.path] ?: it.data) }
            val serialized = nodes.first { it.path == node.path }
            for ((name, data) in streams) if (nodes.none { it.path == name }) nodes += BundleNode(name, 0, data)
            val cut = BundleFile(source.formatVersion, source.playerVersion, source.engineVersion, source.flags, nodes, compression)
            val bytes = cut.writeSegments(compression, mapOf(serialized to target.serialize()))
            nodes.clear() // Let go of the uncompressed cut before reading it back.
            verify(bytes, keys, kept)
            return bytes
        }

        /** The cut is what gets kept, so it is read back before the file it came from is let go. */
        private fun verify(bytes: ByteArray, keys: Set<String>, kept: Set<Long>) {
            val data = BundleFile.read(bytes) { _, flags -> flags and 4 == 0 }.serializedNodes.single().data
            val remaining = kept.toMutableSet()
            var tables = 0
            val reread = SerializedFile.readSelected(data) { type, id, _, _ ->
                if (type == ClassId.ASSET_BUNDLE) {
                    tables++
                    true
                } else {
                    if (!remaining.remove(id) || byId[id]?.classId != type) throw UnityFormatException("Unexpected cut object $id")
                    // Stream offsets can change. Check their IDs and types above, without
                    // copying all inline pixels just to discard them after verification.
                    !StreamRefs.mayHaveStreams(type)
                }
            }
            if (tables != 1 || remaining.isNotEmpty()) throw UnityFormatException("Object count mismatch after cut")
            val now = BundleParts.read(reread)
            if (now == null || now.name != parts.name || now.objects != parts.objects.filterKeys { it in keys })
                throw UnityFormatException("Cut lost a part of ${parts.name}")
            for (obj in reread.objects) {
                if (obj.classId != ClassId.ASSET_BUNDLE && !obj.contentEquals(byId.getValue(obj.pathId)))
                    throw UnityFormatException("Cut changed object ${obj.pathId}")
            }
        }
    }

    private fun write(base: BundleFile, changedTargets: List<Target>, compression: Int): ByteArray {
        val segments = HashMap<BundleNode, List<ByteRegion>>()
        val outNodes = base.nodes.map { BundleNode(it.path, it.flags, it.data) }.toMutableList()
        for (target in changedTargets) {
            val resources = target.finish()
            val sfNode = outNodes.first { it.path == target.node.path }
            segments[sfNode] = target.serialize(verifyOriginal = true)
            for ((name, data) in resources) {
                val existing = outNodes.firstOrNull { it.path == name }
                if (existing != null) existing.data = data else outNodes += BundleNode(name, 0, data)
            }
        }
        val output = BundleFile(base.formatVersion, base.playerVersion, base.engineVersion, base.flags, outNodes, compression)
        val bytes = output.writeSegments(compression, segments)
        val count = BundleFile.verifyNodes(bytes, segments.mapKeys { it.key.path })
        if (count < base.nodes.size) throw UnityFormatException("Merged bundle lost files")
        return bytes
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

    private fun diff(mod: SerializedFile, modResources: Map<String, ByteArray>, base: SerializedFile, baseResources: Map<String, ByteArray>, codec: TextureCodec): Diff {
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
                original.contentEquals(obj) -> identical++
                base.targetPlatform == 13 && obj.classId == ClassId.MONO_BEHAVIOUR && runCatching {
                    val left = ParsedObject(mod, obj)
                    val right = ParsedObject(base, original)
                    left.type?.scriptId.contentEquals(right.type?.scriptId) && SpineDefaults.same(left.value, right.value)
                }.getOrDefault(false) -> identical++
                else -> {
                    changed += obj.pathId
                    replaced++
                }
            }
        }
        if (base.targetPlatform == 13 && changed.isNotEmpty()) {
            for (obj in mod.objects) {
                if (obj.classId != ClassId.TEXTURE_2D || obj.pathId !in changed ||
                    baseIds[obj.pathId]?.classId != ClassId.TEXTURE_2D) continue
                if (sameArtwork(mod, obj, modResources, base, baseResources, codec)) {
                    changed -= obj.pathId
                    identical++
                    replaced--
                }
            }
        }
        return Diff(changed, replaced, added, identical)
    }

    private fun sameArtwork(mod: SerializedFile, obj: ObjectInfo, modResources: Map<String, ByteArray>,
                            base: SerializedFile, baseResources: Map<String, ByteArray>, codec: TextureCodec): Boolean {
        val incoming = ParsedObject(mod, obj)
        val original = ParsedObject(base, base.objectByPathId(obj.pathId) ?: return false)
        if (incoming.tree == null || original.tree == null) return false
        val left = incoming.metadata
        val right = original.metadata
        if (left.string("m_Name").isBlank() || left.string("m_Name") != right.string("m_Name")) return false
        if (left.int("m_Width") == right.int("m_Width") && left.int("m_Height") == right.int("m_Height") &&
            left.int("m_TextureFormat") == right.int("m_TextureFormat")) return false
        val name = AssetBundleInfo.read(mod)?.name ?: return false
        val a = Textures.extract(mod, obj.pathId, modResources) ?: return false
        if (codec.stock?.covers(name, a) == true) return codec.stock.contains(name, a)
        if (left["m_ColorSpace"] != right["m_ColorSpace"] || left["m_TextureSettings"] != right["m_TextureSettings"]) return false
        val b = Textures.extract(base, obj.pathId, baseResources) ?: return false
        if (a.width != b.width || a.height != b.height) return false
        val src = codec.pixels(a) ?: return false
        val dst = codec.pixels(b) ?: return false
        return TextureQuality.equivalent(src, a.width, a.height, dst, b.width, b.height)
    }

    private fun sameContent(
        modFile: SerializedFile, mod: ObjectInfo, modResources: Map<String, ByteArray>,
        baseFile: SerializedFile, base: ObjectInfo, baseResources: Map<String, ByteArray>,
    ): Boolean = runCatching {
        digest(modFile, mod, modResources).contentEquals(digest(baseFile, base, baseResources))
    }.getOrDefault(false)

    private fun digest(file: SerializedFile, obj: ObjectInfo, resources: Map<String, ByteArray>): ByteArray {
        val parsed = ParsedObject(file, obj)
        val md = MessageDigest.getInstance("SHA-1")
        fun raw(): ByteArray {
            obj.updateDigest(md)
            return md.digest()
        }
        val tree = parsed.tree ?: return raw()
        val value = parsed.metadata
        val refs = StreamRefs.find(tree.root, value)
        if (refs.all { it.offset == 0L && it.path.isEmpty() && it.size == 0L }) return raw()
        for (ref in refs) {
            val data = resources[ref.nodeName]
            if (ref.size > 0 && data != null && ref.offset + ref.size <= data.size) {
                md.update(data, ref.offset.toInt(), ref.size.toInt())
            }
            ref.offset = 0
            ref.path = ""
        }
        md.update(TypeTreeValues.write(tree, value, file.bigEndian, obj.dataSize))
        return md.digest()
    }

    /** A run of bytes inside a resource file, pointed at rather than copied: a voice bundle's audio runs to a hundred megabytes. */
    private class Slice(val data: ByteArray, val offset: Int, val size: Int)

    /** Pending stream payload of an object, written when resources are rebuilt. */
    private class Streams(val payloads: List<Slice?>)

    private class Override(val tree: TypeTree, val value: MutableMap<String, Any?>, val streams: Streams?)

    /** Repacking needs room for both the streams and the compressed output. */
    private class TextureBudget {
        var remaining = minOf(96L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6)
        fun reserve(bytes: Int) {
            if (bytes > remaining) throw UnityFormatException("Texture conversion exceeds memory budget")
            remaining -= bytes
        }
    }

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
        private var cut = false

        fun serialize(verifyOriginal: Boolean = false): List<ByteRegion> {
            val bytes = sf.segments()
            if (verifyOriginal) verifyLayout(bytes)
            sf.objects.clear()
            overrides.clear()
            return bytes
        }

        /** Check the written table and every untouched object before packing.
         * verifyNodes then checks the decompressed bytes against these exact segments. */
        private fun verifyLayout(parts: List<ByteRegion>) {
            val remaining = original.objects.associateByTo(HashMap()) { it.pathId }
            val header = parts.first().bytes
            var offset = header.size
            var count = 0
            SerializedFile.inspectLayout(header, parts.sumOf { it.size }) { id, start, size ->
                val current = sf.objects.getOrNull(count++)
                offset = (offset + 7) and -8
                if (current == null || current.pathId != id || start != offset || current.dataSize != size)
                    throw UnityFormatException("Invalid object layout for $id")
                offset += size
                val prior = remaining.remove(id)
                if (prior != null && id !in touched && id !in restreamed && !prior.contentEquals(current))
                    throw UnityFormatException("Object $id changed unexpectedly")
            }
            if (remaining.isNotEmpty()) throw UnityFormatException("Merged bundle lost object ${remaining.keys.first()}")
            if (count != sf.objects.size) throw UnityFormatException("Object count mismatch after merge")
        }

        /** Leaves only [ids] in the file, listed under the containers that make up the parts [keys]. */
        fun keepOnly(ids: Set<Long>, bundle: String, keys: Set<String>) {
            val holder = sf.objects.singleOrNull { it.classId == ClassId.ASSET_BUNDLE } ?: throw UnityFormatException("Missing containers")
            val table = ParsedObject(sf, holder)
            val tree = table.tree ?: throw UnityFormatException("Missing type tree")
            val containers = table.value.list("m_Container") ?: throw UnityFormatException("Missing containers")
            val preload = table.value.list("m_PreloadTable") ?: throw UnityFormatException("Missing preload table")
            val listed = ArrayList<Any?>()
            val moved = HashMap<Pair<Int, Int>, Int>()
            fun move(holder: MutableMap<String, Any?>) {
                val from = holder.int("preloadIndex")
                val size = holder.int("preloadSize")
                holder["preloadIndex"] = if (size <= 0) 0L else moved.getOrPut(from to size) {
                    listed.size.also { listed.addAll(preload.subList(from, minOf(preload.size, from + size))) }
                }.toLong()
            }
            containers.retainAll { item ->
                @Suppress("UNCHECKED_CAST")
                val pair = item as Map<String, Any?>
                val asset = pair.map("second")?.map("asset")
                asset != null && asset.int("m_FileID") == 0 && BundleParts.key(bundle, pair.string("first").lowercase()) in keys
            }
            for (item in containers) {
                @Suppress("UNCHECKED_CAST")
                move((item as Map<String, Any?>).map("second")!!)
            }
            table.value.map("m_MainAsset")?.let { main ->
                main["preloadIndex"] = 0L
                main["preloadSize"] = 0L
                main.map("asset")?.let { it["m_FileID"] = 0L; it["m_PathID"] = 0L }
            }
            preload.clear()
            preload.addAll(listed)
            holder.data = TypeTreeValues.write(tree, table.value, sf.bigEndian, holder.dataSize)
            sf.objects.retainAll { it.pathId in ids || it.classId == ClassId.ASSET_BUNDLE }
            if (sf.objects.any { StreamRefs.mayHaveStreams(it.classId) && sf.typeOf(it)?.typeTree == null }) throw UnityFormatException("Missing type tree")
            cut = true
        }

        private fun current(id: Long): TextureData? {
            val override = overrides[id] ?: return Textures.extract(sf, id, baseResources)
            val value = override.value
            val slice = override.streams?.payloads?.singleOrNull()
            val data = if (slice != null) ByteRegion(slice.data, slice.offset, slice.size)
            else when (val inline = value["image data"]) {
                is ByteRegion -> inline
                is ByteArray -> ByteRegion(inline)
                else -> return null
            }
            return TextureData(id, value.string("m_Name"), value.int("m_Width"), value.int("m_Height"), value.int("m_TextureFormat"), data)
        }

        fun install(page: Page, surface: Surface) {
            installTexture(page.id, surface, false, page.mask != null)
            page.mask?.let { installTexture(it, surface, true, true) }
        }

        private fun installTexture(id: Long, surface: Surface, mask: Boolean, split: Boolean) {
            val obj = sf.objectByPathId(id) ?: throw UnityFormatException("Missing texture $id")
            val tree = sf.typeOf(obj)?.typeTree ?: throw UnityFormatException("Missing texture tree $id")
            val v = overrides[id]?.value ?: ParsedObject(sf, obj).metadata
            val refs = StreamRefs.find(tree.root, v)
            if ("image data" !in v || "m_TextureFormat" !in v || v.int("m_ImageCount") > 1 ||
                v.int("m_TextureDimension") !in setOf(0, 2) || refs.size > 1) throw UnityFormatException("Unsupported Texture2D layout $id")
            val bytes = surface.encode(mask, split)
            v["m_Width"] = surface.w.toLong()
            v["m_Height"] = surface.h.toLong()
            v["m_TextureFormat"] = (if (mask) TextureFormat.R8 else TextureFormat.RGBA32).toLong()
            v["m_CompleteImageSize"] = bytes.size.toLong()
            v["m_MipCount"] = 1L
            v["m_MipMap"] = false
            v["m_MipsStripped"] = 0L
            v["m_StreamingMipmaps"] = false
            v["m_PlatformBlob"] = ByteArray(0)
            val ref = refs.singleOrNull()
            val streams = if (ref != null && ref.size > 0) {
                ref.size = bytes.size.toLong()
                v["image data"] = ByteArray(0)
                Streams(listOf(Slice(bytes, 0, bytes.size)))
            } else {
                v["image data"] = bytes
                null
            }
            overrides[id] = Override(tree, v, streams)
            touched += id
            changed = true
        }

        fun enhance(codec: TextureCodec, budget: TextureBudget, excludedParts: Set<String>): Int {
            if (sf.targetPlatform != 13) return 0
            val layout = Pages(sf, baseResources)
            val pristine by lazy { Pages(original, baseResources).contents }
            val blocked = if (excludedParts.isEmpty()) emptySet() else {
                val spans = parts?.objects ?: return 0
                if (!spans.keys.containsAll(excludedParts)) return 0
                excludedParts.flatMapTo(hashSetOf()) { spans.getValue(it) }
            }
            var count = 0
            for (page in layout.entries.values.sortedByDescending { it.ids.any(touched::contains) }) {
                if (!page.primary || page.mask in layout.shared || page.ids.any { it in blocked }) continue
                val tex = current(page.id) ?: continue
                val factor = page.qualityFactor(tex, layout.shared)
                if (factor == 0) continue
                val bytes = tex.width * tex.height * factor * factor * (if (page.mask == null) 4 else 5)
                if (bytes > budget.remaining) continue
                val surface = page.pixels(::current, codec) ?: continue
                budget.reserve(bytes)
                val reference = if (factor == 2 && page.id in touched &&
                    page.spine?.let(AtlasReference::eligible) == true) pristine else null
                install(page, page.enhance(surface, factor, reference, codec))
                count++
            }
            return count
        }

        /** Some Android AB editors put BC blocks directly inside an Android header. */
        fun convertDesktopBlocks(codec: TextureCodec, budget: TextureBudget) {
            if (sf.targetPlatform != 13) return
            for (obj in sf.objects) {
                if (obj.classId != ClassId.TEXTURE_2D || obj.pathId !in touched) continue
                val v = overrides[obj.pathId]?.value ?: ParsedObject(sf, obj).metadata
                if (!v.int("m_TextureFormat").isDesktopBlock()) continue
                val tex = current(obj.pathId) ?: throw UnityFormatException("Missing BC texture ${obj.pathId}")
                val data = codec.pixels(tex) ?: throw UnityFormatException("Unsupported BC texture ${tex.name}")
                budget.reserve(data.size * 4)
                installTexture(tex.pathId, Surface(tex.width, tex.height, data, false), false, false)
            }
        }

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
            val needsWork = cut || overrides.values.any { it.streams != null } || streamObjects.any { it.pathId in overrides }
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
                val value = TypeTreeValues.read(type, obj, sf.bigEndian, borrowImageData = true)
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
                val encoded = TypeTreeValues.write(type, value, sf.bigEndian, obj.dataSize)
                if (!obj.contentEquals(encoded, 0, encoded.size)) {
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
            obj.data = TypeTreeValues.write(override.tree, override.value, sf.bigEndian, obj.dataSize)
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
            val exact = types.indexOfFirst { it.classId == modType.classId && it.isStripped == modType.isStripped &&
                it.scriptId.contentEqualsNullable(modType.scriptId) && it.oldTypeHash.contentEqualsNullable(modType.oldTypeHash) }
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
            // A small selected object must not retain a whole layer's inline textures.
            val payload = if (partial && obj.dataSize < obj.payload.bytes.size / 2) ByteRegion(obj.data) else obj.payload
            val info = ObjectInfo(obj.pathId, if (mod.version >= 16 && target.sf.version >= 16) typeIndex else obj.typeIndex, modType.classId, payload)
            if (target.sf.version < 16) info.classId = obj.classId
            val sourceTree = modType.typeTree
            var value: MutableMap<String, Any?>? = null
            if (needsParse && sourceTree != null) {
                value = try {
                    TypeTreeValues.read(sourceTree, obj, mod.bigEndian, borrowImageData = !converted)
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
                if (converted || externalsDiffer && TypeTreeValues.containsPointer(sourceTree.root))
                    info.data = TypeTreeValues.write(tree, value, target.sf.bigEndian, obj.dataSize)
                target.overrides.remove(obj.pathId)
            } else {
                target.overrides[obj.pathId] = Override(tree, value, streams)
            }
            target.put(info)
            return converted
        }

        /** Adds container entries for new objects and refreshes preload slices of changed ones. */
        fun mergeAssetBundle(changed: Set<Long>, layerWarnings: MutableList<String>, added: Set<Long>) {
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
                if (extendOnly && added.isEmpty()) continue
                var slice = modInfo.preloadOf(entry).map { (f, p) -> mapFile(f) to p }
                if (extendOnly && slice.none { (f, p) -> f == 0 && p in added }) continue
                @Suppress("UNCHECKED_CAST")
                val existing = containers.firstOrNull { item ->
                    val pair = item as? Map<String, Any?> ?: return@firstOrNull false
                    pair.string("first") == entry.path && pair.map("second")?.map("asset")?.long("m_PathID") == entry.pathId
                } as MutableMap<String, Any?>?
                if (existing != null) {
                    val second = existing.map("second") ?: continue
                    val current = preloadSlice((second["preloadIndex"] as Number).toInt(), (second["preloadSize"] as Number).toInt())
                    // Never replace a partial merge's container or pull in unrelated dependencies.
                    if (extendOnly) slice = current + slice.filter { (f, p) -> f == 0 && p in added && (f to p) !in current }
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
