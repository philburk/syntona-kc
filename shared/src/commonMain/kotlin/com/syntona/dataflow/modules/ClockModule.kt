package com.syntona.dataflow.modules

import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.EngineAware
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module

class ClockModule : Module("clock"), EngineAware {
    val start = addCommandInput("start")
    val stop = addCommandInput("stop")
    val reset = addCommandInput("reset")
    val rateHz = addInput("rateHz").also {
        it.min = 0.1
        it.max = 100.0
        it.setValue(2.0)
    }
    val countOut = addOutput("out")

    private var engine: DataFlowEngine? = null
    private var pendingEvent: ScheduledEvent? = null
    private var running = false
    private var runGeneration = 0L
    private var count = 0L

    override fun setEngine(engine: DataFlowEngine) {
        this.engine = engine
    }

    override fun onDetached() {
        running = false
        runGeneration++
        pendingEvent?.cancel()
        pendingEvent = null
    }

    override fun teardown() {
        running = false
        runGeneration++
        pendingEvent?.cancel()
        pendingEvent = null
        super.teardown()
    }

    override fun execute(triggerMessage: Message) {
        when {
            start.isKicked -> {
                if (!running) {
                    running = true
                    val generation = ++runGeneration
                    val delayNs = rateToNanos()
                    scheduleNext(ScoreClock.now() + ScoreTime(delayNs), generation)
                }
            }
            stop.isKicked -> {
                running = false
                runGeneration++
                pendingEvent?.cancel()
                pendingEvent = null
            }
            reset.isKicked -> {
                count = 0L
                countOut.send(Message.FloatValue(triggerMessage.time, 0.0))
            }
        }
    }

    private fun rateToNanos(): Long {
        val rate = rateHz.getDoubleValue(2.0)
        val safeRate = if (rate.isFinite() && rate > 0.0) rate else 2.0
        val rawNs = 1_000_000_000.0 / safeRate
        return if (rawNs.isFinite()) rawNs.coerceIn(1_000_000.0, MAX_INTERVAL_NS).toLong() else 500_000_000L
    }

    private fun scheduleNext(fireTime: ScoreTime, generation: Long) {
        val e = engine ?: return
        pendingEvent?.cancel()
        pendingEvent = e.schedule(fireTime) { onClockFire(fireTime, generation) }
    }

    private fun onClockFire(fireTime: ScoreTime, generation: Long) {
        if (!running || generation != runGeneration) return
        pendingEvent = null
        count++
        countOut.send(Message.FloatValue(fireTime, count.toDouble()))
        if (!running || generation != runGeneration) return
        scheduleNext(fireTime + ScoreTime(rateToNanos()), generation)
    }

    companion object {
        private const val MAX_INTERVAL_NS = 3_600_000_000_000.0
    }
}
