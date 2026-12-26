package org.qaqrevival.amr.work

import org.qaqrevival.amr.engine.Progress

/** A large folder can finish thousands of entries per second. Keep phase
 * boundaries, interactive waits and completion visible without queuing a
 * foreground notification or recomposing the UI for every file. */
internal class OperationReporter(
    private val title: String,
    private val detailed: Boolean = false,
    private val foreground: ((OperationProgress) -> Unit)? = null,
    private val clock: () -> Long = System::nanoTime,
    private val publish: (OperationProgress) -> Unit,
) : Progress {
    private var previousTotal = -1
    private var lastUi = 0L
    private var lastNotification = 0L

    override fun update(step: String, done: Int, total: Int) {
        val now = clock()
        val boundary = previousTotal != total || done == 0 || done >= total
        previousTotal = total
        val notify = foreground != null && (boundary || now - lastNotification >= 400_000_000L)
        if (!boundary && !notify && now - lastUi < 50_000_000L) return
        val progress = OperationProgress(title, step, done, total, detailed)
        lastUi = now
        publish(progress)
        if (notify) {
            lastNotification = now
            foreground(progress)
        }
    }
}
