package org.qaqrevival.amr.unity.assets

import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.serialized.ObjectInfo
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.TypeTreeNode
import org.qaqrevival.amr.unity.serialized.TypeTreeValues
import org.qaqrevival.amr.unity.serialized.UnityString
import org.qaqrevival.amr.unity.serialized.int
import org.qaqrevival.amr.unity.serialized.list
import org.qaqrevival.amr.unity.serialized.long
import org.qaqrevival.amr.unity.serialized.map
import org.qaqrevival.amr.unity.serialized.string

object ClassId {
    const val GAME_OBJECT = 1
    const val TRANSFORM = 4
    const val MATERIAL = 21
    const val TEXTURE_2D = 28
    const val MESH = 43
    const val SHADER = 48
    const val TEXT_ASSET = 49
    const val AUDIO_CLIP = 83
    const val CUBEMAP = 89
    const val MONO_BEHAVIOUR = 114
    const val MONO_SCRIPT = 115
    const val FONT = 128
    const val ASSET_BUNDLE = 142
    const val SPRITE = 213
    const val VIDEO_CLIP = 329
    const val SPRITE_ATLAS = 687078895

    fun name(id: Int): String = when (id) {
        GAME_OBJECT -> "GameObject"
        TRANSFORM -> "Transform"
        MATERIAL -> "Material"
        TEXTURE_2D -> "Texture2D"
        MESH -> "Mesh"
        SHADER -> "Shader"
        TEXT_ASSET -> "TextAsset"
        74 -> "AnimationClip"
        AUDIO_CLIP -> "AudioClip"
        CUBEMAP -> "Cubemap"
        91 -> "AnimatorController"
        95 -> "Animator"
        MONO_BEHAVIOUR -> "MonoBehaviour"
        MONO_SCRIPT -> "MonoScript"
        FONT -> "Font"
        ASSET_BUNDLE -> "AssetBundle"
        SPRITE -> "Sprite"
        212 -> "SpriteRenderer"
        222 -> "CanvasRenderer"
        224 -> "RectTransform"
        VIDEO_CLIP -> "VideoClip"
        SPRITE_ATLAS -> "SpriteAtlas"
        else -> "Class$id"
    }
}

/** One stream reference inside an object (StreamingInfo or StreamedResource). */
class StreamRef(
    private val holder: MutableMap<String, Any?>,
    private val pathKey: String,
    private val offsetKey: String,
    private val sizeKey: String,
) {
    var path: String
        get() = holder.string(pathKey)
        set(value) {
            holder[pathKey] = UnityString.of(value)
        }
    var offset: Long
        get() = holder.long(offsetKey)
        set(value) {
            holder[offsetKey] = value
        }
    var size: Long
        get() = holder.long(sizeKey)
        set(value) { holder[sizeKey] = value }

    /** Node name inside the bundle, e.g. `CAB-…​.resS`. */
    val nodeName: String get() = path.substringAfterLast('/')
}

object StreamRefs {
    /** Finds every external stream reference in a parsed object. */
    fun find(root: TypeTreeNode, value: Map<String, Any?>): List<StreamRef> {
        val found = ArrayList<StreamRef>()
        walk(root, value, found)
        return found
    }

    @Suppress("UNCHECKED_CAST")
    private fun walk(node: TypeTreeNode, value: Any?, found: MutableList<StreamRef>) {
        val map = value as? MutableMap<String, Any?> ?: return
        when (node.type) {
            "StreamingInfo" -> {
                if (map.containsKey("path") && map.containsKey("offset")) {
                    found += StreamRef(map, "path", "offset", "size")
                }
                return
            }
            "StreamedResource" -> {
                if (map.containsKey("m_Source") && map.containsKey("m_Offset")) {
                    found += StreamRef(map, "m_Source", "m_Offset", "m_Size")
                }
                return
            }
        }
        for (child in node.children) {
            if (child.children.isEmpty()) continue
            val childValue = map[child.name]
            if (childValue is MutableMap<*, *>) walk(child, childValue, found)
        }
    }

