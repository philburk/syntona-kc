package com.syntona.util

import com.syntona.dataflow.modules.AudioThumbnail
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Exercises the single-producer/single-consumer segment pool with a real second thread.
 * These live in jvmTest because commonTest has no portable threading.
 */
class SegmentedFloatArrayConcurrencyTest {

    @Test
    fun testConsumerAndProducerDoNotCorruptThePool() {
        val segmentSize = 64
        val totalSegments = 5000
        val array = SegmentedFloatArray(
            segmentSize = segmentSize,
            poolCapacity = 8,
            initialSegmentCapacity = totalSegments
        )

        val failure = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(1)

        // Producer: keep the pool topped up until the consumer says it is finished.
        val producer = Thread {
            try {
                while (done.count > 0L) {
                    array.replenish()
                    Thread.yield()
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }
        producer.isDaemon = true
        producer.start()

        // Consumer: extend and immediately stamp every new slot with a known value.
        try {
            var written = 0
            repeat(totalSegments) {
                array.extend(segmentSize)
                while (written < array.length) {
                    array[written] = written.toFloat()
                    written++
                }
            }
        } catch (t: Throwable) {
            failure.compareAndSet(null, t)
        } finally {
            done.countDown()
        }
        producer.join(TimeUnit.SECONDS.toMillis(10))

        assertNull(failure.get(), "producer or consumer threw: ${failure.get()}")
        assertEquals(segmentSize * totalSegments, array.length)

        // Every value must be intact. A pool slot handed out twice, or a segment published
        // before it was filled, would show up here as a wrong or lost value.
        for (i in 0 until array.length) {
            assertEquals(i.toFloat(), array[i], "index $i was corrupted")
        }
    }

    @Test
    fun testReplenishingKeepsPoolAheadOfDemand() {
        // With a producer running, a consumer extending at a leisurely rate should rarely, if
        // ever, have to allocate for itself. This is a sanity check on the pool actually being
        // used, not a hard real-time guarantee.
        val array = SegmentedFloatArray(
            segmentSize = 64,
            poolCapacity = 16,
            initialSegmentCapacity = 512
        )
        val done = CountDownLatch(1)
        val producer = Thread {
            while (done.count > 0L) {
                array.replenish()
                Thread.sleep(1)
            }
        }
        producer.isDaemon = true
        array.replenish() // start with a full pool, as a recorder would
        producer.start()

        try {
            repeat(500) {
                array.extend(64)
                Thread.sleep(0, 200_000) // ~0.2 ms between segments
            }
        } finally {
            done.countDown()
        }
        producer.join(TimeUnit.SECONDS.toMillis(10))

        assertTrue(
            array.unpooledAllocations < 50,
            "expected the pool to cover most demand, but fell back ${array.unpooledAllocations} times"
        )
    }

    @Test
    fun testConcurrentReadersAcrossTableGrowth() {
        val segmentSize = 64
        val totalSegments = 300 // Crosses initial table capacity 64, then 128 and 256.
        val array = SegmentedFloatArray(
            segmentSize = segmentSize,
            poolCapacity = 4,
            initialSegmentCapacity = 0
        )

        val failure = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(1)
        @Suppress("LocalVariableName")
        val publishedLength = object {
            @Volatile
            var value: Int = 0
        }

        val reader = Thread {
            try {
                val chunk = FloatArray(segmentSize)
                while (done.count > 0L) {
                    val limit = publishedLength.value
                    if (limit > 0) {
                        val last = limit - 1
                        assertEquals(last.toFloat(), array[last], "get($last) mismatch")
                        assertEquals(last.toFloat(), array.readSample(last), "readSample($last) mismatch")
                        val start = (limit - segmentSize).coerceAtLeast(0)
                        val count = limit - start
                        array.read(start, chunk, 0, count)
                        for (i in 0 until count) {
                            assertEquals((start + i).toFloat(), chunk[i], "read($start) mismatch")
                        }
                    }
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }
        reader.isDaemon = true

        val thumbnailReader = Thread {
            try {
                val thumbnail = AudioThumbnail()
                while (done.count > 0L) {
                    val limit = publishedLength.value
                    if (limit > 0) {
                        thumbnail.updateFrom(array, limit)
                    }
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }
        thumbnailReader.isDaemon = true

        reader.start()
        thumbnailReader.start()

        try {
            var written = 0
            repeat(totalSegments) {
                array.extend(segmentSize)
                while (written < array.length) {
                    array[written] = written.toFloat()
                    written++
                }
                publishedLength.value = written
            }
        } catch (t: Throwable) {
            failure.compareAndSet(null, t)
        } finally {
            done.countDown()
        }

        reader.join(TimeUnit.SECONDS.toMillis(10))
        thumbnailReader.join(TimeUnit.SECONDS.toMillis(10))

        assertNull(failure.get(), "Concurrent reader failed across table growth: ${failure.get()}")
        assertEquals(segmentSize * totalSegments, array.length)
    }

    @Test
    fun testCopyFromAcrossSegmentsAndOffsets() {
        val src = SegmentedFloatArray(segmentSize = 7, poolCapacity = 2)
        val totalSrc = 50
        src.extend(5)
        src.extend(7)
        while (src.length < totalSrc) {
            src.extend(minOf(src.segmentSize, totalSrc - src.length))
        }
        for (i in 0 until totalSrc) {
            src[i] = (i * 2 + 1).toFloat()
        }

        val dst = SegmentedFloatArray(segmentSize = 11, poolCapacity = 2)
        val totalDst = 60
        while (dst.length < totalDst) {
            dst.extend(minOf(dst.segmentSize, totalDst - dst.length))
        }
        for (i in 0 until totalDst) {
            dst[i] = -99f
        }

        val srcOffset = 5
        val dstOffset = 9
        val copyCount = 31 // Spans multiple segment boundaries in both 7-float and 11-float arrays.
        dst.copyFrom(src, srcOffset, dstOffset, copyCount)

        for (i in 0 until dstOffset) {
            assertEquals(-99f, dst[i], "before copied region at $i")
        }
        for (i in 0 until copyCount) {
            assertEquals(src[srcOffset + i], dst[dstOffset + i], "copied frame $i")
        }
        for (i in (dstOffset + copyCount) until totalDst) {
            assertEquals(-99f, dst[i], "after copied region at $i")
        }
    }
}
