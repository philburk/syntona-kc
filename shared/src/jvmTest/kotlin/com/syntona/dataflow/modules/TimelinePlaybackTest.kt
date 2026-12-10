package com.syntona.dataflow.modules

import com.softsynth.ksyn.engine.SynthesisEngine
import com.softsynth.ksyn.unitgen.PassThrough
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreClock
import com.syntona.dataflow.editor.GraphSerializer
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.KickJackCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimelinePlaybackTest {

    private fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !condition()) {
            Thread.sleep(10)
        }
    }

    @Test
    fun testBeatLineTriggerAtTimeZeroFiresOnStart() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = DataFlowEngine(scope)
            val beatLine = BeatLineModule()
            beatLine.setEngine(engine)
            val flash = FlashModule()
            flash.setEngine(engine)

            val trigger = beatLine.addTrigger(0.0)
            trigger.outputJack.connect(flash.flashInput)

            // Rewind then start
            beatLine.seekTo(0.0)
            engine.post(KickJackCommand(beatLine.start, ScoreClock.now()))

            waitUntil { flash.triggerCount > 0 }
            assertTrue(flash.triggerCount >= 1, "Trigger at time 0 should fire and increment flash.triggerCount")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun testBeatLineTriggerAtTimeZeroFiresOnRequestRecordToggle() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = DataFlowEngine(scope)
            val beatLine = BeatLineModule()
            beatLine.setEngine(engine)
            val flash = FlashModule()
            flash.setEngine(engine)

            val trigger = beatLine.addTrigger(0.0)
            trigger.outputJack.connect(flash.flashInput)

            // Empty MIDI track with no regions (matches user scenario)
            beatLine.addTrack(TrackType.MIDI)

            // Rewind then toggle record
            beatLine.seekTo(0.0)
            beatLine.requestRecordToggle()

            waitUntil { beatLine.isRecording && flash.triggerCount > 0 }
            assertTrue(beatLine.isRecording, "beatLine should be recording")
            assertTrue(flash.triggerCount >= 1, "Trigger at time 0 must fire and increment flash.triggerCount when recording starts")

            // Toggle record again to stop
            beatLine.requestRecordToggle()
            waitUntil { !beatLine.isRecording }
            assertTrue(!beatLine.isRecording)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun testRemoveAudioTrackStopsUnitAndDisconnectsPorts() = runBlocking {
        val ksynEngine = SynthKSyn.synth as SynthesisEngine
        val wasRunning = ksynEngine.isRunning
        if (!wasRunning) ksynEngine.start()

        val upstream = PassThrough()
        val downstream = PassThrough()
        ksynEngine.add(upstream)
        ksynEngine.add(downstream)
        upstream.start()
        downstream.start()

        val timeline = TimelineModule()
        try {
            val audioTrack = timeline.addTrack(TrackType.AUDIO) as AudioTrack
            audioTrack.isInputMonitored = true
            upstream.output.connect(audioTrack.unit.input)
            audioTrack.unit.output.connect(downstream.input)
            upstream.input.set(0.75)

            ksynEngine.generateNextBuffer()
            ksynEngine.generateNextBuffer()
            assertTrue(audioTrack.unit.input.isConnected())
            assertTrue(audioTrack.unit.output.isConnected())
            assertTrue(
                audioTrack.unit.output.getValues().any { it != 0f },
                "AudioTrackUnit should generate monitored output while active"
            )

            timeline.removeTrack(audioTrack)
            ksynEngine.generateNextBuffer()
            assertFalse(audioTrack.unit.input.isConnected(), "AudioTrackUnit input should be disconnected on teardown")
            assertFalse(audioTrack.unit.output.isConnected(), "AudioTrackUnit output should be disconnected on teardown")

            audioTrack.unit.input.set(-0.5)
            ksynEngine.generateNextBuffer()
            assertFalse(
                audioTrack.unit.output.getValues().any { it == -0.5f },
                "Stopped AudioTrackUnit must not execute generate() after teardown"
            )
        } finally {
            timeline.teardown()
            upstream.stop()
            downstream.stop()
            upstream.input.disconnectAll()
            upstream.output.disconnectAll()
            downstream.input.disconnectAll()
            downstream.output.disconnectAll()
            ksynEngine.remove(upstream)
            ksynEngine.remove(downstream)
            if (!wasRunning && ksynEngine.isRunning) {
                ksynEngine.stop()
            }
        }
    }

    @Test
    fun testIsPlayingFlowMirrorsStartAndStop() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = DataFlowEngine(scope)
            val timeline = TimelineModule()
            timeline.setEngine(engine)
            timeline.loopStart = 0.0
            timeline.loopEnd = 4.0
            timeline.maxTime = 8.0
            timeline.seekTo(0.0)

            assertFalse(timeline.isPlayingFlow.value, "isPlayingFlow should start false")

            engine.post(KickJackCommand(timeline.start, ScoreClock.now()))
            waitUntil { timeline.isPlayingFlow.value }
            assertTrue(timeline.isPlayingFlow.value, "isPlayingFlow should become true on start")
            assertTrue(timeline.isPlaying, "isPlaying should match isPlayingFlow")

            engine.post(KickJackCommand(timeline.stop, ScoreClock.now()))
            waitUntil { !timeline.isPlayingFlow.value }
            assertFalse(timeline.isPlayingFlow.value, "isPlayingFlow should return false on stop")
            assertFalse(timeline.isPlaying, "isPlaying should match isPlayingFlow on stop")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun testTimelineExampleKickStartsFlowAndWrapsPlayhead() {
        val candidates = listOf(
            File("src/commonMain/composeResources/files/examples/timeline.json"),
            File("shared/src/commonMain/composeResources/files/examples/timeline.json"),
            File("../shared/src/commonMain/composeResources/files/examples/timeline.json")
        )
        val file = candidates.firstOrNull { it.exists() && it.isFile }
        assertTrue(file != null, "Could not find examples/timeline.json")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graphState = GraphState()
        graphState.engine = DataFlowEngine(scope)
        try {
            val problems = mutableListOf<String>()
            val modules = GraphSerializer.deserialize(graphState, file.readText(), problems = problems)
            assertTrue(problems.isEmpty(), "Unexpected deserialize problems: $problems")
            val timeline = modules.filterIsInstance<TimelineModule>().firstOrNull()
            assertTrue(timeline != null, "examples/timeline.json should contain a TimelineModule")

            graphState.kickLoadKickModules()
            waitUntil { timeline.isPlayingFlow.value }
            assertTrue(timeline.isPlayingFlow.value, "TimelineModule.isPlayingFlow should flip true on kick")
            assertTrue(timeline.isPlaying, "TimelineModule.isPlaying should be true after kick")

            val t0 = timeline.getCurrentTime(ScoreClock.now())
            assertTrue(t0 < 2.0, "Playhead should wrap from seekTime≈9.491 to near 0.0 immediately, got $t0")
            Thread.sleep(60)
            val t1 = timeline.getCurrentTime(ScoreClock.now())
            assertTrue(t1 > t0, "Playhead should advance monotonically ($t0 -> $t1)")
        } finally {
            graphState.clearAllModules()
            scope.cancel()
        }
    }
}
