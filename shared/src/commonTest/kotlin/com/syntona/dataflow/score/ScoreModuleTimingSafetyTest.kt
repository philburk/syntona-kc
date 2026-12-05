package com.syntona.dataflow.score

import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.modules.AddTimeModule
import com.syntona.dataflow.modules.BeatLineModule
import com.syntona.dataflow.modules.ClockModule
import com.syntona.dataflow.modules.PianoRollModule
import com.syntona.dataflow.modules.PianoRollNote
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScoreModuleTimingSafetyTest {

    private class TestEngine : DataFlowEngine(CoroutineScope(EmptyCoroutineContext)) {
        val scheduled = mutableListOf<Pair<ScoreTime, () -> Unit>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
            scheduled.add(time to action)
            return ScheduledEvent(action)
        }
    }

    @Test
    fun nonFiniteSpeedBeforeAndDuringPlaybackDoesNotCrashOrScheduleInvalidTimes() {
        val engine = TestEngine()
        val score = ScoreModule().apply { scoreData.loadDefaultSample() }
        score.setEngine(engine)

        val emittedTempos = mutableListOf<Double>()
        val tempoReceiver = object : Module("tempoSpy") {
            val inJack = addInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                if (triggerMessage is Message.FloatValue) {
                    emittedTempos.add(triggerMessage.value)
                }
            }
        }
        score.tempo.connect(tempoReceiver.inJack)

        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            score.speed.receive(Message.FloatValue(ScoreTime(100L), bad))
            assertEquals(ScoreModule.DEFAULT_SPEED, score.currentSpeedFactor())
        }

        score.start.receive(Message.FloatValue(ScoreTime(1_000_000L), 1.0))
        assertTrue(score.isPlaying)
        assertTrue(engine.scheduled.isNotEmpty())
        assertTrue(engine.scheduled.all { (t, _) -> t.nanoseconds >= 1_000_000L })
        assertTrue(emittedTempos.all { it.isFinite() && it >= 1.0 })

        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            score.speed.receive(Message.FloatValue(ScoreClock.now(), bad))
            assertEquals(ScoreModule.DEFAULT_SPEED, score.currentSpeedFactor())
        }
        assertTrue(emittedTempos.all { it.isFinite() && it >= 1.0 })
        assertTrue(engine.scheduled.all { (t, _) -> t.nanoseconds >= 1_000_000L })
    }

    @Test
    fun scoreTempoMarkingAndStepRecordingSanitizeNonFiniteValues() {
        val nanTempo = ScoreTempoMarking(bpm = Double.NaN)
        assertTrue(nanTempo.quarterBpm.isFinite())
        assertEquals("120", nanTempo.bpmText())

        val score = ScoreModule().apply { setStepRecordingEnabled(true) }
        score.input.receive(
            Message.VoiceMessage(
                time = ScoreTime(1_000L),
                opcode = Message.VoiceOpcode.NOTE_ON,
                tag = 1,
                value = Double.NaN,
                extra = 0.8,
            )
        )
        score.input.receive(
            Message.VoiceMessage(
                time = ScoreTime(2_000L),
                opcode = Message.VoiceOpcode.NOTE_ON,
                tag = 2,
                value = Double.POSITIVE_INFINITY,
                extra = 0.8,
            )
        )
    }

    @Test
    fun siblingTimingModulesSanitizeNonFiniteAndExtremeValues() {
        val engine = TestEngine()

        // PianoRollModule
        val pianoRoll = PianoRollModule()
        pianoRoll.setEngine(engine)
        pianoRoll.notes.add(PianoRollNote(id = 0, startTicks = 0, durationTicks = 240))
        pianoRoll.tempo.receive(Message.FloatValue(ScoreTime(100L), Double.NaN))
        pianoRoll.start.receive(Message.FloatValue(ScoreTime(1_000_000L), 1.0))
        assertTrue(engine.scheduled.isNotEmpty())
        assertTrue(engine.scheduled.all { (t, _) -> t.nanoseconds >= 1_000_000L })
        engine.scheduled.clear()

        // BeatLineModule
        val beatLine = BeatLineModule()
        beatLine.tempo.receive(Message.FloatValue(ScoreTime(100L), Double.NaN))
        val bpm = beatLine.getTempoBpm()
        assertTrue(bpm.isFinite() && bpm >= 1.0)

        // ClockModule with NaN and near-zero rate
        val clock = ClockModule()
        clock.setEngine(engine)
        clock.rateHz.receive(Message.FloatValue(ScoreTime(100L), Double.NaN))
        clock.start.receive(Message.FloatValue(ScoreTime(1_000_000L), 1.0))
        assertEquals(1, engine.scheduled.size)
        assertTrue(engine.scheduled.first().first.nanoseconds > 0L)
        engine.scheduled.clear()

        val slowClock = ClockModule()
        slowClock.setEngine(engine)
        slowClock.rateHz.receive(Message.FloatValue(ScoreTime(100L), 1e-300))
        slowClock.start.receive(Message.FloatValue(ScoreTime(1_000_000L), 1.0))
        assertEquals(1, engine.scheduled.size)
        val scheduledNs = engine.scheduled.first().first.nanoseconds
        assertTrue(scheduledNs > 0L && scheduledNs < Long.MAX_VALUE / 2)
        engine.scheduled.clear()

        // AddTimeModule with Infinity delayMs
        val addTime = AddTimeModule()
        addTime.setEngine(engine)
        var immediateCount = 0
        addTime.output.connect(object : InputJack("spy", addTime) {
            override fun receive(msg: Message) {
                immediateCount++
            }
        })
        addTime.delayMs.receive(Message.FloatValue(ScoreTime(100L), Double.POSITIVE_INFINITY))
        addTime.input.receive(Message.FloatValue(ScoreTime(1_000_000L), 42.0))
        assertEquals(1, immediateCount)
        assertFalse(engine.scheduled.isNotEmpty())
    }
}
