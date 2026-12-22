package org.qaqrevival.amr.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

    init {
        scope.launch {
            for (choice in choices) {
                try {
                    request(save(choice))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failed(e)
                }
            }
        }
        scope.launch {
            for (ignored in requests) {
                delay(delayMillis)
                val targets = synchronized(lock) {
                    val result = if (full) null else pending.toSet()
                    full = false
                    pending.clear()
                    result
                }
                if (targets?.isEmpty() == true) continue
                try {
                    apply(targets)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failed(e)
                }
            }
        }
    }

    fun choose(use: Collection<String>, drop: Collection<String> = emptyList()) {
        if (use.isNotEmpty() || drop.isNotEmpty()) choices.trySend(Choice(use.toList(), drop.toList()))
    }

    fun request(targets: Set<String>? = null) {
        synchronized(lock) {
            if (targets == null) full = true else pending += targets
        }
        requests.trySend(Unit)
    }
}
