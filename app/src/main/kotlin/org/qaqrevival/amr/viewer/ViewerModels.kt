package org.qaqrevival.amr.viewer

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.StateFlow
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.audio.AudioDecoder
import org.qaqrevival.amr.unity.spine.SpineBatch

/** The game index already has normalized, lowercase keys. Restrict the relatively
 * expensive regex matches to possible names, respecting explicit portrait ownership. */
internal fun operatorPaths(
    paths: Set<String>, operatorId: String, resourceIds: Set<String>, portraitOwners: Map<String, String>,
): List<String> {
    val ids = resourceIds.map { it.lowercase() }
    val stems = org.qaqrevival.amr.catalog.StoryPortraits.stems(resourceIds)
    val patterns = gameBundlePatterns(resourceIds)
    val groups = List(patterns.size) { ArrayList<String>() }
    for (path in paths) {
        if (path.startsWith("avg/characters/")) {
            val owner = portraitOwners[path.substringAfterLast('/').removeSuffix(".ab")]
            if (owner != null) {
                if (owner == operatorId) groups[3].add(path)
                continue
            }
            if (stems.none { path.contains(it) }) continue
        } else if (ids.none { path.contains(it) }) continue
        val rank = patterns.indexOfFirst { it.matches(path) }
        if (rank >= 0) groups[rank].add(path)
    }
    return groups.flatMap { it.sorted() }
}

/** Files of all forms of an operator, in the viewer's content order. */
fun gameBundlePatterns(operatorIds: Set<String>): List<Regex> {
    val id = operatorIds.joinToString("|", "(?:", ")") { Regex.escape(it.lowercase()) }
    val story = org.qaqrevival.amr.catalog.StoryPortraits.stems(operatorIds).joinToString("|", "(?:", ")") { Regex.escape(it.lowercase().removePrefix("char_")) }
    return listOf(
        Regex("chararts/$id\\.ab"),
        Regex("skinpack/$id\\.ab"),
        Regex("arts/dynchars/$id(_.*)?\\.ab"),
        Regex("avg/characters/(?:avg(?:new)?_(?:char_)?|char_)$story(_.*)?\\.ab"),
        Regex("audio/.*/voice_cn/$id(_.*)?\\.ab"),
        Regex("audio/.*/voice/$id(_.*)?\\.ab"),
        Regex("audio/.*/voice[^/]*/$id(_.*)?\\.ab"),
    )
}

/**
 * What the viewer opens: a mod's files ([MOD]), the game's own files of one operator ([GAME]) or
 * one file of the game's ([BUNDLE]), or files picked in the system picker ([PICKED]).
 */
object ViewerTarget {
    const val MOD = "mod:"
    const val GAME = "game:"
    const val PICKED = "picked"
    /** One file of the game's as it is now, mods included, by game path. */
    const val BUNDLE = "bundle:"
    /** One file of the game's as the game shipped it, whatever mods are laid over it now. */
    const val ORIGINAL = "original:"
    /** Reconstruct the active layers without the optional texture enhancement. */
    const val BEFORE = "before:"

    fun mod(id: String) = MOD + id
    fun game(operatorId: String) = GAME + operatorId
    fun bundle(logical: String) = BUNDLE + logical
    fun original(logical: String) = ORIGINAL + logical

    /** A story, by its id; names what its pictures, backgrounds and portraits are asked for. */
    const val STORY = "story:"

    fun story(id: String) = STORY + id
}

/** One bundle the viewer can open; [read] loads it when it is shown. */
typealias EffectReader = suspend (Set<String>) -> org.qaqrevival.amr.unity.assets.BundleContents?

class ViewerFile(
    val key: String,
    /** The game path when known, else the file name. */
    val title: String,
    /** A [org.qaqrevival.amr.library.ContentTypes] key. */
    val type: String,
    val size: Long,
    /** The objects a mod's file is known to change, so its preview can open on one of them; empty when unknown. */
    val changed: Set<Long> = emptySet(),
    val effects: EffectReader? = null,
    val textureOnly: Boolean = false,
    val original: (suspend () -> ByteArray?)? = null,
    /** Local Mods can be unpacked a block at a time under the viewer's decode lock. */
    val local: (() -> org.qaqrevival.amr.unity.bundle.BundleFile)? = null,
    /** The checksum already recorded by import, refresh or the game's manifest. */
    val revision: String? = null,
    val read: suspend () -> ByteArray,
) {
    val hasVisualPreview = type != ContentTypes.VOICE && type != ContentTypes.SOUND && type != ContentTypes.MUSIC
}

/** Decoded pixels, ARGB, top row first; [premultiplied] when the colours are already multiplied by alpha. */
class Pixels(val width: Int, val height: Int, val argb: IntArray, val premultiplied: Boolean = false)

/**
 * What the viewer needs from the platform: texture decoding (the GPU on Android), pictures,
 * drawing triangle meshes and playing sound.
 */
interface ViewerMedia {
    val audio: AudioDecoder

    /**
     * Decodes [texture] as stored, scaled down to at most [maxSide] pixels on its longer side;
     * null when its format is not handled. The values are not converted in any way.
     */
    fun decode(texture: TextureData, maxSide: Int): Pixels?

    /** Optional upload for unmasked pages that need neither scaling nor enhancement. */
    fun atlasPage(texture: TextureData, premultiplied: Boolean): ImageBitmap? = null

    fun image(pixels: Pixels): ImageBitmap

    /** Draws one batch of a Spine frame; positions are already in the canvas' current transform. */
    fun drawMesh(canvas: Canvas, image: ImageBitmap, batch: SpineBatch)

    /** Key of the sound now playing, or null. */
    val playing: StateFlow<String?>

    /** Whether the sound in [playing] is held where it is. */
    val paused: StateFlow<Boolean>

    /** Plays [parts] one after the other; with [loopLast] the last one repeats until stopped. */
    fun play(key: String, parts: List<AudioDecoder.Decoded>, loopLast: Boolean)

    fun pause()

    fun resume()

    /** Seconds into the sound now playing, counted over all its parts. */
    fun position(): Float

    /** Jumps the sound now playing to [seconds] from its start. */
    fun seek(seconds: Float)

    fun stop()
}
