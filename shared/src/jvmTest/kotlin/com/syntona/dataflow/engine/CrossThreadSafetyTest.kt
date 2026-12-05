package com.syntona.dataflow.engine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.core.model.SyntonaModel
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.modules.AddModule
import com.syntona.dataflow.modules.FaderModule
import com.syntona.dataflow.modules.KnobModule
import com.syntona.dataflow.score.ScoreModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CrossThreadSafetyTest {

    private suspend fun awaitTrue(condition: () -> Boolean): Boolean =
        withTimeoutOrNull(5_000) {
            while (!condition()) delay(5)
            true
        } ?: false

    @Test
    fun outputJackSendIsSafeUnderConcurrentConnectAndDisconnect() {
        val outMod = KnobModule()
        val inputs = List(8) { idx ->
            object : Module("rx_$idx") {
                val input = addInput("in", isKickable = true)
                override fun execute(triggerMessage: Message) {}
            }.input
        }

        val error = AtomicReference<Throwable?>(null)
        val stop = AtomicBoolean(false)
        val started = CountDownLatch(1)

        val mutator = Thread({
            started.countDown()
            var i = 0
            try {
                while (!stop.get()) {
                    val target = inputs[i % inputs.size]
                    outMod.output.connect(target)
                    outMod.output.disconnect(target)
                    i++
                }
            } catch (t: Throwable) {
                error.compareAndSet(null, t)
            }
        }, "JackMutator")

        mutator.start()
        assertTrue(started.await(2, TimeUnit.SECONDS))
        try {
            for (n in 0 until 10_000) {
                outMod.output.send(Message.FloatValue(ScoreTime(n.toLong()), n.toDouble()))
            }
        } catch (t: Throwable) {
            error.compareAndSet(null, t)
        } finally {
            stop.set(true)
            mutator.join(2_000)
        }

        assertNull(error.get(), "Concurrent send/connect/disconnect must not throw: ${error.get()}")
    }

    @Test
    fun deleteModulesOnEngineDoesNotConflictWithUiLayoutWrites() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val engine = DataFlowEngine(scope)
        val graphState = GraphState().apply { this.engine = engine }
        try {
            val knobs = List(6) { KnobModule() }
            val addMod = AddModule()
            knobs.forEachIndexed { idx, k -> graphState.addModule(k, Offset(idx * 50f, 0f)) }
            graphState.addModule(addMod, Offset(400f, 0f))

            val stopUi = AtomicBoolean(false)
            val uiError = AtomicReference<Throwable?>(null)
            val modIn = addMod.inputA
            val modOut = addMod.output

            val uiThread = Thread({
                var tick = 0f
                try {
                    while (!stopUi.get()) {
                        for (k in knobs) {
                            graphState.updateModuleSize(k, 100f + (tick % 5f), 80f)
                            graphState.updateJackOffset(k.output, Offset(10f + tick % 3f, 20f), Size(20f, 16f))
                            graphState.jackMarkerCenters[k.output] = Offset(10f, 20f)
                        }
                        graphState.updateJackOffset(modIn, Offset(410f, 30f), Size(40f, 16f))
                        tick += 1f
                        Thread.sleep(1)
                    }
                } catch (t: Throwable) {
                    uiError.compareAndSet(null, t)
                }
            }, "FakeUiLayoutWriter")
            uiThread.start()

            // Register initial layout for addMod input, then delete addMod via engine while UI writes concurrently
            graphState.updateJackOffset(modIn, Offset(410f, 30f), Size(40f, 16f))
            graphState.selectModule(addMod)
            graphState.deleteSelectedModules()

            assertTrue(awaitTrue { addMod !in graphState.modules }, "Module should be deleted by DataFlowEngine")
            stopUi.set(true)
            uiThread.join(2_000)

            assertNull(uiError.get(), "Concurrent UI layout writes must not fail: ${uiError.get()}")

            // Hit-testing on UI thread must ignore deleted module's stale jack entry
            val dropper = FaderModule()
            graphState.addModule(dropper, Offset(0f, 200f))
            graphState.startDraggingFromOutput(dropper.output)
            graphState.onPointerMove(Offset(410f, 30f))
            graphState.onPointerUp(null)
            delay(50)
            assertFalse(graphState.connections.any { it.input === modIn })

            // Pruning on UI thread cleans up deleted modules' layout map entries
            graphState.pruneOrphanedLayoutEntries()
            assertFalse(graphState.jackOffsets.containsKey(modIn))
            assertFalse(graphState.jackBounds.containsKey(modIn))
            assertTrue(modOut.name.isNotEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun scoreModuleSetStepRecordingEnabledPostsRealTimeStopToEngine() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val engine = DataFlowEngine(scope)
        val score = ScoreModule()
        score.setEngine(engine)
        try {
            engine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() {
                    score.startRealTimeRecording(ScoreClock.now())
                }
                override fun undo() {}
            })
            assertTrue(awaitTrue { score.isRealTimeRecording }, "Real-time recording should start on engine")

            score.setStepRecordingEnabled(true)
            assertTrue(score.isStepRecording)
            assertTrue(
                awaitTrue { !score.isRealTimeRecording },
                "setStepRecordingEnabled(true) should stop real-time recording via DataFlowEngine"
            )
        } finally {
            engine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() { score.teardown() }
                override fun undo() {}
            })
            delay(30)
            scope.cancel()
        }
    }

    @Test
    fun syntonaModelDisposeCancelsEngineScope() = runBlocking {
        val model = SyntonaModel()
        assertTrue(model.isActive)
        val ran = AtomicBoolean(false)
        model.engine.post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() { ran.set(true) }
            override fun undo() {}
        })
        assertTrue(awaitTrue { ran.get() })

        model.dispose()
        assertFalse(model.isActive)
    }
}
