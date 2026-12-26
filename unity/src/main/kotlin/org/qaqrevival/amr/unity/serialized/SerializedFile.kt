package org.qaqrevival.amr.unity.serialized

import org.qaqrevival.amr.unity.io.ByteReader
import org.qaqrevival.amr.unity.io.ByteWriter
import org.qaqrevival.amr.unity.io.UnityFormatException
import java.nio.ByteBuffer
import java.security.MessageDigest

class SerializedType(
    var classId: Int,
    var isStripped: Boolean = false,
    var scriptTypeIndex: Int = -1,
    var scriptId: ByteArray? = null,
    var oldTypeHash: ByteArray? = null,
    var typeTree: TypeTree? = null,
    var className: String? = null,
    var nameSpace: String? = null,
    var assemblyName: String? = null,
    var typeDependencies: IntArray? = null,
) {
    /** Identity used to merge type tables of two files. */
    fun signature(): String = buildString {
        append(classId).append(':').append(isStripped).append(':')
        append(scriptId?.toHex() ?: "-").append(':').append(oldTypeHash?.toHex() ?: "-")
    }

    fun read(reader: ByteReader, version: Int, enableTypeTree: Boolean, isRefType: Boolean) {
        classId = reader.i32()
        if (version >= 16) isStripped = reader.bool()
        if (version >= 17) scriptTypeIndex = reader.i16()
        if (version >= 13) {
            val hasScript = (isRefType && scriptTypeIndex >= 0) || (version < 16 && classId < 0) || (version >= 16 && classId == 114)
            if (hasScript) scriptId = reader.bytes(16)
            oldTypeHash = reader.bytes(16)
        }
        if (enableTypeTree) {
            if (version >= 12 || version == 10) {
                typeTree = TypeTree.readBlob(reader, version)
            } else {
                throw UnityFormatException("SerializedFile version $version type trees are not supported")
            }
            if (version >= 21) {
                if (isRefType) {
                    className = reader.cstring()
                    nameSpace = reader.cstring()
                    assemblyName = reader.cstring()
                } else {
                    val count = reader.i32()
                    if (count < 0 || count > 1_000_000) throw UnityFormatException("Bad dependency count")
                    typeDependencies = IntArray(count) { reader.i32() }
                }
            }
        }
    }

    fun write(out: ByteWriter, version: Int, enableTypeTree: Boolean, isRefType: Boolean) {
        out.i32(classId)
        if (version >= 16) out.bool(isStripped)
        if (version >= 17) out.u16(scriptTypeIndex and 0xFFFF)
        if (version >= 13) {
            val hasScript = (isRefType && scriptTypeIndex >= 0) || (version < 16 && classId < 0) || (version >= 16 && classId == 114)
            if (hasScript) out.bytes(scriptId ?: ByteArray(16))
            out.bytes(oldTypeHash ?: ByteArray(16))
        }
        if (enableTypeTree) {
            val tree = typeTree ?: throw UnityFormatException("Type $classId has no type tree")
            tree.write(out, version)
            if (version >= 21) {
                if (isRefType) {
                    out.cstring(className.orEmpty())
                    out.cstring(nameSpace.orEmpty())
                    out.cstring(assemblyName.orEmpty())
                } else {
                    val deps = typeDependencies ?: IntArray(0)
                    out.i32(deps.size)
                    deps.forEach { out.i32(it) }
                }
            }
        }
    }

    fun copy(): SerializedType = SerializedType(
        classId, isStripped, scriptTypeIndex, scriptId?.copyOf(), oldTypeHash?.copyOf(), typeTree,
        className, nameSpace, assemblyName, typeDependencies?.copyOf(),
    )
}

/** A read-only slice. Never keep one past the lifetime of its bundle. */
internal class ByteRegion(val bytes: ByteArray, val offset: Int = 0, val size: Int = bytes.size - offset) {
    init {
        require(offset >= 0 && size >= 0 && offset <= bytes.size - size)
    }

    fun buffer(): ByteBuffer = ByteBuffer.wrap(bytes, offset, size)
}

