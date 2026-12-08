package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.softsynth.ksyn.util.SampleLoader
import com.syntona.core.audio.AudioSettings
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.audio.WavFileWriter
import com.syntona.util.SegmentedFloatArray
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.editor.readBinaryFileDirect
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.EngineAware
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AudioOutputJack
import com.syntona.dataflow.model.CommandJack
import com.syntona.dataflow.model.SequentialDataOutputJack
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.OutputJack
import com.syntona.unitgen.Recorder

/**
 * Records the audio arriving at "in" and plays it back to "out", driven by the record, play,
 * pause and rewind buttons.
 *
 * While recording, a repeating task on the engine coroutine refills the recording's segment pool
 * so that the audio thread can grow the recording without allocating.
 */
class RecorderModule : Module("recorder"), EngineAware {
    override val isAllowedInPolyPatch: Boolean
        get() = false

    val unit = Recorder()

    val input: AudioInputJack
    val amplitude: AudioInputJack
    val latencyMillis: InputJack
    val recordIn: CommandJack
    val playIn: CommandJack
    val pauseIn: CommandJack
    val rewindIn: CommandJack
    val output: AudioOutputJack
    val dataOutput: SequentialDataOutputJack
    val durationOutput: OutputJack
    var filePath: String? by mutableStateOf(null)
    val fileName: String?
        get() = filePath?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }
    var isLoadedFromFile: Boolean by mutableStateOf(false)

    private var engine: DataFlowEngine? = null
    private var replenishEvent: ScheduledEvent? = null
    private var pendingStopEvent: ScheduledEvent? = null

    val latencySeconds: Double
        get() = latencyMillis.getClippedDoubleValue() * 0.001

    val displayCursorSeconds: Double
        get() = if (isLoadedFromFile) unit.cursorSeconds else (unit.cursorSeconds - latencySeconds).coerceAtLeast(0.0)

    init {
        SynthKSyn.synth.add(unit)
        if (unit.isStartRequired) unit.start()

        input = addAudioInput("in", unit.input, 0)
        amplitude = addAudioInput("amplitude", unit.amplitude, 0)
        latencyMillis = addInput("latencyMs").also {
            it.min = 0.0
            it.max = 1000.0
            val measuredFrames = AudioSettings.measuredLatencyForActiveDevices()
            val initialMs = if (measuredFrames >= 0 && unit.frameRate > 0.0) {
                measuredFrames * 1000.0 / unit.frameRate
            } else {
                0.0
            }
            it.setValue(initialMs)
        }
        recordIn = addCommandInput("record")
        playIn = addCommandInput("play")
        pauseIn = addCommandInput("pause")
        rewindIn = addCommandInput("rewind")
        output = addAudioOutput("out", unit.output, 0)
        dataOutput = addSequentialDataOutput("data")
        durationOutput = addOutput("durationMs")

        // Fill the pool up front so the first record does not have to allocate.
        unit.replenish()
        sendData()
    }

    /** Sends the recording's length, in milliseconds, to "durationMs" and the recording to "data". */
    fun sendData(data: SegmentedFloatArray = unit.recording) {
        sendDuration(data)
        dataOutput.send(Message.SequentialDataMessage(ScoreClock.now(), data))
    }

    private fun sendDuration(data: SegmentedFloatArray = unit.recording) {
        val rate = if (unit.frameRate > 0.0) unit.frameRate else SynthKSyn.synth.frameRate.toDouble()
        val durationMs = if (rate > 0.0) data.length * 1000.0 / rate else 0.0
        durationOutput.send(Message.FloatValue(ScoreTime.Zero, durationMs))
    }

    override fun setEngine(engine: DataFlowEngine) {
        this.engine = engine
    }

    override fun execute(triggerMessage: Message) {
        when {
            recordIn.isKicked -> {
                isLoadedFromFile = false
                pendingStopEvent?.cancel()
                pendingStopEvent = null
                val newRecording = unit.record(fromZero = true)
                startReplenishing()
                sendData(newRecording)
            }
            playIn.isKicked -> {
                pendingStopEvent?.cancel()
                pendingStopEvent = null
                val wasRecording = unit.isRecording
                val latencyFrames = if (isLoadedFromFile) 0 else (latencySeconds * unit.frameRate).toInt()
                if (unit.cursor >= unit.length || unit.cursor <= latencyFrames) {
                    unit.seek(latencyFrames)
                }
                unit.play()
                if (wasRecording) sendData()
            }
            pauseIn.isKicked -> {
                pendingStopEvent?.cancel()
                pendingStopEvent = null
                val latencyNs = if (isLoadedFromFile) 0L else (latencySeconds * 1_000_000_000.0).toLong()
                val e = engine
                if (unit.isRecording && latencyNs > 0L && e != null) {
                    val fireTime = triggerMessage.time + ScoreTime(latencyNs)
                    pendingStopEvent = e.schedule(fireTime) {
                        pendingStopEvent = null
                        unit.pause()
                        // The recording kept growing until now, so its length has changed.
                        sendDuration()
                    }
                } else {
                    unit.pause()
                }
                sendData()
            }
            rewindIn.isKicked -> {
                pendingStopEvent?.cancel()
                pendingStopEvent = null
                val latencyFrames = if (isLoadedFromFile) 0 else (latencySeconds * unit.frameRate).toInt()
                unit.seek(latencyFrames)
            }
        }
    }

    fun loadWav(bytes: ByteArray, path: String? = null): Boolean {
        return try {
            val loaded = SampleLoader.loadFloatSample(bytes).toMono()
            val frames = loaded.numFrames
            val newRecording = SegmentedFloatArray(unit.segmentSize, unit.poolCapacity).apply {
                frameRate = loaded.frameRate
            }
            if (frames > 0) {
                val chunkBuf = FloatArray(minOf(frames, newRecording.segmentSize))
                var offset = 0
                while (offset < frames) {
                    val chunk = minOf(frames - offset, chunkBuf.size)
                    loaded.read(offset, chunkBuf, 0, chunk)
                    newRecording.extend(chunk)
                    newRecording.write(offset, chunkBuf, 0, chunk)
                    offset += chunk
                }
                newRecording.replenish()
            }
            unit.loadRecording(newRecording)
            isLoadedFromFile = true
            if (path != null) filePath = path
            sendData(newRecording)
            true
        } catch (e: Exception) {
            println("Failed to load WAV into RecorderModule: ${e.message}")
            false
        }
    }

    fun loadWavFile(path: String): Boolean {
        filePath = path
        val bytes = readBinaryFileDirect(path)
        if (bytes != null) {
            return loadWav(bytes, path)
        }
        return false
    }

    fun saveWavFile(path: String): Boolean {
        return try {
            val rec = unit.recording
            val recLength = rec.length
            val startFrame = if (isLoadedFromFile) 0 else (latencySeconds * unit.frameRate).toInt().coerceIn(0, recLength)
            val count = recLength - startFrame
            val sampleRate = if (unit.frameRate > 0.0) unit.frameRate.toInt() else SynthKSyn.synth.frameRate
            val writer = WavFileWriter(path, sampleRate, 1)
            try {
                if (count > 0) {
                    val chunkBuf = FloatArray(minOf(count, rec.segmentSize))
                    var offset = 0
                    while (offset < count) {
                        val chunk = minOf(count - offset, chunkBuf.size)
                        rec.read(startFrame + offset, chunkBuf, 0, chunk)
                        writer.writeSamples(chunkBuf, chunk)
                        offset += chunk
                    }
                }
            } finally {
                writer.close()
            }
            filePath = path
            true
        } catch (e: Exception) {
            println("Failed to save WAV from RecorderModule: ${e.message}")
            false
        }
    }

    /**
     * Keeps the segment pool topped up while recording. Scheduling happens on the engine
     * coroutine, so this must only be started from [execute] or from a scheduled event.
     */
    private fun startReplenishing() {
        if (replenishEvent != null) return
        scheduleReplenish()
    }

    private fun scheduleReplenish() {
        val e = engine ?: return
        replenishEvent = e.schedule(ScoreClock.now() + ScoreTime(REPLENISH_PERIOD_NS)) {
            replenishEvent = null
            unit.replenish()
            // Recording may have been paused, or have stopped on its own, since the last refill.
            if (unit.isRecording) scheduleReplenish()
        }
    }

    override fun onDetached() {
        replenishEvent?.cancel()
        replenishEvent = null
        pendingStopEvent?.cancel()
        pendingStopEvent = null
        unit.pause()
        if (unit.isStartRequired && unit.synthesisEngine != null) unit.stop()
    }

    override fun onReattached() {
        if (unit.isStartRequired && unit.synthesisEngine != null) unit.start()
    }

    override fun teardown() {
        replenishEvent?.cancel()
        replenishEvent = null
        pendingStopEvent?.cancel()
        pendingStopEvent = null
        unit.pause()
        if (unit.isStartRequired) unit.stop()
        SynthKSyn.synth.remove(unit)
        super.teardown()
    }

    companion object {
        /**
         * A default segment holds about 85 ms of audio at 48 kHz, so refilling this often keeps
         * the pool far ahead of demand. Refilling a full pool does nothing, so this is cheap.
         */
        private const val REPLENISH_PERIOD_NS = 20_000_000L
    }
}