    fun mayHaveStreams(classId: Int): Boolean = when (classId) {
        ClassId.TEXTURE_2D, ClassId.CUBEMAP, ClassId.MESH, ClassId.AUDIO_CLIP, ClassId.VIDEO_CLIP, 187, 117, 188, 154 -> true
        else -> false
    }
}

/** Parsed view of an object with a type tree. */
class ParsedObject(val file: SerializedFile, val info: ObjectInfo) {
    val type = file.typeOf(info)
    val tree = type?.typeTree
    private val decoded = lazy {
        val t = tree ?: error("No type tree for ${ClassId.name(info.classId)}")
        TypeTreeValues.read(t, info, file.bigEndian)
    }
    val value: MutableMap<String, Any?> by decoded

    /** Reading names and sizes does not need a copy of inline pixels.
     * For mutable fields that [encode] should write, use [value] instead. */
    internal val metadata: MutableMap<String, Any?> get() =
        if (info.classId == ClassId.TEXTURE_2D && !decoded.isInitialized())
            TypeTreeValues.read(checkNotNull(tree), info, file.bigEndian, borrowImageData = true)
        else value

    fun encode(): ByteArray = TypeTreeValues.write(tree!!, value, file.bigEndian, info.dataSize)

    val name: String get() = runCatching { metadata.string("m_Name") }.getOrDefault("")
}

/** AssetBundle (class 142) contents. */
class AssetBundleInfo(
    val name: String,
    val containers: List<ContainerEntry>,
    val preload: List<Pair<Int, Long>>,
    val dependencies: List<String>,
) {
    class ContainerEntry(val path: String, val preloadIndex: Int, val preloadSize: Int, val fileId: Int, val pathId: Long)

    /** Path ids (file 0) referenced by the preload slice of [entry]. */
    fun preloadOf(entry: ContainerEntry): List<Pair<Int, Long>> {
        if (entry.preloadIndex < 0 || entry.preloadSize <= 0) return emptyList()
        val end = minOf(preload.size, entry.preloadIndex + entry.preloadSize)
        if (entry.preloadIndex >= end) return emptyList()
        return preload.subList(entry.preloadIndex, end)
    }

    companion object {
        fun read(file: SerializedFile): AssetBundleInfo? {
            val info = file.objects.firstOrNull { it.classId == ClassId.ASSET_BUNDLE } ?: return null
            val parsed = runCatching { ParsedObject(file, info).value }.getOrNull() ?: return null
            return fromValue(parsed)
        }

        fun fromValue(value: Map<String, Any?>): AssetBundleInfo {
            val preload = value.list("m_PreloadTable").orEmpty().mapNotNull { item ->
                (item as? Map<String, Any?>)?.let { it.int("m_FileID") to it.long("m_PathID") }
            }
            val containers = value.list("m_Container").orEmpty().mapNotNull { item ->
                val pair = item as? Map<String, Any?> ?: return@mapNotNull null
                val second = pair.map("second") ?: return@mapNotNull null
                val asset = second.map("asset") ?: return@mapNotNull null
                ContainerEntry(
                    pair.string("first"), second.int("preloadIndex"), second.int("preloadSize"),
                    asset.int("m_FileID"), asset.long("m_PathID"),
                )
            }
            val dependencies = value.list("m_Dependencies").orEmpty().map {
                when (it) {
                    is UnityString -> it.text
                    else -> it.toString()
                }
            }
            return AssetBundleInfo(value.string("m_AssetBundleName").ifEmpty { value.string("m_Name") }, containers, preload, dependencies)
        }
    }
}

/** Resource nodes (`.resS`, `.resource`) of a bundle, by node name. */
fun BundleFile.resourceMap(): Map<String, ByteArray> = nodes.filter { !it.isSerializedFile }.associate { it.path to it.data }
