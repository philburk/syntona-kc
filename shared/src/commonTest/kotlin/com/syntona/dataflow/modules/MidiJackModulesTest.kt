package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.editor.GraphSerializer
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AudioOutputJack
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.OutputJack
import com.syntona.dataflow.model.UniversalInputJack
import com.syntona.dataflow.model.UniversalOutputJack
import com.syntona.dataflow.model.VoiceInputJack
import com.syntona.dataflow.model.VoiceOutputJack
import com.syntona.dataflow.registry.ModuleRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MidiJackModulesTest {

    private class VoiceSinkModule : Module("voiceSink") {
        val input = addVoiceInput("in")
        val received = mutableListOf<Message.VoiceMessage>()

        override fun onMessageReceived(jack: InputJack, msg: Message) {
            if (jack === input && msg is Message.VoiceMessage) {
                received.add(msg)
            }
            super.onMessageReceived(jack, msg)
        }

        override fun execute(triggerMessage: Message) {}
    }

    private class VoiceSourceModule : Module("voiceSource") {
        val output = addVoiceOutput("out")
        override fun execute(triggerMessage: Message) {}
    }

    @Test
    fun testModuleCreationAndPorts() {
        val inMod = MidiJackInModule()
        assertEquals("midiJackIn", inMod.type)
        assertEquals("midiJackIn", inMod.name)
        assertEquals(0, inMod.inputs.size)
        assertEquals(1, inMod.outputs.size)
        assertIs<VoiceOutputJack>(inMod.output)
        assertEquals("out", inMod.output.name)

        val outMod = MidiJackOutModule()
        assertEquals("midiJackOut", outMod.type)
        assertEquals("midiJackOut", outMod.name)
        assertEquals(1, outMod.inputs.size)
        assertEquals(0, outMod.outputs.size)
        assertIs<VoiceInputJack>(outMod.input)
        assertEquals("in", outMod.input.name)
    }

    @Test
    fun testDefaultAutoNamingAndCollisionAvoidance() {
        val patch = PatchModule()
        val in1 = MidiJackInModule()
        val in2 = MidiJackInModule()
        val out1 = MidiJackOutModule()
        val out2 = MidiJackOutModule()

        patch.graphState.addModule(in1, Offset.Zero)
        patch.graphState.addModule(in2, Offset.Zero)
        patch.graphState.addModule(out1, Offset.Zero)
        patch.graphState.addModule(out2, Offset.Zero)

        assertEquals("midiIn1", in1.name)
        assertEquals("midiIn2", in2.name)
        assertEquals("midiOut1", out1.name)
        assertEquals("midiOut2", out2.name)

        assertEquals(2, patch.inputs.size)
        assertIs<VoiceInputJack>(patch.inputs[0])
        assertIs<VoiceInputJack>(patch.inputs[1])
        assertEquals("midiIn1", patch.inputs[0].name)
        assertEquals("midiIn2", patch.inputs[1].name)

        assertEquals(2, patch.outputs.size)
        assertIs<VoiceOutputJack>(patch.outputs[0])
        assertIs<VoiceOutputJack>(patch.outputs[1])
        assertEquals("midiOut1", patch.outputs[0].name)
        assertEquals("midiOut2", patch.outputs[1].name)

        // Removing the first and adding another must not collide with midiIn2 / midiOut2
        patch.graphState.removeModulesDirectly(listOf(in1, out1))
        val in3 = MidiJackInModule()
        val out3 = MidiJackOutModule()
        patch.graphState.addModule(in3, Offset.Zero)
        patch.graphState.addModule(out3, Offset.Zero)
        assertEquals("midiIn3", in3.name)
        assertEquals("midiOut3", out3.name)
    }

    @Test
    fun testRenamingPropagatesToPatchJacks() {
        val patch = PatchModule()
        val inMod = MidiJackInModule()
        val outMod = MidiJackOutModule()
        patch.graphState.addModule(inMod, Offset.Zero)
        patch.graphState.addModule(outMod, Offset.Zero)

        inMod.name = "notesIn"
        outMod.name = "notesOut"

        assertEquals("notesIn", inMod.name)
        assertEquals("notesIn", inMod.patchJack?.name)
        assertEquals("notesIn", patch.inputs.single().name)

        assertEquals("notesOut", outMod.name)
        assertEquals("notesOut", outMod.patchJack?.name)
        assertEquals("notesOut", patch.outputs.single().name)
    }

    @Test
    fun testForwardingAllVoiceMessageOpcodesAndIgnoringNonVoice() {
        val rootGraph = GraphState()
        val source = VoiceSourceModule()
        val patch = PatchModule("midiProcessor")
        val sink = VoiceSinkModule()

        rootGraph.addModule(source, Offset.Zero)
        rootGraph.addModule(patch, Offset.Zero)
        rootGraph.addModule(sink, Offset.Zero)

        val midiIn = MidiJackInModule()
        val midiOut = MidiJackOutModule()
        val unpack = UnpackNoteOnModule()
        val pack = PackNoteModule()
        patch.graphState.addModule(midiIn, Offset.Zero)
        patch.graphState.addModule(midiOut, Offset.Zero)
        patch.graphState.addModule(unpack, Offset.Zero)
        patch.graphState.addModule(pack, Offset.Zero)

        // Route in -> midiIn -> midiOut -> out, plus inspect note-on inside patch
        patch.graphState.connect(midiIn.output, midiOut.input)
        patch.graphState.connect(midiIn.output, unpack.input)

        val patchIn = midiIn.patchJack!!
        val patchOut = midiOut.patchJack!!
        rootGraph.connect(source.output, patchIn)
        rootGraph.connect(patchOut, sink.input)

        val messages = listOf(
            Message.VoiceMessage(ScoreTime.Zero, Message.VoiceOpcode.NOTE_ON, tag = 60, value = 60.0, extra = 0.8),
            Message.VoiceMessage(ScoreTime.fromSeconds(0.1), Message.VoiceOpcode.NOTE_OFF, tag = 60, value = 60.0, extra = 0.0),
            Message.VoiceMessage(ScoreTime.fromSeconds(0.2), Message.VoiceOpcode.NOTE, tag = 64, value = 64.0, extra = 0.5, duration = 0.25),
            Message.VoiceMessage(ScoreTime.fromSeconds(0.3), Message.VoiceOpcode.CONTROL_CHANGE, tag = -1, value = 0.75, extra = 74.0),
            Message.VoiceMessage(ScoreTime.fromSeconds(0.4), Message.VoiceOpcode.PITCH_BEND, tag = -1, value = 1.5, extra = 0.0),
            Message.VoiceMessage(ScoreTime.fromSeconds(0.5), Message.VoiceOpcode.PRESSURE, tag = 60, value = 0.4, extra = 0.0),
            Message.VoiceMessage(ScoreTime.fromSeconds(0.6), Message.VoiceOpcode.PROGRAM_CHANGE, tag = -1, value = 12.0, extra = 0.0)
        )
        messages.forEach { source.output.send(it) }

        assertEquals(messages, sink.received)
        assertEquals(64.0, unpack.pitch.getValue())
        assertEquals(0.5, unpack.amplitude.getValue())

        // Also test generating a VoiceMessage inside the patch (PackNote -> MidiJackOut)
        sink.received.clear()
        patch.graphState.connect(pack.output, midiOut.input)
        pack.pitchIn.setValue(67.0)
        assertEquals(1, sink.received.size)
        assertEquals(Message.VoiceOpcode.NOTE, sink.received.single().opcode)
        assertEquals(67.0, sink.received.single().value)

        // Non-VoiceMessages should be ignored by both MidiJackInModule and MidiJackOutModule
        sink.received.clear()
        patchIn.receive(Message.FloatValue(ScoreTime.Zero, 42.0))
        midiOut.input.receive(Message.FloatValue(ScoreTime.Zero, 42.0))
        assertTrue(sink.received.isEmpty())
    }

    @Test
    fun testCanConnectRulesForPatchMidiJacks() {
        val graph = GraphState()
        val patch = PatchModule()
        val midiIn = MidiJackInModule()
        val midiOut = MidiJackOutModule()
        patch.graphState.addModule(midiIn, Offset.Zero)
        patch.graphState.addModule(midiOut, Offset.Zero)
        graph.addModule(patch, Offset.Zero)

        val patchVoiceIn = midiIn.patchJack!!
        val patchVoiceOut = midiOut.patchJack!!

        val voiceSource = VoiceSourceModule()
        val voiceSink = VoiceSinkModule()
        val knob = KnobModule()
        val add = AddModule()
        val audioIn = AudioInputModule()
        val audioOut = AudioOutputModule()
        val printMod = PrintModule()
        val order4 = Order4Module()

        // UniversalOutputJack from order4 / UniversalInputJack from print
        val universalOut = order4.outputs.first()
        val universalIn = printMod.input
        assertIs<UniversalOutputJack>(universalOut)
        assertIs<UniversalInputJack>(universalIn)

        assertTrue(graph.canConnect(voiceSource.output, patchVoiceIn))
        assertTrue(graph.canConnect(universalOut, patchVoiceIn))
        assertFalse(graph.canConnect(knob.outputs.first(), patchVoiceIn))
        assertFalse(graph.canConnect(audioIn.output, patchVoiceIn))

        assertTrue(graph.canConnect(patchVoiceOut, voiceSink.input))
        assertTrue(graph.canConnect(patchVoiceOut, universalIn))
        assertFalse(graph.canConnect(patchVoiceOut, add.inputA))
        assertFalse(graph.canConnect(patchVoiceOut, audioOut.input))

        audioIn.teardown()
        audioOut.teardown()
    }

    @Test
    fun testNestedPatchesForwardVoiceMessages() {
        val root = GraphState()
        val outer = PatchModule("outer")
        val inner = PatchModule("inner")
        val source = VoiceSourceModule()
        val sink = VoiceSinkModule()

        root.addModule(source, Offset.Zero)
        root.addModule(outer, Offset.Zero)
        root.addModule(sink, Offset.Zero)

        val outerIn = MidiJackInModule()
        val outerOut = MidiJackOutModule()
        outer.graphState.addModule(outerIn, Offset.Zero)
        outer.graphState.addModule(inner, Offset.Zero)
        outer.graphState.addModule(outerOut, Offset.Zero)

        val innerIn = MidiJackInModule()
        val innerOut = MidiJackOutModule()
        inner.graphState.addModule(innerIn, Offset.Zero)
        inner.graphState.addModule(innerOut, Offset.Zero)

        inner.graphState.connect(innerIn.output, innerOut.input)
        outer.graphState.connect(outerIn.output, innerIn.patchJack!!)
        outer.graphState.connect(innerOut.patchJack!!, outerOut.input)
        root.connect(source.output, outerIn.patchJack!!)
        root.connect(outerOut.patchJack!!, sink.input)

        val msg = Message.VoiceMessage(ScoreTime.Zero, Message.VoiceOpcode.NOTE_ON, tag = 72, value = 72.0, extra = 0.9)
        source.output.send(msg)
        assertEquals(listOf(msg), sink.received)
    }

    @Test
    fun testRemovingModulesCleansUpPatchJacksAndParentConnections() {
        val rootPatch = PatchModule("root")
        val root = rootPatch.graphState
        val source = VoiceSourceModule()
        val patch = PatchModule()
        val sink = VoiceSinkModule()

        root.addModule(source, Offset.Zero)
        root.addModule(patch, Offset.Zero)
        root.addModule(sink, Offset.Zero)

        val inMod = MidiJackInModule()
        val outMod = MidiJackOutModule()
        patch.graphState.addModule(inMod, Offset.Zero)
        patch.graphState.addModule(outMod, Offset.Zero)

        root.connect(source.output, inMod.patchJack!!)
        root.connect(outMod.patchJack!!, sink.input)
        assertEquals(2, root.connections.size)
        assertEquals(1, patch.inputs.size)
        assertEquals(1, patch.outputs.size)

        patch.graphState.removeModulesDirectly(listOf(inMod, outMod))

        assertEquals(0, patch.inputs.size)
        assertEquals(0, patch.outputs.size)
        assertEquals(0, root.connections.size)
        assertNull(inMod.patchJack)
        assertNull(outMod.patchJack)
    }

    @Test
    fun testSerializationRoundTripAndPreservedLegacyNames() {
        val root = GraphState()
        val source = VoiceSourceModule()
        val patch = PatchModule("midiFx")
        val sink = VoiceSinkModule()

        root.addModule(source, Offset.Zero)
        root.addModule(patch, Offset.Zero)
        root.addModule(sink, Offset.Zero)

        val inMod = MidiJackInModule()
        val outMod = MidiJackOutModule()
        patch.graphState.addModule(inMod, Offset(20f, 20f))
        patch.graphState.addModule(outMod, Offset(200f, 20f))
        // "gate" is a legacy module name ("pass"); patch port modules must preserve user names verbatim
        inMod.name = "gate"
        outMod.name = "generated"
        patch.graphState.connect(inMod.output, outMod.input)

        root.connect(source.output, inMod.patchJack!!)
        root.connect(outMod.patchJack!!, sink.input)

        val json = GraphSerializer.serialize(root, root.modules)
        assertTrue(json.contains("music.midi.midiJackIn"))
        assertTrue(json.contains("music.midi.midiJackOut"))

        val reloaded = GraphState()
        GraphSerializer.deserialize(reloaded, json)
        val loadedPatch = reloaded.modules.filterIsInstance<PatchModule>().single()
        assertEquals(1, loadedPatch.inputs.size)
        assertEquals(1, loadedPatch.outputs.size)
        assertIs<VoiceInputJack>(loadedPatch.inputs.single())
        assertIs<VoiceOutputJack>(loadedPatch.outputs.single())
        assertEquals("gate", loadedPatch.inputs.single().name)
        assertEquals("generated", loadedPatch.outputs.single().name)

        val loadedIn = loadedPatch.graphState.modules.filterIsInstance<MidiJackInModule>().single()
        val loadedOut = loadedPatch.graphState.modules.filterIsInstance<MidiJackOutModule>().single()
        assertEquals("gate", loadedIn.name)
        assertEquals("generated", loadedOut.name)

        val received = mutableListOf<Message.VoiceMessage>()
        val probe = object : InputJack("probe", loadedPatch) {
            override fun receive(msg: Message) {
                if (msg is Message.VoiceMessage) received.add(msg)
            }
        }
        loadedPatch.outputs.single().connect(probe)

        val testMsg = Message.VoiceMessage(ScoreTime.Zero, Message.VoiceOpcode.NOTE_ON, tag = 60, value = 60.0, extra = 0.5)
        loadedPatch.inputs.single().receive(testMsg)
        assertEquals(listOf(testMsg), received)
    }

    @Test
    fun testTimelinePatchTrackMirrorsMidiJackOutModule() {
        val timeline = TimelineModule()
        val track = timeline.addTrack(TrackType.PATCH) as PatchTrack
        track.addSection(0.0, 10.0)

        val midiOut = MidiJackOutModule()
        track.patch.graphState.addModule(midiOut, Offset(100f, 100f))

        assertEquals(1, track.outputJacks.size)
        val mirrored = track.outputJacks.single()
        assertIs<VoiceOutputJack>(mirrored)
        assertEquals("out1", mirrored.name)
        assertTrue(timeline.outputs.contains(mirrored))

        val received = mutableListOf<Message.VoiceMessage>()
        val sink = VoiceSinkModule()
        mirrored.connect(sink.input)

        // Audible by default -> forwards VoiceMessage
        val msg1 = Message.VoiceMessage(ScoreTime.Zero, Message.VoiceOpcode.NOTE_ON, tag = 60, value = 60.0, extra = 0.6)
        midiOut.input.receive(msg1)
        assertEquals(listOf(msg1), sink.received)

        // Muted -> suppresses output on timeline jack
        track.isMuted = true
        val msg2 = Message.VoiceMessage(ScoreTime.Zero, Message.VoiceOpcode.NOTE_OFF, tag = 60, value = 60.0, extra = 0.0)
        midiOut.input.receive(msg2)
        assertEquals(listOf(msg1), sink.received)

        // Renaming MidiJackOutModule updates mirrored jack name
        midiOut.name = "melody"
        assertEquals("out1_melody", mirrored.name)

        // Removing MidiJackOutModule removes mirrored jack
        track.patch.graphState.removeModulesDirectly(listOf(midiOut))
        assertTrue(track.outputJacks.isEmpty())
        assertFalse(timeline.outputs.contains(mirrored))
    }

    @Test
    fun testPolyPatchModuleWithMidiJackInModule() {
        val polyPatch = PolyPatchModule()
        polyPatch.initializeVoices(4)

        val midiIn = MidiJackInModule()
        midiIn.name = "auxMidi"
        polyPatch.graphState.addModule(midiIn, Offset.Zero)

        val patchJack = polyPatch.inputs.find { it.name == "auxMidi" }
        assertNotNull(patchJack)
        assertIs<VoiceInputJack>(patchJack)

        val voiceReceivedCounts = IntArray(4)
        polyPatch.voices.forEachIndexed { idx, voice ->
            val voiceMidiIn = voice.templateToVoiceMap[midiIn] as? MidiJackInModule
            assertNotNull(voiceMidiIn)
            voiceMidiIn.output.connect(object : InputJack("test", voiceMidiIn) {
                override fun receive(msg: Message) {
                    if (msg is Message.VoiceMessage) voiceReceivedCounts[idx]++
                }
            })
        }

        val templateReceived = mutableListOf<Message.VoiceMessage>()
        midiIn.output.connect(object : InputJack("templateTest", midiIn) {
            override fun receive(msg: Message) {
                if (msg is Message.VoiceMessage) templateReceived.add(msg)
            }
        })

        val msg = Message.VoiceMessage(ScoreTime.Zero, Message.VoiceOpcode.CONTROL_CHANGE, tag = -1, value = 0.5, extra = 1.0)
        patchJack.receive(msg)

        assertEquals(listOf(msg), templateReceived)
        assertTrue(voiceReceivedCounts.all { it == 1 })
    }

    @Test
    fun testRegisteredInModuleRegistry() {
        assertEquals("music.midi.midiJackIn", ModuleRegistry.getBundlePath("midiJackIn"))
        assertEquals("music.midi.midiJackOut", ModuleRegistry.getBundlePath("midiJackOut"))

        val inCreator = ModuleRegistry.findCreator("midiJackIn")
        assertNotNull(inCreator)
        assertIs<MidiJackInModule>(inCreator())

        val outCreator = ModuleRegistry.findCreator("midiJackOut")
        assertNotNull(outCreator)
        assertIs<MidiJackOutModule>(outCreator())

        assertNotNull(ModuleRegistry.findCreator("music.midi.midiJackIn"))
        assertNotNull(ModuleRegistry.findCreator("music.midi.midiJackOut"))
        assertNotNull(ModuleRegistry.moduleDescriptions["midiJackIn"])
        assertNotNull(ModuleRegistry.moduleDescriptions["midiJackOut"])
    }
}
