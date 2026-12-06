package com.syntona.dataflow.modules

import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.score.NoteDuration
import com.syntona.dataflow.score.NoteLetter
import com.syntona.dataflow.score.ScoreInstrumentPart
import com.syntona.dataflow.score.ScoreItem
import com.syntona.dataflow.score.ScoreMeasure
import com.syntona.dataflow.score.ScoreModule
import com.syntona.dataflow.score.SpelledPitch
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope

class BottomUpJackSendOrderTest {

    private class OrderSpyModule(private val log: MutableList<String>) : Module("spy") {
        fun addNamedInput(label: String): InputJack = object : InputJack(label, this) {
            override fun receive(msg: Message) {
                log.add(label)
            }
        }

        fun addValueInput(label: String): InputJack = object : InputJack(label, this) {
            override fun receive(msg: Message) {
                val value = (msg as? Message.FloatValue)?.value
                log.add(if (value != null) "$label:$value" else label)
            }
        }

        override fun execute(triggerMessage: Message) {}
    }

    private class RecordingScheduleEngine : DataFlowEngine(CoroutineScope(EmptyCoroutineContext)) {
        val scheduled = mutableListOf<Pair<ScoreTime, ScheduledEvent>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
            val event = ScheduledEvent(action)
            scheduled.add(time to event)
            return event
        }
    }

    @Test
    fun stepValueModuleSendsMainOutputBeforeStepOutput() {
        val singleLog = mutableListOf<String>()
        val singleSpy = OrderSpyModule(singleLog)
        val seq = SequenceModule(4)
        seq.values[0] = "2.5"
        seq.stepOutputs[0].connect(singleSpy.addNamedInput("out0"))
        seq.mainOutput.connect(singleSpy.addNamedInput("out"))

        seq.kick.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
        assertEquals(listOf("out", "out0"), singleLog)

        val multiLog = mutableListOf<String>()
        val multiSpy = OrderSpyModule(multiLog)
        val multiSeq = SequenceModule(4)
        multiSeq.values[0] = "1.0, 2.0"
        multiSeq.stepOutputs[0].connect(multiSpy.addValueInput("out0"))
        multiSeq.mainOutput.connect(multiSpy.addValueInput("out"))

        multiSeq.kick.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
        assertEquals(listOf("out:1.0", "out0:1.0", "out:2.0", "out0:2.0"), multiLog)
    }

    @Test
    fun floatSampleModuleSendsDurationBeforeData() {
        val log = mutableListOf<String>()
        val spy = OrderSpyModule(log)
        val sample = FloatSampleModule()
        sample.dataOutput.connect(spy.addNamedInput("data"))
        sample.durationOutput.connect(spy.addNamedInput("durationMs"))

        sample.sendSample()
        assertEquals(listOf("durationMs", "data"), log)
    }

    @Test
    fun recorderModuleSendsDurationBeforeData() {
        val log = mutableListOf<String>()
        val spy = OrderSpyModule(log)
        val recorder = RecorderModule()
        try {
            recorder.dataOutput.connect(spy.addNamedInput("data"))
            recorder.durationOutput.connect(spy.addNamedInput("durationMs"))

            recorder.sendData()
            assertEquals(listOf("durationMs", "data"), log)
        } finally {
            recorder.teardown()
        }
    }

    @Test
    fun scoreModuleSendsTempoThenBottomToTopInstrumentVoicesAndNoteOffs() {
        val log = mutableListOf<String>()
        val spy = OrderSpyModule(log)
        val engine = RecordingScheduleEngine()
        val score = ScoreModule()
        score.setEngine(engine)

        try {
            val c4 = SpelledPitch(NoteLetter.C, 0, 4)
            val e4 = SpelledPitch(NoteLetter.E, 0, 4)
            score.scoreData.replaceMeasures(
                listOf(ScoreMeasure(1, listOf(ScoreItem.Note(c4, NoteDuration.WHOLE))))
            )
            score.scoreData.addInstrument(
                ScoreInstrumentPart(
                    id = "inst-2",
                    name = "Part 2",
                    jackName = "out2",
                    measures = listOf(ScoreMeasure(1, listOf(ScoreItem.Note(e4, NoteDuration.WHOLE))))
                )
            )
            score.syncInstrumentOutputs()

            score.outputForInstrument(0).connect(spy.addNamedInput("inst0"))
            score.outputForInstrument(1).connect(spy.addNamedInput("inst1"))
            score.tempo.connect(spy.addNamedInput("tempo"))

            score.start.receive(Message.FloatValue(ScoreTime.Zero, 1.0))

            // Execute t=0 events in FIFO order for equal timestamps.
            val tZeroEvents = engine.scheduled
                .filter { (time, event) -> time == ScoreTime.Zero && !event.isCancelled }
                .map { it.second }
            for (event in tZeroEvents) {
                event.fire()
            }
            assertEquals(listOf("tempo", "inst1", "inst0"), log)

            // Stop playback while notes are still sounding: NOTE_OFFs also emit bottom-to-top.
            log.clear()
            score.stop.receive(Message.FloatValue(ScoreTime(100_000L), 1.0))
            assertEquals(listOf("inst1", "inst0"), log)
        } finally {
            score.teardown()
        }
    }
}
