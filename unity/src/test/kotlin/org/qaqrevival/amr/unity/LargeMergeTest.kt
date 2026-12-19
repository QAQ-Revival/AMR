package org.qaqrevival.amr.unity

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.MergeLayer
import java.io.File

/**
 * Merges one large mod (a voice bundle of a hundred megabytes) over its original the way the
 * app does, under the heap a phone gives it. Runs with `-Pamr.large=<folder> -Pamr.heap=512m`.
 */
class LargeMergeTest {
    private val dir = System.getProperty("amr.large")?.let(::File)?.takeIf { File(it, "mod.ab").isFile && File(it, "original.ab").isFile }

    @Test
    fun mergesWithinThePhoneHeap() {
        assumeTrue("amr.large not set", dir != null)
        val started = System.nanoTime()
        val base = BundleFile.read(File(dir, "original.ab").readBytes())
        // The raw file is let go as soon as it is parsed, as the engine does.
        val layer = MergeLayer("mod", BundleFile.read(File(dir, "mod.ab").readBytes()))
        val result = BundleMerger.merge(base, listOf(layer), consume = true)
        val bytes = result.bytes
        assertNotNull("the mod changes the original", bytes)
        val reread = BundleFile.read(bytes!!)
        assertTrue(reread.nodes.isNotEmpty())
        println("merged ${File(dir, "mod.ab").length() / 1_000_000} MB mod into ${bytes.size / 1_000_000} MB in ${(System.nanoTime() - started) / 1_000_000} ms, max heap ${Runtime.getRuntime().maxMemory() / 1_000_000} MB")
    }
}
