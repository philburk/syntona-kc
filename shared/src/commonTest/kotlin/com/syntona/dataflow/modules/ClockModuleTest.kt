package com.syntona.dataflow.modules

import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.registry.ModuleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ClockModuleTest {

    private class TestEngine : DataFlowEngine(CoroutineScope(EmptyCoroutineContext)) {
        val scheduled = mutableListOf<Pair<ScoreTime, () -> Unit>>()
        val scheduledEvents = mutableListOf<Pair<ScoreTime, ScheduledEvent>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
            scheduled.add(time to action)
            return ScheduledEvent(action).also { scheduledEvents.add(time to it) }
        }

        fun activeEvents(): List<ScheduledEvent> =
            scheduledEvents.map { it.second }.filter { !it.isCancelled }

        fun fireEvent(event: ScheduledEvent) {
            scheduledEvents.removeAll { it.second === event }
            event.fire()
        }
    }

    @Test
    fun testClockModuleJacks() {
        val clock = ClockModule()
        assertNotNull(clock.inputs.find { it.name == "start" })
        assertNotNull(clock.inputs.find { it.name == "stop" })
        assertNotNull(clock.inputs.find { it.name == "reset" })
        val rateJack = clock.inputs.find { it.name == "rateHz" }
        assertNotNull(rateJack, "rateHz jack should exist")
        assertEquals(0.1, rateJack.min)
        assertEquals(100.0, rateJack.max)
        assertEquals(2.0, rateJack.getDoubleValue())
        assertNotNull(clock.outputs.find { it.name == "out" })
    }

    @Test
    fun testClockExecution() {
        val clock = ClockModule()
        val fakeEngine = TestEngine()
        clock.setEngine(fakeEngine)

        clock.rateHz.setValue(4.0) // 4 Hz -> 250 ms = 250_000_000 ns
        val startTime = ScoreClock.now()
        clock.start.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
        clock.execute(Message.FloatValue(ScoreTime.Zero, 1.0))

        assertEquals(1, fakeEngine.scheduled.size)
        val scheduledTime = fakeEngine.scheduled.first().first
        // Delay should be 250,000,000 ns (250 ms)
        val expectedDelay = (1_000_000_000.0 / 4.0).toLong()
        val actualDelay = (scheduledTime - startTime).nanoseconds
        assertTrue(kotlin.math.abs(actualDelay - expectedDelay) < 10_000_000L)
    }

    @Test
    fun testClockRegistry() {
        val creator = ModuleRegistry.findCreator("clock")
        assertNotNull(creator)
        val mod = creator()
        assertTrue(mod is ClockModule)
    }

    @Test
    fun testSynchronousSelfStopDoesNotScheduleAnotherTick() {
        val clock = ClockModule()
        val engine = TestEngine()
        clock.setEngine(engine)

        var ticks = 0
        val observer = object : com.syntona.dataflow.model.Module("obs") {
            val input = addInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                ticks++
                clock.stop.receive(Message.FloatValue(triggerMessage.time, 1.0))
            }
        }
        clock.countOut.connect(observer.input)

        clock.start.receive(Message.FloatValue(ScoreTime(1_000_000L), 1.0))
        assertEquals(1, engine.activeEvents().size)
        val tick1 = engine.activeEvents().single()
        engine.fireEvent(tick1)

        assertEquals(1, ticks)
        assertTrue(engine.activeEvents().isEmpty(), "Self-stop must not schedule another tick")
    }

    @Test
    fun testSynchronousSelfStopAndRestartDoesNotSpawnDuplicateLoop() {
        val clock = ClockModule()
        val engine = TestEngine()
        clock.setEngine(engine)

        var ticks = 0
        var restartOnce = true
        val observer = object : com.syntona.dataflow.model.Module("obs") {
            val input = addInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                ticks++
                if (restartOnce) {
                    restartOnce = false
                    clock.stop.receive(Message.FloatValue(triggerMessage.time, 1.0))
                    clock.start.receive(Message.FloatValue(triggerMessage.time, 1.0))
                }
            }
        }
        clock.countOut.connect(observer.input)

        clock.start.receive(Message.FloatValue(ScoreTime(1_000_000L), 1.0))
        val tick1 = engine.activeEvents().single()
        engine.fireEvent(tick1)

        assertEquals(1, ticks)
        assertEquals(1, engine.activeEvents().size, "Must have exactly one active tick loop after self-stop + restart")
        val nextActive = engine.activeEvents().single()

        // Stopping must cancel the single active event and leave zero running/unstoppable loops.
        clock.stop.receive(Message.FloatValue(ScoreTime(2_000_000L), 1.0))
        assertTrue(nextActive.isCancelled)
        assertTrue(engine.activeEvents().isEmpty())

        // Even if any previously scheduled lambdas were invoked manually, the generation check ignores them.
        engine.scheduled.forEach { it.second.invoke() }
        assertEquals(1, ticks)
        assertFalse(engine.activeEvents().isNotEmpty())
    }

    @Test
    fun testTeardownDuringTickDoesNotReschedule() {
        val clock = ClockModule()
        val engine = TestEngine()
        clock.setEngine(engine)

        var ticks = 0
        val observer = object : com.syntona.dataflow.model.Module("obs") {
            val input = addInput("in", isKickable = true)
            override fun execute(triggerMessage: Message) {
                ticks++
                clock.teardown()
            }
        }
        clock.countOut.connect(observer.input)

        clock.start.receive(Message.FloatValue(ScoreTime(1_000_000L), 1.0))
        engine.fireEvent(engine.activeEvents().single())

        assertEquals(1, ticks)
        assertTrue(engine.activeEvents().isEmpty(), "Teardown during tick must not schedule another tick")
    }
}
