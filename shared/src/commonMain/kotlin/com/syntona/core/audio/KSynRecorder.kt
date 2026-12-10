package com.syntona.core.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.softsynth.ksyn.io.AudioFifo
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Audio-thread recording tap using plain volatile flags so the real-time audio loop
 * never touches Compose snapshot state.
 */
internal class RecordingSink(val fifo: AudioFifo) {
    @Volatile
    var isActive: Boolean = false

    @Volatile
    var hasSkippedSamples: Boolean = false

    fun writeFromAudioThread(stereoBuffer: FloatArray) {
        if (isActive && !hasSkippedSamples && fifo.available() + stereoBuffer.size > fifo.size()) {
            hasSkippedSamples = true
        }
        fifo.write(stereoBuffer)
    }
}

internal interface RecordingSampleWriter {
    fun writeSamples(samples: FloatArray, count: Int)
    fun close()
}

private class WavFileSampleWriter(
    filePath: String,
    sampleRate: Int
) : RecordingSampleWriter {
    private val writer = WavFileWriter(filePath, sampleRate)

    override fun writeSamples(samples: FloatArray, count: Int) {
        val alignedCount = count and 1.inv()
        if (alignedCount > 0) {
            writer.writeSamples(samples, alignedCount)
        }
    }

    override fun close() {
        writer.close()
    }
}

