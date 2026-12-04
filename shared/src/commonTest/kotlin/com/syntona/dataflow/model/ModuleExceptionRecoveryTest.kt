package com.syntona.dataflow.model

import com.syntona.core.model.ScoreTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ModuleExceptionRecoveryTest {

    private class ThrowingModule : Module("throwing") {
        val trigger = addInput("trigger", isKickable = true)
        val out = addOutput("out")
        var shouldThrow = true
        var executions = 0

        override fun execute(triggerMessage: Message) {
            executions++
            if (shouldThrow) {
                throw IllegalStateException("simulated failure")
            }
            out.send(triggerMessage)
        }
    }

    private class ForwardingModule : Module("forwarding") {
        val trigger = addInput("trigger", isKickable = true)
        val out = addOutput("out")
        var executions = 0

        override fun execute(triggerMessage: Message) {
            executions++
            out.send(triggerMessage)
        }
    }

    @Test
    fun moduleRecoversAfterExceptionInExecute() {
        val module = ThrowingModule()

        assertFailsWith<IllegalStateException> {
            module.trigger.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
        }
        assertFalse(module.trigger.isKicked)
        assertEquals(1, module.executions)

        module.shouldThrow = false
        module.trigger.receive(Message.FloatValue(ScoreTime.Zero, 2.0))
        assertFalse(module.trigger.isKicked)
        assertEquals(2, module.executions)
    }

    @Test
    fun upstreamModuleAndJackRecoverAfterDownstreamException() {
        val upstream = ForwardingModule()
        val downstream = ThrowingModule()
        val observer = ForwardingModule()

        upstream.out.connect(downstream.trigger)
        downstream.out.connect(observer.trigger)

        assertFailsWith<IllegalStateException> {
            upstream.trigger.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
        }
        assertFalse(upstream.trigger.isKicked)
        assertFalse(downstream.trigger.isKicked)
        assertEquals(1, upstream.executions)
        assertEquals(1, downstream.executions)
        assertEquals(0, observer.executions)

        downstream.shouldThrow = false
        upstream.trigger.receive(Message.FloatValue(ScoreTime.Zero, 2.0))
        assertFalse(upstream.trigger.isKicked)
        assertFalse(downstream.trigger.isKicked)
        assertEquals(2, upstream.executions)
        assertEquals(2, downstream.executions)
        assertEquals(1, observer.executions)
    }
}
