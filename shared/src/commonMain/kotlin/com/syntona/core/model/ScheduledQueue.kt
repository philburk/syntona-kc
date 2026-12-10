/*
 * Copyright (C) 2026 Phil Burk
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.syntona.core.model

/**
 * Binary min-heap priority queue for scheduling musical events ordered by [ScoreTime]
 * with strict FIFO tie-breaking for equal timestamps.
 *
 * Single-owner: access only from the owning [com.syntona.dataflow.engine.DataFlowEngine] coroutine.
 */
class ScheduledQueue<T> {

    private class Entry<T>(val time: ScoreTime, val sequence: Long, val obj: T)

    private val heap = ArrayList<Entry<T>>()
    private var nextSequence: Long = 0L

    val isEmpty: Boolean
        get() = heap.isEmpty()

    val size: Int
        get() = heap.size

    /**
     * Add an object to the queue at the specified time in O(log N) time.
     */
    fun add(time: ScoreTime, obj: T) {
        val entry = Entry(time, nextSequence++, obj)
        heap.add(entry)
        siftUp(heap.lastIndex)
    }

    /**
     * Remove and return the next object if its time is less than or equal to [time] in O(log N) time.
     */
    fun removeNext(time: ScoreTime): T? {
        if (heap.isEmpty()) return null
        val top = heap[0]
        if (top.time > time) return null

        val last = heap.removeAt(heap.lastIndex)
        if (heap.isNotEmpty()) {
            heap[0] = last
            siftDown(0)
        }
        return top.obj
    }

    /**
     * Get the time of the next event in the queue, or null if empty, in O(1) time.
     */
    val nextTime: ScoreTime?
        get() = heap.firstOrNull()?.time

    private fun isBefore(a: Entry<T>, b: Entry<T>): Boolean {
        val cmp = a.time.compareTo(b.time)
        return if (cmp != 0) cmp < 0 else a.sequence < b.sequence
    }

    private fun siftUp(startIdx: Int) {
        var i = startIdx
        val target = heap[i]
        while (i > 0) {
            val parentIdx = (i - 1) ushr 1
            val parent = heap[parentIdx]
            if (!isBefore(target, parent)) break
            heap[i] = parent
            i = parentIdx
        }
        heap[i] = target
    }

    private fun siftDown(startIdx: Int) {
        var i = startIdx
        val target = heap[i]
        val half = heap.size ushr 1
        while (i < half) {
            var childIdx = (i shl 1) + 1
            var child = heap[childIdx]
            val rightIdx = childIdx + 1
            if (rightIdx < heap.size && isBefore(heap[rightIdx], child)) {
                childIdx = rightIdx
                child = heap[rightIdx]
            }
            if (!isBefore(child, target)) break
            heap[i] = child
            i = childIdx
        }
        heap[i] = target
    }
}
