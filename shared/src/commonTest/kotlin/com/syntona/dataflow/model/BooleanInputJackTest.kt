package com.syntona.dataflow.model

import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.SetValueCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BooleanInputJackTest {

    private class KickableBooleanModule : Module("kickable-bool") {
        val flag = addBooleanInput("flag", isKickable = true)
        var executions = 0
        var lastValue = -1.0

        override fun execute(triggerMessage: Message) {
            executions++
            lastValue = flag.getDoubleValue()
        }
    }

    @Test
    fun setValueCommandUpdatesCheckedStateAndDeliversOnce() {
        val module = KickableBooleanModule()

        SetValueCommand(module.flag, 1.0, ScoreTime.Zero).execute()
        assertTrue(module.flag.isChecked)
        assertEquals(1.0, module.lastValue)
        assertEquals(1, module.executions)

        SetValueCommand(module.flag, 0.0, ScoreTime.Zero).execute()
        assertFalse(module.flag.isChecked)
        assertEquals(0.0, module.lastValue)
        assertEquals(2, module.executions)
    }

    @Test
    fun directSetValueUpdatesCheckedStateAndDeliversOnce() {
        val module = KickableBooleanModule()

        module.flag.setValue(1.0)
        assertTrue(module.flag.isChecked)
        assertEquals(1.0, module.lastValue)
        assertEquals(1, module.executions)

        module.flag.setValue(0.0)
        assertFalse(module.flag.isChecked)
        assertEquals(0.0, module.lastValue)
        assertEquals(2, module.executions)
    }
}
