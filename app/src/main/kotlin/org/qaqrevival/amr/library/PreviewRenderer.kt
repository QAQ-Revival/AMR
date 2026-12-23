package org.qaqrevival.amr.library

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import androidx.compose.ui.graphics.asAndroidBitmap
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.assets.ClassId
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.assets.TextureFormat
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.assets.resourceMap
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.viewer.SpineSnapshot
import org.qaqrevival.amr.viewer.ViewerDecode
import org.qaqrevival.amr.viewer.Pixels
import org.qaqrevival.amr.viewer.ViewerMedia
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Renders previews of what bundles show. Uncompressed and DXT textures are decoded in
 * software; ETC and ASTC (what Android builds use) go through the GPU, which every device
 * since OpenGL ES 3.0 can decode.
 */
object PreviewRenderer {
    private const val MAX_SIDE = 1280

    /**
     * Pictures of what [bundle] shows, up to [limit]: a still of animated artwork, else the
     * artwork pictures, else a still of a model. Atlas pages (the pieces a Spine skeleton is cut
     * into) are never picked.
     *
     * @param changed the objects a mod is known to change. Of an album's pictures, one that the
     * mod changes comes first: two mods for the same album that differ elsewhere would otherwise
     * both show its first picture, unchanged in either.
     */
    fun render(bundle: BundleFile, limit: Int, media: ViewerMedia, changed: Set<Long> = emptySet(), textureOnly: Boolean = false): List<Bitmap> {
        val contents = if (textureOnly) BundleContents.readTexturePatch(bundle, changed)
            else runCatching { BundleContents.read(bundle) }.getOrNull() ?: return renderTextures(bundle, limit)
        val results = ArrayList<Bitmap>()
        fun spines(roles: Set<SpineRole>, changedOnly: Boolean = false) {
            for (entry in contents.spines.filter { it.role in roles }) {
                if (changedOnly && entry.pages.filterNotNull().none { it.color.pathId in changed || it.alpha?.pathId in changed }) continue
                if (results.size >= limit) return
                val still = runCatching { SpineSnapshot.render(ViewerDecode.spine(contents, entry, media), media, MAX_SIDE) }.getOrNull()
                still?.asAndroidBitmap()?.let { results += it }
            }
        }
        spines(setOf(SpineRole.DYNAMIC))
        fun touched(image: org.qaqrevival.amr.unity.assets.ImageEntry) =
            image.texture.color.pathId in changed || image.texture.alpha?.pathId?.let { it in changed } == true
        if (changed.isNotEmpty() && contents.images.none(::touched))
            spines(setOf(SpineRole.FRONT, SpineRole.BACK, SpineRole.BATTLE, SpineRole.BASE), changedOnly = true)
        for (image in contents.images.filter { it.primary }.sortedWith(compareByDescending<org.qaqrevival.amr.unity.assets.ImageEntry> { touched(it) }.thenByDescending { score(it.name) })) {
            if (results.size >= limit) break
            runCatching { ViewerDecode.image(contents, image, MAX_SIDE, media) }.getOrNull()?.asAndroidBitmap()?.let { results += it }
        }
        contents.faces.firstOrNull()?.takeIf { results.size < limit }?.let { set ->
            runCatching { ViewerDecode.image(contents, set.body, MAX_SIDE, media) }.getOrNull()?.asAndroidBitmap()?.let { results += it }
        }
        if (results.isEmpty()) spines(setOf(SpineRole.FRONT, SpineRole.BATTLE, SpineRole.BASE, SpineRole.OTHER))
        return results.ifEmpty { if (!textureOnly && contents.spines.isEmpty()) renderTextures(bundle, limit) else emptyList() }
    }

