package org.qaqrevival.amr.unity.serialized

import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.io.ByteWriter
import org.qaqrevival.amr.unity.io.UnityFormatException

/** Flattened type-tree node as stored in SerializedFile metadata. */
class TypeTreeNode(
    val version: Int,
    val level: Int,
    val typeFlags: Int,
    val typeOffset: Int,
    val nameOffset: Int,
    val byteSize: Int,
    val index: Int,
    val metaFlag: Int,
    val refTypeHash: Long,
    val type: String,
    val name: String,
) {
    val children: MutableList<TypeTreeNode> = ArrayList(0)
    @Volatile internal var hasPointers: Boolean? = null
    val isArray: Boolean get() = typeFlags and 1 != 0
    val alignsAfter: Boolean get() = metaFlag and 0x4000 != 0

    override fun toString(): String = "$type $name"
}

class TypeTree(
    val nodes: List<TypeTreeNode>,
    val stringBuffer: ByteArray,
) {
    /** Root of the hierarchy rebuilt from levels. */
    val root: TypeTreeNode by lazy {
        if (nodes.isEmpty()) throw UnityFormatException("Empty type tree")
        val stack = ArrayDeque<TypeTreeNode>()
        for (node in nodes) {
            node.children.clear()
            node.hasPointers = null
        }
        for (node in nodes) {
            while (stack.isNotEmpty() && stack.last().level >= node.level) stack.removeLast()
            stack.lastOrNull()?.children?.add(node)
            stack.addLast(node)
        }
        nodes.first()
    }

    fun write(out: ByteWriter, version: Int) {
        out.i32(nodes.size)
        out.i32(stringBuffer.size)
        for (node in nodes) {
            out.u16(node.version)
            out.u8(node.level)
            out.u8(node.typeFlags)
            out.i32(node.typeOffset)
            out.i32(node.nameOffset)
            out.i32(node.byteSize)
            out.i32(node.index)
            out.i32(node.metaFlag)
            if (version >= 19) out.i64(node.refTypeHash)
        }
        out.bytes(stringBuffer)
    }

    companion object {
        fun readBlob(reader: ByteReader, version: Int): TypeTree {
            val count = reader.i32()
            val stringSize = reader.i32()
            if (count < 0 || count > 1_000_000 || stringSize < 0 || stringSize > 64 * 1024 * 1024) {
                throw UnityFormatException("Bad type tree header ($count, $stringSize)")
            }
            val nodeBytes = count * if (version >= 19) 32 else 24
            if (nodeBytes > reader.remaining - stringSize) throw UnityFormatException("Truncated type tree")
            val table = ByteReader(reader.buffer, reader.position, reader.position + nodeBytes, reader.bigEndian)
            reader.skip(nodeBytes)
            val strings = reader.bytes(stringSize)
            val nodes = List(count) {
                val v = table.u16()
                val level = table.u8()
                val flags = table.u8()
                val type = table.i32()
                val name = table.i32()
                TypeTreeNode(
                    v, level, flags, type, name, table.i32(), table.i32(), table.i32(),
                    if (version >= 19) table.i64() else 0L, resolve(strings, type), resolve(strings, name),
                )
            }
            return TypeTree(nodes, strings)
        }

        private fun resolve(local: ByteArray, offset: Int): String {
            return if (offset < 0) {
                CommonStrings.byOffset(offset and 0x7FFFFFFF) ?: (offset and 0x7FFFFFFF).toString()
            } else {
                if (offset >= local.size) return offset.toString()
                var end = offset
                while (end < local.size && local[end] != 0.toByte()) end++
                String(local, offset, end - offset, Charsets.UTF_8)
            }
        }
    }
}

/** Unity's shared type-tree string table (offsets have the high bit set). */
object CommonStrings {
    private val names = listOf(
        "AABB", "AnimationClip", "AnimationCurve", "AnimationState", "Array", "Base", "BitField", "bitset", "bool",
        "char", "ColorRGBA", "Component", "data", "deque", "double", "dynamic_array", "FastPropertyName", "first",
        "float", "Font", "GameObject", "Generic Mono", "GradientNEW", "GUID", "GUIStyle", "int", "list", "long long",
        "map", "Matrix4x4f", "MdFour", "MonoBehaviour", "MonoScript", "m_ByteSize", "m_Curve",
        "m_EditorClassIdentifier", "m_EditorHideFlags", "m_Enabled", "m_ExtensionPtr", "m_GameObject", "m_Index",
        "m_IsArray", "m_IsStatic", "m_MetaFlag", "m_Name", "m_ObjectHideFlags", "m_PrefabInternal",
        "m_PrefabParentObject", "m_Script", "m_StaticEditorFlags", "m_Type", "m_Version", "Object", "pair",
        "PPtr<Component>", "PPtr<GameObject>", "PPtr<Material>", "PPtr<MonoBehaviour>", "PPtr<MonoScript>",
        "PPtr<Object>", "PPtr<Prefab>", "PPtr<Sprite>", "PPtr<TextAsset>", "PPtr<Texture>", "PPtr<Texture2D>",
        "PPtr<Transform>", "Prefab", "Quaternionf", "Rectf", "RectInt", "RectOffset", "second", "set", "short",
        "size", "SInt16", "SInt32", "SInt64", "SInt8", "staticvector", "string", "TextAsset", "TextMesh", "Texture",
        "Texture2D", "Transform", "TypelessData", "UInt16", "UInt32", "UInt64", "UInt8", "unsigned int",
        "unsigned long long", "unsigned short", "vector", "Vector2f", "Vector3f", "Vector4f",
        "m_ScriptingClassIdentifier", "Gradient", "Type*", "int2_storage", "int3_storage", "BoundsInt",
        "m_CorrespondingSourceObject", "m_PrefabInstance", "m_PrefabAsset", "FileSize", "Hash128",
        "RenderingLayerMask", "fixed_array", "EntityId", "LoadableObjectId", "LoadableSceneId",
    )

    private val table: Map<Int, String> = buildMap {
        var offset = 0
        for (name in names) {
            put(offset, name)
            offset += name.toByteArray(Charsets.UTF_8).size + 1
        }
    }

    fun byOffset(offset: Int): String? = table[offset]
}