class ObjectInfo internal constructor(
    var pathId: Long,
    /** Index into [SerializedFile.types] for version 16+, otherwise the raw type id. */
    var typeIndex: Int,
    var classId: Int,
    payload: ByteRegion,
    var isDestroyed: Int = 0,
    var legacyScriptIndex: Int = -1,
    var stripped: Int = 0,
) {
    @Volatile internal var payload: ByteRegion = payload
        private set

    constructor(
        pathId: Long, typeIndex: Int, classId: Int, data: ByteArray, isDestroyed: Int = 0,
        legacyScriptIndex: Int = -1, stripped: Int = 0,
    ) : this(pathId, typeIndex, classId, ByteRegion(data), isDestroyed, legacyScriptIndex, stripped)

    /** Materialize only when a caller needs its own mutable byte array. */
    var data: ByteArray
        get() {
            val current = payload
            if (current.size == current.bytes.size) return current.bytes
            return synchronized(this) {
                val region = payload
                if (region.size != region.bytes.size) {
                    payload = ByteRegion(region.bytes.copyOfRange(region.offset, region.offset + region.size))
                }
                payload.bytes
            }
        }
        set(value) { payload = ByteRegion(value) }

    val dataSize: Int get() = payload.size

    internal fun editableCopy() = ObjectInfo(pathId, typeIndex, classId, payload, isDestroyed, legacyScriptIndex, stripped)

    internal fun contentEquals(other: ObjectInfo): Boolean = payload === other.payload || payload.buffer() == other.payload.buffer()

    internal fun contentEquals(bytes: ByteArray, offset: Int = 0, size: Int = bytes.size - offset): Boolean =
        dataSize == size && payload.buffer() == ByteBuffer.wrap(bytes, offset, size)

    internal fun updateDigest(md: MessageDigest) {
        val region = payload
        md.update(region.bytes, region.offset, region.size)
    }
}

class LocalObjectIdentifier(var fileIndex: Int, var pathId: Long)

class FileIdentifier(
    var tempEmpty: String,
    var guid: ByteArray,
    var type: Int,
    var pathName: String,
) {
    /** File name used to match the same external across files, e.g. `cab-1234…`. */
    val key: String get() = pathName.substringAfterLast('/').lowercase()
}

/**
 * Unity SerializedFile (assets file). Supports format versions 10–22+; that covers Unity 5 to 6.
 * Object payloads are kept as raw bytes; [TypeTreeValues] reads them when a type tree is present.
 */
