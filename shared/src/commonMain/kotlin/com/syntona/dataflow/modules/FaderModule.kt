package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module

class FaderModule : Module("fader") {
    val kick = addInput("kick", isKickable = true)
    var value by mutableStateOf(0.0)

    val valueIn: InputJack = addCustomInput(object : InputJack("in", this) {
        override fun getValue(): Double = value
        override fun getDoubleValue(default: Double): Double = value
    }).also {
        it.min = 0.0
        it.max = 100.0
    }
    val output = addOutput("out")

    var isExponential: Boolean
        get() = valueIn.isExponential
        set(value) { valueIn.isExponential = value }

    var isInteger: Boolean
        get() = valueIn.isInteger
        set(value) { valueIn.isInteger = value }

    fun setValue(newValue: Double, time: ScoreTime = ScoreClock.now()) {
        val rounded = if (valueIn.isInteger) kotlin.math.round(newValue) else newValue
        val low = minOf(valueIn.min, valueIn.max)
        val high = maxOf(valueIn.min, valueIn.max)
        value = rounded.coerceIn(low, high)
        output.send(Message.FloatValue(time, value))
    }

    override fun onMessageReceived(jack: InputJack, msg: Message) {
        if (jack === valueIn && msg is Message.FloatValue) setValue(msg.value, msg.time)
        super.onMessageReceived(jack, msg)
    }

    override fun execute(triggerMessage: Message) {
        output.send(Message.FloatValue(triggerMessage.time, value))
    }
}
