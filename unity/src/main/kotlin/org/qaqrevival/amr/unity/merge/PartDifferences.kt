package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.assets.TextureDifference.Kind
import org.qaqrevival.amr.unity.assets.TextureDifference.Result
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.int

/** Read the same local preload spans used by the part picker, including the small
 * half portrait, both battle directions and each atlas page. Never compare thumbnails. */
object PartDifferences {
    data class Finding(val name: String, val result: Result, val sizes: String = "")

    internal class Side(val file: SerializedFile, contents: BundleContents, key: String?) {
        val pages = Pages(file, contents.resources, contents.slices)
        val parts = BundleParts.read(file)
        val selected = if (key == null) pages.names.keys else parts?.objects?.get(key).orEmpty()
        val textures = selected.intersect(pages.names.keys)
        val colors = pages.entries.filterKeys { it in textures }

        fun dimensions(id: Long): Pair<Int, Int> {
            val v = ParsedObject(file, file.objectByPathId(id)!!).metadata
            return v.int("m_Width") to v.int("m_Height")
        }

        fun incomplete() = colors.isEmpty() || !colors.values.flatMap { it.ids }.containsAll(textures) ||
            colors.values.any { it.mask in pages.shared }
    }

    fun compare(
        a: BundleContents, b: BundleContents, key: String, codec: TextureCodec,
        check: () -> Unit = {},
    ): List<Finding> {
        val missing = listOf(Finding(key, Result(Kind.UNAVAILABLE)))
        val left = Side(a.files.singleOrNull() ?: return missing, a, key)
        val right = Side(b.files.singleOrNull() ?: return missing, b, key)
        if (left.parts == null || left.parts.name != right.parts?.name || left.parts.name.isEmpty() ||
            left.incomplete() || right.incomplete()) return missing
        if (left.colors.keys != right.colors.keys) return listOf(Finding(key, Result(Kind.LAYOUT)))
        val findings = mutableListOf<Finding>()
        // A local edit to Spine data cannot be dismissed as texture noise.
        val scripts = buildSet {
            for (side in listOf(left, right)) for (obj in side.file.objects) {
                if (obj.classId == ClassId.TEXT_ASSET && obj.pathId in side.selected) add(obj.pathId)
            }
        }
        for (id in scripts) {
            val ref = ObjectRef(0, id)
            val data = a.textBytes(ref)
            if (data == null || !data.contentEquals(b.textBytes(ref))) {
                val obj = left.file.objectByPathId(id)
                findings += Finding(obj?.let { ParsedObject(left.file, it).name } ?: key, Result(Kind.LAYOUT))
            }
        }
        var remaining = 24L * 1024 * 1024
        for ((id, first) in left.colors) {
            check()
            val second = right.colors.getValue(id)
            val name = left.pages.names.getValue(id)
            val role = first.spine?.role
            val label = if (role == null) name else "${role.name.lowercase()} · $name"
            if (name.isBlank() || name != right.pages.names[id] || role != second.spine?.role) {
                findings += Finding(label, Result(Kind.LAYOUT))
                continue
            }
            val (aw, ah) = left.dimensions(id)
            val (bw, bh) = right.dimensions(id)
            val sizes = if (aw == bw && ah == bh) "${aw}×$ah" else "${aw}×$ah / ${bw}×$bh"
            val pixels = maxOf(aw.toLong() * ah, bw.toLong() * bh)
            val maskPixels = maxOf(first.mask?.let { left.dimensions(it) }?.let { it.first.toLong() * it.second } ?: 0,
                second.mask?.let { right.dimensions(it) }?.let { it.first.toLong() * it.second } ?: 0)
            val heap = Runtime.getRuntime()
            val available = heap.maxMemory() - heap.totalMemory() + heap.freeMemory()
            val cost = maxOf(pixels, maskPixels)
            if (cost !in 1..remaining || cost * 24 + 16L * 1024 * 1024 > available) {
                findings += Finding(label, Result(Kind.UNAVAILABLE), sizes)
                continue
            }
            remaining -= cost
            val result = comparePages(first, second, left, right, codec, check)
            findings += Finding(label, result, sizes)
        }
        return findings.sortedBy { it.result.kind == Kind.EXACT }
    }

    private fun comparePages(
        first: Page, second: Page, left: Side, right: Side, codec: TextureCodec, check: () -> Unit,
    ): Result {
        val a = first.pixels(left.pages::read, codec) ?: return Result(Kind.UNAVAILABLE)
        check()
        val b = second.pixels(right.pages::read, codec) ?: return Result(Kind.UNAVAILABLE)
        return TextureDifference.compare(a.data, a.w, a.h, b.data, b.w, b.h, check)
    }
}