class SerializedFile(
    var version: Int,
    var bigEndian: Boolean,
    var unityVersion: String,
    var targetPlatform: Int,
    var enableTypeTree: Boolean,
    val types: MutableList<SerializedType>,
    var bigIdEnabled: Int,
    val objects: MutableList<ObjectInfo>,
    val scriptTypes: MutableList<LocalObjectIdentifier>,
    val externals: MutableList<FileIdentifier>,
    val refTypes: MutableList<SerializedType>,
    var userInformation: String,
    private val headerReserved: ByteArray,
    private val headerUnknown: Long,
    private val originalDataAlignment: Int,
) {
    fun typeOf(obj: ObjectInfo): SerializedType? =
        if (version >= 16) types.getOrNull(obj.typeIndex) else types.firstOrNull { it.classId == obj.classId }

    fun objectByPathId(pathId: Long): ObjectInfo? = objects.firstOrNull { it.pathId == pathId }

    /** Shared ranges keep their entire backing array alive, once per node. */
    internal val retainedBytes: Long get() {
        val shared = HashSet<ByteArray>()
        return objects.sumOf {
            val region = it.payload
            if (region.size == region.bytes.size || shared.add(region.bytes)) region.bytes.size.toLong() else 0L
        }
    }

    /** Merge replaces payloads wholesale. Keep separate records for the editable
     * table while sharing immutable bytes with the original used for comparison. */
    internal fun editableCopy() = SerializedFile(
        version, bigEndian, unityVersion, targetPlatform, enableTypeTree,
        types.mapTo(ArrayList()) { it.copy() }, bigIdEnabled,
        objects.mapTo(ArrayList()) { it.editableCopy() },
        scriptTypes.toMutableList(), externals.toMutableList(), refTypes.toMutableList(),
        userInformation, headerReserved, headerUnknown, originalDataAlignment,
    )

    fun write(): ByteArray {
        val pieces = segments()
        val bytes = ByteArray(pieces.sumOf { it.size })
        var position = 0
        for (part in pieces) {
            System.arraycopy(part.bytes, part.offset, bytes, position, part.size)
            position += part.size
        }
        return bytes
    }

    /** UnityFS can compress straight from the object ranges. Only metadata and
     * alignment bytes need storage of their own, even for large inline images. */
    internal fun segments(): List<ByteRegion> {
        val meta = ByteWriter(64 * 1024, bigEndian)
        if (version >= 7) meta.cstring(unityVersion)
        if (version >= 8) meta.i32(targetPlatform)
        if (version >= 13) meta.bool(enableTypeTree)
        meta.i32(types.size)
        for (type in types) type.write(meta, version, enableTypeTree, isRefType = false)
        if (version in 7..13) meta.i32(bigIdEnabled)

        // Record offsets without first copying the entire texture payload.
        var dataSize = 0L
        meta.i32(objects.size)
        for (obj in objects) {
            dataSize = (dataSize + 7) and -8L
            if (version >= 14) {
                meta.align(4)
                meta.i64(obj.pathId)
            } else if (bigIdEnabled != 0) {
                meta.i64(obj.pathId)
            } else {
                meta.i32(obj.pathId.toInt())
            }
            if (version >= 22) meta.i64(dataSize) else meta.u32(dataSize)
            dataSize += obj.dataSize
            meta.u32(obj.dataSize.toLong())
            meta.i32(obj.typeIndex)
            if (version < 16) meta.u16(obj.classId)
            if (version < 11) meta.u16(obj.isDestroyed)
            if (version in 11..16) meta.u16(obj.legacyScriptIndex and 0xFFFF)
            if (version == 15 || version == 16) meta.u8(obj.stripped)
        }
        if (version >= 11) {
            meta.i32(scriptTypes.size)
            for (script in scriptTypes) {
                meta.i32(script.fileIndex)
                if (version >= 14) {
                    meta.align(4)
                    meta.i64(script.pathId)
                } else {
                    meta.i32(script.pathId.toInt())
                }
            }
        }
        meta.i32(externals.size)
        for (external in externals) {
            if (version >= 6) meta.cstring(external.tempEmpty)
            if (version >= 5) {
                meta.bytes(external.guid)
                meta.i32(external.type)
            }
            meta.cstring(external.pathName)
        }
        if (version >= 20) {
            meta.i32(refTypes.size)
            for (type in refTypes) type.write(meta, version, enableTypeTree, isRefType = true)
        }
        if (version >= 5) meta.cstring(userInformation)
        val metadata = meta.toByteArray()

        val headerSize = if (version >= 22) 48 else 20
        var dataOffset = (headerSize + metadata.size).toLong()
        val alignment = if (originalDataAlignment >= 16) originalDataAlignment else 16
        dataOffset = (dataOffset + alignment - 1) / alignment * alignment
        val fileSize = dataOffset + dataSize
        if (fileSize > Int.MAX_VALUE - 16) throw UnityFormatException("Serialized file too large")
        val out = ByteWriter(dataOffset.toInt(), bigEndian = true)
        if (version >= 22) {
            out.i32(0); out.i32(0); out.i32(version); out.i32(0)
            out.u8(if (bigEndian) 1 else 0)
            out.bytes(headerReserved)
            out.u32(metadata.size.toLong())
            out.i64(fileSize)
            out.i64(dataOffset)
            out.i64(headerUnknown)
        } else {
            out.u32(metadata.size.toLong())
            out.u32(fileSize)
            out.i32(version)
            out.u32(dataOffset)
            out.u8(if (bigEndian) 1 else 0)
            out.bytes(headerReserved)
        }
        out.bytes(metadata)
        out.zeros((dataOffset - out.size).toInt())
        val result = ArrayList<ByteRegion>(objects.size + 1)
        result += ByteRegion(out.finish())
        val zeros = ByteArray(8)
        var position = 0
        for (obj in objects) {
            val pad = -position and 7
            if (pad > 0) result += ByteRegion(zeros, 0, pad)
            result += obj.payload
            position += pad + obj.dataSize
        }
        return result
    }

    companion object {
        /** Quick check that [bytes] looks like a SerializedFile header. */
        fun looksSerialized(bytes: ByteArray): Boolean {
            if (bytes.size < 20) return false
            val reader = ByteReader(bytes, bigEndian = true)
            reader.skip(8)
            val version = reader.i32()
            return version in 5..50
        }

        fun read(bytes: ByteArray): SerializedFile = readSelected(bytes) { _, _, _, _ -> true }

        /** Borrow an immutable serialized node. Unlike [readSelected], a view keeps
         * the entire node alive. Use [readSelected] when retaining only a few objects. */
        fun view(bytes: ByteArray): SerializedFile = parse(bytes, borrow = true) { _, _, _, _ -> true }

        /** Report object ranges and copy only selected payloads. Lets the catalog hash individual
         * TextAssets in place without duplicating an entire decompressed story pack. */
        fun readSelected(bytes: ByteArray, retain: (classId: Int, pathId: Long, start: Int, size: Int) -> Boolean): SerializedFile =
            parse(bytes, borrow = false, retain = retain)

        /** Read just the emitted header and object table. Payloads follow in separate segments. */
        internal fun inspectLayout(header: ByteArray, size: Int, visit: (Long, Int, Int) -> Unit) {
            parse(header, borrow = false, length = size) { _, id, start, count ->
                visit(id, start, count)
                false
            }
        }

        private fun parse(bytes: ByteArray, borrow: Boolean, length: Int = bytes.size, retain: (Int, Long, Int, Int) -> Boolean): SerializedFile {
            val reader = ByteReader(bytes, bigEndian = true)
            var metadataSize = reader.u32()
            var fileSize = reader.u32()
            val version = reader.i32()
            var dataOffset = reader.u32()
            if (version < 10 || version > 50) throw UnityFormatException("Unsupported SerializedFile version $version")
            val bigEndian = reader.u8() != 0
            val reserved = reader.bytes(3)
            var unknown = 0L
            if (version >= 22) {
                metadataSize = reader.u32()
                fileSize = reader.i64()
                dataOffset = reader.i64()
                unknown = reader.i64()
            }
            if (dataOffset < 0 || dataOffset > bytes.size || fileSize < 0 || fileSize > length + 16L) {
                throw UnityFormatException("SerializedFile is truncated")
            }
            reader.bigEndian = bigEndian
            val unityVersion = if (version >= 7) reader.cstring() else ""
            val platform = if (version >= 8) reader.i32() else 0
            val enableTypeTree = if (version >= 13) reader.bool() else true
            val typeCount = reader.i32()
            if (typeCount < 0 || typeCount > 100_000) throw UnityFormatException("Bad type count $typeCount")
            val types = MutableList(typeCount) {
                SerializedType(0).also { it.read(reader, version, enableTypeTree, isRefType = false) }
            }
            val bigId = if (version in 7..13) reader.i32() else 0
            val objectCount = reader.i32()
            if (objectCount < 0 || objectCount > 10_000_000 || objectCount > reader.remaining / 16)
                throw UnityFormatException("Bad object count $objectCount")
            val objects = ArrayList<ObjectInfo>(minOf(objectCount, 4096))
            repeat(objectCount) {
                val pathId = when {
                    version >= 14 -> {
                        reader.align(4)
                        reader.i64()
                    }
                    bigId != 0 -> reader.i64()
                    else -> reader.i32().toLong()
                }
                val start = if (version >= 22) reader.i64() else reader.u32()
                val size = reader.u32()
                val typeId = reader.i32()
                val classId = if (version < 16) reader.u16() else types.getOrNull(typeId)?.classId ?: -1
                val destroyed = if (version < 11) reader.u16() else 0
                val script = if (version in 11..16) reader.i16() else -1
                val stripped = if (version == 15 || version == 16) reader.u8() else 0
                val from = dataOffset + start
                if (start < 0 || from < 0 || from > length - size) throw UnityFormatException("Object $pathId outside file")
                if (retain(classId, pathId, from.toInt(), size.toInt())) objects += ObjectInfo(
                    pathId, typeId, classId,
                    if (borrow) ByteRegion(bytes, from.toInt(), size.toInt())
                    else ByteRegion(bytes.copyOfRange(from.toInt(), (from + size).toInt())),
                    destroyed, script, stripped,
                )
            }
            val scripts = ArrayList<LocalObjectIdentifier>()
            if (version >= 11) {
                val count = reader.i32()
                repeat(count) {
                    val file = reader.i32()
                    val id = if (version >= 14) {
                        reader.align(4)
                        reader.i64()
                    } else {
                        reader.i32().toLong()
                    }
                    scripts += LocalObjectIdentifier(file, id)
                }
            }
            val externalCount = reader.i32()
            if (externalCount < 0 || externalCount > 100_000) throw UnityFormatException("Bad external count")
            val externals = MutableList(externalCount) {
                val temp = if (version >= 6) reader.cstring() else ""
                val guid = if (version >= 5) reader.bytes(16) else ByteArray(16)
                val type = if (version >= 5) reader.i32() else 0
                FileIdentifier(temp, guid, type, reader.cstring())
            }
            val refTypes = ArrayList<SerializedType>()
            if (version >= 20) {
                val count = reader.i32()
                repeat(count) {
                    refTypes += SerializedType(0).also { it.read(reader, version, enableTypeTree, isRefType = true) }
                }
            }
            val userInfo = if (version >= 5) reader.cstring() else ""
            val alignment = when {
                dataOffset % 4096L == 0L -> 4096
                dataOffset % 16L == 0L -> 16
                else -> 16
            }
            // Keep large page alignment only when the metadata was small enough for it to be deliberate.
            val keptAlignment = if (alignment == 4096 && dataOffset > 4096) 16 else alignment
            return SerializedFile(
                version, bigEndian, unityVersion, platform, enableTypeTree, types, bigId, objects,
                scripts, externals, refTypes, userInfo, reserved, unknown, keptAlignment,
            )
        }
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
