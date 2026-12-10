package com.syntona.unitgen

import com.softsynth.ksyn.Synthesizer
import com.softsynth.ksyn.ports.UnitInputPort
import com.softsynth.ksyn.ports.UnitOutputPort
import com.softsynth.ksyn.unitgen.UnitGenerator
import kotlin.concurrent.Volatile
import kotlin.math.abs

/**
 * An audio-rate unit generator that detects positive zero crossings with hysteresis.
 *
 * When a positive zero crossing is detected:
 * - Emits an impulse of 1.0f on [output] for that sample (0.0f otherwise).
 * - Increments [count].
 * - Invokes [onZeroCrossing] callback if set.
 *
 * Hysteresis logic:
 * - Arms when input falls below `-hysteresis`.
 * - Fires when armed and input rises above `+hysteresis`.
 * - Disarms immediately upon firing so noise between `-hysteresis` and `+hysteresis`
 *   cannot cause chatter or multiple triggers.
 *
 * An optional [holdOff] duration in seconds enforces a minimum refractory period
 * between triggers.
 */
class ZeroCrossingDetector : UnitGenerator() {

    val input = UnitInputPort("Input")
    val output = UnitOutputPort("Output")
    val hysteresis = UnitInputPort("Hysteresis", 0.01)
    val holdOffMs = UnitInputPort("HoldOffMs", 40.0)

    /** Total number of detected zero crossings since start or last reset. */
    @Volatile
    var count: Long = 0L
        private set

    /**
     * Optional callback invoked synchronously on the audio thread/coroutine when a crossing occurs.
     * Keep any callback allocation-free when used on the audio thread; control-rate consumers should
     * prefer polling [pollCrossing] from the engine thread.
     */
    @Volatile
    var onZeroCrossing: ((synthTime: Double, count: Long) -> Unit)? = null

    private val crossingTimes = DoubleArray(RING_CAPACITY)

    @Volatile
    private var writeIndex: Long = 0L

    @Volatile
    private var readIndex: Long = 0L

    private var armed = false
    private var framesSinceTrigger = Int.MAX_VALUE / 2

    val pendingCrossingCount: Int
        get() = (writeIndex - readIndex).toInt().coerceAtLeast(0)

    /**
     * Dequeues the next buffered crossing timestamp (in seconds) from the SPSC ring buffer,
     * or returns [Double.NaN] if empty. Must only be called from the single consumer thread.
     */
    fun pollCrossing(): Double {
        val r = readIndex
        val w = writeIndex
        if (r >= w) return Double.NaN
        val time = crossingTimes[(r and RING_MASK).toInt()]
        readIndex = r + 1L
        return time
    }

    /** Discards any buffered crossing timestamps. Must only be called from the single consumer thread. */
    fun clearCrossings() {
        readIndex = writeIndex
    }

    init {
        addPort(input)
        addPort(output)
        addPort(hysteresis)
        addPort(holdOffMs)
    }

    override val isStartRequired: Boolean
        get() = true

    private fun applyToAudioThread(action: () -> Unit) {
        val engine = synthesisEngine
        if (engine != null && engine.isRunning) engine.queueCommand(action) else action()
    }

    fun reset() = applyToAudioThread {
        count = 0L
        armed = false
        framesSinceTrigger = Int.MAX_VALUE / 2
    }

    override fun generate() {
        val inSamples = input.getValues()
        val outSamples = output.getValues()
        val hystSamples = hysteresis.getValues()
        val holdOffMsSamples = holdOffMs.getValues()

        val holdOffMsValue = holdOffMsSamples[0].toDouble().coerceAtLeast(0.0)
        val holdOffFrames = ((holdOffMsValue * 0.001) * frameRate).toInt()

        for (i in 0 until Synthesizer.FRAMES_PER_BLOCK) {
            val sample = inSamples[i]
            val h = abs(hystSamples[i])
            var impulse = 0.0f

            if (framesSinceTrigger < Int.MAX_VALUE - 1) {
                framesSinceTrigger++
            }

            if (sample < -h) {
                armed = true
            } else if (armed && sample > h) {
                if (framesSinceTrigger >= holdOffFrames) {
                    impulse = 1.0f
                    count++
                    framesSinceTrigger = 0
                    val frame = (synthesisEngine?.frameCount ?: 0L) + i
                    val time = frame * framePeriod
                    val w = writeIndex
                    if (w - readIndex < RING_CAPACITY) {
                        crossingTimes[(w and RING_MASK).toInt()] = time
                        writeIndex = w + 1L
                    }
                    onZeroCrossing?.invoke(time, count)
                }
                armed = false
            }

            outSamples[i] = impulse
        }
    }

    companion object {
        const val RING_CAPACITY = 256
        private const val RING_MASK = (RING_CAPACITY - 1).toLong()
    }
}
