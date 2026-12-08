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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScoreModuleVoiceTagTest {

    private class RecordingEngine : DataFlowEngine(CoroutineScope(EmptyCoroutineContext)) {
        val scheduled = mutableListOf<Pair<ScoreTime, () -> Unit>>()
        val events = mutableListOf<Pair<ScoreTime, ScheduledEvent>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
            val event = ScheduledEvent(action)
            scheduled.add(time to { event.fire() })
            events.add(time to event)
            return event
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
        // [0] tempo, [1] note1 onset, [2] note2 onset, [3] cycleEnd.
        // Note cleanups are scheduled when each note onset fires ([4] note1 cleanup, [5] note2 cleanup).
        // Simulating Note 2 onset firing before Note 1 cleanup at the shared boundary T2:
        engine.scheduled[1].second() // Note 1 onset (tag 60, token 0) -> schedules [4] note1 cleanup
        engine.scheduled[2].second() // Note 2 onset (tag 60, token 1) -> schedules [5] note2 cleanup
        engine.scheduled[4].second() // Note 1 cleanup (must NOT erase token 1)

        score.stop.receive(Message.FloatValue(ScoreTime(2_000_000L), 1.0))
        val noteOffs = emitted.filter { it.opcode == Message.VoiceOpcode.NOTE_OFF }
        assertEquals(1, noteOffs.size)
        assertEquals(60, noteOffs.single().tag)
        assertEquals(60.0, noteOffs.single().value)
    }

    @Test
    fun midPlaybackSpeedChangeDoesNotAccumulateCleanupEventsForUnfiredNotes() {
        val engine = RecordingEngine()
        val score = ScoreModule()
        score.setEngine(engine)
        val notes = listOf(
            ScoreItem.Note(SpelledPitch(NoteLetter.C, 0, 4), NoteDuration.QUARTER), // 60
            ScoreItem.Note(SpelledPitch(NoteLetter.D, 0, 4), NoteDuration.QUARTER), // 62
            ScoreItem.Note(SpelledPitch(NoteLetter.E, 0, 4), NoteDuration.QUARTER), // 64
            ScoreItem.Note(SpelledPitch(NoteLetter.F, 0, 4), NoteDuration.QUARTER), // 65
        )
        score.scoreData.replaceMeasures(listOf(ScoreMeasure(1, notes)))

        val emitted = mutableListOf<Message.VoiceMessage>()
        val spy = object : Module("voiceSpy") {
            val inJack = addVoiceInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                if (triggerMessage is Message.VoiceMessage) emitted.add(triggerMessage)
            }
        }
        score.output.connect(spy.inJack)

        score.start.receive(Message.FloatValue(ScoreTime(0L), 1.0))
        // Before any note fires: [0] tempo, [1..4] note onsets, [5] cycleEnd — zero cleanup events yet.
        assertEquals(6, engine.events.size)

        // Fire only Note 1 onset -> schedules exactly 1 cleanup event for Note 1.
        engine.events[1].second.fire()
        assertEquals(7, engine.events.size)
        val note1Cleanup = engine.events[6].second
        assertFalse(note1Cleanup.isCancelled)

        // Rapidly change speed 5 times mid-playback while Note 1 is still sounding and Notes 2..4 haven't fired.
        val beforeResyncCount = engine.events.size
        repeat(5) { idx ->
            score.speed.receive(Message.FloatValue(ScoreTime(10_000_000L * (idx + 1)), 1.0 + (idx + 1) * 0.25))
        }
        // Only the already-sounding Note 1 had a cleanup event; resyncs must not have scheduled
        // any cleanup events for the still-unfired future notes.
        val newEventsDuringResyncs = engine.events.drop(beforeResyncCount)
        assertTrue(newEventsDuringResyncs.isNotEmpty())
        val unfiredFutureNoteEvents = newEventsDuringResyncs.dropLast(4) // all earlier resyncs were cancelled
        assertTrue(unfiredFutureNoteEvents.all { it.second.isCancelled })

        // Note 1's cleanup remains active across speed changes and clears its sounding note when fired.
        assertFalse(note1Cleanup.isCancelled)
        note1Cleanup.fire()

        // Stopping playback now must not emit NOTE_OFF for Note 1 (its cleanup already fired).
        score.stop.receive(Message.FloatValue(ScoreTime(600_000_000L), 0.0))
        assertTrue(emitted.none { it.opcode == Message.VoiceOpcode.NOTE_OFF })
    }
}
