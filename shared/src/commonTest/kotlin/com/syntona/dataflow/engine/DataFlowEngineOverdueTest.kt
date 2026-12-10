package com.syntona.dataflow.engine

import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DataFlowEngineOverdueTest {

    @Test
    fun testOverdueScheduledEventsDrainAcrossPassLimitWithoutSleeping() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val engine = DataFlowEngine(scope)
            val totalEvents = 4200 // Exceeds MAX_EVENTS_PER_PASS (4096) so runLoop must re-enter fireScheduledEvents()
            val firedIndices = mutableListOf<Int>()
            val allDone = CompletableDeferred<Unit>()

            engine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() {
                    val pastTime = ScoreTime.Zero
                    for (i in 0 until totalEvents) {
                        engine.schedule(pastTime) {
                            firedIndices.add(i)
                            if (firedIndices.size == totalEvents) {
                                allDone.complete(Unit)
                            }
                        }
                    }
                    // Extra overdue event at current ScoreClock time
                    val now = ScoreClock.now()
                    engine.schedule(now) {}
                }
                override fun undo() {}
            })

            withTimeout(5_000L) {
                allDone.await()
            }

            assertEquals((0 until totalEvents).toList(), firedIndices)
        } finally {
            scope.cancel()
        }
    }
}
