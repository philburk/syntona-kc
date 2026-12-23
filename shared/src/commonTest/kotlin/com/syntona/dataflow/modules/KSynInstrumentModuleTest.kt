package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.softsynth.ksyn.engine.SynthesisEngine
import com.softsynth.ksyn.instruments.BowedStringVoice
import com.softsynth.ksyn.instruments.PanningSaw
import com.softsynth.ksyn.unitgen.LineOut
import com.softsynth.ksyn.voices.Articulation
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.editor.GraphSerializer
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AudioOutputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.VoiceInputJack
import com.syntona.dataflow.registry.InstrumentRegistry
import com.syntona.dataflow.registry.ModuleRegistry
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

class KSynInstrumentModuleTest {

    private val engine get() = SynthKSyn.synth as SynthesisEngine

    @BeforeTest
    fun setUp() {
        if (!engine.isRunning) engine.start()
    }

    @AfterTest
    fun tearDown() {
        if (engine.isRunning) engine.stop()
    }

    @Test
    fun testSoloStringRegisteredInMusicInstruments() = runTest {
        val creator = ModuleRegistry.findCreator("music.instruments.soloString")
            ?: ModuleRegistry.findCreator("soloString")
        assertNotNull(creator, "soloString should be registered in ModuleRegistry")

        val module = assertIs<KSynInstrumentModule>(creator())
        try {
            assertEquals("soloString", module.name)
            assertFalse(module.isAllowedInPolyPatch)
            assertEquals(listOf("Violin", "Viola", "Cello", "DoubleBass"), module.presetNames)
            assertEquals("Violin", module.presetName)
            assertEquals(0, module.presetIndex)

            // Legacy full-path type name should still resolve to soloString
            val legacyCreator = ModuleRegistry.findCreator("music.instruments.bowedString")
            assertNotNull(legacyCreator, "legacy music.instruments.bowedString should resolve to soloString")
            val legacyModule = assertIs<KSynInstrumentModule>(legacyCreator())
            try {
                assertEquals("soloString", legacyModule.name)
            } finally {
                legacyModule.teardown()
            }

            // Also verify loadInstrumentsIndex() preserves soloString in music.instruments
            InstrumentRegistry.loadInstrumentsIndex()
            val music = ModuleRegistry.root.subBundles.find { it.name == "music" }!!
            val instruments = music.subBundles.find { it.name == "instruments" }!!
            assertTrue(
                instruments.modules.any { it.name == "soloString" },
                "soloString should remain in music.instruments after loadInstrumentsIndex()"
            )
        } finally {
            module.teardown()
        }
    }

    @Test
    fun testSoloStringJacksAndPresets() {
        val module = KSynInstrumentModule("soloString", BowedStringVoice.getVoiceDescription())
        try {
            val firstInput = module.inputs.first()
            assertIs<VoiceInputJack>(firstInput)
            assertEquals("input", firstInput.name)
            assertTrue(firstInput.isKickable)

            val inputNames = module.inputs.map { it.name }
            assertTrue("pitchOffset" in inputNames)
            assertTrue("amplitude" in inputNames)
            assertTrue("bowPosition" in inputNames)
            assertTrue("decay" in inputNames)
            assertTrue("brightness" in inputNames)
            assertTrue("bodySize" in inputNames)
            assertTrue("resonance" in inputNames)
            assertTrue("bodyMix" in inputNames)

            assertEquals(listOf("output"), module.outputs.map { it.name })
            assertIs<AudioOutputJack>(module.outputs.single())

            val bodySizeJack = assertIs<AudioInputJack>(module.inputs.first { it.name == "bodySize" })
            val decayJack = assertIs<AudioInputJack>(module.inputs.first { it.name == "decay" })

            // Default preset 0 = Violin (bodySize = 1.0, decay = 3.0)
            assertEquals(1.0, bodySizeJack.getValue(), 1e-4)
            assertEquals(3.0, decayJack.getValue(), 1e-4)

            // Switch to Cello (bodySize = 2.5, decay = 4.0)
            module.presetName = "Cello"
            assertEquals(2, module.presetIndex)
            assertEquals("Cello", module.presetName)
            assertEquals(2.5, bodySizeJack.getValue(), 1e-4)
            assertEquals(4.0, decayJack.getValue(), 1e-4)

            // Switch to DoubleBass (bodySize = 4.6, decay = 4.5)
            module.presetName = "DoubleBass"
            assertEquals(3, module.presetIndex)
            assertEquals(4.6, bodySizeJack.getValue(), 1e-4)
            assertEquals(4.5, decayJack.getValue(), 1e-4)
        } finally {
            module.teardown()
        }
    }

