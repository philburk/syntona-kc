package com.syntona.dataflow.modules

import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddTimeModuleTest {

    private class RecordingEngine : DataFlowEngine(CoroutineScope(EmptyCoroutineContext)) {
        val events = mutableListOf<Pair<ScoreTime, ScheduledEvent>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
            val event = ScheduledEvent(action)
            events.add(time to event)
            return event
        }
    }

    @Test
    fun teardownAndDetachCancelPendingEvents() {
        val engine = RecordingEngine()
        val addTime = AddTimeModule().apply {
            setEngine(engine)
            delayMs.setValue(250.0)
        }
        val received = mutableListOf<Message>()
        val spy = object : Module("spy") {
            val inJack = addUniversalInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                received.add(triggerMessage)
            }
        }
        addTime.output.connect(spy.inJack)

        addTime.input.receive(Message.FloatValue(ScoreTime(1_000_000L), 42.0))
        assertEquals(1, engine.events.size)
        val firstEvent = engine.events[0].second
        assertFalse(firstEvent.isCancelled)

        addTime.onDetached()
        assertTrue(firstEvent.isCancelled, "onDetached should cancel pending event")
        firstEvent.fire()
        assertTrue(received.isEmpty(), "Cancelled event must not deliver message after onDetached")

        addTime.input.receive(Message.FloatValue(ScoreTime(2_000_000L), 99.0))
        assertEquals(2, engine.events.size)
        val secondEvent = engine.events[1].second
        assertFalse(secondEvent.isCancelled)

        addTime.teardown()
        assertTrue(secondEvent.isCancelled, "teardown should cancel pending event")
        secondEvent.fire()
        assertTrue(received.isEmpty(), "Cancelled event must not deliver message after teardown")
    }

    @Test
    fun firedEventIsRemovedAndNotCancelledBySubsequentTeardown() {
        val engine = RecordingEngine()
        val addTime = AddTimeModule().apply {
            setEngine(engine)
            delayMs.setValue(100.0)
        }
        val received = mutableListOf<Message>()
        val spy = object : Module("spy") {
            val inJack = addUniversalInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                received.add(triggerMessage)
            }
        }
        addTime.output.connect(spy.inJack)

        addTime.input.receive(Message.FloatValue(ScoreTime(1_000_000L), 7.0))
        val event = engine.events.single().second
        event.fire()
        assertEquals(1, received.size)

        addTime.teardown()
        assertFalse(event.isCancelled, "Already-fired event should be removed and not cancelled on teardown")
    }
}
