package com.syntona.core.audio

import com.syntona.util.LatencyAnalyzer
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class LatencyMeasurementTest {

    private val sampleRate = 48000

    private fun fillLoopback(analyzer: LatencyAnalyzer, delayFrames: Int) {
        val limit = analyzer.totalFrames + delayFrames + sampleRate
        val emitted = FloatArray(limit)
        var frame = 0
        while (!analyzer.hasEnoughData() && frame < limit) {
            val echoed = if (frame >= delayFrames) emitted[frame - delayFrames] else 0f
            emitted[frame] = analyzer.processFrame(echoed)
            frame++
        }
        assertTrue(analyzer.hasEnoughData(), "analyzer never filled its recording buffer")
    }

    @Test
    fun testCancelWhileRecordingResetsStatusAndAllowsRetry() = runTest {
        LatencyMeasurement.clear()
        try {
            var installed: LatencyAnalyzer? = null
            var cleared = 0
            val job = launch {
                LatencyMeasurement.measureWith(
                    supported = true,
                    hasInputBridge = true,
                    sampleRate = sampleRate,
                    inputName = "in",
                    outputName = "out",
                    installAnalyzer = { installed = it },
                    clearAnalyzer = { cleared++ }
                )
            }

            // Wait until measureWith enters polling and is RUNNING
            while (installed == null || !LatencyMeasurement.isRunning) {
                delay(10)
            }
            val activeAnalyzer = checkNotNull(installed)
            // Feed a few partial frames so progress advances > 0 before cancelling
            repeat(sampleRate / 2) {
                activeAnalyzer.processFrame(0f)
            }

            job.cancelAndJoin()

            assertEquals(LatencyMeasurement.Status.IDLE, LatencyMeasurement.status)
            assertFalse(LatencyMeasurement.isRunning)
            assertEquals(0f, LatencyMeasurement.progress)
            assertEquals(1, cleared)

            // Subsequent attempt is not locked out (e.g. unsupported cleanly transitions to FAILED)
            LatencyMeasurement.measureWith(
                supported = false,
                hasInputBridge = false,
                sampleRate = sampleRate,
                inputName = "in",
                outputName = "out",
                installAnalyzer = {},
                clearAnalyzer = {}
            )
            assertEquals(LatencyMeasurement.Status.FAILED, LatencyMeasurement.status)
        } finally {
            LatencyMeasurement.clear()
        }
    }

    @Test
    fun testAnalyzeRunsOnAnalyzeDispatcherAndMeasuresLoopbackLatency() = runTest {
        LatencyMeasurement.clear()
        try {
            var dispatchedToAnalyzer = false
            val recordingDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    dispatchedToAnalyzer = true
                    Dispatchers.Default.dispatch(context, block)
                }
            }
            var cleared = 0
            var measuredFrames = -1

            LatencyMeasurement.measureWith(
                supported = true,
                hasInputBridge = true,
                sampleRate = sampleRate,
                inputName = "TestIn",
                outputName = "TestOut",
                installAnalyzer = { analyzer -> fillLoopback(analyzer, delayFrames = 480) },
                clearAnalyzer = { cleared++ },
                analyzeDispatcher = recordingDispatcher,
                onLatencyMeasured = { _, _, frames -> measuredFrames = frames }
            )

            assertTrue(dispatchedToAnalyzer, "analyze() should be dispatched onto analyzeDispatcher")
            assertEquals(1, cleared)
            assertEquals(LatencyMeasurement.Status.SUCCEEDED, LatencyMeasurement.status)
            assertEquals(480, LatencyMeasurement.result?.latencyFrames)
            assertEquals(480, measuredFrames)
            assertEquals("TestIn", LatencyMeasurement.measuredInputName)
            assertEquals("TestOut", LatencyMeasurement.measuredOutputName)
        } finally {
            LatencyMeasurement.clear()
        }
    }

    @Test
    fun testCancelDuringAnalysisResetsStatusToIdle() = runTest {
        LatencyMeasurement.clear()
        try {
            var cleared = 0
            var jobToCancel: Job? = null
            val cancelingDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    jobToCancel?.cancel()
                    Dispatchers.Default.dispatch(context, block)
                }
            }

            val job = launch {
                LatencyMeasurement.measureWith(
                    supported = true,
                    hasInputBridge = true,
                    sampleRate = sampleRate,
                    inputName = "in",
                    outputName = "out",
                    installAnalyzer = { analyzer -> fillLoopback(analyzer, delayFrames = 480) },
                    clearAnalyzer = { cleared++ },
                    analyzeDispatcher = cancelingDispatcher
                )
            }
            jobToCancel = job
            job.join()

            assertEquals(1, cleared)
            assertEquals(LatencyMeasurement.Status.IDLE, LatencyMeasurement.status)
            assertFalse(LatencyMeasurement.isRunning)
            assertEquals(0f, LatencyMeasurement.progress)
        } finally {
            LatencyMeasurement.clear()
        }
    }

    @Test
    fun testFormatConfidence() {
        assertEquals("1.00", LatencyMeasurement.formatConfidence(1.0))
        assertEquals("1.00", LatencyMeasurement.formatConfidence(0.996))
        assertEquals("0.05", LatencyMeasurement.formatConfidence(0.05))
        assertEquals("0.42", LatencyMeasurement.formatConfidence(0.42))
        assertEquals("0.00", LatencyMeasurement.formatConfidence(0.0))
        assertEquals("0.00", LatencyMeasurement.formatConfidence(-0.001))
        assertEquals("-0.05", LatencyMeasurement.formatConfidence(-0.05))
        assertEquals("-1.25", LatencyMeasurement.formatConfidence(-1.25))
        assertEquals("0.00", LatencyMeasurement.formatConfidence(Double.NaN))
        assertEquals("0.00", LatencyMeasurement.formatConfidence(Double.POSITIVE_INFINITY))
        assertEquals("0.00", LatencyMeasurement.formatConfidence(Double.NEGATIVE_INFINITY))
    }
}
