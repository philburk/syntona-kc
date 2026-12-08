package com.syntona.core.audio

import androidx.compose.runtime.snapshots.Snapshot
import com.softsynth.ksyn.KSyn
import com.softsynth.ksyn.io.AudioFifo
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class KSynRecorderTest {

    @Test
    fun audioThreadWriteAndOverflowDoesNotTouchComposeSnapshot() = runBlocking {
        val testScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val sinkRef = AtomicReference<RecordingSink?>(null)
        val secondBlockWriting = CompletableDeferred<Unit>()
        val writerPauseGate = CompletableDeferred<Unit>()
        val closeCount = AtomicInteger(0)
        val samplesWritten = AtomicInteger(0)

        val controller = KSynRecorderController(
            sampleRateProvider = { 48000 },
            attachSink = { sink -> sinkRef.set(sink) },
            detachSink = { sink -> sinkRef.compareAndSet(sink, null) },
            writerFactory = { _, _ ->
                object : RecordingSampleWriter {
                    override fun writeSamples(samples: FloatArray, count: Int) {
                        val total = samplesWritten.addAndGet(count)
                        if (total >= 128 && !secondBlockWriting.isCompleted) {
                            secondBlockWriting.complete(Unit)
                            // Hold the writer thread while the simulated audio thread overflows the FIFO.
                            runBlocking {
                                writerPauseGate.await()
                            }
                        }
                    }

                    override fun close() {
                        closeCount.incrementAndGet()
                    }
                }
            },
            scope = testScope,
            fifoCapacitySamples = 256,
            pollDelayMs = 5L
        )

        try {
            assertTrue(controller.startRecording("overflow.wav"))
            val sink = withTimeout(2000L) {
                while (sinkRef.get() == null) {
                    delay(2)
                }
                sinkRef.get()!!
            }

            // Write first 64-sample block so recorder activates the sink after writeSamples returns.
            sink.writeFromAudioThread(FloatArray(64) { 0.25f })
            withTimeout(2000L) {
                while (!sink.isActive) {
                    delay(2)
                }
            }

            // Write second 64-sample block and pause inside writeSamples so overflow happens cleanly.
            sink.writeFromAudioThread(FloatArray(64) { 0.25f })
            withTimeout(2000L) { secondBlockWriting.await() }

            // Now fill + overflow the 256-sample FIFO from the simulated audio thread while observing
            // any Compose snapshot reads or writes.
            val readCount = AtomicInteger(0)
            val writeCount = AtomicInteger(0)
            val globalWriteCount = AtomicInteger(0)
            val observerHandle = Snapshot.registerGlobalWriteObserver {
                globalWriteCount.incrementAndGet()
            }
            try {
                val overflowBuffer = FloatArray(128) { 0.5f }
                Snapshot.observe(
                    readObserver = { readCount.incrementAndGet() },
                    writeObserver = { writeCount.incrementAndGet() }
                ) {
                    repeat(4) {
                        sink.writeFromAudioThread(overflowBuffer)
                    }
                }
            } finally {
                observerHandle.dispose()
            }

            assertEquals(0, readCount.get(), "Audio thread must not read Compose snapshot state")
            assertEquals(0, writeCount.get(), "Audio thread must not write Compose snapshot state")
            assertEquals(0, globalWriteCount.get(), "Audio thread must not trigger Compose snapshot invalidations")
            assertTrue(sink.hasSkippedSamples)

            writerPauseGate.complete(Unit)
            controller.stopRecordingAndJoin()

            assertTrue(controller.hasSkippedSamples)
            assertFalse(controller.isRecording)
            assertFalse(controller.isRecordingActive)
            assertEquals(1, closeCount.get())
            assertNull(sinkRef.get())
        } finally {
            writerPauseGate.complete(Unit)
            testScope.cancel()
        }
    }

    @Test
    fun stopAndImmediateRestartDoesNotOverlapOrClobberSink() = runBlocking {
        val testScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val sinkRef = AtomicReference<RecordingSink?>(null)
        val writerCreatedCount = AtomicInteger(0)
        val writerClosedCount = AtomicInteger(0)
        val concurrentWriters = AtomicInteger(0)
        val maxConcurrentWriters = AtomicInteger(0)
        val blockDrainStarted = CompletableDeferred<Unit>()
        val releaseDrain = CompletableDeferred<Unit>()
        val firstWriteStarted = CompletableDeferred<Unit>()
        val releaseFirstWrite = CompletableDeferred<Unit>()

        val controller = KSynRecorderController(
            sampleRateProvider = { 48000 },
            attachSink = { sink -> sinkRef.set(sink) },
            detachSink = { sink -> sinkRef.compareAndSet(sink, null) },
            writerFactory = { path, _ ->
                val writerIndex = writerCreatedCount.incrementAndGet()
                val active = concurrentWriters.incrementAndGet()
                maxConcurrentWriters.updateAndGet { maxOf(it, active) }
                val calls = AtomicInteger(0)
                object : RecordingSampleWriter {
                    override fun writeSamples(samples: FloatArray, count: Int) {
                        val callNum = calls.incrementAndGet()
                        if (writerIndex == 1 && path == "first.wav") {
                            if (callNum == 1) {
                                firstWriteStarted.complete(Unit)
                                runBlocking {
                                    releaseFirstWrite.await()
                                }
                            } else if (!blockDrainStarted.isCompleted) {
                                blockDrainStarted.complete(Unit)
                                runBlocking {
                                    releaseDrain.await()
                                }
                            }
                        }
                    }

                    override fun close() {
                        concurrentWriters.decrementAndGet()
                        writerClosedCount.incrementAndGet()
                    }
                }
            },
            scope = testScope,
            fifoCapacitySamples = 256,
            pollDelayMs = 5L
        )

        try {
            assertTrue(controller.startRecording("first.wav"))
            val sink1 = withTimeout(2000L) {
                while (sinkRef.get() == null) {
                    delay(2)
                }
                sinkRef.get()!!
            }

            // Hold recorder inside active write #1, enqueue another block, then request stop so the
            // queued block is guaranteed to be drained inside finally.
            sink1.writeFromAudioThread(FloatArray(32) { 0.1f })
            withTimeout(2000L) { firstWriteStarted.await() }
            controller.stopRecording()
            sink1.writeFromAudioThread(FloatArray(64) { 0.2f })
            releaseFirstWrite.complete(Unit)

            withTimeout(2000L) { blockDrainStarted.await() }

            // While writer 1 is still draining, isRecording remains true and overlapping starts are rejected.
            assertTrue(controller.isRecording)
            assertFalse(controller.startRecording("second.wav"))
            assertEquals(1, writerCreatedCount.get())
            assertNull(sinkRef.get())

            // Verify KSynAudioBridge ownership guard: clearing a stale sink never clears a newer one.
            val bridge = KSynAudioBridge(KSyn.createSynthesizer())
            val staleSink = RecordingSink(AudioFifo().apply { allocate(64) })
            val newerSink = RecordingSink(AudioFifo().apply { allocate(64) })
            bridge.recordingSink = newerSink
            bridge.clearRecordingSinkIfMatches(staleSink)
            assertSame(newerSink, bridge.recordingSink)
            bridge.clearRecordingSinkIfMatches(newerSink)
            assertNull(bridge.recordingSink)

            // Let drain finish and verify clean shutdown before starting the second recording.
            releaseDrain.complete(Unit)
            controller.stopRecordingAndJoin()

            assertFalse(controller.isRecording)
            assertEquals(1, writerClosedCount.get())

            assertTrue(controller.startRecording("second.wav"))
            withTimeout(2000L) {
                while (sinkRef.get() == null) {
                    delay(2)
                }
            }
            assertEquals(2, writerCreatedCount.get())
            assertEquals(1, maxConcurrentWriters.get())

            controller.stopRecordingAndJoin()
            assertFalse(controller.isRecording)
            assertEquals(2, writerClosedCount.get())
        } finally {
            releaseFirstWrite.complete(Unit)
            releaseDrain.complete(Unit)
            testScope.cancel()
        }
    }

    @Test
    fun drainWriteExceptionStillClosesWriterAndResetsState() = runBlocking {
        val testScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val sinkRef = AtomicReference<RecordingSink?>(null)
        val writerCreatedCount = AtomicInteger(0)
        val closedCount = AtomicInteger(0)
        val firstWriteStarted = CompletableDeferred<Unit>()
        val releaseFirstWrite = CompletableDeferred<Unit>()
        val drainWriteAttempted = AtomicInteger(0)

        val controller = KSynRecorderController(
            sampleRateProvider = { 48000 },
            attachSink = { sink -> sinkRef.set(sink) },
            detachSink = { sink -> sinkRef.compareAndSet(sink, null) },
            writerFactory = { _, _ ->
                val idx = writerCreatedCount.incrementAndGet()
                val calls = AtomicInteger(0)
                object : RecordingSampleWriter {
                    override fun writeSamples(samples: FloatArray, count: Int) {
                        val callNum = calls.incrementAndGet()
                        if (idx == 1) {
                            if (callNum == 1) {
                                firstWriteStarted.complete(Unit)
                                runBlocking {
                                    releaseFirstWrite.await()
                                }
                            } else {
                                drainWriteAttempted.incrementAndGet()
                                throw RuntimeException("disk full during drain")
                            }
                        }
                    }

                    override fun close() {
                        closedCount.incrementAndGet()
                    }
                }
            },
            scope = testScope,
            fifoCapacitySamples = 256,
            pollDelayMs = 5L
        )

        try {
            assertTrue(controller.startRecording("fail_drain.wav"))
            val sink = withTimeout(2000L) {
                while (sinkRef.get() == null) {
                    delay(2)
                }
                sinkRef.get()!!
            }

            sink.writeFromAudioThread(FloatArray(32) { 0.1f })
            withTimeout(2000L) { firstWriteStarted.await() }

            // Detach and request stop while paused on write #1, then queue samples for finally drain.
            controller.stopRecording()
            sink.writeFromAudioThread(FloatArray(64) { 0.2f })
            releaseFirstWrite.complete(Unit)
            controller.stopRecordingAndJoin()

            assertEquals(1, drainWriteAttempted.get())
            assertEquals(1, closedCount.get(), "close() must still run if drain writeSamples throws")
            assertNull(sinkRef.get())
            assertFalse(controller.isRecording)
            assertFalse(controller.isRecordingActive)

            // Subsequent recording succeeds (mutex released).
            assertTrue(controller.startRecording("after_fail.wav"))
            controller.stopRecordingAndJoin()
            assertEquals(2, writerCreatedCount.get())
            assertEquals(2, closedCount.get())
            assertFalse(controller.isRecording)
        } finally {
            releaseFirstWrite.complete(Unit)
            testScope.cancel()
        }
    }

    @Test
    fun writerFactoryExceptionCleansUpAndReleasesLock() = runBlocking {
        val testScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val sinkRef = AtomicReference<RecordingSink?>(null)
        val attempts = AtomicInteger(0)
        val closedCount = AtomicInteger(0)

        val controller = KSynRecorderController(
            sampleRateProvider = { 48000 },
            attachSink = { sink -> sinkRef.set(sink) },
            detachSink = { sink -> sinkRef.compareAndSet(sink, null) },
            writerFactory = { _, _ ->
                val attempt = attempts.incrementAndGet()
                if (attempt == 1) {
                    throw RuntimeException("cannot open WAV file")
                }
                object : RecordingSampleWriter {
                    override fun writeSamples(samples: FloatArray, count: Int) {}
                    override fun close() {
                        closedCount.incrementAndGet()
                    }
                }
            },
            scope = testScope,
            fifoCapacitySamples = 256,
            pollDelayMs = 5L
        )

        try {
            assertTrue(controller.startRecording("bad_open.wav"))
            withTimeout(2000L) {
                while (controller.isRecording) {
                    delay(5)
                }
            }

            assertNull(sinkRef.get())
            assertFalse(controller.isRecording)
            assertFalse(controller.isRecordingActive)
            assertEquals(0, closedCount.get())

            // Mutex must be released so a follow-up recording can start and close cleanly.
            assertTrue(controller.startRecording("good_open.wav"))
            controller.stopRecordingAndJoin()
            assertEquals(2, attempts.get())
            assertEquals(1, closedCount.get())
            assertFalse(controller.isRecording)
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun oddSampleCountInFifoWritesOnlyStereoAlignedEvenSampleCounts() = runBlocking {
        val testScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val sinkRef = AtomicReference<RecordingSink?>(null)
        val writtenCounts = mutableListOf<Int>()
        val totalWritten = AtomicInteger(0)

        val controller = KSynRecorderController(
            sampleRateProvider = { 48000 },
            attachSink = { sink -> sinkRef.set(sink) },
            detachSink = { sink -> sinkRef.compareAndSet(sink, null) },
            writerFactory = { _, _ ->
                object : RecordingSampleWriter {
                    override fun writeSamples(samples: FloatArray, count: Int) {
                        synchronized(writtenCounts) { writtenCounts.add(count) }
                        totalWritten.addAndGet(count)
                    }

                    override fun close() {}
                }
            },
            scope = testScope,
            fifoCapacitySamples = 256,
            pollDelayMs = 5L
        )

        try {
            assertTrue(controller.startRecording("odd_samples.wav"))
            val sink = withTimeout(2000L) {
                while (sinkRef.get() == null) delay(2)
                sinkRef.get()!!
            }

            // Push an odd number of samples (65) into the FIFO.
            sink.writeFromAudioThread(FloatArray(65) { 0.25f })
            withTimeout(2000L) {
                while (totalWritten.get() < 64) delay(2)
            }

            controller.stopRecordingAndJoin()
            assertEquals(64, totalWritten.get(), "Odd trailing sample must not be written to stereo WAV")
            synchronized(writtenCounts) {
                assertTrue(writtenCounts.all { it % 2 == 0 }, "Every writeSamples chunk must be stereo-aligned, got $writtenCounts")
            }
        } finally {
            testScope.cancel()
        }
    }
}
