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
    fun savesSwitchesInOrderAndAppliesChangesArrivingDuringAWrite() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val savedAll = CompletableDeferred<Unit>()
            val done = CompletableDeferred<Unit>()
            val saved = ArrayList<Map<String, Boolean>>()
            val applied = ArrayList<Set<String>?>()
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val queue = ApplyQueue(scope, save = { changes ->
                saved += changes
                if (saved.size == 3) savedAll.complete(Unit)
                changes.keys.map { "$it.ab" }.toSet()
            }, apply = { targets ->
                peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                applied += targets
                if (applied.size == 1) {
                    entered.complete(Unit)
                    release.await()
                } else done.complete(Unit)
                active.decrementAndGet()
            }, failed = { done.completeExceptionally(it) }, delayMillis = 0)
            queue.setEnabled(mapOf("a" to true))
            withTimeout(5000) { entered.await() }
            queue.setEnabled(mapOf("a" to false))
            queue.setEnabled(mapOf("a" to true, "b" to true))
            withTimeout(5000) { savedAll.await() }
            release.complete(Unit)
            withTimeout(5000) { done.await() }
            assertEquals(listOf(mapOf("a" to true), mapOf("a" to false), mapOf("a" to true, "b" to true)), saved)
            assertEquals(listOf(setOf("a.ab"), setOf("a.ab", "b.ab")), applied)
            assertEquals(1, peak.get())
        } finally {
            scope.cancel()
        }
    }
}
