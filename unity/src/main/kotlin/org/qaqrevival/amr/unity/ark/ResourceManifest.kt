package org.qaqrevival.amr.unity.ark

import org.qaqrevival.amr.unity.io.UnityFormatException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Arknights bundle naming rules. */
object LogicalPath {
    /** Since 26-11-22 about half of the bundles carry a 6-hex content tag: `avatar_hub.ac3494.ab`. */
    private val contentTag = Regex("""\.[0-9a-fA-F]{6}(?=\.ab$)""")

    fun of(physical: String): String = contentTag.replace(normalizeSeparators(physical), "")

    fun normalizeSeparators(path: String): String = path.replace('\\', '/').trimStart('/')

    fun hasTag(physical: String): Boolean = contentTag.containsMatchIn(physical)

    /** Operator id in a path, e.g. `char_002_amiya`. */
    private val characterId = Regex("""char_\d+_[a-z0-9]+""", RegexOption.IGNORE_CASE)

    /** Story portraits name the operator without `char`: `avg_252_bibeak_1` is `char_252_bibeak`; NPCs (`avg_npc_…`) are no one's. */
    private val storyId = Regex("""(?<![a-z0-9])avg_(\d+_[a-z0-9]+)""", RegexOption.IGNORE_CASE)

    fun characterIds(text: String): Set<String> =
        characterId.findAll(text).map { it.value.lowercase() }.toSet() +
            storyId.findAll(text).map { "char_" + it.groupValues[1].lowercase() }
}

/**
 * Torappu `ResourceManifest`: a 128-byte signature followed by a FlatBuffer with
 * `bundles: [BundleMeta{name}]` and `assetToBundleList: [AssetToBundleMeta{bundleIndex, path}]`.
 */
class ResourceManifest(
    /** Physical bundle names in manifest order. */
    val bundles: List<String>,
    /** Logical bundle path (lower case) to the asset paths it holds. */
    val assetsByBundle: Map<String, List<String>>,
) {
    /** Asset path (lower case) to logical bundle path. */
    val bundleByAsset: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for ((bundle, assets) in assetsByBundle) for (asset in assets) map[asset.lowercase()] = bundle
        map
    }

    companion object {
        private const val SIGNATURE_SIZE = 128

        fun parse(bytes: ByteArray, includeBundle: (String) -> Boolean = { true }): ResourceManifest {
            if (bytes.size <= SIGNATURE_SIZE + 8) throw UnityFormatException("Manifest too small")
            val buf = ByteBuffer.wrap(bytes, SIGNATURE_SIZE, bytes.size - SIGNATURE_SIZE).slice().order(ByteOrder.LITTLE_ENDIAN)
            val root = buf.getInt(0)
            fun field(table: Int, slot: Int): Int {
                val vtable = table - buf.getInt(table)
                val vtableSize = buf.getShort(vtable).toInt() and 0xFFFF
                val offset = 4 + 2 * slot
                return if (offset < vtableSize) buf.getShort(vtable + offset).toInt() and 0xFFFF else 0
            }
            fun string(table: Int, slot: Int): String? {
                val o = field(table, slot)
                if (o == 0) return null
                val p = table + o + buf.getInt(table + o)
                val length = buf.getInt(p)
                if (length < 0 || p + 4 + length > buf.limit()) throw UnityFormatException("Bad manifest string")
                return String(bytes, SIGNATURE_SIZE + p + 4, length, Charsets.UTF_8)
            }
            fun tables(table: Int, slot: Int): Sequence<Int> {
                val o = field(table, slot)
                if (o == 0) return emptySequence()
                val vector = table + o + buf.getInt(table + o)
                val count = buf.getInt(vector)
                if (count < 0 || count > 10_000_000) throw UnityFormatException("Bad manifest vector")
                return (0 until count).asSequence().map { i ->
                    val q = vector + 4 + 4 * i
                    q + buf.getInt(q)
                }
            }
            fun int(table: Int, slot: Int): Int {
                val o = field(table, slot)
                return if (o == 0) 0 else buf.getInt(table + o)
            }
            val bundleNames = tables(root, 1).map { string(it, 0).orEmpty() }.toList()
            val selected = bundleNames.map { LogicalPath.of(it).lowercase().takeIf(includeBundle) }
            val assets = HashMap<String, MutableList<String>>()
            for (entry in tables(root, 2)) {
                val index = int(entry, 1)
                val bundle = selected.getOrNull(index) ?: continue
                val path = string(entry, 3) ?: continue
                if (path.isEmpty() || bundle.isEmpty()) continue
                assets.getOrPut(bundle) { ArrayList() } += path
            }
            return ResourceManifest(bundleNames, assets)
        }
    }
}
