package com.syntona.dataflow.score

import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.modules.MatchNoteOnModule
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScoreModuleVoiceTagTest {

    private class RecordingEngine : DataFlowEngine(CoroutineScope(EmptyCoroutineContext)) {
        val scheduled = mutableListOf<Pair<ScoreTime, () -> Unit>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
            scheduled.add(time to action)
            return ScheduledEvent(action)
        }
    }

    @Test
    fun scorePlaybackEmitsMidiPitchAsTagAndTriggersMatchNoteOn() {
        val engine = RecordingEngine()
        val score = ScoreModule()
        score.setEngine(engine)
        val notes = listOf(
            ScoreItem.Note(SpelledPitch(NoteLetter.C, 0, 4), NoteDuration.QUARTER), // 60
            ScoreItem.Note(SpelledPitch(NoteLetter.E, 0, 4), NoteDuration.QUARTER), // 64
            ScoreItem.Note(SpelledPitch(NoteLetter.G, 0, 4), NoteDuration.QUARTER), // 67
        )
        score.scoreData.replaceMeasures(listOf(ScoreMeasure(1, notes)))

        val emitted = mutableListOf<Message.VoiceMessage>()
        val voiceSpy = object : Module("voiceSpy") {
            val inJack = addVoiceInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                if (triggerMessage is Message.VoiceMessage) emitted.add(triggerMessage)
            }
        }
        score.output.connect(voiceSpy.inJack)

        val matcher = MatchNoteOnModule().apply { matchIn.setValue(64.0) }
        val matchedAmps = mutableListOf<Double>()
        val unmatchedTags = mutableListOf<Int>()
        val ampSpy = object : Module("ampSpy") {
            val inJack = addInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                if (triggerMessage is Message.FloatValue) matchedAmps.add(triggerMessage.value)
            }
        }
        val unmatchedSpy = object : Module("unmatchedSpy") {
            val inJack = addVoiceInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                if (triggerMessage is Message.VoiceMessage) unmatchedTags.add(triggerMessage.tag)
            }
        }
        score.output.connect(matcher.input)
        matcher.output.connect(ampSpy.inJack)
        matcher.unmatched.connect(unmatchedSpy.inJack)

        score.start.receive(Message.FloatValue(ScoreTime(1_000L), 1.0))
        for ((_, action) in engine.scheduled.sortedBy { it.first.nanoseconds }) {
            action()
        }

        assertEquals(3, emitted.size)
        assertTrue(emitted.all { it.opcode == Message.VoiceOpcode.NOTE && it.tag == it.value.toInt() })
        assertEquals(listOf(60, 64, 67), emitted.map { it.tag })
        assertEquals(1, matchedAmps.size)
        assertEquals(1, matcher.triggerCount)
        assertEquals(listOf(60, 67), unmatchedTags)
    }

    @Test
    fun repeatedSamePitchNoteRetainsSoundingTrackingAfterFirstCleanup() {
        val engine = RecordingEngine()
        val score = ScoreModule()
        score.setEngine(engine)
        val c4a = ScoreItem.Note(SpelledPitch(NoteLetter.C, 0, 4), NoteDuration.QUARTER)
        val c4b = ScoreItem.Note(SpelledPitch(NoteLetter.C, 0, 4), NoteDuration.QUARTER)
        score.scoreData.replaceMeasures(listOf(ScoreMeasure(1, listOf(c4a, c4b))))

        val emitted = mutableListOf<Message.VoiceMessage>()
        val spy = object : Module("voiceSpy") {
            val inJack = addVoiceInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                if (triggerMessage is Message.VoiceMessage) emitted.add(triggerMessage)
            }
        }
        score.output.connect(spy.inJack)

        score.start.receive(Message.FloatValue(ScoreTime(1_000L), 1.0))
        // Scheduled order in scheduleCycleFromCurrentTick:
        // [0] tempo, [1] note1 onset, [2] note1 cleanup (time=T2), [3] note2 onset (time=T2),
        // [4] note2 cleanup, [5] cycleEnd.
        // Simulating Note 2 onset firing before Note 1 cleanup at the shared boundary T2:
        engine.scheduled[1].second() // Note 1 onset (tag 60, token 0)
        engine.scheduled[3].second() // Note 2 onset (tag 60, token 1)
        engine.scheduled[2].second() // Note 1 cleanup (must NOT erase token 1)

        score.stop.receive(Message.FloatValue(ScoreTime(2_000_000L), 1.0))
        val noteOffs = emitted.filter { it.opcode == Message.VoiceOpcode.NOTE_OFF }
        assertEquals(1, noteOffs.size)
        assertEquals(60, noteOffs.single().tag)
        assertEquals(60.0, noteOffs.single().value)
    }
}
