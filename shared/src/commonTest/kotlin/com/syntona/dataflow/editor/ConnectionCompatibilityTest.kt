package com.syntona.dataflow.editor

import androidx.compose.ui.geometry.Offset
import com.softsynth.ksyn.unitgen.SineOscillator
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.modules.AddModule
import com.syntona.dataflow.modules.AddTimeModule
import com.syntona.dataflow.modules.Keyboard13Module
import com.syntona.dataflow.modules.MatchNoteOnModule
import com.syntona.dataflow.modules.OneShotModule
import com.syntona.dataflow.modules.PassModule
import com.syntona.dataflow.modules.PolyPatchModule
import com.syntona.dataflow.modules.PrintModule
import com.syntona.dataflow.modules.ReceiveModule
import com.syntona.dataflow.modules.SampleReaderModule
import com.syntona.dataflow.modules.SendModule
import com.syntona.dataflow.modules.SequenceModule
import com.syntona.dataflow.modules.ShowManyModule
import com.syntona.dataflow.modules.ShowModule
import com.syntona.dataflow.modules.UnitGeneratorModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectionCompatibilityTest {

    @Test
    fun testBlueEventCannotConnectToOrangeVoice() {
        val state = GraphState()
        val seq8 = SequenceModule(8)
        val polyPatch = PolyPatchModule("testPoly")
        val matchNote = MatchNoteOnModule()

        state.addModule(seq8, Offset.Zero)
        state.addModule(polyPatch, Offset.Zero)
        state.addModule(matchNote, Offset.Zero)

        // seq8.mainOutput is blue (OutputJack), polyPatch.input is orange (VoiceInputJack)
        assertFalse(state.canConnect(seq8.mainOutput, polyPatch.voiceInputJack))
        state.connect(seq8.mainOutput, polyPatch.voiceInputJack)
        assertTrue(state.connections.isEmpty())

        // seq8.mainOutput to matchNote.input
        assertFalse(state.canConnect(seq8.mainOutput, matchNote.input))
        state.connect(seq8.mainOutput, matchNote.input)
        assertTrue(state.connections.isEmpty())
    }

    @Test
    fun testOrangeVoiceCannotConnectToBlueEvent() {
        val state = GraphState()
        val keyboard = Keyboard13Module()
        val add = AddModule()

        state.addModule(keyboard, Offset.Zero)
        state.addModule(add, Offset.Zero)

        // keyboard.output is orange (VoiceOutputJack), add.inputA is blue (InputJack)
        assertFalse(state.canConnect(keyboard.output, add.inputA))
        state.connect(keyboard.output, add.inputA)
        assertTrue(state.connections.isEmpty())

        assertFalse(state.canConnect(keyboard.output, add.inputB))
        state.connect(keyboard.output, add.inputB)
        assertTrue(state.connections.isEmpty())
    }

    @Test
    fun testSameTypeConnectionsAllowed() {
        val state = GraphState()
        val seq8 = SequenceModule(8)
        val add = AddModule()
        val keyboard = Keyboard13Module()
        val polyPatch = PolyPatchModule("testPoly")

        state.addModule(seq8, Offset.Zero)
        state.addModule(add, Offset.Zero)
        state.addModule(keyboard, Offset.Zero)
        state.addModule(polyPatch, Offset.Zero)

        // Blue to blue
        assertTrue(state.canConnect(seq8.mainOutput, add.inputA))
        state.connect(seq8.mainOutput, add.inputA)
        assertTrue(state.connections.any { it.output === seq8.mainOutput && it.input === add.inputA })

        // Orange to orange
        assertTrue(state.canConnect(keyboard.output, polyPatch.voiceInputJack))
        state.connect(keyboard.output, polyPatch.voiceInputJack)
        assertTrue(state.connections.any { it.output === keyboard.output && it.input === polyPatch.voiceInputJack })
    }

    @Test
    fun testUniversalInputsAcceptBothBlueAndOrange() {
        val state = GraphState()
        val seq8 = SequenceModule(8)
        val keyboard = Keyboard13Module()
        val showMany = ShowManyModule()
        val addTime = AddTimeModule()
        val print = PrintModule()
        val show = ShowModule()
        val oneShot = OneShotModule()
        val pass = PassModule()

        state.addModule(seq8, Offset.Zero)
        state.addModule(keyboard, Offset.Zero)
        state.addModule(showMany, Offset.Zero)
        state.addModule(addTime, Offset.Zero)
        state.addModule(print, Offset.Zero)
        state.addModule(show, Offset.Zero)
        state.addModule(oneShot, Offset.Zero)
        state.addModule(pass, Offset.Zero)

        // Blue output to universal inputs
        assertTrue(state.canConnect(seq8.mainOutput, showMany.input))
        assertTrue(state.canConnect(seq8.mainOutput, addTime.input))
        assertTrue(state.canConnect(seq8.mainOutput, print.input))
        assertTrue(state.canConnect(seq8.mainOutput, show.input))
        assertTrue(state.canConnect(seq8.mainOutput, oneShot.kickInput))
        assertTrue(state.canConnect(seq8.mainOutput, pass.input))

        // Orange output to universal inputs
        assertTrue(state.canConnect(keyboard.output, showMany.input))
        assertTrue(state.canConnect(keyboard.output, addTime.input))
        assertTrue(state.canConnect(keyboard.output, print.input))
        assertTrue(state.canConnect(keyboard.output, show.input))
        assertTrue(state.canConnect(keyboard.output, oneShot.kickInput))
        assertTrue(state.canConnect(keyboard.output, pass.input))

        // Ensure connections can actually be created
        state.connect(seq8.mainOutput, showMany.input)
        assertTrue(state.connections.any { it.output === seq8.mainOutput && it.input === showMany.input })

        state.connect(keyboard.output, addTime.input)
        assertTrue(state.connections.any { it.output === keyboard.output && it.input === addTime.input })
    }

    @Test
    fun testUniversalOutputsCanConnectToBlueOrangeAndUniversal() {
        val state = GraphState()
        val addTime = AddTimeModule()
        val add = AddModule()
        val polyPatch = PolyPatchModule("testPoly")
        val showMany = ShowManyModule()

        state.addModule(addTime, Offset.Zero)
        state.addModule(add, Offset.Zero)
        state.addModule(polyPatch, Offset.Zero)
        state.addModule(showMany, Offset.Zero)

        // Universal output to blue event input
        assertTrue(state.canConnect(addTime.output, add.inputA))
        state.connect(addTime.output, add.inputA)
        assertTrue(state.connections.any { it.output === addTime.output && it.input === add.inputA })

        // Universal output to orange voice input
        assertTrue(state.canConnect(addTime.output, polyPatch.voiceInputJack))
        state.connect(addTime.output, polyPatch.voiceInputJack)
        assertTrue(state.connections.any { it.output === addTime.output && it.input === polyPatch.voiceInputJack })

        // Universal output to universal input
        assertTrue(state.canConnect(addTime.output, showMany.input))
        state.connect(addTime.output, showMany.input)
        assertTrue(state.connections.any { it.output === addTime.output && it.input === showMany.input })
    }

    @Test
    fun testUniversalOutputCanConnectToAudioInputAndSetConstantValue() {
        val state = GraphState()
        val send = SendModule().apply { name = "freqChannel" }
        val receive = ReceiveModule().apply { name = "freqChannel" }
        val addTime = AddTimeModule()
        val sineOsc = UnitGeneratorModule("sineOsc", SineOscillator())
        val sampleReader = SampleReaderModule()

        try {
            state.addModule(send, Offset.Zero)
            state.addModule(receive, Offset.Zero)
            state.addModule(addTime, Offset.Zero)
            state.addModule(sineOsc, Offset.Zero)
            state.addModule(sampleReader, Offset.Zero)

            val freqJack = sineOsc.inputs.first { it.name == "frequency" } as AudioInputJack
            val sineOut = sineOsc.outputs.first()

            // Universal outputs (receive, addTime) can connect to AudioInputJack
            assertTrue(state.canConnect(receive.outJack, freqJack))
            assertTrue(state.canConnect(addTime.output, freqJack))

            state.connect(receive.outJack, freqJack)
            assertTrue(state.connections.any { it.output === receive.outJack && it.input === freqJack })

            // Sending a FloatValue sets the constant value on the audio input port
            send.inJack.receive(Message.FloatValue(ScoreTime.Zero, 880.0))
            assertEquals(880.0, freqJack.getValue(), 1e-4)

            // Sending a VoiceMessage leaves the audio input's value unchanged without error
            send.inJack.receive(
                Message.VoiceMessage(
                    time = ScoreTime.Zero,
                    opcode = Message.VoiceOpcode.NOTE_ON,
                    tag = 60,
                    value = 60.0,
                    extra = 0.5
                )
            )
            assertEquals(880.0, freqJack.getValue(), 1e-4)

            // SequentialDataInputJack still rejects UniversalOutputJack, and UniversalInputJack still rejects AudioOutputJack
            assertFalse(state.canConnect(receive.outJack, sampleReader.dataInput))
            assertFalse(state.canConnect(sineOut, send.inJack))
        } finally {
            send.teardown()
            receive.teardown()
            sineOsc.teardown()
            sampleReader.teardown()
        }
    }
}
