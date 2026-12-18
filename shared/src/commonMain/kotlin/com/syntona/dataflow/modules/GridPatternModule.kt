package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.OutputJack
import com.syntona.dataflow.model.VoiceOutputJack
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Multi-row, multi-column pattern/step grid module driven by an incoming [indexIn] value,
 * similar to [TableModule] but supporting 4 pattern banks (A..D), step-0 quantized switching,
 * and per-row output modes ([GridOutputMode]: RHYTHM, MELODY, CONTROL, RAW_VALUE).
 */
open class GridPatternModule(
    val rows: Int,
    val cols: Int
) : Module("grid${rows}x${cols}") {

    companion object {
        const val NUM_PATTERNS = 4
        val PATTERN_LABELS = listOf("A", "B", "C", "D")
        private val DEFAULT_GM_PITCHES = doubleArrayOf(36.0, 38.0, 42.0, 46.0, 45.0, 47.0, 50.0, 49.0)
    }

    override val isAllowedInPolyPatch: Boolean
        get() = false

    val indexIn = addIntegerInput("index", isKickable = true).also {
        it.min = 0.0
        it.max = (cols - 1).toDouble()
    }

    val patternIn = addIntegerInput("pattern", isKickable = false).also {
        it.min = 0.0
        it.max = (NUM_PATTERNS - 1).toDouble()
        it.setValue(0.0)
    }

    val rowConfigs: List<GridRowConfig> = List(rows) { r ->
        GridRowConfig(
            initialLabel = "r$r",
            initialOutputMode = GridOutputMode.RAW_VALUE,
            initialDefaultPitch = DEFAULT_GM_PITCHES.getOrElse(r) { 36.0 + r }
        )
    }

    private val _rowOutputs: MutableList<OutputJack> = MutableList(rows) { r ->
        addOutput("out$r")
    }

    val rowOutputs: List<OutputJack>
        get() = _rowOutputs

    val patterns: List<List<SnapshotStateList<GridCell>>> = List(NUM_PATTERNS) {
        List(rows) { r ->
            mutableStateListOf<GridCell>().apply {
                val defaultCell = rowConfigs[r].defaultCell(enabled = false)
                repeat(cols) { add(defaultCell) }
            }
        }
    }

    var activePatternIndex by mutableIntStateOf(0)
        private set

    /**
     * Pattern index currently shown/edited in the UI (`null` = Follow-Play mode, displaying
     * [activePatternIndex] as it changes).
     */
    var editPatternIndex by mutableStateOf<Int?>(null)
        private set

    val isFollowingPlayPattern: Boolean
        get() = editPatternIndex == null

    val displayedPatternIndex: Int
        get() = editPatternIndex ?: activePatternIndex

    var queuedPatternIndex by mutableStateOf<Int?>(null)
        private set

    var quantizePatternSwitch by mutableStateOf(true)

    /** Last triggered column index for UI playhead highlight (-1 when inactive). */
    var activeColumn by mutableIntStateOf(-1)
        private set

    fun setEditPattern(index: Int?) {
        editPatternIndex = index?.coerceIn(0, NUM_PATTERNS - 1)
    }

    fun getCell(row: Int, col: Int, patternIndex: Int = activePatternIndex): GridCell {
        if (patternIndex !in 0 until NUM_PATTERNS || row !in 0 until rows || col !in 0 until cols) {
            return GridCell()
        }
        return patterns[patternIndex][row][col]
    }

    fun setCell(row: Int, col: Int, cell: GridCell, patternIndex: Int = activePatternIndex) {
        if (patternIndex !in 0 until NUM_PATTERNS || row !in 0 until rows || col !in 0 until cols) return
        patterns[patternIndex][row][col] = cell
    }

    fun selectPattern(index: Int, immediate: Boolean = false) {
        val target = index.coerceIn(0, NUM_PATTERNS - 1)
        if (!immediate && quantizePatternSwitch && activeColumn >= 0 && target != activePatternIndex) {
            queuedPatternIndex = target
        } else {
            activePatternIndex = target
            queuedPatternIndex = null
        }
    }

    fun copyPattern(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in 0 until NUM_PATTERNS || toIndex !in 0 until NUM_PATTERNS || fromIndex == toIndex) return
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                patterns[toIndex][r][c] = patterns[fromIndex][r][c]
            }
        }
    }

    fun clearPattern(index: Int = activePatternIndex) {
        if (index !in 0 until NUM_PATTERNS) return
        for (r in 0 until rows) {
            val defaultCell = rowConfigs[r].defaultCell(enabled = false)
            for (c in 0 until cols) {
                patterns[index][r][c] = defaultCell
            }
        }
    }

    /**
     * Switches row [rowIndex] to [newMode].
     * When transitioning between scalar (`RAW_VALUE`) and MIDI (`RHYTHM`/`MELODY`/`CONTROL`),
     * disconnects existing wires on that row's output jack and replaces it with the matching
     * [OutputJack] or [VoiceOutputJack] in the exact same output slot.
     * Returns the `(oldOutput, targetInput)` pairs that were disconnected (for undo support).
     */
    fun setRowOutputMode(
        rowIndex: Int,
        newMode: GridOutputMode,
        graphState: GraphState? = null
    ): List<Pair<OutputJack, InputJack>> {
        if (rowIndex !in 0 until rows) return emptyList()
        val config = rowConfigs[rowIndex]
        val oldMode = config.outputMode
        config.outputMode = newMode

        if (oldMode.isMidi == newMode.isMidi) {
            return emptyList()
        }

        val oldJack = _rowOutputs[rowIndex]
        val gs = graphState ?: parentPatch?.graphState
        val disconnected = disconnectOutputJack(oldJack, gs)
        removeOutput(oldJack)

        val newJack = if (newMode.isMidi) {
            VoiceOutputJack("out$rowIndex", this)
        } else {
            OutputJack("out$rowIndex", this)
        }
        _rowOutputs[rowIndex] = newJack
        addCustomOutput(newJack)
        reorderOutputs(_rowOutputs)
        return disconnected
    }

    /**
     * Replaces row [rowIndex]'s output jack with a specific [jack] instance and sets [mode]
     * (used by undo when restoring a previously disconnected output jack).
     */
    internal fun restoreRowOutputJack(
        rowIndex: Int,
        jack: OutputJack,
        mode: GridOutputMode,
        graphState: GraphState? = null
    ) {
        if (rowIndex !in 0 until rows) return
        rowConfigs[rowIndex].outputMode = mode
        val currentJack = _rowOutputs[rowIndex]
        if (currentJack !== jack) {
            disconnectOutputJack(currentJack, graphState ?: parentPatch?.graphState)
            removeOutput(currentJack)
            _rowOutputs[rowIndex] = jack
            addCustomOutput(jack)
            reorderOutputs(_rowOutputs)
        }
    }

    private fun disconnectOutputJack(
        jack: OutputJack,
        gs: GraphState?
    ): List<Pair<OutputJack, InputJack>> {
        if (gs == null) return emptyList()
        val toDisconnect = gs.connections.filter { it.output === jack }
        toDisconnect.forEach { gs.disconnect(it.output, it.input) }
        if (gs.engine == null) {
            gs.jackOffsets.remove(jack)
            gs.jackBounds.remove(jack)
            gs.jackMarkerCenters.remove(jack)
        }
        return toDisconnect.map { it.output to it.input }
    }

    fun setAllRowsOutputMode(newMode: GridOutputMode, graphState: GraphState? = null) {
        for (r in 0 until rows) {
            setRowOutputMode(r, newMode, graphState)
        }
    }

    override fun onMessageReceived(jack: InputJack, msg: Message) {
        if (jack === patternIn && msg is Message.FloatValue) {
            selectPattern(msg.value.roundToInt())
        }
        super.onMessageReceived(jack, msg)
    }

    override fun execute(triggerMessage: Message) {
        if (!indexIn.isKicked) return

        val rawIdx = floor(indexIn.getDoubleValue()).toInt()
        val col = ((rawIdx % cols) + cols) % cols
        if (col == 0) {
            queuedPatternIndex?.let { nextPat ->
                activePatternIndex = nextPat
                queuedPatternIndex = null
            }
        }
        activeColumn = col

        val activePattern = patterns[activePatternIndex]
        // Workspace rule: when sending messages out multiple jacks simultaneously, fire bottom-to-top.
        for (row in (rows - 1) downTo 0) {
            val cell = activePattern[row][col]
            if (cell.enabled) {
                val cfg = rowConfigs[row]
                val msg = cfg.buildMessage(
                    time = triggerMessage.time,
                    cell = cell,
                    durationSec = cfg.noteDurationMs * 0.001,
                    allocateTag = { MidiTrack.allocatePlaybackTag() }
                )
                _rowOutputs[row].send(msg)
            }
        }
    }

    override fun onDetached() {
        activeColumn = -1
        queuedPatternIndex = null
    }

    override fun teardown() {
        activeColumn = -1
        queuedPatternIndex = null
        super.teardown()
    }
}

class Grid4x8Module : GridPatternModule(4, 8)
class Grid4x16Module : GridPatternModule(4, 16)
class Grid4x32Module : GridPatternModule(4, 32)
class Grid8x16Module : GridPatternModule(8, 16)