    /** Picks the most illustration-like textures of [bundle] and renders up to [limit] of them. */
    private fun renderTextures(bundle: BundleFile, limit: Int): List<Bitmap> {
        val resources = bundle.resourceMap()
        val results = ArrayList<Bitmap>()
        for (node in bundle.serializedNodes) {
            val sf = runCatching { SerializedFile.read(node.data) }.getOrNull() ?: continue
            val textures = sf.objects.filter { it.classId == ClassId.TEXTURE_2D }
                .mapNotNull { runCatching { Textures.extract(sf, it.pathId, resources) }.getOrNull() }
            val alphaByBase = textures.filter { it.isAlphaTexture }.associateBy { it.baseName.lowercase() }
            val candidates = textures.filter { !it.isAlphaTexture && it.width >= 128 && it.height >= 128 }
                .sortedWith(compareByDescending<TextureData> { score(it.name) }.thenByDescending { it.width.toLong() * it.height })
            for (texture in candidates) {
                if (results.size >= limit) return results
                val color = decode(texture) ?: continue
                val alpha = alphaByBase[texture.name.lowercase()]?.let { decode(it) }
                results += if (alpha != null) combine(color, alpha) else color
            }
        }
        return results
    }

    private fun score(name: String): Int {
        val n = name.lowercase()
        return when {
            // A name card's own picture, ahead of the strips and side panels cut for its layouts.
            n == "bg" -> 4
            n.startsWith("char_") || n.startsWith("illust_") -> 3
            n.startsWith("dyn_") || n.startsWith("avg_") || n.startsWith("bg_") -> 2
            n.startsWith("build_") || n.startsWith("front_") || n.startsWith("back_") -> 0
            else -> 1
        }
    }

    /** Decodes [texture], no larger than [maxSide] on its longer side. */
    fun decode(texture: TextureData, maxSide: Int = MAX_SIDE): Bitmap? {
        val pixels = decodeRaw(texture, maxSide) ?: return null
        return Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
    }

    /**
     * Decodes [texture] to ARGB values exactly as stored (no alpha conversion), no larger than
     * [maxSide] on its longer side.
     */
    fun decodeRaw(texture: TextureData, maxSide: Int): Pixels? {
        if (texture.width !in 1..8192 || texture.height !in 1..8192 ||
            texture.width.toLong() * texture.height > 32_000_000) return null
        org.qaqrevival.amr.unity.merge.sampleRgba(texture, maxSide)?.let { return Pixels(it.w, it.h, it.data) }
        if (texture.width.toLong() * texture.height > org.qaqrevival.amr.unity.assets.TextureQuality.MAX_PIXELS) {
            if (maxSide > 1536) return null
            // Only the GPU path keeps the CPU allocation bounded for large pages.
        } else Textures.decodeSoftware(texture)?.let { return shrink(Pixels(texture.width, texture.height, it), maxSide) }
        val internal = glFormat(texture.format) ?: return null
        val size = Textures.compressedSize(texture.format, texture.width, texture.height) ?: return null
        if (texture.data.size < size) return null
        return runCatching { GpuDecoder.decode(internal, texture.width, texture.height, texture.data, size, maxSide) }.getOrNull()
    }

