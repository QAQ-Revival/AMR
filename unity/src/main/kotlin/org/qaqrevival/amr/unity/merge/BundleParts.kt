package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.assets.AssetBundleInfo
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.ParsedObject
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.SerializedType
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

    /** Parts that only switch together, because a changed object belongs to all of them. */
    class Group(val keys: Set<String>, val delta: Set<Long>)

    /** What a change of [delta] is made of: each group can be taken without the others. */
    fun groups(delta: Set<Long>?): List<Group> {
        val changed = available(delta)
        val group = changed.keys.associateWith { linkedSetOf(it) }.toMutableMap()
        val first = mutableMapOf<Long, String>()
        for ((key, ids) in changed) for (id in ids) {
            val a = group.getValue(key)
            val b = group.getValue(first.putIfAbsent(id, key) ?: continue)
            if (a === b) continue
            a += b
            for (member in b) group[member] = a
        }
        return group.values.distinct().map { keys -> Group(keys.sorted().toSet(), keys.flatMapTo(linkedSetOf()) { changed.getValue(it) }) }
    }

    /** The changed objects no part holds; a file that has any is not made of its parts alone. */
    fun loose(delta: Set<Long>): Set<Long> = delta - objects.values.flatten().toSet()

    /** Resolve the saved keys again against BOTH files on every build. The original owns the
     * container table. No unselected root, removed object or relocated dependency is guessed. */
    internal fun select(
        base: BundleParts, original: SerializedFile, mod: SerializedFile, keys: Set<String>, delta: Set<Long>,
    ): Set<Long> {
        fun checkPart(ok: Boolean, why: String) {
            if (!ok) throw UnityFormatException("Incompatible part ($why)")
        }
        checkPart(name.isNotBlank() && name == base.name, "bundle")
        checkPart(original.targetPlatform == mod.targetPlatform && mod.targetPlatform == 13, "platform")
        checkPart(original.bigEndian == mod.bigEndian, "format")
        checkPart(keys.isNotEmpty(), "empty")
        val before = original.objects.associateBy { it.pathId }
        val incoming = mod.objects.associateBy { it.pathId }
        val changed = linkedSetOf<Long>()
        val allowed = hashSetOf<Long>()
        for (key in keys) {
            val source = objects[key] ?: throw UnityFormatException("Missing mod part $key")
            val target = base.objects[key] ?: throw UnityFormatException("Missing game part $key")
            // A mod made for another version of the game may list assets of the part this one does not have.
            checkPart(paths.getValue(key).any { it in base.paths.getValue(key) }, key)
            val ids = source.intersect(delta)
            // The game may not have an object the mod brings for this part; one it keeps elsewhere has moved.
            checkPart(ids.isNotEmpty() && ids.all { it in target || it !in before }, "$key / object")
            changed += ids
            allowed += target
            allowed += ids
        }
        for (layout in listOf(this, base)) {
            for ((key, ids) in layout.objects) {
                if (key !in keys) checkPart(ids.none { it in changed }, "$key / shared")
            }
        }
        for (id in changed) {
            val src = incoming[id] ?: throw UnityFormatException("Missing mod object $id")
            val type = mod.typeOf(src)
            val a = ParsedObject(mod, src)
            val tree = a.tree ?: throw UnityFormatException("Missing type tree $id")
            before[id]?.let { dst ->
                checkPart(src.classId == dst.classId && type != null && type.becomes(original.typeOf(dst)), "$id / type")
                // No change of object identity under a recycled path ID.
                checkPart(a.name == ParsedObject(original, dst).name, "$id / name")
            }
            val refs = mutableListOf<Pair<Int, Long>>()
            TypeTreeValues.collectPointers(tree.root, a.value, refs)
            for ((file, ref) in refs) {
                if (ref == 0L) continue
                if (file == 0) {
                    checkPart(ref in allowed && incoming[ref]?.let { it.classId == (before[ref] ?: it).classId } == true, "$id / reference")
                } else {
                    val external = mod.externals.getOrNull(file - 1)
                    checkPart(external != null && original.externals.any { it.key == external.key }, "$id / external")
                }
            }
        }
        return changed
    }

    /** The same type, or an older layout of it that the merge rewrites field by field. */
    private fun SerializedType.becomes(other: SerializedType?): Boolean = other != null && (signature() == other.signature() ||
        classId == other.classId && scriptId.contentEquals(other.scriptId) && typeTree != null && other.typeTree != null)

    companion object {
        const val ART = "art"
        const val BATTLE = "battle"
        const val BASE = "base"
        const val DYNAMIC = "dynamic"
        const val CG = "cg"
        const val STORY = "story"
        private val operator = Regex("""char_\d+_[a-z0-9]+""")

        /** Fast discovery only reads the serialized node and the AssetBundle object. */
        fun inspect(bytes: ByteArray): BundleParts? = inspect(BundleFile.read(bytes) { _, flags -> flags and 4 == 0 })

        fun inspect(bundle: BundleFile): BundleParts? {
            val node = bundle.serializedNodes.singleOrNull() ?: return null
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

        /** The game manifest lists the same prefabs as the AB container.
         * Materials and half-body prefabs must not inflate the slot count. */
        fun prefabKeys(bundle: String, assets: List<String>): Set<String> = assets.asSequence()
            .filter { it.endsWith(".prefab", ignoreCase = true) }
            .mapNotNull { key(bundle, it.lowercase()) }
            .toCollection(linkedSetOf())

        internal fun key(bundle: String, path: String): String? {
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
                stem.startsWith("illust_") || stem.startsWith("sp_illust_") -> {
                    // A few outfits have a second artwork, `sp_illust_…`, that goes with the first.
                    val raw = stem.removePrefix("sp_").removePrefix("illust_").removeSuffix("_material")
                    // The half-body prefab (…1b, …#12b) is a companion of the full artwork.
                    val id = if (raw.endsWith("b") && raw.dropLast(1).lastOrNull()?.let { it.isDigit() || it == '+' } == true) raw.dropLast(1) else raw
                    "$ART:$id"
                }
                else -> null
            }
        }
    }
}
