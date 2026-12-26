package org.qaqrevival.amr.library

import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import java.io.File
import java.lang.ref.WeakReference

/** Reuse a large decoded Mod when the user applies it with its preview still
 * open. Only the viewer owns these bytes. A consumer can discard or replace
 * its node records, but must treat the byte arrays themselves as immutable. */
internal class OpenedMods {
    private class Node(val path: String, val flags: Int, data: ByteArray) {
        val payload = WeakReference(data)
    }

    private class Snapshot(bundle: BundleFile) {
        private val header = BundleFile(bundle.formatVersion, bundle.playerVersion, bundle.engineVersion,
            bundle.flags, mutableListOf(), bundle.dataCompression)
        private val nodes = bundle.nodes.map { Node(it.path, it.flags, it.data) }

        fun open(): BundleFile? {
            val copy = nodes.mapTo(ArrayList()) { BundleNode(it.path, it.flags, it.payload.get() ?: return null) }
            return BundleFile(header.formatVersion, header.playerVersion, header.engineVersion, header.flags, copy, header.dataCompression)
        }
    }

    private val recent = LinkedHashMap<String, Snapshot>(4, 0.75f, true)

    /** The importer's private source has already been hashed. */
    @Synchronized fun offer(sha1: String, bundle: BundleFile) {
        if (sha1.isEmpty() || bundle.nodes.sumOf { it.data.size.toLong() } < (8L shl 20)) return
        recent[sha1] = Snapshot(bundle)
        if (recent.size > 4) recent.remove(recent.keys.first())
    }

    /** A file may have changed without a rename or a size change. Always
     * validate its contents before reusing bytes or applying a cut. */
    @Synchronized fun open(file: File, info: ModFile, preview: Boolean, mismatch: (() -> Nothing)? = null): BundleFile {
        val expected = info.sha1
        val snapshot = if (expected.isBlank()) null else recent[expected]?.open()
        val check = expected.isNotBlank() && (snapshot != null || mismatch != null || preview && info.size >= (4L shl 20))
        val verified = check && Hashes.file("SHA-1", file) == expected
        if (verified && snapshot != null) return snapshot
        if (check && !verified) mismatch?.invoke()
        return BundleFile.read(file).also { if (preview && verified) offer(expected, it) }
    }
}
