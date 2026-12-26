package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Test
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.OperationReporter

class OperationReporterTest {
    @Test fun limitsBurstUpdatesButPublishesPhaseBoundariesAndCompletion() {
        val ui = ArrayList<OperationProgress>()
        val notifications = ArrayList<OperationProgress>()
        var time = 0L
        val reporter = OperationReporter("copy", true, { notifications += it }, { time }) { ui += it }
        for (i in 0..1000) {
            time = i * 1_000_000L
            reporter.update("file $i", i, 1000)
        }
        assertEquals((0..1000 step 50).toList(), ui.map { it.done })
        assertEquals(listOf(0, 400, 800, 1000), notifications.map { it.done })
        reporter.update("waiting", 0, 0)
        reporter.update("review", 0, 10)
        assertEquals(listOf("waiting", "review"), ui.takeLast(2).map { it.step })
        assertEquals(ui.takeLast(2), notifications.takeLast(2))
    }
}
