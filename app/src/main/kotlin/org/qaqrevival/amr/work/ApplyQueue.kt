package org.qaqrevival.amr.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Which versions to use, and which to give their parts back to the game. */
internal class Choice(val use: Collection<String>, val drop: Collection<String> = emptyList())

/** Saves choices in arrival order, then coalesces work without dropping affected files. */
internal class ApplyQueue(
    scope: CoroutineScope,
    private val save: suspend (Choice) -> Set<String>,
    private val apply: suspend (Set<String>?) -> Unit,
    private val failed: (Throwable) -> Unit,
    private val delayMillis: Long = 350,
) {
    private val choices = Channel<Choice>(Channel.UNLIMITED)
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val pending = LinkedHashSet<String>()
    private var full = false
    // Count unsaved choices and pending/running batches. A save hands off to
    // the batch before decrementing, so a launch never sees a false idle gap.
    private val outstanding = MutableStateFlow(0)
    private val waiting = MutableStateFlow(0)

    init {
        scope.launch {
            for (choice in choices) {
                try {
                    request(save(choice))
                } catch (e: Throwable) {
                    if (e is CancellationException) currentCoroutineContext().ensureActive()
                    failed(e)
                } finally {
                    outstanding.update { it - 1 }
                }
            }
        }
        scope.launch {
            for (ignored in requests) {
                withTimeoutOrNull(delayMillis) {
                    waiting.first { it > 0 }
                    // A launch should not split a burst of choices into a
                    // separate game write per save. This batch counts as one.
                    outstanding.first { it == 1 }
                }
                val targets = synchronized(lock) {
                    val result = if (full) null else pending.toSet()
                    full = false
                    pending.clear()
                    result
                }
                try {
                    apply(targets)
                } catch (e: Throwable) {
                    if (e is CancellationException) currentCoroutineContext().ensureActive()
                    failed(e)
                } finally {
                    outstanding.update { it - 1 }
                }
            }
        }
    }

    fun choose(use: Collection<String>, drop: Collection<String> = emptyList()) {
        if (use.isEmpty() && drop.isEmpty()) return
        outstanding.update { it + 1 }
        choices.trySend(Choice(use.toList(), drop.toList()))
    }

    fun request(targets: Set<String>? = null) {
        if (targets?.isEmpty() == true) return
        synchronized(lock) {
            if (full) return
            val first = pending.isEmpty()
            if (targets == null) full = true else pending += targets
            if (!first) return
            outstanding.update { it + 1 }
        }
        requests.trySend(Unit)
    }

    /** Skip the coalescing delay when launching. Never call from inside the operation lock. */
    suspend fun flush() {
        if (outstanding.value == 0) return
        waiting.update { it + 1 }
        try {
            outstanding.first { it == 0 }
        } finally {
            waiting.update { it - 1 }
        }
    }
}
