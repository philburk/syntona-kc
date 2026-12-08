package com.syntona.dataflow.editor

import androidx.compose.ui.geometry.Offset
import com.softsynth.ksyn.unitgen.LineOut
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.MailboxManager
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.modules.AddModule
import com.syntona.dataflow.modules.ClockModule
import com.syntona.dataflow.modules.KnobModule
import com.syntona.dataflow.modules.PatchModule
import com.syntona.dataflow.modules.ReceiveModule
import com.syntona.dataflow.modules.ScopeModule
import com.syntona.dataflow.modules.SendModule
import com.syntona.dataflow.modules.UnitGeneratorModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UndoAndDeleteModulesTest {

    private suspend fun flushEngine(engine: DataFlowEngine) {
        var done = false
        engine.post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() {
                done = true
            }
            override fun undo() {}
        })
        for (i in 0..200) {
            if (done) return
            delay(5)
        }
        error("Timed out waiting for DataFlowEngine")
    }

    @Test
    fun duplicateDeleteCommandsDoNotInsertDuplicateModulesOnUndo() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val engine = DataFlowEngine(scope)
            val graphState = GraphState().also { it.engine = engine }
            val knob = KnobModule()
            graphState.addModule(knob, Offset(10f, 20f))

            val cmd1 = DeleteModulesCommand(graphState, listOf(knob), mapOf(knob to Offset(10f, 20f)), emptyList())
            val cmd2 = DeleteModulesCommand(graphState, listOf(knob), mapOf(knob to Offset(10f, 20f)), emptyList())

            engine.post(cmd1)
            engine.post(cmd2)
            flushEngine(engine)

            assertFalse(cmd2.isUndoable, "Second delete for an already-removed module must not be undoable")
            assertEquals(0, graphState.modules.size)

            engine.undo(graphState.undoScopeKey())
            flushEngine(engine)

            assertEquals(1, graphState.modules.size, "Undoing duplicate delete must restore exactly one instance")
            assertTrue(graphState.modules.single() === knob)

            // No stale second delete remains on the undo stack
            engine.undo(graphState.undoScopeKey())
            flushEngine(engine)
            assertEquals(1, graphState.modules.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun undoSkipsGhostWiresWhenEndpointMissingAndNotifiesChange() {
        val graphA = GraphState()
        val a = KnobModule()
        val b = AddModule()
        graphA.addModule(a, Offset(0f, 0f))
        graphA.addModule(b, Offset(100f, 0f))
        graphA.connect(a.output, b.inputA)

        val savedConns = graphA.connections.toList()
        val delA = DeleteModulesCommand(graphA, listOf(a), mapOf(a to Offset.Zero), savedConns)
        delA.execute()
        // Remove B permanently before undoing A
        graphA.removeModulesDirectly(listOf(b), tearDown = true)

        var changes = 0
        graphA.onChange = { changes++ }

        delA.undo()
        assertTrue(a in graphA.modules)
        assertTrue(graphA.connections.isEmpty(), "Missing target module must not produce ghost UIConnection")
        b.inputA.setValue(0.0)
        a.output.send(Message.FloatValue(ScoreTime.Zero, 77.0))
        assertEquals(0.0, b.inputA.getValue(), 1e-6, "Missing target module must not receive ghost wire messages")
        assertTrue(changes >= 1, "undo() must call markChanged()")

        // Case where the target jack was removed from a still-present module
        val host = object : Module("dynamicHost") {
            val dynamicIn = addInput("dyn")
            fun dropDynamicInput() {
                removeInput(dynamicIn)
            }
            override fun execute(triggerMessage: Message) {}
        }
        val graphB = GraphState()
        val k2 = KnobModule()
        graphB.addModule(k2, Offset.Zero)
        graphB.addModule(host, Offset(120f, 0f))
        graphB.connect(k2.output, host.dynamicIn)

        val delK2 = DeleteModulesCommand(graphB, listOf(k2), mapOf(k2 to Offset.Zero), graphB.connections.toList())
        delK2.execute()
        host.dropDynamicInput()
        delK2.undo()

        assertTrue(k2 in graphB.modules)
        assertTrue(graphB.connections.isEmpty(), "Removed input jack must not produce ghost connection on undo")
        k2.output.send(Message.FloatValue(ScoreTime.Zero, 55.0))
        assertEquals(0.0, host.dynamicIn.getValue(), 1e-6, "Removed input jack must not receive ghost wire messages")
    }

    @Test
    fun undoHistoryScopedPerDocumentAndIsolatedOnClear() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val engine = DataFlowEngine(scope)
            val doc1 = DocumentState(PatchModule("doc1").also { it.graphState.engine = engine })
            val doc2 = DocumentState(PatchModule("doc2").also { it.graphState.engine = engine })

            val gs1 = doc1.rootPatch.graphState
            val gs2 = doc2.rootPatch.graphState

            val m1 = KnobModule()
            val subPatch = PatchModule("sub")
            val subChild = KnobModule()
            gs1.addModule(m1, Offset(10f, 10f))
            gs1.addModule(subPatch, Offset(50f, 50f))
            subPatch.graphState.addModule(subChild, Offset(20f, 20f))

            val m2 = KnobModule()
            gs2.addModule(m2, Offset(15f, 15f))

            // Delete inside doc1 root, doc1 subpatch, and doc2 root
            engine.post(DeleteModulesCommand(gs1, listOf(m1), mapOf(m1 to Offset(10f, 10f)), emptyList()))
            engine.post(DeleteModulesCommand(subPatch.graphState, listOf(subChild), mapOf(subChild to Offset(20f, 20f)), emptyList()))
            engine.post(DeleteModulesCommand(gs2, listOf(m2), mapOf(m2 to Offset(15f, 15f)), emptyList()))
            flushEngine(engine)

            assertFalse(m1 in gs1.modules)
            assertFalse(subChild in subPatch.graphState.modules)
            assertFalse(m2 in gs2.modules)

            // Clearing doc2 history must not affect doc1 (nor can doc2 undo into doc1)
            engine.clearHistory(doc2.undoScopeKey)
            engine.undo(doc2.undoScopeKey)
            flushEngine(engine)
            assertFalse(m1 in gs1.modules)
            assertFalse(subChild in subPatch.graphState.modules)
            assertFalse(m2 in gs2.modules)

            // Undoing doc1 restores subChild first, then m1
            engine.undo(doc1.undoScopeKey)
            flushEngine(engine)
            assertTrue(subChild in subPatch.graphState.modules)
            assertFalse(m1 in gs1.modules)

            engine.undo(doc1.undoScopeKey)
            flushEngine(engine)
            assertTrue(m1 in gs1.modules)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun undoHistoryCapEvictsOldestAndTearsDownDetachedModules() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val engine = DataFlowEngine(scope, maxHistorySize = 2)
            val graphState = GraphState().also { it.engine = engine }
            var tornDown = 0
            val m1 = object : Module("tracked") {
                override fun execute(triggerMessage: Message) {}
                override fun teardown() {
                    tornDown++
                }
            }
            val m2 = KnobModule()
            val m3 = KnobModule()
            graphState.addModule(m1, Offset.Zero)
            graphState.addModule(m2, Offset(40f, 0f))
            graphState.addModule(m3, Offset(80f, 0f))

            engine.post(DeleteModulesCommand(graphState, listOf(m1), mapOf(m1 to Offset.Zero), emptyList()))
            engine.post(DeleteModulesCommand(graphState, listOf(m2), mapOf(m2 to Offset(40f, 0f)), emptyList()))
            engine.post(DeleteModulesCommand(graphState, listOf(m3), mapOf(m3 to Offset(80f, 0f)), emptyList()))
            flushEngine(engine)

            assertEquals(1, tornDown, "Evicted oldest delete command must tear down detached m1")
            assertFalse(graphState.detachedModules.contains(m1))
            assertTrue(graphState.detachedModules.contains(m2))
            assertTrue(graphState.detachedModules.contains(m3))

            // Undo 2 remaining entries: m3 then m2; third undo is a no-op since m1 was evicted
            engine.undo(graphState.undoScopeKey())
            engine.undo(graphState.undoScopeKey())
            engine.undo(graphState.undoScopeKey())
            flushEngine(engine)

            assertFalse(m1 in graphState.modules)
            assertTrue(m2 in graphState.modules)
            assertTrue(m3 in graphState.modules)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun detachedModulesPauseWhileOnUndoStackAndResumeOnUndo() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val mockEngine = object : DataFlowEngine(scope) {
            val scheduled = mutableListOf<ScheduledEvent>()
            override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
                return ScheduledEvent(action).also { scheduled.add(it) }
            }
        }
        try {
            MailboxManager.clear()
            val graphState = GraphState().also { it.engine = mockEngine }

            // 1. Mailbox Send/Receive pause/resume
            val sendMod = SendModule().apply { name = "busA" }
            val recvMod = ReceiveModule().apply { name = "busA" }
            val received = mutableListOf<Double>()
            recvMod.outJack.connect(object : InputJack("spy", recvMod) {
                override fun receive(msg: Message) {
                    if (msg is Message.FloatValue) received.add(msg.value)
                }
            })
            graphState.addModule(recvMod, Offset.Zero)
            assertEquals(1, MailboxManager.getMailbox("busA")?.receivers?.size)

            val delRecv = DeleteModulesCommand(graphState, listOf(recvMod), mapOf(recvMod to Offset.Zero), emptyList())
            delRecv.execute()
            assertTrue(
                MailboxManager.getMailbox("busA")?.receivers.isNullOrEmpty(),
                "Detached ReceiveModule must unregister from MailboxManager"
            )

            sendMod.inJack.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
            assertTrue(received.isEmpty(), "Detached ReceiveModule must not receive mailbox messages")

            delRecv.undo()
            sendMod.inJack.receive(Message.FloatValue(ScoreTime.Zero, 2.0))
            assertEquals(listOf(2.0), received, "Restored ReceiveModule must resume receiving mailbox messages")
            sendMod.teardown()

            // 2. ClockModule stops ticking while detached
            val clock = ClockModule()
            val ticks = mutableListOf<Double>()
            clock.countOut.connect(object : InputJack("tickSpy", clock) {
                override fun receive(msg: Message) {
                    if (msg is Message.FloatValue) ticks.add(msg.value)
                }
            })
            graphState.addModule(clock, Offset(50f, 0f))
            clock.start.receive(Message.FloatValue(ScoreClock.now(), 1.0))
            assertEquals(1, mockEngine.scheduled.size)

            val delClock = DeleteModulesCommand(graphState, listOf(clock), mapOf(clock to Offset(50f, 0f)), emptyList())
            delClock.execute()
            assertTrue(mockEngine.scheduled[0].isCancelled, "Detached ClockModule must cancel pending tick")
            mockEngine.scheduled[0].fire()
            assertTrue(ticks.isEmpty(), "Detached ClockModule must emit no ticks if a scheduled callback runs")

            // 3. KSyn units (ScopeModule + LineOut) detach and reattach cleanly
            val scopeMod = ScopeModule()
            val lineOutMod = UnitGeneratorModule("lineOut", LineOut()).also {
                SynthKSyn.synth.add(it.unit)
                if (it.unit.isStartRequired) it.unit.start()
            }
            graphState.addModule(scopeMod, Offset(100f, 0f))
            graphState.addModule(lineOutMod, Offset(200f, 0f))

            val delAudio = DeleteModulesCommand(
                graphState,
                listOf(scopeMod, lineOutMod),
                mapOf(scopeMod to Offset(100f, 0f), lineOutMod to Offset(200f, 0f)),
                emptyList()
            )
            delAudio.execute()
            assertFalse(scopeMod in graphState.modules)
            assertFalse(lineOutMod in graphState.modules)

            delAudio.undo()
            assertTrue(scopeMod in graphState.modules)
            assertTrue(lineOutMod in graphState.modules)

            delAudio.execute()
            delAudio.discard()
        } finally {
            MailboxManager.clear()
            scope.cancel()
        }
    }
}
