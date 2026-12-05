package com.syntona.dataflow.modules

import com.softsynth.ksyn.Synthesizer
import com.softsynth.ksyn.engine.SynthesisEngine
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.model.Message
import com.syntona.unitgen.Recorder
import com.syntona.util.SegmentedFloatArray
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class RecordingConcurrencyTest {

    private val engine get() = SynthKSyn.synth as SynthesisEngine
    private val framesPerBuffer = SynthesisEngine.BLOCKS_PER_BUFFER * Synthesizer.FRAMES_PER_BLOCK

    @BeforeTest
    fun setUp() {
        if (!engine.isRunning) engine.start()
    }

    @AfterTest
    fun tearDown() {
        if (engine.isRunning) engine.stop()
    }

    @Test
    fun recorderRecordWhilePlayingOrNonZeroCursorDoesNotThrowOnAudioThread() = runBlocking {
        val recorder = Recorder(segmentSize = 64, poolCapacity = 8)
        SynthKSyn.synth.add(recorder)
        recorder.start()
        try {
            recorder.input.set(0.25f)
            recorder.record(fromZero = true)
            // Pump initial queued command + record > 1 segment (64 frames/buffer * 3 = 192 frames).
            repeat(3) {
                engine.generateNextBuffer()
            }
            assertEquals(Recorder.Mode.RECORDING, recorder.mode)
            assertTrue(recorder.cursor > recorder.segmentSize)

            // Rewind and play, then invoke record(fromZero = false) while PLAYING advances cursor.
            recorder.rewind()
            recorder.play()
            repeat(2) { engine.generateNextBuffer() }
            assertEquals(Recorder.Mode.PLAYING, recorder.mode)

            val expectedCopy = recorder.cursor
            recorder.input.set(0.5f)
            recorder.record(fromZero = false)
            engine.generateNextBuffer()

            assertEquals(Recorder.Mode.RECORDING, recorder.mode)
            assertEquals(expectedCopy + framesPerBuffer, recorder.cursor)
            assertEquals(expectedCopy + framesPerBuffer, recorder.length)

            // Now call record(fromZero = true) while cursor > segmentSize.
            recorder.input.set(0.75f)
            recorder.record(fromZero = true)
            engine.generateNextBuffer()

            assertEquals(Recorder.Mode.RECORDING, recorder.mode)
            assertEquals(framesPerBuffer, recorder.cursor)
            assertEquals(framesPerBuffer, recorder.length)
            assertEquals(0.75f, recorder.recording[0])
        } finally {
            recorder.pause()
            recorder.stop()
            SynthKSyn.synth.remove(recorder)
        }
    }

    @Test
    fun recorderModuleRecordSendsNewRecordingAndStartsFromZeroWhileSynthRunning() = runBlocking {
        val recorder = RecorderModule()
        val reader = SampleReaderModule()
        val graph = GraphState()
        graph.addModule(recorder, androidx.compose.ui.geometry.Offset.Zero)
        graph.addModule(reader, androidx.compose.ui.geometry.Offset.Zero)
        graph.connect(recorder.dataOutput, reader.dataInput)

        try {
            // Take 1
            recorder.input.setValue(0.2)
            recorder.recordIn.receive(Message.FloatValue(ScoreTime.Zero, 0.0))
            repeat(3) {
                engine.generateNextBuffer()
            }
            val take1 = reader.dataInput.currentData as SegmentedFloatArray
            val take1Length = take1.length
            assertTrue(take1Length > 0)

            // Take 2 while synth is running: must immediately send the NEW empty recording downstream.
            recorder.input.setValue(0.8)
            recorder.recordIn.receive(Message.FloatValue(ScoreTime.Zero, 0.0))
            val take2 = reader.dataInput.currentData as SegmentedFloatArray
            assertNotSame(take1, take2)
            assertEquals(0, take2.length)

            engine.generateNextBuffer()

            assertEquals(take1Length, take1.length, "Previous take must not be modified")
            assertEquals(framesPerBuffer, take2.length)
            assertEquals(0.8f, take2[0])
            assertSame(take2, recorder.unit.recording)
        } finally {
            recorder.teardown()
            reader.teardown()
        }
    }

    @Test
    fun audioTrackFinishRecordingWaitsForAudioThreadStopBeforeCommitting() = runBlocking {
        val engineScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val dataFlowEngine = DataFlowEngine(engineScope)
        val timeline = TimelineModule().apply { setEngine(dataFlowEngine) }
        val track = timeline.addTrack(TrackType.AUDIO, "AudioTest") as AudioTrack
        track.setEngine(dataFlowEngine)
        track.latencyFramesOverride = 0

        try {
            track.inputJack.setValue(0.5)
            val started = CompletableDeferred<TrackSection>()
            dataFlowEngine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() {
                    val sec = track.addSectionDirect(id = 1, start = 0.0, duration = 4.0)
                    track.onRecordStart(ScoreTime.Zero, 0.0)
                    started.complete(sec)
                }
                override fun undo() {}
            })
            val sec = withTimeout(2000L) { started.await() }
            val audioData = sec.data as AudioSectionData

            // Process queued startRecording on the audio thread.
            engine.generateNextBuffer()
            assertTrue(track.unit.isRecording)

            // Record two buffers of 0.5f.
            repeat(2) {
                engine.generateNextBuffer()
            }
            val recordedCursor = track.unit.recordCursor
            assertTrue(recordedCursor >= framesPerBuffer * 2)

            // Request finishRecording on the engine thread while audio thread has NOT processed stopRecording yet.
            val finishIssued = CompletableDeferred<Unit>()
            dataFlowEngine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() {
                    track.finishRecording(sec, latencyFrames = 0, stopUnits = 0.5)
                    finishIssued.complete(Unit)
                }
                override fun undo() {}
            })
            withTimeout(2000L) { finishIssued.await() }

            // Before audio thread runs generateNextBuffer(), audio thread is still active and commit has not run.
            assertTrue(track.unit.isRecording, "stopRecording is still queued on audio thread")
            assertFalse(audioData.needsWavWrite, "commit must wait until audio thread stops writing")

            // Drain audio thread command queue via generateNextBuffer().
            engine.generateNextBuffer()
            assertFalse(track.unit.isRecording, "audio thread processed stopRecording")

            withTimeout(2000L) {
                while (!audioData.needsWavWrite) {
                    delay(5)
                }
            }

            val committed = assertNotNull(audioData.recording)
            assertEquals(0.5f, committed[0])
            assertEquals(0.5f, committed[committed.length - 1])
            val committedLength = committed.length

            // Subsequent audio rendering with different input must never mutate committed audio.
            val checkAfterExtraAudio = AtomicReference<Float>(committed[0])
            track.inputJack.setValue(-0.9)
            engine.generateNextBuffer()
            checkAfterExtraAudio.set(committed[0])
            assertEquals(0.5f, checkAfterExtraAudio.get())
            assertEquals(committedLength, committed.length)
        } finally {
            track.teardown()
            timeline.teardown()
            engineScope.cancel()
        }
    }
}
