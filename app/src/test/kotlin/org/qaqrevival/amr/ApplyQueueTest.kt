package org.qaqrevival.amr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.work.ApplyQueue
import org.qaqrevival.amr.work.ApplySelections
import org.qaqrevival.amr.work.Choice
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory

class ApplyQueueTest {
    @Test
    fun launchWaitsForUnsavedChoicesAndAnInFlightWriteButSkipsTheTimer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saving = CompletableDeferred<Unit>()
            val releaseSave = CompletableDeferred<Unit>()
            val applying = CompletableDeferred<Unit>()
            val releaseApply = CompletableDeferred<Unit>()
            val applied = ArrayList<Set<String>?>()
            val queue = ApplyQueue(scope, save = {
                saving.complete(Unit)
                releaseSave.await()
                it.use.mapTo(hashSetOf()) { id -> "$id.ab" }
            }, apply = { targets ->
                applied += targets
                applying.complete(Unit)
                releaseApply.await()
            }, failed = { applying.completeExceptionally(it) }, delayMillis = 60_000)
            queue.choose(listOf("a"))
            queue.choose(listOf("next"))
            withTimeout(5000) {
                saving.await()
                val launch = async(start = CoroutineStart.UNDISPATCHED) { queue.flush() }
                assertFalse(launch.isCompleted)
                releaseSave.complete(Unit)
                applying.await()
                assertFalse(launch.isCompleted)
                queue.request(setOf("b.ab"))
                queue.request()
                queue.request(setOf("c.ab"))
                releaseApply.complete(Unit)
                launch.await()
                assertEquals(listOf(setOf("a.ab", "next.ab"), null), applied)
                queue.request(emptySet())
                queue.flush()
                assertEquals(2, applied.size)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aRejectedBatchLeavesNewerChoicesAndUnrelatedRollbackPointsIntact() = runBlocking {
        val root = createTempDirectory("amr-selections").toFile()
        try {
            val library = ModLibrary(File(root, "mods"), File(root, "choices.json"))
            val first = "ui/first.ab"
            val second = "ui/second.ab"
            for ((id, file) in listOf("old" to first, "one" to first, "two" to first, "other" to second)) {
                library.add(ModInfo(id, id, file = ModFile("$id.ab", file)))
            }
            library.choose(listOf("old"))
            val selections = ApplySelections(library)
            suspend fun save(id: String) = selections.save(Choice(listOf(id))) { "Unexpected pending version" }
            val targets = save("one")
            save("other")
            val working = selections.take(targets)
            assertEquals(mapOf(first to setOf("old")), working)
            save("two")
            selections.revert(working)
            assertEquals(setOf("two", "other"), library.chosen().map { it.id }.toSet())
            val remaining = selections.take(null)
            assertEquals(mapOf(first to setOf("old"), second to emptySet()), remaining)
            selections.revert(remaining)
            library.load()
            assertEquals(listOf("old"), library.chosen().map { it.id })
            assertTrue(selections.take(null).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun savesChoicesInOrderAndAppliesChangesArrivingDuringAWrite() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val savedAll = CompletableDeferred<Unit>()
            val done = CompletableDeferred<Unit>()
            val saved = ArrayList<Pair<List<String>, List<String>>>()
            val applied = ArrayList<Set<String>?>()
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val queue = ApplyQueue(scope, save = { choice ->
                saved += choice.use.toList() to choice.drop.toList()
                if (saved.size == 3) savedAll.complete(Unit)
                (choice.use + choice.drop).map { "$it.ab" }.toSet()
            }, apply = { targets ->
                peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                applied += targets
                if (applied.size == 1) {
                    entered.complete(Unit)
                    release.await()
                } else done.complete(Unit)
                active.decrementAndGet()
            }, failed = { done.completeExceptionally(it) }, delayMillis = 50)
            queue.choose(listOf("a"))
            withTimeout(5000) { entered.await() }
            queue.choose(emptyList(), listOf("a"))
            queue.choose(listOf("a", "b"))
            withTimeout(5000) { savedAll.await() }
            release.complete(Unit)
            withTimeout(5000) { done.await() }
            assertEquals(listOf(listOf("a") to emptyList(), emptyList<String>() to listOf("a"), listOf("a", "b") to emptyList()), saved)
            assertEquals(listOf(setOf("a.ab"), setOf("a.ab", "b.ab")), applied)
            assertEquals(1, peak.get())
        } finally {
            scope.cancel()
        }
    }
}
