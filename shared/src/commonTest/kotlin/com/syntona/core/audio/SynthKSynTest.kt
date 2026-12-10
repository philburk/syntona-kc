package com.syntona.core.audio

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class SynthKSynTest {

    @Test
    fun testSleepUntilTimeReturnsImmediatelyWhenSynthStopped() = runBlocking {
        assertFalse(SynthKSyn.synth.isRunning)
        withTimeout(1_000L) {
            SynthKSyn.sleepUntilTime(SynthKSyn.currentTime + 10.0)
        }
    }

    @Test
    fun testSleepUntilTimeExitsWhenSynthStopsMidSleep() = runBlocking {
        var running = true
        val stopper = launch {
            delay(20L)
            running = false
        }
        try {
            withTimeout(1_000L) {
                SynthKSyn.sleepUntilTimeWith(
                    time = 10.0,
                    isRunning = { running },
                    currentTimeProvider = { 0.0 },
                )
            }
            assertFalse(running)
        } finally {
            stopper.cancel()
        }
    }

    @Test
    fun testSleepUntilTimeCompletesWhenTimeReached() = runBlocking {
        var now = 0.0
        var reached = false
        val advancer = launch {
            delay(20L)
            now = 0.05
            reached = true
        }
        try {
            withTimeout(1_000L) {
                SynthKSyn.sleepUntilTimeWith(
                    time = 0.03,
                    isRunning = { true },
                    currentTimeProvider = { now },
                )
            }
            assertTrue(reached)
        } finally {
            advancer.cancel()
        }
    }

    @Test
    fun testSleepUntilTimeIgnoresNonFiniteTime() = runBlocking {
        withTimeout(1_000L) {
            SynthKSyn.sleepUntilTimeWith(Double.NaN, isRunning = { true }, currentTimeProvider = { 0.0 })
            SynthKSyn.sleepUntilTimeWith(Double.POSITIVE_INFINITY, isRunning = { true }, currentTimeProvider = { 0.0 })
            SynthKSyn.sleepUntilTimeWith(Double.NEGATIVE_INFINITY, isRunning = { true }, currentTimeProvider = { 0.0 })
        }
    }
}
