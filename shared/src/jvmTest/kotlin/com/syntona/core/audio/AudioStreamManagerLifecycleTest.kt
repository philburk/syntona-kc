package com.syntona.core.audio

import com.softsynth.audiobridge.AudioResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioStreamManagerLifecycleTest {

    private class TestAudioStreamManager(
        private val cleanupDelayMs: Long = 0L,
        private val ignoreCancellationUntilUnblocked: Boolean = false,
    ) : AudioStreamManager() {
        val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val openCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        val unblockCalls = AtomicInteger(0)
        val taskStartCount = AtomicInteger(0)
        val synthStopCount = AtomicInteger(0)
        val concurrentTasks = AtomicInteger(0)
        val maxConcurrentTasks = AtomicInteger(0)

        @Volatile
        var currentTaskEntered: CompletableDeferred<Int>? = null

        @Volatile
        private var unblockSignal: CompletableDeferred<Unit>? = null

        override suspend fun openAudioStreams(context: Any?): AudioResult {
            val id = openCount.incrementAndGet()
            events.add("open #$id")
            return AudioResult.OK
        }

        override fun stopAudioStreamsForUnblock() {
            unblockCalls.incrementAndGet()
            events.add("unblock")
            unblockSignal?.complete(Unit)
        }

        override fun closeAudioStreams() {
            val id = closeCount.incrementAndGet()
            events.add("close #$id")
        }

        override suspend fun onAudioTask(scope: CoroutineScope) {
            val runId = taskStartCount.incrementAndGet()
            val active = concurrentTasks.incrementAndGet()
            maxConcurrentTasks.updateAndGet { prev -> maxOf(prev, active) }
            events.add("task.start #$runId")
            unblockSignal = CompletableDeferred()
            currentTaskEntered?.complete(runId)

            val unblocked = AtomicBoolean(false)
            try {
                if (ignoreCancellationUntilUnblocked) {
                    unblockSignal?.await()
                    unblocked.set(true)
                } else {
                    while (scope.isActive) {
                        delay(5)
                    }
                }
            } catch (e: CancellationException) {
                if (ignoreCancellationUntilUnblocked && !unblocked.get()) {
                    // Simulate a blocking native write that only exits once stopAudioStreamsForUnblock runs
                    withContext(NonCancellable) {
                        unblockSignal?.await()
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    if (cleanupDelayMs > 0L) {
                        delay(cleanupDelayMs)
                    }
                    events.add("synth.stop #$runId")
                    synthStopCount.incrementAndGet()
                    concurrentTasks.decrementAndGet()
                }
            }
        }
    }

    @Test
    fun stopWaitsForAudioTaskCleanupBeforeClosingStreamsAndRestarting() = runBlocking {
        val manager = TestAudioStreamManager(cleanupDelayMs = 60L)
        val firstEntered = CompletableDeferred<Int>()
        manager.currentTaskEntered = firstEntered

        assertEquals(AudioResult.OK, manager.start())
        assertEquals(1, withTimeout(2_000) { firstEntered.await() })
        assertTrue(manager.isActive())

        // Simulate restart (start while active)
        val secondEntered = CompletableDeferred<Int>()
        manager.currentTaskEntered = secondEntered
        assertEquals(AudioResult.OK, manager.start())
        assertEquals(2, withTimeout(2_000) { secondEntered.await() })
        assertTrue(manager.isActive())

        manager.stop()
        assertFalse(manager.isActive())

        assertEquals(
            listOf(
                "open #1",
                "task.start #1",
                "synth.stop #1",
                "close #1",
                "open #2",
                "task.start #2",
                "synth.stop #2",
                "close #2",
            ),
            manager.events.toList()
        )
        assertEquals(1, manager.maxConcurrentTasks.get())
    }

    @Test
    fun concurrentStartAndStopCallsAreSerializedWithoutOverlappingTasks() = runBlocking {
        val manager = TestAudioStreamManager(cleanupDelayMs = 10L)

        coroutineScope {
            val jobs = (0 until 12).map { idx ->
                async(Dispatchers.Default) {
                    if (idx % 3 == 2) {
                        manager.stop()
                    } else {
                        manager.start()
                    }
                    delay(5)
                }
            }
            jobs.awaitAll()
        }

        manager.stop()
        assertFalse(manager.isActive())
        assertEquals(1, manager.maxConcurrentTasks.get())
        assertEquals(manager.openCount.get(), manager.closeCount.get())
        assertEquals(manager.taskStartCount.get(), manager.synthStopCount.get())
    }

    @Test
    fun stalledAudioTaskUnblocksViaStopAudioStreamsForUnblock() = runBlocking {
        val manager = TestAudioStreamManager(
            cleanupDelayMs = 10L,
            ignoreCancellationUntilUnblocked = true,
        ).apply {
            stopJoinTimeoutMs = 50L
        }

        val entered = CompletableDeferred<Int>()
        manager.currentTaskEntered = entered
        assertEquals(AudioResult.OK, manager.start())
        assertEquals(1, withTimeout(2_000) { entered.await() })

        manager.stop()
        assertFalse(manager.isActive())
        assertEquals(1, manager.unblockCalls.get())
        assertEquals(
            listOf(
                "open #1",
                "task.start #1",
                "unblock",
                "synth.stop #1",
                "close #1",
            ),
            manager.events.toList()
        )
    }
}
