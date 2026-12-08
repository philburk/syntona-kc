package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.EngineAware
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import kotlin.math.roundToLong

class BeatClockModule : Module("beatClock"), EngineAware {
    val start = addCommandInput("start")
    val stop = addCommandInput("stop")
    val reset = addCommandInput("reset")
    val tempo = addInput("tempo").also {
        it.min = 20.0
        it.max = 300.0
        it.setValue(120.0)
    }
    val countOut = addOutput("out")

    var division by mutableStateOf("1:1")

    private var engine: DataFlowEngine? = null
    private var pendingEvent: ScheduledEvent? = null
    private var running = false
    private var runGeneration = 0L
    private var count = 0L
    private var remainderNs = 0.0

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
                    remainderNs = 0.0
                    val interval = getIntervalNanos()
                    val baseTime = if (triggerMessage.time == ScoreTime.Zero) ScoreClock.now() else triggerMessage.time
                    val stepNs = interval
                    val delayNs = if (stepNs.isFinite()) stepNs.roundToLong().coerceAtLeast(1_000_000L) else 500_000_000L
                    remainderNs = if (stepNs.isFinite()) stepNs - delayNs else 0.0
                    scheduleNext(baseTime + ScoreTime(delayNs), generation)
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

    private fun getIntervalNanos(): Double {
        val rawTempo = tempo.getDoubleValue(120.0)
        val t = if (rawTempo.isFinite()) rawTempo.coerceAtLeast(1.0) else 120.0
        val rawDiv = getDivisionValue(division)
        val divVal = if (rawDiv.isFinite() && rawDiv > 0.0) rawDiv else 1.0
        val interval = divVal * 60_000_000_000.0 / t
        return if (interval.isFinite()) interval.coerceIn(1_000_000.0, MAX_INTERVAL_NS) else 500_000_000.0
    }

    fun getDivisionValue(div: String): Double {
        val normalized = div.replace('/', ':')
        return when (normalized) {
            "1:4" -> 4.0
            "1:3" -> 3.0
            "1:2" -> 2.0
            "1:1" -> 1.0
            "2:1" -> 0.5
            "8:3" -> 3.0 / 8.0
            "4:1" -> 0.25
            "16:3" -> 3.0 / 16.0
            "8:1" -> 0.125
            "16:1" -> 1.0 / 16.0
            "32:1" -> 1.0 / 32.0
            "3:1" -> 1.0 / 3.0
            "6:1" -> 1.0 / 6.0
            "12:1" -> 1.0 / 12.0
            "5:1" -> 0.2
            "10:1" -> 0.1
            else -> {
                val parts = normalized.split(':')
                if (parts.size == 2) {
                    val num = parts[0].toDoubleOrNull() ?: 1.0
                    val den = parts[1].toDoubleOrNull() ?: 1.0
                    if (num.isFinite() && den.isFinite() && num > 0.0 && den > 0.0) den / num else 1.0
                } else 1.0
            }
        }
    }

    companion object {
        private const val MAX_INTERVAL_NS = 3_600_000_000_000.0

        fun normalizeDivision(div: String): String {
            return div.replace('/', ':')
        }

        fun reverseDivision(div: String): String {
            val delimiter = if (div.contains(':')) ':' else if (div.contains('/')) '/' else null
            return if (delimiter != null) {
                val parts = div.split(delimiter)
                if (parts.size == 2) {
                    "${parts[1]}:${parts[0]}"
                } else {
                    div.replace('/', ':')
                }
            } else {
                div
            }
        }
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
        val interval = getIntervalNanos()
        if (!remainderNs.isFinite()) remainderNs = 0.0
        val stepNs = interval + remainderNs
        val delayNs = if (stepNs.isFinite()) stepNs.roundToLong().coerceAtLeast(1_000_000L) else 500_000_000L
        remainderNs = if (stepNs.isFinite()) stepNs - delayNs else 0.0
        scheduleNext(fireTime + ScoreTime(delayNs), generation)
    }
}
