package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.SerializedFile

/** Names from a single source directory. Keep stages, crop suffixes and directions distinct. */
object LooseArtwork {
    private val operator = Regex("""char_\d+_[a-z0-9]+""")
    private val name = Regex("""(?:build_|front_|back_)?char_\d+_[a-z0-9]+(?:_[a-z0-9_+\-]+)?""")
    private val mask = Regex("""(\[alph[ae]\]|_alpha)$""")
    private val exported = Regex("""(char_\d+_[a-z0-9]+)__texture_(\1_.+)""")

    fun normalize(value: String) = value.lowercase().replace('#', '_').replace('@', '_').removePrefix("illust_")
    fun isMask(value: String) = mask.containsMatchIn(normalize(value))
    fun indirect(value: String) = exported.matches(normalize(value).replace(mask, ""))
    fun key(stem: String): String? {
        val raw = normalize(stem)
        val bare = raw.replace(mask, "")
        val alias = exported.matchEntire(bare)
        if (alias != null) return if (isMask(stem)) alias.groupValues[2] else null
        return bare.takeIf { name.matches(it) }
    }

    fun candidates(key: String): List<String> {
        val id = operator.find(key)?.value ?: return emptyList()
        return listOf("chararts/$id.ab", "skinpack/$id.ab")
    }

    /** A texture name alone is not an identity. Follow the material and skeleton references. */
    internal fun keys(pages: Pages): Map<String, List<Page>> {
        val found = mutableMapOf<String, MutableList<Page>>()
        for (page in pages.entries.values) {
            if (page.mask in pages.shared || !page.primary) continue
            val spine = page.spine
            val stem = if (spine == null) {
                normalize(pages.names.getValue(page.id)).takeIf { it.startsWith("char_") } ?: continue
            } else {
                if (spine.pages.size != 1) continue
                val role = when (spine.role) {
                    SpineRole.FRONT, SpineRole.BATTLE -> "front_"
                    SpineRole.BACK -> "back_"
                    SpineRole.BASE -> "build_"
                    else -> continue
                }
                role + normalize(spine.name).removePrefix(role)
            }
            if (name.matches(stem)) found.getOrPut(stem) { mutableListOf() } += page
        }
        return found
    }

    fun available(bundle: BundleFile, logical: String): Set<String> {
        val node = bundle.serializedNodes.singleOrNull() ?: throw UnityFormatException("Ambiguous artwork layout")
        val file = SerializedFile.read(node.data)
        val pages = Pages(file, bundle.resourceMap())
        if (file.targetPlatform != 13 || logical.lowercase() != pages.name) throw UnityFormatException("Unexpected Android artwork bundle")
        return keys(pages).keys
    }

    class Pixels(val width: Int, val height: Int, val argb: IntArray, val hasAlpha: Boolean = true) {
        init {
            require(width in 1..8192 && height in 1..8192 && width.toLong() * height == argb.size.toLong() &&
                argb.size <= TextureQuality.MAX_PIXELS)
        }
    }

    class Input(
        val key: String,
        val read: () -> Pixels,
        val mask: (() -> Pixels)? = null,
        val inferred: Boolean = false,
        val skeleton: (() -> ByteArray)? = null,
        val atlas: (() -> ByteArray)? = null,
    )

    internal fun prepare(pages: Pages, page: Page, input: Input, codec: TextureCodec): Surface? {
        fun fail(reason: String): Nothing = throw UnityFormatException("${input.key}: $reason")
        val spine = page.spine
        if (input.skeleton != null || input.atlas != null) {
            if (spine == null || input.skeleton == null || input.atlas == null) fail("Expected a matching .skel and .atlas pair")
            if (!input.skeleton.invoke().contentEquals(pages.contents.textBytes(spine.skel)) ||
                !input.atlas.invoke().contentEquals(pages.contents.textBytes(spine.atlas))) fail("Different skeleton or atlas")
        }
        val tex = pages.read(page.id) ?: fail("Missing target texture")
        val color = input.read()
        val w = color.width
        val h = color.height
        if (tex.width.toLong() * h != tex.height.toLong() * w ||
            page.fixed && (w != tex.width || h != tex.height)) fail("Incompatible aspect ratio or sprite dimensions")
        val rgb = color.argb
        val original by lazy { page.pixels(pages::read, codec) }
        val opaque = rgb.all { it ushr 24 == 255 }
        if (input.mask != null && (!input.inferred || opaque || rgb.all { it ushr 24 == 0 })) {
            val mask = input.mask.invoke()
            if (mask.width.toLong() * h != mask.height.toLong() * w) fail("Incompatible alpha mask")
            Textures.applyAlphaInPlace(rgb, mask.argb, w, h, mask.width, mask.height)
        } else if (opaque && page.mask != null) {
            // An RGB-only plate does not remove the game's linked transparency.
            val mask = pages.read(page.mask)?.let { m -> codec.pixels(m)?.let { Pixels(m.width, m.height, it) } }
                ?: fail("Missing original alpha")
            Textures.applyAlphaInPlace(rgb, mask.argb, w, h, mask.width, mask.height)
        } else if (!color.hasAlpha) {
            val source = original ?: fail("Cannot recover original transparency")
            Textures.applyAlphaInPlace(rgb, source.data, w, h, source.w, source.h, fromAlpha = true)
        }
        if (codec.stockPng?.invoke(pages.name, input.key, color) == true) return null
        if (tex.width == w && tex.height == h && original?.data?.contentEquals(rgb) == true) return null
        // A PNG may already contain the premultiplied RGB exported by a Spine material.
        if (page.pair.premultiplied && original == null) fail("Cannot verify original alpha mode")
        val pma = page.pair.premultiplied && original?.pma == true
        if (pma && !TextureQuality.looksPremultiplied(rgb)) {
            for (i in rgb.indices) {
                val p = rgb[i]
                val a = p ushr 24
                fun mul(shift: Int) = (((p ushr shift and 255) * a + 127) / 255) shl shift
                rgb[i] = (a shl 24) or mul(16) or mul(8) or mul(0)
            }
        }
        return Surface(w, h, rgb, pma)
    }
}
