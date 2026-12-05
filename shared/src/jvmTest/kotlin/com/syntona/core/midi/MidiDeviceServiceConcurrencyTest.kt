package com.syntona.core.midi

import com.softsynth.midibridge.Midi1Messages
import com.softsynth.midibridge.MidiClock
import com.softsynth.midibridge.MidiEvent
import com.softsynth.midibridge.isNoteOn
import com.softsynth.midibridge.loopback.LoopbackMidiBridge
import com.softsynth.midibridge.note
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class MidiDeviceServiceConcurrencyTest {

    private val loopbackSource = "Loopback Out"
    private val loopbackDest = "Loopback In"

    private fun withService(block: suspend () -> Unit) = runBlocking {
        MidiDeviceService.resetForTest(LoopbackMidiBridge())
        MidiDeviceService.open()
        block()
    }

    @AfterTest
    fun cleanUp() = runBlocking {
        MidiDeviceService.resetForTest(null)
    }

    @Test
    fun concurrentSubscribeUnsubscribeDuringActiveDeliveryDoesNotCrashPoller() = withService {
        val canaryNotes = Collections.synchronizedList(mutableListOf<Int>())
        val canaryUnsub = MidiDeviceService.subscribeSource(loopbackSource) { event ->
            if (event.isNoteOn) {
                canaryNotes.add(event.note)
            }
        }
        assertNotNull(canaryUnsub)
        val lease = MidiDeviceService.acquireDestination(loopbackDest)
        assertNotNull(lease)

        try {
            // Confirm the polling loop has opened the source before starting the mutation storm.
            withTimeout(2000L) {
                while (!canaryNotes.contains(60)) {
                    lease.destination.send(Midi1Messages.noteOn(60, 100, channel = 0), MidiClock.nowNanos())
                    delay(10)
                }
            }

            coroutineScope {
                val sender = launch(Dispatchers.Default) {
                    repeat(200) { idx ->
                        val note = 36 + (idx % 32)
                        lease.destination.send(Midi1Messages.noteOn(note, 90, channel = 0), MidiClock.nowNanos())
                        delay(1)
                    }
                }
                val mutators = List(6) { worker ->
                    launch(Dispatchers.Default) {
                        repeat(40) { iter ->
                            val unsub = MidiDeviceService.subscribeSource(loopbackSource) {
                                // Touch event data concurrently while mutations run.
                                it.note
                            }
                            if ((worker + iter) % 2 == 0) delay(1)
                            unsub?.invoke()
                        }
                    }
                }
                sender.join()
                mutators.forEach { it.join() }
            }

            withTimeout(2000L) {
                while (MidiDeviceService.sourceListenerCount(loopbackSource) != 1) {
                    delay(5)
                }
            }
            assertEquals(1, MidiDeviceService.sourceListenerCount(loopbackSource))

            val sentinelNote = 108
            lease.destination.send(Midi1Messages.noteOn(sentinelNote, 127, channel = 0), MidiClock.nowNanos())
            withTimeout(2000L) {
                while (!canaryNotes.contains(sentinelNote)) {
                    delay(5)
                }
            }
            assertTrue(canaryNotes.contains(sentinelNote), "Poller must survive concurrent subscribe/unsubscribe")
        } finally {
            canaryUnsub()
            lease.release()
        }
    }

    @Test
    fun throwingListenerDoesNotKillPollerOrBlockOtherSubscribers() = withService {
        val healthyNotes = Collections.synchronizedList(mutableListOf<Int>())
        val throwingCalls = AtomicInteger(0)

        val healthyUnsub = MidiDeviceService.subscribeSource(loopbackSource) { event ->
            if (event.isNoteOn) healthyNotes.add(event.note)
        }
        val throwingUnsub = MidiDeviceService.subscribeSource(loopbackSource) {
            throwingCalls.incrementAndGet()
            error("boom in subscriber")
        }
        assertNotNull(healthyUnsub)
        assertNotNull(throwingUnsub)

        val lease = MidiDeviceService.acquireDestination(loopbackDest)
        assertNotNull(lease)

        try {
            // Wait for source poller loop to connect, then send events.
            withTimeout(2000L) {
                while (throwingCalls.get() == 0 || !healthyNotes.contains(61)) {
                    lease.destination.send(Midi1Messages.noteOn(61, 100, channel = 0), MidiClock.nowNanos())
                    delay(10)
                }
            }

            lease.destination.send(Midi1Messages.noteOn(62, 100, channel = 0), MidiClock.nowNanos())
            lease.destination.send(Midi1Messages.noteOn(63, 100, channel = 0), MidiClock.nowNanos())
            withTimeout(2000L) {
                while (!healthyNotes.contains(62) || !healthyNotes.contains(63)) {
                    delay(5)
                }
            }

            throwingUnsub()
            withTimeout(2000L) {
                while (MidiDeviceService.sourceListenerCount(loopbackSource) != 1) {
                    delay(5)
                }
            }

            lease.destination.send(Midi1Messages.noteOn(64, 100, channel = 0), MidiClock.nowNanos())
            withTimeout(2000L) {
                while (!healthyNotes.contains(64)) {
                    delay(5)
                }
            }
            assertTrue(healthyNotes.containsAll(listOf(61, 62, 63, 64)))
        } finally {
            healthyUnsub()
            throwingUnsub()
            lease.release()
        }
    }

    @Test
    fun duplicateUnsubscribeAndSameListenerInstanceDoNotEvictOtherSubscriptions() = withService {
        val notes2 = Collections.synchronizedList(mutableListOf<Int>())
        val unsub1 = MidiDeviceService.subscribeSource(loopbackSource) { }
        assertNotNull(unsub1)
        unsub1()
        withTimeout(2000L) {
            while (MidiDeviceService.sourceListenerCount(loopbackSource) != 0) {
                delay(5)
            }
        }

        val unsub2 = MidiDeviceService.subscribeSource(loopbackSource) { event ->
            if (event.isNoteOn) notes2.add(event.note)
        }
        assertNotNull(unsub2)
        withTimeout(2000L) {
            while (MidiDeviceService.sourceListenerCount(loopbackSource) != 1) {
                delay(5)
            }
        }

        // Calling stale unsub1 repeatedly & concurrently must never remove listener 2.
        coroutineScope {
            List(16) {
                launch(Dispatchers.Default) {
                    unsub1()
                }
            }.forEach { it.join() }
        }
        delay(50)
        assertEquals(1, MidiDeviceService.sourceListenerCount(loopbackSource))

        val lease = MidiDeviceService.acquireDestination(loopbackDest)
        assertNotNull(lease)
        try {
            withTimeout(2000L) {
                while (!notes2.contains(72)) {
                    lease.destination.send(Midi1Messages.noteOn(72, 100, channel = 0), MidiClock.nowNanos())
                    delay(10)
                }
            }
        } finally {
            lease.release()
            unsub2()
        }

        withTimeout(2000L) {
            while (MidiDeviceService.sourceListenerCount(loopbackSource) != 0) {
                delay(5)
            }
        }

        // Registering the exact same lambda instance twice tracks two independent subscriptions.
        val sharedCallback: (MidiEvent) -> Unit = { }
        val unsubA = MidiDeviceService.subscribeSource(loopbackSource, sharedCallback)
        val unsubB = MidiDeviceService.subscribeSource(loopbackSource, sharedCallback)
        assertNotNull(unsubA)
        assertNotNull(unsubB)
        assertEquals(2, MidiDeviceService.sourceListenerCount(loopbackSource))

        unsubA()
        unsubA()
        delay(50)
        assertEquals(1, MidiDeviceService.sourceListenerCount(loopbackSource))

        unsubB()
        withTimeout(2000L) {
            while (MidiDeviceService.sourceListenerCount(loopbackSource) != 0) {
                delay(5)
            }
        }
    }

    @Test
    fun concurrentDestinationLeaseReleaseCountsStrictlyOnce() = withService {
        repeat(10) {
            val first = MidiDeviceService.acquireDestination(loopbackDest)
            val second = MidiDeviceService.acquireDestination(loopbackDest)
            assertNotNull(first)
            assertNotNull(second)
            assertEquals(2, MidiDeviceService.destinationRefCount(loopbackDest))

            val gate1 = CompletableDeferred<Unit>()
            coroutineScope {
                val jobs = List(16) {
                    async(Dispatchers.Default) {
                        gate1.await()
                        first.release()
                    }
                }
                gate1.complete(Unit)
                jobs.awaitAll()
            }

            withTimeout(2000L) {
                while (MidiDeviceService.destinationRefCount(loopbackDest) != 1) {
                    delay(5)
                }
            }
            delay(30)
            assertEquals(1, MidiDeviceService.destinationRefCount(loopbackDest))
            assertTrue(second.destination.isOpen, "Concurrent double-release on first must not close second's port")

            val gate2 = CompletableDeferred<Unit>()
            coroutineScope {
                val jobs = List(16) {
                    async(Dispatchers.Default) {
                        gate2.await()
                        second.release()
                    }
                }
                gate2.complete(Unit)
                jobs.awaitAll()
            }

            withTimeout(2000L) {
                while (MidiDeviceService.destinationRefCount(loopbackDest) != 0) {
                    delay(5)
                }
            }
            assertFalse(second.destination.isOpen)
        }
    }
}