internal class KSynRecorderController(
    private val sampleRateProvider: () -> Int,
    private val attachSink: (RecordingSink) -> Unit,
    private val detachSink: (RecordingSink) -> Unit,
    private val writerFactory: (filePath: String, sampleRate: Int) -> RecordingSampleWriter,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
    private val fifoCapacitySamples: Int = DEFAULT_FIFO_CAPACITY_SAMPLES,
    private val pollDelayMs: Long = 20L
) {
    var isRecording by mutableStateOf(false)
        private set
    var durationText by mutableStateOf("00:00:000")
        private set
    var maxDurationMinutes by mutableStateOf(3)
    var hasSkippedSamples by mutableStateOf(false)
        private set
    var isRecordingActive by mutableStateOf(false)
        private set

    private class RecordingSession(val sink: RecordingSink) {
        @Volatile
        var stopRequested: Boolean = false

        @Volatile
        var job: Job? = null
    }

    private val recordingMutex = Mutex()

    @Volatile
    private var activeSession: RecordingSession? = null

    fun startRecording(filePath: String): Boolean {
        if (!recordingMutex.tryLock()) return false

        val maxMinutes: Int
        val sampleRate: Int
        val session: RecordingSession
        try {
            maxMinutes = maxDurationMinutes
            sampleRate = sampleRateProvider()
            if (sampleRate <= 0) {
                recordingMutex.unlock()
                return false
            }
            val fifo = AudioFifo().apply {
                allocate(fifoCapacitySamples)
                isReadWaitEnabled = false
                isWriteWaitEnabled = false
            }
            session = RecordingSession(RecordingSink(fifo))
        } catch (t: Throwable) {
            recordingMutex.unlock()
            throw t
        }

        var started = false
        try {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                runRecordingLoop(session, filePath, sampleRate, maxMinutes)
            }
            session.job = job
            activeSession = session
            Snapshot.withMutableSnapshot {
                hasSkippedSamples = false
                isRecordingActive = false
                durationText = ZERO_DURATION_TEXT
                isRecording = true
            }
            started = job.start()
            return started
        } finally {
            if (!started) {
                if (activeSession === session) {
                    activeSession = null
                }
                Snapshot.withMutableSnapshot {
                    isRecordingActive = false
                    isRecording = false
                }
                recordingMutex.unlock()
            }
        }
    }

    fun stopRecording() {
        val session = activeSession ?: return
        session.stopRequested = true
        detachSink(session.sink)
    }

    suspend fun stopRecordingAndJoin() {
        val session = activeSession ?: return
        session.stopRequested = true
        detachSink(session.sink)
        session.job?.join()
    }

    private suspend fun runRecordingLoop(
        session: RecordingSession,
        filePath: String,
        sampleRate: Int,
        maxMinutes: Int
    ) {
        val sink = session.sink
        val fifo = sink.fifo
        var writer: RecordingSampleWriter? = null
        val readBuffer = FloatArray(4096)
        var totalSamplesWritten = 0L
        val maxSamples = maxMinutes.coerceAtLeast(1) * 60L * sampleRate * 2L
        var mirroredActive = false
        var mirroredSkipped = false
        var lastDurationText = ZERO_DURATION_TEXT

        try {
            writer = writerFactory(filePath, sampleRate)
            if (session.stopRequested) {
                return
            }
            attachSink(sink)

            while (currentCoroutineContext().isActive && !session.stopRequested) {
                val available = fifo.available()
                if (available >= 2) {
                    val countToRead = minOf(available, readBuffer.size) and 1.inv()
                    val readCount = fifo.read(readBuffer, 0, countToRead)
                    val alignedRead = readCount and 1.inv()
                    if (alignedRead > 0) {
                        writer.writeSamples(readBuffer, alignedRead)
                        totalSamplesWritten += alignedRead
                        sink.isActive = true

                        val nextDuration = formatDuration(((totalSamplesWritten / 2.0) / sampleRate * 1000).toLong())
                        val nextSkipped = !mirroredSkipped && sink.hasSkippedSamples
                        if (!mirroredActive || nextSkipped || nextDuration != lastDurationText) {
                            Snapshot.withMutableSnapshot {
                                if (!mirroredActive) {
                                    isRecordingActive = true
                                }
                                if (nextSkipped) {
                                    hasSkippedSamples = true
                                }
                                if (nextDuration != lastDurationText) {
                                    durationText = nextDuration
                                }
                            }
                            mirroredActive = true
                            if (nextSkipped) {
                                mirroredSkipped = true
                            }
                            lastDurationText = nextDuration
                        }

                        if (totalSamplesWritten >= maxSamples) {
                            break
                        }
                    }
                } else {
                    if (!mirroredSkipped && sink.hasSkippedSamples) {
                        Snapshot.withMutableSnapshot {
                            hasSkippedSamples = true
                        }
                        mirroredSkipped = true
                    }
                    delay(pollDelayMs)
                }
                yield()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("Error during recording: ${e.message}")
        } finally {
            withContext(NonCancellable) {
                detachSink(sink)

                writer?.let { activeWriter ->
                    try {
                        val maxDrainSamples = fifo.size().toLong() * 2L
                        var drainedSamples = 0L
                        while (drainedSamples < maxDrainSamples) {
                            val remaining = fifo.available()
                            if (remaining < 2) break
                            val countToRead = minOf(remaining, readBuffer.size) and 1.inv()
                            val readCount = fifo.read(readBuffer, 0, countToRead)
                            val alignedRead = readCount and 1.inv()
                            if (alignedRead <= 0) break
                            activeWriter.writeSamples(readBuffer, alignedRead)
                            totalSamplesWritten += alignedRead
                            drainedSamples += alignedRead
                        }
                    } catch (e: Exception) {
                        println("Error draining recording samples: ${e.message}")
                    } finally {
                        try {
                            activeWriter.close()
                        } catch (e: Exception) {
                            println("Error closing WAV writer: ${e.message}")
                        }
                    }
                }

                if (activeSession === session) {
                    activeSession = null
                }

                val finalSkipped = !mirroredSkipped && sink.hasSkippedSamples
                val finalDuration = if (totalSamplesWritten > 0L) {
                    formatDuration(((totalSamplesWritten / 2.0) / sampleRate * 1000).toLong())
                } else {
                    lastDurationText
                }
                Snapshot.withMutableSnapshot {
                    if (finalSkipped) {
                        hasSkippedSamples = true
                    }
                    if (finalDuration != lastDurationText) {
                        durationText = finalDuration
                    }
                    isRecordingActive = false
                    isRecording = false
                }

                recordingMutex.unlock()
            }
        }
    }

    private fun formatDuration(millis: Long): String {
        val min = millis / 60000
        val sec = (millis % 60000) / 1000
        val ms = millis % 1000
        return "${min.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}:${ms.toString().padStart(3, '0')}"
    }

    companion object {
        const val DEFAULT_FIFO_CAPACITY_SAMPLES = 131072
        private const val ZERO_DURATION_TEXT = "00:00:000"
    }
}

object KSynRecorder {
    private val controller = KSynRecorderController(
        sampleRateProvider = { SynthKSyn.ksynAudioBridge.audioBridge?.getSampleRate() ?: 48000 },
        attachSink = { sink -> SynthKSyn.ksynAudioBridge.recordingSink = sink },
        detachSink = { sink -> SynthKSyn.ksynAudioBridge.clearRecordingSinkIfMatches(sink) },
        writerFactory = { filePath, sampleRate -> WavFileSampleWriter(filePath, sampleRate) }
    )

    val isRecording: Boolean
        get() = controller.isRecording

    val durationText: String
        get() = controller.durationText

    var maxDurationMinutes: Int
        get() = controller.maxDurationMinutes
        set(value) {
            controller.maxDurationMinutes = value
        }

    val hasSkippedSamples: Boolean
        get() = controller.hasSkippedSamples

    val isRecordingActive: Boolean
        get() = controller.isRecordingActive

    fun startRecording(filePath: String) {
        controller.startRecording(filePath)
    }

    fun stopRecording() {
        controller.stopRecording()
    }

    suspend fun stopRecordingAndJoin() {
        controller.stopRecordingAndJoin()
    }
}
