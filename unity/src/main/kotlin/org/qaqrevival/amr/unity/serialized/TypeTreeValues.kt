package org.qaqrevival.amr.unity.serialized

import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.io.ByteWriter
import org.qaqrevival.amr.unity.io.UnityFormatException

/** A Unity string kept as raw bytes (TextAssets often hold binary Spine data). */
class UnityString(val bytes: ByteArray) {
    val text: String get() = String(bytes, Charsets.UTF_8)
    override fun toString(): String = text
    override fun equals(other: Any?): Boolean = other is UnityString && other.bytes.contentEquals(bytes)
    override fun hashCode(): Int = bytes.contentHashCode()

    companion object {
        fun of(text: String) = UnityString(text.toByteArray(Charsets.UTF_8))
    }
}

/**
 * Generic type-tree reader and writer.
 *
 * Values: integers are [Long], `float` is [Float], `double` is [Double], `bool` is [Boolean],
 * `string` is [UnityString], byte arrays and TypelessData are [ByteArray], other arrays are [MutableList],
 * classes are [LinkedHashMap] keyed by field name.
 */
object TypeTreeValues {
    fun read(tree: TypeTree, data: ByteArray, bigEndian: Boolean): MutableMap<String, Any?> =
        read(tree, ByteReader(data, bigEndian = bigEndian), null)

    /** Read directly from the serialized node. An inline texture can remain
     * a [ByteRegion] when only its metadata is needed or modified. */
    internal fun read(tree: TypeTree, obj: ObjectInfo, bigEndian: Boolean, borrowImageData: Boolean = false): MutableMap<String, Any?> =
        read(tree, obj, bigEndian, if (borrowImageData) "image data" else null)

    /** For a read-only index, leave a large byte or string field in its original object. */
    internal fun read(tree: TypeTree, obj: ObjectInfo, bigEndian: Boolean, borrowedField: String?): MutableMap<String, Any?> {
        val data = obj.payload
        return read(tree, ByteReader(data.bytes, data.offset, data.offset + data.size, bigEndian), borrowedField)
    }

    private fun read(tree: TypeTree, reader: ByteReader, borrowedField: String?): MutableMap<String, Any?> {
        val origin = reader.position
        @Suppress("UNCHECKED_CAST")
        val value = readNode(tree.root, reader, origin, borrowedField) as? MutableMap<String, Any?>
            ?: throw UnityFormatException("Root is not a class")
        if (reader.position != reader.limit) {
            throw UnityFormatException("Type tree consumed ${reader.position - origin} of ${reader.limit - origin} bytes")
        }
        return value
    }

    fun write(tree: TypeTree, value: Map<String, Any?>, bigEndian: Boolean, sizeHint: Int = 1024): ByteArray {
        val writer = ByteWriter(sizeHint, bigEndian)
        writeNode(tree.root, value, writer)
        return writer.finish()
    }

    private fun isArrayContainer(node: TypeTreeNode): Boolean =
        node.children.isNotEmpty() && (node.children[0].isArray || node.children[0].type == "Array")

    private fun readNode(node: TypeTreeNode, reader: ByteReader, origin: Int, borrowedField: String?): Any? {
        var align = node.alignsAfter
        fun bytes(length: Int): Any {
            if (length < 0 || length > reader.remaining) throw UnityFormatException("Bad data length $length")
            if (node.name != borrowedField) return reader.bytes(length)
            val data = ByteRegion(reader.buffer, reader.position, length)
            reader.skip(length)
            return data
        }
        val value: Any? = when (node.type) {
            "SInt8" -> reader.i8().toLong()
            "UInt8", "char" -> reader.u8().toLong()
            "bool" -> reader.bool()
            "SInt16", "short" -> reader.i16().toLong()
            "UInt16", "unsigned short" -> reader.u16().toLong()
            "SInt32", "int", "Type*" -> reader.i32().toLong()
            "UInt32", "unsigned int" -> reader.u32()
            "SInt64", "long long", "UInt64", "unsigned long long", "FileSize" -> reader.i64()
            "float" -> reader.f32()
            "double" -> reader.f64()
            "string" -> {
                val length = reader.i32()
                if (length < 0 || length > reader.remaining) throw UnityFormatException("Bad string length $length")
                if (node.children.isNotEmpty() && node.children[0].alignsAfter) align = true
                if (node.name == borrowedField) bytes(length) else UnityString(reader.bytes(length))
            }
            "TypelessData" -> bytes(reader.i32())
            else -> if (isArrayContainer(node) || node.isArray) {
                val arrayNode = if (node.isArray) node else node.children[0]
                if (arrayNode.alignsAfter) align = true
                val count = reader.i32()
                if (count < 0 || count > reader.remaining + 1) throw UnityFormatException("Bad array size $count for ${node.name}")
                val element = arrayNode.children.getOrNull(1) ?: throw UnityFormatException("Array without element type")
                if (element.children.isEmpty() && (element.type == "UInt8" || element.type == "SInt8" || element.type == "char") && !element.alignsAfter) {
                    bytes(count)
                } else {
                    val list = ArrayList<Any?>(minOf(count, 4096))
                    repeat(count) { list += readNode(element, reader, origin, borrowedField) }
                    list
                }
            } else {
                val map = LinkedHashMap<String, Any?>(node.children.size * 2)
                for (child in node.children) map[child.name] = readNode(child, reader, origin, borrowedField)
                map
            }
        }
        if (align) reader.align(4, origin)
        return value
    }

