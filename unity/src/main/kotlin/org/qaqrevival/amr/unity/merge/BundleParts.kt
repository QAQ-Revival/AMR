package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.TypeTreeValues

/** A stable key identifies a game asset, never a list position or a version-specific path ID.
 * Each container's complete local preload slice belongs to the part, including masks, material,
 * atlas, skeleton and backing textures. Front and back are one battle prefab. */
class BundleParts private constructor(
    val name: String,
    val objects: Map<String, Set<Long>>,
    private val paths: Map<String, Set<String>>,
) {
    fun available(delta: Set<Long>?): Map<String, Set<Long>> = objects.mapValues { (_, ids) ->
        if (delta == null) ids else ids.intersect(delta)
    }.filterValues { it.isNotEmpty() }

    /** Resolve the saved keys again against BOTH files on every build. The original owns the
     * container table. No unselected root, removed object or relocated dependency is guessed. */
    internal fun select(
        base: BundleParts, original: SerializedFile, mod: SerializedFile, keys: Set<String>, delta: Set<Long>, masks: Set<Long> = emptySet(),
    ): Set<Long> {
        fun checkPart(ok: Boolean, why: String) {
            if (!ok) throw UnityFormatException("Incompatible part ($why)")
        }
        checkPart(name.isNotBlank() && name == base.name, "bundle")
        checkPart(original.targetPlatform == mod.targetPlatform && mod.targetPlatform == 13, "platform")
        checkPart(original.version == mod.version && original.bigEndian == mod.bigEndian, "format")
        checkPart(original.unityVersion.substringBefore('.') == mod.unityVersion.substringBefore('.'), "Unity")
        checkPart(keys.isNotEmpty(), "empty")
        val changed = linkedSetOf<Long>()
        val allowed = hashSetOf<Long>()
        // Only a missing local Texture2D proven to be the selected material's
        // alpha may be introduced. Existing IDs must still pass all checks.
        val additions = masks.filterTo(hashSetOf()) { original.objectByPathId(it) == null }
        for (key in keys) {
            val source = objects[key] ?: throw UnityFormatException("Missing mod part $key")
            val target = base.objects[key] ?: throw UnityFormatException("Missing game part $key")
            checkPart(base.paths.getValue(key).containsAll(paths.getValue(key)), key)
            val ids = source.intersect(delta)
            checkPart(ids.isNotEmpty() && target.containsAll(ids - additions), "$key / object")
            changed += ids
            allowed += target
            allowed += ids.intersect(additions)
        }
        for (layout in listOf(this, base)) {
            for ((key, ids) in layout.objects) {
                if (key !in keys) checkPart(ids.none { it in changed }, "$key / shared")
            }
        }
        val before = original.objects.associateBy { it.pathId }
        val incoming = mod.objects.associateBy { it.pathId }
        for (id in changed) {
            val src = incoming[id] ?: throw UnityFormatException("Missing mod object $id")
            if (id in additions) {
                checkPart(src.classId == ClassId.TEXTURE_2D && original.types.any { it.signature() == mod.typeOf(src)?.signature() }, "$id / mask")
                continue
            }
            val dst = before[id] ?: throw UnityFormatException("Missing game object $id")
            val type = mod.typeOf(src)
            checkPart(src.classId == dst.classId && type != null && type.signature() == original.typeOf(dst)?.signature(), "$id / type")
            // No change of object identity under a recycled path ID.
            val a = ParsedObject(mod, src)
            val b = ParsedObject(original, dst)
            val tree = a.tree ?: throw UnityFormatException("Missing type tree $id")
            checkPart(a.name == b.name, "$id / name")
            val refs = mutableListOf<Pair<Int, Long>>()
            TypeTreeValues.collectPointers(tree.root, a.value, refs)
            for ((file, ref) in refs) {
                if (ref == 0L) continue
                if (file == 0) {
                    checkPart(ref in allowed && (ref in additions || (before[ref]?.classId == incoming[ref]?.classId && ref in before)), "$id / reference")
                } else {
                    val external = mod.externals.getOrNull(file - 1)
                    checkPart(external != null && original.externals.any { it.key == external.key }, "$id / external")
                }
            }
        }
        return changed
    }

    companion object {
        const val ART = "art"
        const val BATTLE = "battle"
        const val BASE = "base"
        const val DYNAMIC = "dynamic"
        const val CG = "cg"
        const val STORY = "story"
        private val operator = Regex("""char_\d+_[a-z0-9]+""")

        /** Fast discovery only reads the serialized node and the AssetBundle object. */
        fun inspect(bytes: ByteArray): BundleParts? {
            val node = BundleFile.read(bytes) { _, flags -> flags and 4 == 0 }.serializedNodes.singleOrNull() ?: return null
            val file = SerializedFile.readSelected(node.data) { type, _, _, _ -> type == ClassId.ASSET_BUNDLE }
            return if (file.targetPlatform in setOf(5, 13, 19)) read(file) else null
        }

        internal fun read(file: SerializedFile): BundleParts? = AssetBundleInfo.read(file)?.let(::from)

        internal fun from(info: AssetBundleInfo): BundleParts {
            val name = LogicalPath.of(info.name).lowercase()
            val groups = linkedMapOf<String, MutableSet<Long>>()
            val paths = linkedMapOf<String, MutableSet<String>>()
            for (entry in info.containers) {
                if (entry.fileId != 0 || entry.pathId == 0L) continue
                val path = entry.path.lowercase()
                val key = key(name, path) ?: continue
                val ids = groups.getOrPut(key) { linkedSetOf() }
                paths.getOrPut(key) { linkedSetOf() } += path
                ids += entry.pathId
                for ((local, id) in info.preloadOf(entry)) if (local == 0 && id != 0L) ids += id
            }
            return BundleParts(name, groups, paths)
        }

        private fun key(bundle: String, path: String): String? {
            val stem = path.substringAfterLast('/').substringBeforeLast('.')
            val owner = operator.find(bundle)?.value
            return when {
                bundle.startsWith("avg/characters/") && "/avg/characters/" in path -> "$STORY:$stem"
                bundle.startsWith("avg/") && ("/avg/images/" in path || "/avg/imgs/" in path ||
                    "/avg/bg/" in path || "/avg/backgrounds/" in path) -> "$CG:$stem"
                bundle.startsWith("arts/dynchars/") && owner != null -> "$DYNAMIC:" + bundle.substringAfterLast('/').removeSuffix(".ab")
                owner == null -> null
                "/battle/" in path && path.endsWith(".prefab") -> "$BATTLE:" + if (stem == "defaultskin") owner else stem
                "/building/" in path && stem.startsWith("build_") -> "$BASE:" + stem.removePrefix("build_")
                stem.startsWith("illust_") -> {
                    val raw = stem.removePrefix("illust_").removeSuffix("_material")
                    // The half-body prefab (…1b, …#12b) is a companion of the full artwork.
                    val id = if (raw.endsWith("b") && raw.dropLast(1).lastOrNull()?.let { it.isDigit() || it == '+' } == true) raw.dropLast(1) else raw
                    "$ART:$id"
                }
                else -> null
            }
        }
    }
}