    @Test
    fun testSoloReedRegisteredWithPresetsAndPlaysNotes() = runTest {
        assertNotNull(ModuleRegistry.moduleDescriptions["soloReed"])
        val creator = assertNotNull(ModuleRegistry.findCreator("music.instruments.soloReed"))
        val soloReed = assertIs<KSynInstrumentModule>(creator())
        val lineOut = UnitGeneratorModule("lineOut", LineOut())
        val rootGraph = GraphState()
        try {
            rootGraph.addModule(soloReed, Offset.Zero)
            rootGraph.addModule(lineOut, Offset(200f, 0f))
            assertEquals("soloReed", soloReed.name)
            assertEquals("Clarinet", soloReed.presetName)

            val inputNames = soloReed.inputs.map { it.name }
            for (name in listOf("amplitude", "brightness", "breathNoise", "conicity",
                    "reedStiffness", "vibratoDepth", "vibratoRate", "bodySize", "bodyMix")) {
                assertTrue(name in inputNames, "missing jack $name in $inputNames")
            }

            // The body settings belong to the instrument, not to the voice.
            soloReed.presetName = "Bassoon"
            assertEquals(0.9, soloReed.inputs.first { it.name == "conicity" }.getValue(), 1e-4)
            assertEquals(2.3, soloReed.inputs.first { it.name == "bodySize" }.getValue(), 1e-4)

            rootGraph.connect(soloReed.outputs.single(), lineOut.inputs.first { it.name == "in0" })
            soloReed.voiceInputJack.receive(
                Message.VoiceMessage(
                    ScoreTime.Zero,
                    Message.VoiceOpcode.NOTE_ON,
                    tag = 48,
                    value = 48.0,
                    extra = 0.8
                )
            )
            var maxSample = 0.0f
            repeat(100) {
                engine.generateNextBuffer()
                maxSample = maxOf(maxSample, abs(soloReed.instrument.getOutputPort().get(0)))
            }
            assertTrue(maxSample > 1e-2f, "soloReed should sound after NOTE_ON (max=$maxSample)")
        } finally {
            rootGraph.clearAllModules()
        }
    }

    @Test
    fun testSoloReedReturnsToHeldNote() = runTest {
        val soloReed = assertIs<KSynInstrumentModule>(
            assertNotNull(ModuleRegistry.findCreator("music.instruments.soloReed"))()
        )
        val lineOut = UnitGeneratorModule("lineOut", LineOut())
        val rootGraph = GraphState()
        suspend fun play(opcode: Message.VoiceOpcode, note: Int): Float {
            soloReed.voiceInputJack.receive(
                Message.VoiceMessage(ScoreTime.Zero, opcode, tag = note, value = note.toDouble(), extra = 0.8)
            )
            // Wait for the note to change and then measure it.
            repeat(2000) { engine.generateNextBuffer() }
            var peak = 0.0f
            repeat(200) {
                engine.generateNextBuffer()
                peak = maxOf(peak, abs(soloReed.instrument.getOutputPort().get(0)))
            }
            return peak
        }
        try {
            rootGraph.addModule(soloReed, Offset.Zero)
            rootGraph.addModule(lineOut, Offset(200f, 0f))
            rootGraph.connect(soloReed.outputs.single(), lineOut.inputs.first { it.name == "in0" })
            play(Message.VoiceOpcode.NOTE_ON, 60)
            play(Message.VoiceOpcode.NOTE_ON, 62)
            val returned = play(Message.VoiceOpcode.NOTE_OFF, 62)
            assertTrue(returned > 1e-2f, "First note is still held so it should sound (peak=$returned)")
            val released = play(Message.VoiceOpcode.NOTE_OFF, 60)
            assertTrue(released < 1e-3f, "Should stop when both are released (peak=$released)")
        } finally {
            rootGraph.clearAllModules()
        }
    }

    @Test
    fun testStereoKSynInstrumentExposesOut0AndOut1() {
        val module = KSynInstrumentModule("panningSaw", PanningSaw.getVoiceDescription())
        try {
            assertEquals(listOf("out0", "out1"), module.outputs.map { it.name })
        } finally {
            module.teardown()
        }
    }

    @Test
    fun testPresetAndCustomJackValueSurviveSaveAndLoad() {
        val state = GraphState()
        val module = KSynInstrumentModule("soloString", BowedStringVoice.getVoiceDescription())
        module.presetName = "Viola"
        val decayJack = module.inputs.first { it.name == "decay" }
        // Override Viola's default decay (3.2) to 5.5
        decayJack.setValue(5.5)
        state.addModule(module, Offset.Zero)

        val json = GraphSerializer.serialize(state, state.modules.toList())
        state.clearAllModules()

        val loadedState = GraphState()
        try {
            GraphSerializer.deserialize(loadedState, json)
            val loaded = assertIs<KSynInstrumentModule>(loadedState.modules.single())
            assertEquals("Viola", loaded.presetName)
            assertEquals(1, loaded.presetIndex)
            val loadedBodySize = loaded.inputs.first { it.name == "bodySize" }.getValue()
            val loadedDecay = loaded.inputs.first { it.name == "decay" }.getValue()
            assertEquals(1.25, loadedBodySize, 1e-4, "Preset bodySize for Viola should be loaded")
            assertEquals(5.5, loadedDecay, 1e-4, "Custom jack override on decay should be preserved after preset load")
        } finally {
            loadedState.clearAllModules()
        }
    }

