package com.syntona.dataflow.modules

import com.softsynth.ksyn.engine.SynthesisEngine
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreClock
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PolyPatchVoiceThreadTest {

    private val engine get() = SynthKSyn.synth as SynthesisEngine

    @BeforeTest
    fun setUp() {
        if (!engine.isRunning) engine.start()
    }

    @AfterTest
    fun tearDown() {
        if (engine.isRunning) engine.stop()
    }

    private suspend fun awaitTrue(condition: () -> Boolean): Boolean =
        withTimeoutOrNull(5_000) {
            while (!condition()) delay(5)
            true
        } ?: false

    @Test
    fun voiceDataflowExecutesOnDataFlowEngineThreadNotAudioThread() = runBlocking {
        val engineScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val dataFlowEngine = DataFlowEngine(engineScope)
        val audioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "FakeAudioThread") }
        val polyPatch = PolyPatchModule()
        try {
            polyPatch.setEngine(dataFlowEngine)
            polyPatch.initializeVoices(2)

            val recordedThreads: MutableList<String> = Collections.synchronizedList(mutableListOf())
            for (voice in polyPatch.voices) {
                val onMod = voice.findVoiceSpecialInput("on") as InputModule
                val spy = object : Module("voiceSpy_${voice.voiceIndex}") {
                    val trigger = addInput("in", isKickable = true)
                    override fun execute(triggerMessage: Message) {
                        recordedThreads.add(Thread.currentThread().name)
                    }
                }
                onMod.output.connect(spy.trigger)
            }

            // Capture DataFlowEngine thread name
            var engineThreadName = ""
            dataFlowEngine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() {
                    engineThreadName = Thread.currentThread().name
                    val now = ScoreClock.now()
                    polyPatch.voiceInputJack.receive(
                        Message.VoiceMessage(now, Message.VoiceOpcode.NOTE_ON, tag = 60, value = 60.0, extra = 0.8)
                    )
                    polyPatch.voiceInputJack.receive(
                        Message.VoiceMessage(now, Message.VoiceOpcode.PITCH_BEND, tag = 60, value = 1.0, extra = 0.0)
                    )
                    polyPatch.voiceInputJack.receive(
                        Message.VoiceMessage(now, Message.VoiceOpcode.NOTE_OFF, tag = 60, value = 60.0, extra = 0.0)
                    )
                }
                override fun undo() {}
            })

            assertTrue(awaitTrue { recordedThreads.isNotEmpty() }, "voice dataflow should execute on DataFlowEngine")

            // Render KSyn buffers on the separate audio thread
            audioExecutor.submit {
                runBlocking {
                    engine.generateNextBuffer()
                    engine.generateNextBuffer()
                }
            }.get()

            assertTrue(recordedThreads.all { it == engineThreadName })
            assertFalse(recordedThreads.any { it == "FakeAudioThread" })
            assertTrue(polyPatch.voices.any { it.voiceCircuit.isEnabled })
        } finally {
            polyPatch.teardown()
            audioExecutor.shutdownNow()
            engineScope.cancel()
        }
    }

    @Test
    fun pitchedVoiceFallbackPostsToDataFlowEngineInsteadOfRunningOnAudioThread() = runBlocking {
        val engineScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val dataFlowEngine = DataFlowEngine(engineScope)
        val audioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "FakeAudioThread") }
        val polyPatch = PolyPatchModule()
        try {
            polyPatch.setEngine(dataFlowEngine)
            polyPatch.initializeVoices(1)

            val recordedThreads: MutableList<String> = Collections.synchronizedList(mutableListOf())
            val onMod = polyPatch.voices[0].findVoiceSpecialInput("on") as InputModule
            val spy = object : Module("voiceSpy") {
                val trigger = addInput("in", isKickable = true)
                override fun execute(triggerMessage: Message) {
                    recordedThreads.add(Thread.currentThread().name)
                }
            }
            onMod.output.connect(spy.trigger)

            var engineThreadName = ""
            dataFlowEngine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() {
                    engineThreadName = Thread.currentThread().name
                }
                override fun undo() {}
            })
            assertTrue(awaitTrue { engineThreadName.isNotEmpty() })

            // Call PolyphonicInstrument.noteOn (which executes inside KSyn's queueCommand during generateNextBuffer on FakeAudioThread)
            polyPatch.polyphonicInstrument!!.noteOn(64, 64.0, 0.7, engine.createTimeStamp())
            audioExecutor.submit {
                runBlocking {
                    engine.generateNextBuffer()
                }
            }.get()

            assertTrue(awaitTrue { recordedThreads.isNotEmpty() }, "PitchedVoice.noteOn fallback should dispatch onto DataFlowEngine")
            assertTrue(recordedThreads.all { it == engineThreadName })
            assertFalse(recordedThreads.any { it == "FakeAudioThread" })
        } finally {
            polyPatch.teardown()
            audioExecutor.shutdownNow()
            engineScope.cancel()
        }
    }
}
