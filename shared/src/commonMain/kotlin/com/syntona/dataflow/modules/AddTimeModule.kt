package com.syntona.dataflow.modules

import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.EngineAware
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module

class AddTimeModule : Module("addTime"), EngineAware {
    val input = addUniversalInput("in", isKickable = true)
    val delayMs = addInput("delayMs").also {
        it.min = 0.0
        it.max = 60_000.0
    }
    val output = addUniversalOutput("out")

    private var engine: DataFlowEngine? = null
    private val pendingEvents = mutableSetOf<ScheduledEvent>()

    override fun setEngine(engine: DataFlowEngine) {
        this.engine = engine
    }

    private fun cancelPendingEvents() {
        val toCancel = pendingEvents.toList()
        pendingEvents.clear()
        toCancel.forEach { it.cancel() }
    }

    override fun onDetached() {
        cancelPendingEvents()
    }

    override fun teardown() {
        cancelPendingEvents()
        super.teardown()
    }

    override fun execute(triggerMessage: Message) {
        val rawMs = delayMs.getDoubleValue(0.0)
        val delayNs = if (rawMs.isFinite() && rawMs > 0.0) (rawMs.coerceAtMost(MAX_DELAY_MS) * 1_000_000.0).toLong() else 0L
        if (delayNs == 0L) {
            output.send(triggerMessage)
            return
        }
        val e = engine ?: run { output.send(triggerMessage); return }
        val fireTime = triggerMessage.time + ScoreTime(delayNs)
        val delayedMsg = triggerMessage.withTime(fireTime)
        var fired = false
        var scheduled: ScheduledEvent? = null
        scheduled = e.schedule(fireTime) {
            fired = true
            scheduled?.let { pendingEvents.remove(it) }
            output.send(delayedMsg)
        }
        if (!fired) {
            pendingEvents.add(scheduled)
        }
    }

    companion object {
        private const val MAX_DELAY_MS = 86_400_000.0
    }
}

private fun Message.withTime(newTime: ScoreTime): Message = when (this) {
    is Message.FloatValue -> copy(time = newTime)
    is Message.TextValue -> copy(time = newTime)
    is Message.ObjectValue -> copy(time = newTime)
    is Message.SequentialDataMessage -> copy(time = newTime)
    is Message.VoiceMessage -> copy(time = newTime)
}
