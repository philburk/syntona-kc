package com.syntona.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

import kotlin.jvm.JvmInline

@JvmInline
value class TestEvent(val value: Int): Comparable<TestEvent> {
    override fun compareTo(other: TestEvent): Int = value.compareTo(other.value)
}

class TimeTest {

    @Test
    fun scoreTime() {
        val a = ScoreTime(100)
        val b = ScoreTime(200)
        val c = a + b

        assertEquals(ScoreTime(300), c)
        assertEquals(200, b.nanoseconds)
    }

    @Test
    fun scoreTimeSecondsConversion() {
        val t = ScoreTime(1_500_000_000L)
        assertEquals(1.5, t.seconds)

        val fromSec = ScoreTime.fromSeconds(2.75)
        assertEquals(2_750_000_000L, fromSec.nanoseconds)
        assertEquals(2.75, fromSec.seconds)
    }

    @Test
    fun queueOneEvent() {
        val queue = ScheduledQueue<TestEvent>()
        queue.add(ScoreTime(100), TestEvent(555))
        val nothing = queue.removeNext(ScoreTime(50))
        assertNull(nothing)
        val first = queue.removeNext(ScoreTime(100))
        assertEquals(TestEvent(555), first)
    }


    @Test
    fun queueTwoEvents() {
        val queue = ScheduledQueue<TestEvent>()
        queue.add(ScoreTime(100), TestEvent(555))
        queue.add(ScoreTime(75), TestEvent(777))

        val a = queue.removeNext(ScoreTime(80))
        val b = queue.removeNext(ScoreTime(120))
        assertEquals(TestEvent(777), a)
        assertEquals(TestEvent(555), b)
    }

    @Test
    fun testScheduledQueueMinHeapOrderingAndFifoStability() {
        val queue = ScheduledQueue<Pair<Long, Int>>()
        val expected = mutableListOf<Pair<Long, Int>>()
        for (seq in 0 until 2000) {
            val ts = ((seq * 73) % 50).toLong()
            val item = ts to seq
            expected.add(item)
            queue.add(ScoreTime(ts), item)
        }

        assertEquals(2000, queue.size)
        assertEquals(ScoreTime(0), queue.nextTime)
        expected.sortWith(compareBy<Pair<Long, Int>> { it.first }.thenBy { it.second })

        val actual = mutableListOf<Pair<Long, Int>>()
        while (true) {
            val next = queue.removeNext(ScoreTime(100)) ?: break
            actual.add(next)
        }

        assertEquals(expected, actual)
        assertEquals(0, queue.size)
        assertEquals(null, queue.nextTime)
        assertEquals(null, queue.removeNext(ScoreTime(100)))
    }
}
