package org.qaqrevival.amr

import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.ui.viewer.PreviewLevel
import org.qaqrevival.amr.ui.viewer.PreviewSlot
import org.qaqrevival.amr.ui.viewer.ViewerCache
import org.qaqrevival.amr.ui.viewer.numberedLabels
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.viewer.BundleViewer
import org.qaqrevival.amr.viewer.ViewerFile
import org.qaqrevival.amr.viewer.ViewerMedia

class ViewerCacheTest {
    private fun source(sha1: String) = ViewerFile("mod/album", "album", "cg", 8, revision = sha1) {
        BundleFile(7, "5.x.x", "2021.3.39f1", 0, mutableListOf(BundleNode("album.resS", 0, ByteArray(8))), 2).write()
    }

    private val key = ViewerCache.Key(source("v1"), null, null)

    private suspend fun viewer(): BundleViewer {
        val media = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ViewerMedia::class.java)) { _, _, _ ->
            error("Opening the directory should not render media")
        } as ViewerMedia
        return BundleViewer.open(source("v1"), media)
    }

    @Test fun visibleCardsShareOneOversizedReadWithoutKeepingItInTheCache() = runBlocking {
        val cache = ViewerCache(bytes = 4)
        val release = CompletableDeferred<Unit>()
        var reads = 0
        val requests = List(3) {
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.open(key) { reads++; release.await(); viewer() }.getOrThrow()
            }
        }
        release.complete(Unit)
        val opened = requests.map { it.await() }
        assertTrue(opened.all { it === opened.first() })
        assertEquals(1, reads)
        assertNull(cache.get(key))
    }

    @Test fun cancellingTheFirstCardLetsAnotherTakeOverAndVersionsDoNotMix() = runBlocking {
        val cache = ViewerCache(bytes = 8)
        val first = async(start = CoroutineStart.UNDISPATCHED) { cache.open(key) { awaitCancellation() } }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { cache.open(key) { viewer() }.getOrThrow() }
        first.cancelAndJoin()
        assertSame(waiting.await(), cache.open(key) { error("Already open") }.getOrThrow())
        val next = ViewerCache.Key(source("v2"), null, null)
        assertNotSame(waiting.await(), cache.open(next) { viewer() }.getOrThrow())
        assertNull(cache.get(key))
    }

    @Test fun changingTheSourceOutputOrHdPolicyMustInvalidateAReopenedPack() {
        val old = ViewerCache.Key(source("v1"), emptySet(), "merged")
        assertEquals(old, ViewerCache.Key(source("v1"), emptySet(), "merged"))
        assertNotEquals(old, ViewerCache.Key(source("v2"), emptySet(), "merged"))
        assertNotEquals(old, ViewerCache.Key(source("v1"), emptySet(), "replaced"))
        assertNotEquals(old, ViewerCache.Key(source("v1"), null, "merged"))
        assertNotEquals(old, ViewerCache.Key(source("v1"), setOf("battle:sample"), "merged"))
    }

    @Test fun aPreloadedAnimationOnlyRunsWhenItsWholeBranchIsSelected() {
        val root = PreviewSlot()
        val outer = PreviewLevel(root, 2, null, null).also { root.children = it }
        val parent = outer.slots[1]
        val inner = PreviewLevel(parent, 2, null, null).also { parent.children = it }
        val entry = inner.current
        assertFalse(entry.active(null))
        outer.select(1)
        assertTrue(entry.active(null))
        assertFalse(entry.active(PreviewSlot()))
        assertTrue(entry.active(root))
        inner.select(1)
        assertFalse(entry.active(root))
        assertTrue(inner.current.active(root))
    }

    @Test fun repeatedLabelsKeepTheirOccurrenceNumbers() {
        assertEquals(listOf("A 1", "B", "A 2", "C 1", "A 3", "C 2"),
            numberedLabels(listOf("A", "B", "A", "C", "A", "C")))
    }
}
