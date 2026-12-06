package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module

/**
 * A module that keeps a scrolling list of the last [capacity] messages received.
 */
class ShowManyModule : Module("showMany") {
    val input = addUniversalInput("in", isKickable = true)

    val capacity = 30
    var messages by mutableStateOf<List<String>>(emptyList())
        private set

    override fun execute(triggerMessage: Message) {
        val updated = messages + triggerMessage.toString()
        messages = if (updated.size > capacity) updated.takeLast(capacity) else updated
    }
}
