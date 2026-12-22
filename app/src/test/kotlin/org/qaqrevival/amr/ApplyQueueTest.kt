package org.qaqrevival.amr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.work.ApplyQueue
import java.util.concurrent.atomic.AtomicInteger

class ApplyQueueTest {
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