    /** Averages blocks of pixels down to at most [maxSide] on the longer side; plain averaging keeps premultiplied values valid. */
    private fun shrink(pixels: Pixels, maxSide: Int): Pixels {
        val side = maxOf(pixels.width, pixels.height)
        if (side <= maxSide) return pixels
        val factor = (side + maxSide - 1) / maxSide
        val w = (pixels.width / factor).coerceAtLeast(1)
        val h = (pixels.height / factor).coerceAtLeast(1)
        val out = IntArray(w * h)
        val src = pixels.argb
        for (y in 0 until h) for (x in 0 until w) {
            var a = 0; var r = 0; var g = 0; var b = 0; var n = 0
            for (dy in 0 until factor) {
                val sy = y * factor + dy
                if (sy >= pixels.height) break
                for (dx in 0 until factor) {
                    val sx = x * factor + dx
                    if (sx >= pixels.width) break
                    val p = src[sy * pixels.width + sx]
                    a += p ushr 24; r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF; n++
                }
            }
            out[y * w + x] = ((a / n) shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        }
        return Pixels(w, h, out, pixels.premultiplied)
    }

    private fun glFormat(format: Int): Int? = when (format) {
        TextureFormat.ETC_RGB4, TextureFormat.ETC2_RGB -> 0x9274
        TextureFormat.ETC2_RGBA1 -> 0x9276
        TextureFormat.ETC2_RGBA8 -> 0x9278
        else -> when (TextureFormat.astcBlock(format)) {
            4 -> 0x93B0
            5 -> 0x93B2
            6 -> 0x93B4
            8 -> 0x93B7
            10 -> 0x93BB
            12 -> 0x93BD
            else -> null
        }
    }

    /** Arknights keeps alpha in a separate texture's red channel. */
    private fun combine(color: Bitmap, alpha: Bitmap): Bitmap {
        val w = color.width
        val h = color.height
        val a = if (alpha.width != w || alpha.height != h) Bitmap.createScaledBitmap(alpha, w, h, true) else alpha
        val c = IntArray(w * h)
        val m = IntArray(w * h)
        color.getPixels(c, 0, w, 0, 0, w, h)
        a.getPixels(m, 0, w, 0, 0, w, h)
        for (i in c.indices) c[i] = (((m[i] shr 16) and 0xFF) shl 24) or (c[i] and 0xFFFFFF)
        return Bitmap.createBitmap(c, w, h, Bitmap.Config.ARGB_8888)
    }

    private object GpuDecoder {
        private const val VERTEX = """#version 300 es
in vec2 aPos;
out vec2 vUv;
void main() { vUv = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }"""
        private const val FRAGMENT = """#version 300 es
precision highp float;
uniform sampler2D uTex;
in vec2 vUv;
out vec4 color;
void main() { color = texture(uTex, vUv); }"""

        @Synchronized
        fun decode(internalFormat: Int, width: Int, height: Int, data: ByteArray, size: Int, maxSide: Int): Pixels? {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
            val attributes = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) || count[0] == 0) return null
            val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            try {
                if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
                val scale = minOf(1f, maxSide.toFloat() / maxOf(width, height))
                val outW = (width * scale).toInt().coerceAtLeast(1)
                val outH = (height * scale).toInt().coerceAtLeast(1)

                val ids = IntArray(2)
                GLES30.glGenTextures(2, ids, 0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
                GLES30.glCompressedTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFormat, width, height, 0, size, ByteBuffer.wrap(data, 0, size))
                if (GLES30.glGetError() != GLES30.GL_NO_ERROR) return null

                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[1])
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, outW, outH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
                val fbo = IntArray(1)
                GLES30.glGenFramebuffers(1, fbo, 0)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, ids[1], 0)
                if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) return null

                val program = program() ?: return null
                GLES30.glUseProgram(program)
                GLES30.glViewport(0, 0, outW, outH)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
                GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uTex"), 0)
                val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).apply { position(0) }
                val location = GLES30.glGetAttribLocation(program, "aPos")
                GLES30.glEnableVertexAttribArray(location)
                GLES30.glVertexAttribPointer(location, 2, GLES30.GL_FLOAT, false, 0, quad)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

                val pixels = ByteBuffer.allocateDirect(outW * outH * 4).order(ByteOrder.nativeOrder())
                GLES30.glReadPixels(0, 0, outW, outH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
                if (GLES30.glGetError() != GLES30.GL_NO_ERROR) return null
                GLES30.glDeleteFramebuffers(1, fbo, 0)
                GLES30.glDeleteTextures(2, ids, 0)
                GLES30.glDeleteProgram(program)

                // Unity rows are bottom-up and glReadPixels returns bottom-up: the first row read is the
                // last row of the picture.
                val out = IntArray(outW * outH)
                pixels.position(0)
                for (y in 0 until outH) {
                    val row = outH - 1 - y
                    for (x in 0 until outW) {
                        val r = pixels.get().toInt() and 0xFF
                        val g = pixels.get().toInt() and 0xFF
                        val b = pixels.get().toInt() and 0xFF
                        val a = pixels.get().toInt() and 0xFF
                        out[row * outW + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                return Pixels(outW, outH, out)
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }

        private fun program(): Int? {
            fun shader(type: Int, source: String): Int {
                val id = GLES30.glCreateShader(type)
                GLES30.glShaderSource(id, source)
                GLES30.glCompileShader(id)
                val status = IntArray(1)
                GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, status, 0)
                return if (status[0] == 0) 0 else id
            }
            val vs = shader(GLES30.GL_VERTEX_SHADER, VERTEX)
            val fs = shader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT)
            if (vs == 0 || fs == 0) return null
            val id = GLES30.glCreateProgram()
            GLES30.glAttachShader(id, vs)
            GLES30.glAttachShader(id, fs)
            GLES30.glLinkProgram(id)
            val status = IntArray(1)
            GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            return if (status[0] == 0) null else id
        }
    }
}
