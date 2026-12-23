package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.softsynth.ksyn.engine.SynthesisEngine
import com.softsynth.ksyn.unitgen.EnvelopeDAHDSR
import com.softsynth.ksyn.unitgen.LineOut
import com.softsynth.ksyn.unitgen.SineOscillator
import com.softsynth.ksyn.voices.Articulation
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.editor.CopyPasteService
import com.syntona.dataflow.editor.DeleteModulesCommand
import com.syntona.dataflow.editor.EditActions
import com.syntona.dataflow.editor.GraphSerializer
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.editor.MdiState
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.registry.InstrumentRegistry
import com.syntona.dataflow.registry.ModuleRegistry
import com.syntona.export.JSynSourceExporter
import com.syntona.export.KSynSourceExporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MonoPatchModuleTest {

    private val synth get() = SynthKSyn.synth as SynthesisEngine

    @BeforeTest
    fun setUp() {
        if (!synth.isRunning) synth.start()
    }

    @AfterTest
    fun tearDown() {
        CopyPasteService.clear()
        if (synth.isRunning) synth.stop()
    }

    /** Keeps the scheduled events so a test can decide when they happen. */
    private class ManualEngine(scope: CoroutineScope) : DataFlowEngine(scope) {
        val scheduled = mutableListOf<Pair<ScoreTime, ScheduledEvent>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent =
            ScheduledEvent(action).also { scheduled.add(time to it) }
    }

    /** Runs all of [action] before anything that it posts, like events that happen at the same time. */
    private fun TestScope.runOnEngine(engine: DataFlowEngine, action: () -> Unit) {
        engine.post(object : SyntonaCommand {
            override fun execute() = action()
            override fun undo() {}
        })
        runCurrent()
    }

    private fun MonoPatchModule.inputNamed(name: String): InputModule =
        graphState.modules.filterIsInstance<InputModule>().first { it.name == name }

    /** Writes down what the built-in inputs send, for example "pitch 60". */
    private fun MonoPatchModule.recordInputs(vararg names: String): MutableList<String> {
        val log = mutableListOf<String>()
        for (inputName in names) {
            val recorder = object : Module("recorder") {
                val input = addInput("in", isKickable = true)
                override fun execute(triggerMessage: Message) {
                    if (triggerMessage is Message.FloatValue) log.add("$inputName ${triggerMessage.value.toInt()}")
                }
            }
            inputNamed(inputName).output.connect(recorder.input)
        }
        return log
    }

    private fun MutableList<String>.take(): List<String> = toList().also { clear() }

    private fun MonoPatchModule.send(
        opcode: Message.VoiceOpcode,
        tag: Int,
        value: Double = tag.toDouble(),
        extra: Double = 1.0,
        duration: Double = 0.0,
        articulation: Articulation = Articulation.NORMAL,
        time: ScoreTime = ScoreTime.Zero,
    ) = voiceInputJack.receive(Message.VoiceMessage(time, opcode, tag, value, extra, duration, articulation))

    private fun MonoPatchModule.on(tag: Int, articulation: Articulation = Articulation.NORMAL) =
        send(Message.VoiceOpcode.NOTE_ON, tag, articulation = articulation)

    private fun MonoPatchModule.off(tag: Int) = send(Message.VoiceOpcode.NOTE_OFF, tag)

    @Test
    fun testRegistered() {
        assertNotNull(ModuleRegistry.moduleDescriptions["monoPatch"])
        val mono = assertIs<MonoPatchModule>(assertNotNull(ModuleRegistry.findCreator("core.monoPatch"))())
        try {
            assertEquals(listOf("input"), mono.inputs.map { it.name }, "Built-in inputs should not have jacks")
            assertEquals(listOf("output"), mono.outputs.map { it.name })
            assertFalse(mono.isAllowedInPolyPatch)
            assertFalse(mono.canDeleteChildModule(mono.inputNamed("pitch")))
            val output = mono.graphState.modules.first { it is AudioOutputModule }
            assertTrue(mono.canDeleteChildModule(output), "output can be replaced")
        } finally {
            mono.teardown()
        }
    }

    @Test
    fun testReturnsToHeldNoteWithoutTrigger() {
        val mono = MonoPatchModule()
        val log = mono.recordInputs("amplitude", "pitch", "on", "off")
        try {
            mono.on(60)
            assertEquals(listOf("amplitude 1", "pitch 60", "on 1"), log.take())
            mono.on(62)
            assertEquals(listOf("amplitude 1", "pitch 62", "on 1"), log.take())
            mono.off(62)
            assertEquals(listOf("amplitude 1", "pitch 60"), log.take(), "Should slur back")
            mono.on(64, Articulation.LEGATO)
            assertEquals(listOf("amplitude 1", "pitch 64"), log.take(), "Overlapping LEGATO should slur")
            mono.off(60)
            assertEquals(emptyList(), log.take(), "Releasing a silent note should do nothing")
            mono.off(64)
            assertEquals(listOf("off 0"), log.take())
            mono.on(65, Articulation.LEGATO)
            assertEquals(listOf("amplitude 1", "pitch 65", "on 1"), log.take(), "Nothing to slur from")
        } finally {
            mono.teardown()
        }
    }

    @Test
    fun testChordReleasedAtOnceSendsOneOff() = runTest {
        val engine = ManualEngine(backgroundScope)
        val mono = MonoPatchModule()
        mono.setEngine(engine)
        val log = mono.recordInputs("pitch", "on", "off")
        try {
            runOnEngine(engine) { for (tag in listOf(60, 64, 67)) mono.on(tag) }
            log.clear()
            runOnEngine(engine) { for (tag in listOf(67, 64, 60)) mono.off(tag) }
            assertEquals(listOf("off 0"), log.take())

            // A note that starts just as the last one ends is a new note.
            runOnEngine(engine) { mono.on(60) }
            log.clear()
            runOnEngine(engine) {
                mono.off(60)
                mono.on(62)
            }
            assertEquals(listOf("off 0", "pitch 62", "on 1"), log.take())
        } finally {
            mono.teardown()
        }
    }

    @Test
    fun testNotesWithDurations() = runTest {
        val engine = ManualEngine(backgroundScope)
        val mono = MonoPatchModule()
        mono.setEngine(engine)
        val log = mono.recordInputs("pitch", "on", "off")
        try {
            val start = ScoreTime.fromSeconds(2.0)
            runOnEngine(engine) {
                mono.send(Message.VoiceOpcode.NOTE, 60, duration = 1.0, time = start)
                mono.send(Message.VoiceOpcode.NOTE, 62, duration = 0.5, time = start)
            }
            assertEquals(listOf("pitch 60", "on 1", "pitch 62", "on 1"), log.take())
            assertEquals(listOf(3.0, 2.5), engine.scheduled.map { it.first.seconds })
            runOnEngine(engine) { engine.scheduled[1].second.fire() }
            assertEquals(listOf("pitch 60"), log.take())
            runOnEngine(engine) { engine.scheduled[0].second.fire() }
            assertEquals(listOf("off 0"), log.take())

            // Playing the same note again cancels the old release.
            runOnEngine(engine) {
                mono.send(Message.VoiceOpcode.NOTE, 60, duration = 1.0, time = start)
                mono.on(60)
            }
            assertTrue(engine.scheduled.last().second.isCancelled)
        } finally {
            mono.teardown()
        }
    }

    @Test
    fun testControlsFollowTheSoundingNote() {
        val mono = MonoPatchModule()
        val log = mono.recordInputs("pressure", "pitch")
        try {
            mono.on(60)
            mono.on(62)
            log.clear()
            mono.send(Message.VoiceOpcode.PRESSURE, tag = 60, value = 3.0)
            mono.send(Message.VoiceOpcode.PITCH_BEND, tag = 60, value = 1.0)
            assertEquals(emptyList(), log.take(), "Note 60 is not sounding")
            mono.send(Message.VoiceOpcode.PRESSURE, tag = 62, value = 4.0)
            mono.send(Message.VoiceOpcode.PITCH_BEND, tag = 62, value = 1.0)
            assertEquals(listOf("pressure 4", "pitch 63"), log.take())
            mono.off(62)
            assertEquals(listOf("pitch 60"), log.take(), "The bend belonged to the other note")
            mono.send(Message.VoiceOpcode.PITCH_BEND, tag = -1, value = 2.0)
            mono.on(64)
            assertEquals(listOf("pitch 62", "pitch 66"), log.take(), "A bend for all notes should continue")
        } finally {
            mono.teardown()
        }
    }

    /** A sine wave with an envelope that is played by the "on" and "off" inputs. */
    private fun MonoPatchModule.buildInstrument(): EnvelopeDAHDSR {
        val sine = UnitGeneratorModule("sineOsc", SineOscillator())
        val envelopeUnit = EnvelopeDAHDSR()
        val envelope = UnitGeneratorModule("envDAHDSR", envelopeUnit)
        graphState.addModule(sine, Offset.Zero)
        graphState.addModule(envelope, Offset.Zero)
        val output = graphState.modules.first { it is AudioOutputModule }
        graphState.connect(sine.outputs.first { it.name == "out" }, envelope.inputs.first { it.name == "amplitude" })
        graphState.connect(envelope.outputs.first { it.name == "out" }, output.inputs.first { it.name == "in" })
        graphState.connect(inputNamed("on").output, envelope.inputs.first { it.name == "on" })
        graphState.connect(inputNamed("off").output, envelope.inputs.first { it.name == "off" })
        return envelopeUnit
    }

    private suspend fun MonoPatchModule.peak(): Float {
        val port = graphState.modules.filterIsInstance<AudioOutputModule>().first().passThrough.output
        var peak = 0.0f
        repeat(400) {
            synth.generateNextBuffer()
            peak = maxOf(peak, port.getValues().maxOf { abs(it) })
        }
        return peak
    }

    @Test
    fun testSoundsWhileAnyNoteIsHeldEvenAfterUndoDelete() = runTest {
        val root = GraphState()
        try {
            val mono = MonoPatchModule()
            val lineOut = UnitGeneratorModule("lineOut", LineOut())
            root.addModule(mono, Offset.Zero)
            root.addModule(lineOut, Offset.Zero)
            val envelope = mono.buildInstrument()
            envelope.release.set(0.01)
            root.connect(mono.outputs.single(), lineOut.inputs.first { it.name == "in0" })

            assertTrue(mono.peak() < 0.001f, "Should start silent")
            mono.on(60)
            mono.on(62)
            assertTrue(mono.peak() > 0.1f)
            mono.off(62)
            mono.peak()
            assertTrue(mono.peak() > 0.1f, "Should sound while the first note is held")
            mono.off(60)
            mono.peak()
            assertTrue(mono.peak() < 0.001f, "Should stop when nothing is held")

            // Deleting the patch forgets the held note.
            mono.on(60)
            val connections = root.connections.toList()
            val delete = DeleteModulesCommand(root, listOf(mono), mapOf(mono to Offset.Zero), connections)
            delete.execute()
            delete.undo()
            assertTrue(root.modules.contains(mono))
            mono.on(64)
            assertTrue(mono.peak() > 0.1f, "Should sound after undo")
            mono.off(64)
            mono.peak()
            assertTrue(mono.peak() < 0.001f, "Should not return to a note from before the delete")
        } finally {
            root.clearAllModules()
        }
    }

    private fun assertIsCopyOfInstrument(mono: MonoPatchModule) {
        assertEquals(listOf("input", "breath"), mono.inputs.map { it.name })
        assertEquals(listOf("output"), mono.outputs.map { it.name })
        for (name in listOf("on", "off", "pitch", "amplitude", "pressure", "duration")) {
            assertEquals(1, mono.graphState.modules.count { it.name == name }, name)
            assertTrue(mono.inputNamed(name).isIntrinsic, name)
        }
        assertEquals(4, mono.graphState.connections.size)
    }

    private fun MonoPatchModule.addBreathInput() {
        graphState.addModule(InputModule().apply { name = "breath" }, Offset.Zero)
    }

    @Test
    fun testSaveLoadCopyAndPaste() {
        val root = GraphState()
        val loadedRoot = GraphState()
        try {
            val mono = MonoPatchModule("flute")
            root.addModule(mono, Offset.Zero)
            mono.buildInstrument()
            mono.addBreathInput()

            val json = GraphSerializer.serialize(root, root.modules.toList())
            GraphSerializer.deserialize(loadedRoot, json)
            val loaded = assertIs<MonoPatchModule>(loadedRoot.modules.single())
            assertEquals("flute", loaded.name)
            assertIsCopyOfInstrument(loaded)

            val mdi = MdiState().apply { activeGraphState = root }
            root.selectModule(mono)
            EditActions.copy(mdi)
            EditActions.paste(mdi)
            assertEquals(2, root.modules.size)
            assertIsCopyOfInstrument(assertIs<MonoPatchModule>(root.modules.last()))
        } finally {
            root.clearAllModules()
            loadedRoot.clearAllModules()
        }
    }

    @Test
    fun testLoadFromItsOwnFile() {
        val original = MonoPatchModule("flute")
        original.buildInstrument()
        original.addBreathInput()
        val json = GraphSerializer.serializePatch(original)
        original.teardown()
        assertTrue(json.contains("core.monoPatch"), json.take(200))

        val loaded = InstrumentRegistry.createInstrumentPatch("flute", json)
        try {
            assertIsCopyOfInstrument(assertIs<MonoPatchModule>(loaded))
        } finally {
            loaded.teardown()
        }
    }

    @Test
    fun testStereoOutputReplacesMonoOutput() {
        val root = GraphState()
        val loadedRoot = GraphState()
        try {
            val mono = MonoPatchModule()
            root.addModule(mono, Offset.Zero)
            mono.graphState.removeModulesDirectly(mono.graphState.modules.filter { it is AudioOutputModule })
            mono.graphState.addModule(AudioOutput2Module(), Offset.Zero)
            assertEquals(listOf("out0", "out1"), mono.outputs.map { it.name })

            GraphSerializer.deserialize(loadedRoot, GraphSerializer.serialize(root, root.modules.toList()))
            val loaded = assertIs<MonoPatchModule>(loadedRoot.modules.single())
            assertEquals(listOf("out0", "out1"), loaded.outputs.map { it.name }, "Should not add the mono output again")
        } finally {
            root.clearAllModules()
            loadedRoot.clearAllModules()
        }
    }

    @Test
    fun testExportSource() {
        val mono = MonoPatchModule("flute")
        try {
            mono.buildInstrument()
            val kotlinCode = KSynSourceExporter.export(mono, "FluteVoice")
            assertTrue(kotlinCode.contains("class FluteVoice : Circuit(), PitchedVoice {"), kotlinCode)
            assertTrue(kotlinCode.contains("return MonophonicInstrument(synth, createPitchedVoice())"), kotlinCode)
            val slur = kotlinCode.indexOf("if (isSlurred) return")
            val trigger = kotlinCode.indexOf(".on(timeStamp)")
            val setPitch = kotlinCode.indexOf("this.pitch.set(pitch, timeStamp)")
            assertTrue(setPitch in 0..slur && slur < trigger, "A slur should set the pitch and skip the trigger\n$kotlinCode")

            val javaCode = JSynSourceExporter.export(mono, "FluteVoice")
            assertTrue(javaCode.contains("extends Circuit implements UnitVoice"), javaCode)
            assertTrue(javaCode.contains("This was a monoPatch"), javaCode)

            val poly = PolyPatchModule("flute")
            assertFalse(KSynSourceExporter.export(poly, "FluteVoice").contains("Monophonic"))
            poly.teardown()
        } finally {
            mono.teardown()
        }
    }
}