    private fun num(value: Any?): Long = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Short -> value.toLong()
        is Byte -> value.toLong()
        is Boolean -> if (value) 1 else 0
        is Float -> value.toLong()
        is Double -> value.toLong()
        null -> 0
        else -> throw UnityFormatException("Expected number, got ${value::class.simpleName}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun writeNode(node: TypeTreeNode, value: Any?, writer: ByteWriter) {
        var align = node.alignsAfter
        when (node.type) {
            "SInt8", "UInt8", "char" -> writer.u8(num(value).toInt())
            "bool" -> writer.bool(value == true || (value is Number && value.toLong() != 0L))
            "SInt16", "short", "UInt16", "unsigned short" -> writer.u16(num(value).toInt() and 0xFFFF)
            "SInt32", "int", "Type*", "UInt32", "unsigned int" -> writer.i32(num(value).toInt())
            "SInt64", "long long", "UInt64", "unsigned long long", "FileSize" -> writer.i64(num(value))
            "float" -> writer.f32((value as? Number)?.toFloat() ?: 0f)
            "double" -> writer.f64((value as? Number)?.toDouble() ?: 0.0)
            "string" -> {
                val bytes = when (value) {
                    is UnityString -> value.bytes
                    is String -> value.toByteArray(Charsets.UTF_8)
                    is ByteArray -> value
                    null -> ByteArray(0)
                    else -> value.toString().toByteArray(Charsets.UTF_8)
                }
                writer.i32(bytes.size)
                writer.bytes(bytes)
                if (node.children.isNotEmpty() && node.children[0].alignsAfter) align = true
            }
            "TypelessData" -> writeBytes(value, writer)
            else -> if (isArrayContainer(node) || node.isArray) {
                val arrayNode = if (node.isArray) node else node.children[0]
                if (arrayNode.alignsAfter) align = true
                val element = arrayNode.children.getOrNull(1) ?: throw UnityFormatException("Array without element type")
                when (value) {
                    is ByteRegion, is ByteArray -> writeBytes(value, writer)
                    is List<*> -> {
                        writer.i32(value.size)
                        for (item in value) writeNode(element, item, writer)
                    }
                    null -> writer.i32(0)
                    else -> throw UnityFormatException("Expected list for ${node.name}")
                }
            } else {
                val map = value as? Map<String, Any?> ?: emptyMap()
                for (child in node.children) writeNode(child, map[child.name], writer)
            }
        }
        if (align) writer.align(4)
    }

    private fun writeBytes(value: Any?, writer: ByteWriter) {
        when (value) {
            is ByteRegion -> {
                writer.i32(value.size)
                writer.bytes(value.bytes, value.offset, value.size)
            }
            is ByteArray -> {
                writer.i32(value.size)
                writer.bytes(value)
            }
            else -> writer.i32(0)
        }
    }

    /**
     * Visits every PPtr in [value] (shaped by [node]) and rewrites its file id through [remap].
     * Returns true when any reference changed.
     */
    @Suppress("UNCHECKED_CAST")
    fun remapPointers(node: TypeTreeNode, value: Any?, remap: (fileId: Int, pathId: Long) -> Pair<Int, Long>): Boolean {
        if (node.type.startsWith("PPtr<") && value is MutableMap<*, *>) {
            val map = value as MutableMap<String, Any?>
            val fileId = num(map["m_FileID"]).toInt()
            val pathId = num(map["m_PathID"])
            if (fileId == 0 && pathId == 0L) return false
            val (newFile, newPath) = remap(fileId, pathId)
            if (newFile == fileId && newPath == pathId) return false
            map["m_FileID"] = newFile.toLong()
            map["m_PathID"] = newPath
            return true
        }
        var changed = false
        when {
            (isArrayContainer(node) || node.isArray) && value is List<*> -> {
                val arrayNode = if (node.isArray) node else node.children[0]
                val element = arrayNode.children.getOrNull(1) ?: return false
                if (!containsPointer(element)) return false
                for (item in value) if (remapPointers(element, item, remap)) changed = true
            }
            value is MutableMap<*, *> -> {
                val map = value as MutableMap<String, Any?>
                for (child in node.children) {
                    if (!containsPointer(child)) continue
                    if (remapPointers(child, map[child.name], remap)) changed = true
                }
            }
        }
        return changed
    }

    // Nodes go away with their bundle. A process-wide map would keep every
    // imported tree and all its children alive after the import.
    fun containsPointer(node: TypeTreeNode): Boolean = node.hasPointers ?: (
        node.type.startsWith("PPtr<") || node.children.any { containsPointer(it) }
    ).also { node.hasPointers = it }

    /** Collects every (fileId, pathId) referenced from [value]. */
    fun collectPointers(node: TypeTreeNode, value: Any?, sink: MutableList<Pair<Int, Long>>) {
        remapPointers(node, value) { file, path ->
            sink += file to path
            file to path
        }
    }
}

/** Convenience accessors for type-tree maps. */
@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.map(key: String): MutableMap<String, Any?>? = this[key] as? MutableMap<String, Any?>

@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.list(key: String): MutableList<Any?>? = this[key] as? MutableList<Any?>

fun Map<String, Any?>.long(key: String): Long = (this[key] as? Number)?.toLong() ?: 0L

fun Map<String, Any?>.int(key: String): Int = long(key).toInt()

fun Map<String, Any?>.string(key: String): String = when (val v = this[key]) {
    is UnityString -> v.text
    is String -> v
    else -> ""
}
