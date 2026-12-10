package com.syntona.dataflow.modules

import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.EngineAware
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AudioOutputJack
import com.syntona.dataflow.model.CommandJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.OutputJack
import com.syntona.unitgen.ZeroCrossingDetector
import kotlin.concurrent.Volatile

/**
 * A Syntona module that detects positive zero crossings of an audio signal.
 *
 * Provides:
 * - "in" (AudioInputJack): The incoming audio signal.
 * - "out" (AudioOutputJack): Audio-rate impulse signal (1.0f on crossing sample, 0.0f otherwise).
 * - "hysteresis" (AudioInputJack): Threshold required to re-arm and trigger, preventing chatter.
 * - "holdOffMs" (AudioInputJack): Minimum duration in milliseconds between triggers (min 10.0 ms, default 40.0 ms).
 * - "reset" (CommandJack): Resets the internal counter and state.
 * - "trigger" (OutputJack): Control-rate event output that sends a [Message.FloatValue]
 *   containing the synth timestamp (in seconds) of each detected crossing, or `0.0` on reset.
 */
class ZeroCrossingModule : Module("zeroCrossing"), EngineAware {

    override val isAllowedInPolyPatch: Boolean
        get() = false

    val detector = ZeroCrossingDetector()

    val input: AudioInputJack
    val output: AudioOutputJack
    val hysteresis: AudioInputJack
    val holdOffMs: AudioInputJack
    val resetIn: CommandJack
    val trigger: OutputJack

    @Volatile
    private var engine: DataFlowEngine? = null

    @Volatile
    private var pollingActive = true

    // Accessed only on the engine thread.
    private var pollGeneration = 0L
    private var pendingPollEvent: ScheduledEvent? = null

    init {
        SynthKSyn.synth.add(detector)
        if (detector.isStartRequired) {
            detector.start()
        }

        input = addAudioInput("in", detector.input, 0)
        hysteresis = addAudioInput("hysteresis", detector.hysteresis, 0).also {
            it.min = 0.0
            it.max = 1.0
            it.setValue(0.01)
        }
        holdOffMs = addAudioInput("holdOffMs", detector.holdOffMs, 0).also {
            it.min = 10.0
            it.max = 1000.0
            it.setValue(40.0)
        }
        resetIn = addCommandInput("reset")
        output = addAudioOutput("out", detector.output, 0)
        trigger = addOutput("trigger")
    }

    override fun setEngine(engine: DataFlowEngine) {
        val previous = this.engine
        if (previous != null && previous !== engine) {
            stopPolling(previous)
        }
        this.engine = engine
        if (pollingActive) {
            startPolling(engine)
        }
    }

    internal fun drainPendingCrossings(eventTime: ScoreTime = ScoreClock.now()): Int {
        var emitted = 0
        while (emitted < MAX_CROSSINGS_PER_POLL) {
            val synthTime = detector.pollCrossing()
            if (synthTime.isNaN()) break
            trigger.send(Message.FloatValue(eventTime, synthTime))
            emitted++
        }
        return emitted
    }

    private fun startPolling(targetEngine: DataFlowEngine) {
        targetEngine.post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() {
                if (!pollingActive || engine !== targetEngine) return
                val generation = ++pollGeneration
                scheduleNextPoll(targetEngine, generation)
            }
            override fun undo() {}
        })
    }

    private fun stopPolling(targetEngine: DataFlowEngine) {
        targetEngine.post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() {
                pollGeneration++
                pendingPollEvent?.cancel()
                pendingPollEvent = null
            }
            override fun undo() {}
        })
    }

    private fun scheduleNextPoll(targetEngine: DataFlowEngine, generation: Long) {
        if (!pollingActive || generation != pollGeneration || engine !== targetEngine) return
        pendingPollEvent?.cancel()
        val fireTime = ScoreClock.now() + ScoreTime(POLL_INTERVAL_NS)
        pendingPollEvent = targetEngine.schedule(fireTime) { onPollTick(targetEngine, generation) }
    }

    private fun onPollTick(targetEngine: DataFlowEngine, generation: Long) {
        if (!pollingActive || generation != pollGeneration || engine !== targetEngine) return
        pendingPollEvent = null
        drainPendingCrossings(ScoreClock.now())
        if (!pollingActive || generation != pollGeneration || engine !== targetEngine) return
        scheduleNextPoll(targetEngine, generation)
    }

    override fun execute(triggerMessage: Message) {
        if (resetIn.isKicked) {
            detector.clearCrossings()
            detector.reset()
            trigger.send(Message.FloatValue(triggerMessage.time, 0.0))
        }
    }

    override fun onDetached() {
        pollingActive = false
        engine?.let { stopPolling(it) }
        if (detector.isStartRequired && detector.synthesisEngine != null) detector.stop()
    }

    override fun onReattached() {
        pollingActive = true
        if (detector.isStartRequired && detector.synthesisEngine != null) detector.start()
        engine?.let { startPolling(it) }
    }

    override fun teardown() {
        pollingActive = false
        engine?.let { stopPolling(it) }
        detector.onZeroCrossing = null
        detector.stop()
        SynthKSyn.synth.remove(detector)
        super.teardown()
    }

    companion object {
        private const val POLL_INTERVAL_NS = 5_000_000L
        private const val MAX_CROSSINGS_PER_POLL = 64
    }
}
