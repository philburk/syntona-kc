package com.syntona.dataflow.engine

import androidx.compose.runtime.snapshots.Snapshot
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.core.model.ScheduledQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

open class DataFlowEngine(
    private val scope: CoroutineScope,
    private val maxHistorySize: Int = DEFAULT_MAX_HISTORY_SIZE
) {

    private data class QueuedCommand(val command: SyntonaCommand, val undoScope: Any?)

    private class HistoryStacks {
        val undoStack = ArrayDeque<SyntonaCommand>()
        val redoStack = ArrayDeque<SyntonaCommand>()
    }

    private val defaultUndoScope = Any()
    private val commandChannel = Channel<QueuedCommand>(Channel.UNLIMITED)
    // Access only from within the engine coroutine
    private val scheduledQueue = ScheduledQueue<ScheduledEvent>()
    private val historyByScope = mutableMapOf<Any, HistoryStacks>()
    private var lastActiveScope: Any = defaultUndoScope

    init {
        scope.launch { runLoop() }
    }

    fun post(command: SyntonaCommand, undoScope: Any? = command.undoScope) {
        commandChannel.trySend(QueuedCommand(command, undoScope))
    }

    /** Records an already-executed [command] directly onto the undo stack on the engine thread. */
    open fun recordUndoable(command: SyntonaCommand, undoScope: Any? = command.undoScope) {
        if (!command.isUndoable) return
        val key = undoScope ?: command.undoScope ?: defaultUndoScope
        lastActiveScope = key
        val stacks = historyByScope.getOrPut(key) { HistoryStacks() }
        pushUndo(stacks, command)
        discardAll(stacks.redoStack)
    }

    // Must only be called from within the engine coroutine (e.g., from module execute() or event fire())
    open fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
        val event = ScheduledEvent(action)
        scheduledQueue.add(time, event)
        return event
    }

    fun clearHistory(undoScope: Any? = null) {
        post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() {
                if (undoScope == null) {
                    val allStacks = historyByScope.values.toList()
                    historyByScope.clear()
                    for (stacks in allStacks) {
                        discardAll(stacks.undoStack)
                        discardAll(stacks.redoStack)
                    }
                    lastActiveScope = defaultUndoScope
                } else {
                    historyByScope.remove(undoScope)?.let { stacks ->
                        discardAll(stacks.undoStack)
                        discardAll(stacks.redoStack)
                    }
                    if (lastActiveScope == undoScope) {
                        lastActiveScope = historyByScope.keys.lastOrNull() ?: defaultUndoScope
                    }
                }
            }
            override fun undo() {}
        })
    }

    fun undo(undoScope: Any? = null) {
        post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() {
                val key = undoScope ?: lastActiveScope
                val stacks = historyByScope[key] ?: return
                val cmd = stacks.undoStack.removeLastOrNull() ?: return
                lastActiveScope = key
                cmd.undo()
                stacks.redoStack.addLast(cmd)
            }
            override fun undo() {}
        })
    }

    fun redo(undoScope: Any? = null) {
        post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() {
                val key = undoScope ?: lastActiveScope
                val stacks = historyByScope[key] ?: return
                val cmd = stacks.redoStack.removeLastOrNull() ?: return
                lastActiveScope = key
                cmd.execute()
                if (cmd.isUndoable) pushUndo(stacks, cmd)
            }
            override fun undo() {}
        })
    }

    private suspend fun runLoop() {
        while (scope.isActive) {
            val fired = fireScheduledEvents()

            // Drain all pending commands without blocking
            while (true) {
                val queued = commandChannel.tryReceive().getOrNull() ?: break
                processCommand(queued)
            }

            // Calculate delay until next scheduled event
            val now = ScoreClock.now()
            val nextNs = scheduledQueue.nextTime?.nanoseconds
            if (nextNs != null && nextNs <= now.nanoseconds) {
                if (fired >= MAX_EVENTS_PER_PASS) {
                    yield()
                }
                continue
            }

            val delayMs = if (nextNs == null) {
                MAX_WAIT_MS
            } else {
                ((nextNs - now.nanoseconds) / 1_000_000L).coerceIn(1L, MAX_WAIT_MS)
            }

            // Suspend until next command arrives or timer fires
            val queued = withTimeoutOrNull(delayMs) { commandChannel.receive() }
            if (queued != null) {
                processCommand(queued)
            }
        }
    }

    private fun processCommand(queued: QueuedCommand) {
        val cmd = queued.command
        // One failing command must not stop the engine, which drives playback and every UI edit
        if (!runGuarded("command ${cmd::class.simpleName}") { cmd.execute() }) return
        if (cmd.isUndoable) {
            val key = queued.undoScope ?: cmd.undoScope ?: defaultUndoScope
            lastActiveScope = key
            val stacks = historyByScope.getOrPut(key) { HistoryStacks() }
            pushUndo(stacks, cmd)
            discardAll(stacks.redoStack)
        }
    }

    private fun pushUndo(stacks: HistoryStacks, cmd: SyntonaCommand) {
        val limit = maxHistorySize.coerceAtLeast(1)
        stacks.undoStack.addLast(cmd)
        while (stacks.undoStack.size > limit) {
            val evicted = stacks.undoStack.removeFirst()
            runGuarded("discard ${evicted::class.simpleName}") { evicted.discard() }
        }
    }

    /** Empties [stack], letting each command release what it kept for undo. */
    private fun discardAll(stack: ArrayDeque<SyntonaCommand>) {
        val commands = stack.toList()
        stack.clear()
        for (cmd in commands) {
            runGuarded("discard ${cmd::class.simpleName}") { cmd.discard() }
        }
    }

    /** Runs [action] in a snapshot. Returns false if it failed, having reported why. */
    private fun runGuarded(what: String, action: () -> Unit): Boolean =
        try {
            Snapshot.withMutableSnapshot(action)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("DataFlowEngine: $what failed: $e")
            e.printStackTrace()
            false
        }

    private fun fireScheduledEvents(): Int {
        val now = ScoreClock.now()
        var fired = 0
        while (scope.isActive && fired < MAX_EVENTS_PER_PASS) {
            val event = scheduledQueue.removeNext(now) ?: break
            if (!event.isCancelled) {
                fired++
                runGuarded("scheduled event") { event.fire() }
            }
        }
        return fired
    }

    companion object {
        const val DEFAULT_MAX_HISTORY_SIZE = 100
        private const val MAX_WAIT_MS = 10_000L
        private const val MAX_EVENTS_PER_PASS = 4096
    }
}