    @Test
    fun testNoteOnProducesAudioOutput() = runTest {
        val rootGraph = GraphState()
        val soloString = KSynInstrumentModule("soloString", BowedStringVoice.getVoiceDescription())
        val lineOut = UnitGeneratorModule("lineOut", LineOut())
        try {
            rootGraph.addModule(soloString, Offset.Zero)
            rootGraph.addModule(lineOut, Offset(200f, 0f))

            val outJack = soloString.outputs.first { it.name == "output" } as AudioOutputJack
            val inJack = lineOut.inputs.first { it.name == "in0" } as AudioInputJack
            rootGraph.connect(outJack, inJack)

            engine.generateNextBuffer()
            assertEquals(0.0f, soloString.instrument.getOutputPort().get(0), 1e-4f)

            soloString.voiceInputJack.receive(
                Message.VoiceMessage(
                    ScoreTime.Zero,
                    Message.VoiceOpcode.NOTE_ON,
                    tag = 60,
                    value = 60.0,
                    extra = 0.8
                )
            )

            var maxSample = 0.0f
            repeat(20) {
                engine.generateNextBuffer()
                val sample = abs(soloString.instrument.getOutputPort().get(0))
                if (sample > maxSample) maxSample = sample
            }
            assertTrue(maxSample > 1e-3f, "soloString should generate audio after NOTE_ON (maxSample=$maxSample)")
        } finally {
            rootGraph.clearAllModules()
        }
    }

    @Test
    fun testNoteOnAndNoteForwardArticulationToSoloString() = runTest {
        val rootGraph = GraphState()
        val soloString = KSynInstrumentModule("soloString", BowedStringVoice.getVoiceDescription())
        val lineOut = UnitGeneratorModule("lineOut", LineOut())
        try {
            rootGraph.addModule(soloString, Offset.Zero)
            rootGraph.addModule(lineOut, Offset(200f, 0f))

            val outJack = soloString.outputs.first { it.name == "output" } as AudioOutputJack
            val inJack = lineOut.inputs.first { it.name == "in0" } as AudioInputJack
            rootGraph.connect(outJack, inJack)

            engine.generateNextBuffer()

            // Verify PIZZICATO via NOTE_ON produces audio without error
            soloString.voiceInputJack.receive(
                Message.VoiceMessage(
                    time = ScoreTime.Zero,
                    opcode = Message.VoiceOpcode.NOTE_ON,
                    tag = 62,
                    value = 62.0,
                    extra = 0.8,
                    articulation = Articulation.PIZZICATO,
                )
            )

            var maxPizzSample = 0.0f
            repeat(20) {
                engine.generateNextBuffer()
                val sample = abs(soloString.instrument.getOutputPort().get(0))
                if (sample > maxPizzSample) maxPizzSample = sample
            }
            assertTrue(maxPizzSample > 1e-3f, "soloString should generate audio for PIZZICATO NOTE_ON (max=$maxPizzSample)")

            soloString.voiceInputJack.receive(
                Message.VoiceMessage(
                    time = ScoreTime.Zero,
                    opcode = Message.VoiceOpcode.NOTE_OFF,
                    tag = 62,
                    value = 62.0,
                    extra = 0.0,
                )
            )

            // Verify MARCATO via NOTE opcode also forwards articulation
            soloString.voiceInputJack.receive(
                Message.VoiceMessage(
                    time = ScoreTime.Zero,
                    opcode = Message.VoiceOpcode.NOTE,
                    tag = 67,
                    value = 67.0,
                    extra = 0.8,
                    duration = 0.5,
                    articulation = Articulation.MARCATO,
                )
            )
            var maxMarcatoSample = 0.0f
            repeat(20) {
                engine.generateNextBuffer()
                val sample = abs(soloString.instrument.getOutputPort().get(0))
                if (sample > maxMarcatoSample) maxMarcatoSample = sample
            }
            assertTrue(maxMarcatoSample > 1e-3f, "soloString should generate audio for MARCATO NOTE (max=$maxMarcatoSample)")
        } finally {
            rootGraph.clearAllModules()
        }
    }
}
