package org.qaqrevival.amr.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Saves switches in arrival order, then coalesces work without dropping affected files. */
internal class ApplyQueue(
    scope: CoroutineScope,
    private val save: suspend (Map<String, Boolean>) -> Set<String>,
    private val apply: suspend (Set<String>?) -> Unit,
    private val failed: (Throwable) -> Unit,
    private val delayMillis: Long = 350,
) {
    private val switches = Channel<Map<String, Boolean>>(Channel.UNLIMITED)
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val pending = LinkedHashSet<String>()
    private var full = false

    init {
        scope.launch {
            for (change in switches) {
                try {
                    request(save(change))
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

    fun setEnabled(changes: Map<String, Boolean>) {
        if (changes.isNotEmpty()) switches.trySend(changes.toMap())
    }

    fun request(targets: Set<String>? = null) {
        synchronized(lock) {
            if (targets == null) full = true else pending += targets
        }
        requests.trySend(Unit)
    }
}
