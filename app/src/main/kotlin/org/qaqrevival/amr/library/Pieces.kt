package org.qaqrevival.amr.library

import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.BundleParts
import java.io.File
import java.io.IOException

/**
 * One version an imported file becomes.
 *
 * @param cut the parts are taken out of the file; otherwise the version is the file as it is.
 * @param pending what the file changes is not known yet, so nothing could be told apart.
 */
class Piece(val parts: List<String>, val delta: List<Long>?, val cut: Boolean = false, val pending: Boolean = false)

object Pieces {
    /**
     * What [file] is made of, by its [layout]. Parts that share a changed object stay together. A
     * file that changes something outside every part cannot be taken apart without losing it, and
     * stays whole for all the parts it changes.
     *
     * @param trim cut a file that changes one part of several it carries, to keep only that part.
     */
    fun plan(file: ModFile, trim: Boolean, layout: () -> BundleParts?): List<Piece> {
        val logical = file.logical?.lowercase()
        if (logical == null || file.kind != FileKind.BUNDLE || !hasParts(logical)) return listOf(Piece(emptyList(), file.delta))
        onlyPart(logical)?.let { return listOf(Piece(listOf(it), file.delta)) }
        val found = layout()?.takeIf { it.name == logical && it.objects.isNotEmpty() } ?: return listOf(Piece(emptyList(), file.delta))
        val all = found.objects.keys.sorted()
        val delta = file.delta?.toSet() ?: return listOf(Piece(all, null, pending = true))
        if (delta.isEmpty()) return listOf(Piece(all, file.delta))
        val groups = found.groups(delta)
        val changed = groups.flatMap { it.keys }.sorted()
        return when {
            groups.isEmpty() || found.loose(delta).isNotEmpty() -> listOf(Piece(changed, file.delta))
            groups.size == 1 && (!trim || changed.size == all.size) -> listOf(Piece(changed, file.delta))
            else -> groups.map { Piece(it.keys.sorted(), it.delta.sorted(), cut = true) }
        }
    }

    /** The id of the version of [parts] cut from what was imported as [origin]: the same whenever it is cut again. */
    fun id(origin: String, parts: List<String>): String = Hashes.sha256("$origin|${parts.joinToString("|")}").take(12)

    /** Names a version by what it puts into the game, however it came here. */
    fun fingerprint(logical: String?, origin: String, sha1: String): String = Hashes.sha256("${logical ?: origin}|$sha1")

    /**
     * Cuts [pieces] out of [bytes] and hands each to [write] with its record, one at a time.
     * Nothing of [source] but the parts, their file and what they change differs between them.
     */
    fun cut(source: ModInfo, bytes: ByteArray, pieces: List<Piece>, write: (ModInfo, ByteArray) -> Unit) =
        cut(source, BundleFile.read(bytes), pieces, write)

    /** Takes ownership of the already decoded bundle. */
    fun cut(source: ModInfo, opened: BundleFile, pieces: List<Piece>, write: (ModInfo, ByteArray) -> Unit) {
        val cutter = BundleMerger.Cutter(opened, consume = true)
        for (piece in pieces) {
            val slice = cutter.cut(piece.parts.toSet())
            val sha1 = Hashes.sha1(slice)
            write(
                source.copy(
                    id = id(source.id, piece.parts),
                    file = source.file.copy(
                        size = slice.size.toLong(), sha1 = sha1, md5 = Hashes.md5(slice), delta = piece.delta,
                        replaced = piece.delta.orEmpty().size, added = 0, identical = 0,
                    ),
                    parts = piece.parts, cut = true, pending = false,
                    from = ImportedFile(source.file.sha1, source.file.md5, source.file.size, pieces.size),
                    fingerprint = fingerprint(source.file.logical, source.file.origin, sha1),
                ),
                slice,
            )
        }
    }

    /** Whether [error] says the bundle cannot be taken apart, rather than that storage or memory gave out. */
    fun uncuttable(error: Throwable): Boolean = error is UnityFormatException || error is IllegalStateException || error is IllegalArgumentException ||
        error is IndexOutOfBoundsException || error is NoSuchElementException

    /** The whole file as the one version of all it changes, for a bundle that cannot be cut. */
    fun whole(pieces: List<Piece>, delta: List<Long>?) = Piece(pieces.flatMap { it.parts }.sorted(), delta)
}

/** Moves within one volume: nothing is copied, and the file is always in one of the two places. */
internal fun File.moveTo(target: File) {
    target.parentFile?.mkdirs()
    if (!renameTo(target)) {
        target.delete()
        if (!renameTo(target)) throw IOException("Cannot move $path to ${target.path}")
    }
}
