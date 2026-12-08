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
import com.syntona.dataflow.modules.AddNotesCommand
import com.syntona.dataflow.modules.DeleteNotesCommand
import com.syntona.dataflow.modules.FaderModule
import com.syntona.dataflow.modules.KnobModule
import com.syntona.dataflow.modules.PianoRollModule
import com.syntona.dataflow.modules.PianoRollNote
import com.syntona.dataflow.modules.Ratio
import com.syntona.dataflow.modules.ShowManyModule
import com.syntona.dataflow.modules.TimelineModule
import com.syntona.dataflow.modules.TrackType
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

    @Test
    fun uiWireAndGraphIterationNeverThrowsConcurrentModificationDuringEngineMutations() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val engine = DataFlowEngine(scope)
        val graphState = GraphState().apply { this.engine = engine }
        val timeline = TimelineModule()
        val showMany = ShowManyModule()
        try {
            val knobs = List(4) { KnobModule() }
            val add = AddModule()
            knobs.forEachIndexed { idx, k -> graphState.addModule(k, Offset(idx * 40f, 0f)) }
            graphState.addModule(add, Offset(200f, 0f))
            graphState.addModule(timeline, Offset(0f, 120f))
            graphState.addModule(showMany, Offset(240f, 120f))
            val track = timeline.addTrack(TrackType.MESSAGE, "Msg")
            graphState.selectModule(knobs.first())
            graphState.selectModule(add)

            val stopReader = AtomicBoolean(false)
            val readerStarted = CountDownLatch(1)
            val readerError = AtomicReference<Throwable?>(null)

            val uiReader = Thread({
                readerStarted.countDown()
                try {
                    while (!stopReader.get()) {
                        val selectedSet = graphState.selectedModules.toSet()
                        val (highlighted, normal) = graphState.connections.partition { conn ->
                            conn.output.module in selectedSet || conn.input.module in selectedSet
                        }
                        val allCopy = graphState.connections.toList()
                        highlighted.size + normal.size + allCopy.size
                        graphState.modules.forEach { mod ->
                            mod.inputs.forEach { it.name.length }
                            mod.outputs.forEach { it.name.length }
                        }
                        timeline.triggers.any { it.id >= 0 }
                        timeline.tracks.forEach { tr ->
                            tr.sections.forEach { sec -> sec.duration }
                        }
                        showMany.messages.forEach { it.length }
                    }
                } catch (t: Throwable) {
                    readerError.compareAndSet(null, t)
                }
            }, "FakeUiDrawReader")
            uiReader.start()
            assertTrue(readerStarted.await(2, TimeUnit.SECONDS))

            val doneSignal = AtomicBoolean(false)
            engine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() {
                    repeat(300) { iter ->
                        val k = knobs[iter % knobs.size]
                        graphState.connect(k.output, add.inputA)
                        graphState.connect(k.output, add.inputB)
                        val trig = timeline.createDetachedTrigger(iter.toDouble())
                        timeline.attachTrigger(trig)
                        val sec = track.addSection(iter.toDouble(), 0.5)
                        showMany.input.receive(Message.FloatValue(ScoreTime(iter.toLong()), iter.toDouble()))

                        graphState.disconnect(k.output, add.inputA)
                        graphState.disconnect(k.output, add.inputB)
                        timeline.removeTrigger(trig)
                        if (sec != null) track.removeSection(sec)
                    }
                    doneSignal.set(true)
                }
                override fun undo() {}
            })

            assertTrue(awaitTrue { doneSignal.get() }, "Engine mutation batch should complete")
            stopReader.set(true)
            uiReader.join(2_000)
            assertNull(readerError.get(), "Global-snapshot UI iteration must never throw: ${readerError.get()}")
        } finally {
            engine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() { timeline.teardown() }
                override fun undo() {}
            })
            delay(30)
            scope.cancel()
        }
    }

    @Test
    fun pianoRollConcurrentDeleteAndDrawIterationDoesNotThrow() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val engine = DataFlowEngine(scope)
        val pianoRoll = PianoRollModule().apply { setEngine(engine) }
        try {
            val stopReader = AtomicBoolean(false)
            val readerStarted = CountDownLatch(1)
            val readerError = AtomicReference<Throwable?>(null)

            val uiReader = Thread({
                readerStarted.countDown()
                try {
                    while (!stopReader.get()) {
                        val snapshot = pianoRoll.notes
                        val byId = snapshot.associateBy { it.id }
                        for (note in snapshot) {
                            if (!note.isRoot) {
                                byId[note.parentId]?.let { parent ->
                                    pianoRoll.pitchOf(parent, snapshot)
                                }
                            }
                            pianoRoll.pitchOf(note, snapshot)
                        }
                    }
                } catch (t: Throwable) {
                    readerError.compareAndSet(null, t)
                }
            }, "FakePianoRollUiReader")
            uiReader.start()
            assertTrue(readerStarted.await(2, TimeUnit.SECONDS))

            val done = AtomicBoolean(false)
            repeat(200) { iter ->
                val rootId = iter * 2
                val childId = iter * 2 + 1
                val root = PianoRollNote(id = rootId, startTicks = iter * 120, durationTicks = 240, rootPitch = 60.0)
                val child = PianoRollNote(
                    id = childId,
                    startTicks = iter * 120 + 60,
                    durationTicks = 120,
                    parentId = rootId,
                    ratio = Ratio(3, 2)
                )
                engine.post(AddNotesCommand(pianoRoll, listOf(root, child)))
                engine.post(DeleteNotesCommand(pianoRoll, listOf(rootId, childId)))
            }
            engine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() { done.set(true) }
                override fun undo() {}
            })

            assertTrue(awaitTrue { done.get() }, "PianoRoll command batch should complete")
            stopReader.set(true)
            uiReader.join(2_000)
            assertNull(readerError.get(), "Concurrent PianoRoll draw iteration must not throw: ${readerError.get()}")
        } finally {
            pianoRoll.teardown()
            scope.cancel()
        }
    }
}
