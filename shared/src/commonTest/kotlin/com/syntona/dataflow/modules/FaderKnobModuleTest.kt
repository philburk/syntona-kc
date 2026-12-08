package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import kotlin.test.Test
import kotlin.test.assertEquals

class FaderKnobModuleTest {

    private class RecordingTargetModule : Module("target") {
        val targetIn = addInput("target")
        override fun execute(triggerMessage: Message) {}
    }

    @Test
    fun testFaderModuleClampsInvertedRangeAndIntegerMode() {
        val fader = FaderModule()
        fader.valueIn.min = 10.0
        fader.valueIn.max = -5.0

        val received = mutableListOf<Double>()
        val probe = object : InputJack("probe", fader) {
            override fun receive(msg: Message) {
                if (msg is Message.FloatValue) received.add(msg.value)
            }
        }
        fader.output.connect(probe)

        // Below high/low bounds and in-range
        fader.setValue(-10.0, ScoreTime.Zero)
        assertEquals(-5.0, fader.value)

        fader.setValue(3.25, ScoreTime.Zero)
        assertEquals(3.25, fader.value)

        fader.setValue(25.0, ScoreTime.Zero)
        assertEquals(10.0, fader.value)

        // Via valueIn.receive
        fader.valueIn.receive(Message.FloatValue(ScoreTime.Zero, -8.0))
        assertEquals(-5.0, fader.value)

        // Integer rounding with inverted range
        fader.isInteger = true
        fader.setValue(4.6, ScoreTime.Zero)
        assertEquals(5.0, fader.value)

        assertEquals(listOf(-5.0, 3.25, 10.0, -5.0, 5.0), received)
    }

    @Test
    fun testKnobModuleClampsInvertedRangeAndIntegerMode() {
        val knob = KnobModule()
        knob.valueIn.min = 1.0
        knob.valueIn.max = -1.0

        val received = mutableListOf<Double>()
        val probe = object : InputJack("probe", knob) {
            override fun receive(msg: Message) {
                if (msg is Message.FloatValue) received.add(msg.value)
            }
        }
        knob.output.connect(probe)

        knob.setValue(-2.0, ScoreTime.Zero)
        assertEquals(-1.0, knob.value)

        knob.setValue(0.25, ScoreTime.Zero)
        assertEquals(0.25, knob.value)

        knob.setValue(2.0, ScoreTime.Zero)
        assertEquals(1.0, knob.value)

        knob.valueIn.receive(Message.FloatValue(ScoreTime.Zero, -3.0))
        assertEquals(-1.0, knob.value)

        knob.isInteger = true
        knob.setValue(0.7, ScoreTime.Zero)
        assertEquals(1.0, knob.value)

        assertEquals(listOf(-1.0, 0.25, 1.0, -1.0, 1.0), received)
    }

    @Test
    fun testFaderAndKnobHandleEqualMinMaxRange() {
        val fader = FaderModule()
        fader.valueIn.min = 4.0
        fader.valueIn.max = 4.0
        fader.setValue(10.0, ScoreTime.Zero)
        assertEquals(4.0, fader.value)

        val knob = KnobModule()
        knob.valueIn.min = -2.5
        knob.valueIn.max = -2.5
        knob.setValue(1.0, ScoreTime.Zero)
        assertEquals(-2.5, knob.value)
    }

    @Test
    fun testConnectingToInvertedRangeTargetSyncsAndClampsWithoutThrowing() {
        val state = GraphState()
        val fader = FaderModule()
        val knob = KnobModule()
        val target1 = RecordingTargetModule().apply {
            targetIn.min = 100.0
            targetIn.max = 20.0
            targetIn.setValue(65.0)
        }
        val target2 = RecordingTargetModule().apply {
            targetIn.min = 10.0
            targetIn.max = -10.0
            targetIn.setValue(-3.5)
        }

        state.addModule(fader, Offset.Zero)
        state.addModule(knob, Offset.Zero)
        state.addModule(target1, Offset.Zero)
        state.addModule(target2, Offset.Zero)

        state.connect(fader.output, target1.targetIn)
        assertEquals(100.0, fader.valueIn.min)
        assertEquals(20.0, fader.valueIn.max)
        assertEquals(65.0, fader.value)
        fader.setValue(150.0, ScoreTime.Zero)
        assertEquals(100.0, fader.value)

        state.connect(knob.output, target2.targetIn)
        assertEquals(10.0, knob.valueIn.min)
        assertEquals(-10.0, knob.valueIn.max)
        assertEquals(-3.5, knob.value)
        knob.setValue(-25.0, ScoreTime.Zero)
        assertEquals(-10.0, knob.value)
    }
}
