package com.syntona.dataflow.editor

import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.OutputJack
import com.syntona.dataflow.modules.GridPatternModule
import com.syntona.dataflow.modules.GridCell
import com.syntona.dataflow.modules.GridOutputMode
import com.syntona.dataflow.modules.RhythmSectionData
import com.syntona.dataflow.modules.RhythmTrack
import com.syntona.dataflow.modules.TimelineTrack
import com.syntona.dataflow.modules.TrackSection

class DeleteSectionCommand(
    val track: TimelineTrack,
    val section: TrackSection
) : SyntonaCommand {
    override val isUndoable = true
    override val undoScope: Any? get() = track.timeline.parentPatch?.graphState?.undoScopeKey()

    override fun execute() {
        track.removeSection(section)
    }

    override fun undo() {
        track.insertSection(section)
    }
}

/**
 * Creates a section with [create] on the engine thread, so the track's section list is only
 * changed there. [create] returns null if there is no room, and then nothing is added to the undo history.
 */
class AddSectionCommand(
    val track: TimelineTrack,
    private val create: () -> TrackSection?,
    private val onAdded: (TrackSection) -> Unit = {}
) : SyntonaCommand {
    var section: TrackSection? = null
        private set

    override val isUndoable: Boolean get() = section != null
    override val undoScope: Any? get() = track.timeline.parentPatch?.graphState?.undoScopeKey()

    override fun execute() {
        val existing = section
        if (existing == null) {
            section = create()?.also(onAdded)
        } else {
            track.insertSection(existing) // Redo
        }
    }

    override fun undo() {
        section?.let { track.removeSection(it) }
    }
}

data class GridPatternCellEdit(
    val row: Int,
    val col: Int,
    val oldCell: GridCell,
    val newCell: GridCell
)

class EditGridPatternCellsCommand(
    val module: GridPatternModule,
    val patternIndex: Int,
    val edits: List<GridPatternCellEdit>
) : SyntonaCommand {
    override val isUndoable: Boolean get() = edits.isNotEmpty()
    override val undoScope: Any? get() = module.parentPatch?.graphState?.undoScopeKey()

    override fun execute() {
        for (edit in edits) {
            module.setCell(edit.row, edit.col, edit.newCell, patternIndex)
        }
    }

    override fun undo() {
        for (edit in edits) {
            module.setCell(edit.row, edit.col, edit.oldCell, patternIndex)
        }
    }
}

data class RhythmTrackCellEdit(
    val tick: Int,
    val oldCell: GridCell?,
    val newCell: GridCell
)

class EditRhythmTrackCellsCommand(
    val track: RhythmTrack,
    val section: TrackSection,
    val edits: List<RhythmTrackCellEdit>
) : SyntonaCommand {
    override val isUndoable: Boolean get() = edits.isNotEmpty()
    override val undoScope: Any? get() = track.timeline.parentPatch?.graphState?.undoScopeKey()

    private fun getOrCreateData(): RhythmSectionData {
        return (section.data as? RhythmSectionData) ?: RhythmSectionData().also { section.data = it }
    }

    override fun execute() {
        val data = getOrCreateData()
        for (edit in edits) {
            data.setCell(edit.tick, edit.newCell)
        }
        track.notifyCellChanged()
    }

    override fun undo() {
        val data = getOrCreateData()
        for (edit in edits) {
            val old = edit.oldCell
            if (old == null) {
                data.cellsByTick.remove(edit.tick)
            } else {
                data.setCell(edit.tick, old)
            }
        }
        track.notifyCellChanged()
    }
}

class ChangeGridPatternRowModeCommand(
    val module: GridPatternModule,
    val rowIndex: Int,
    val graphState: GraphState?,
    val newMode: GridOutputMode
) : SyntonaCommand {
    private val oldMode: GridOutputMode = module.rowConfigs[rowIndex].outputMode
    private val oldJack: OutputJack = module.rowOutputs[rowIndex]
    private var disconnected: List<Pair<OutputJack, InputJack>> = emptyList()

    override val isUndoable: Boolean get() = oldMode != newMode
    override val undoScope: Any? get() = (graphState ?: module.parentPatch?.graphState)?.undoScopeKey()

    override fun execute() {
        if (oldMode == newMode) return
        disconnected = module.setRowOutputMode(rowIndex, newMode, graphState)
    }

    override fun undo() {
        if (oldMode == newMode) return
        val gs = graphState ?: module.parentPatch?.graphState
        if (oldMode.isMidi != newMode.isMidi) {
            module.restoreRowOutputJack(rowIndex, oldJack, oldMode, gs)
            disconnected.forEach { (outJ, inJ) -> gs?.connect(outJ, inJ) }
        } else {
            module.rowConfigs[rowIndex].outputMode = oldMode
        }
    }
}

class ChangeRhythmTrackModeCommand(
    val track: RhythmTrack,
    val graphState: GraphState?,
    val newMode: GridOutputMode
) : SyntonaCommand {
    private val oldMode: GridOutputMode = track.rowConfig.outputMode
    private val oldJack: OutputJack = track.outputJack
    private var disconnected: List<Pair<OutputJack, InputJack>> = emptyList()

    override val isUndoable: Boolean get() = oldMode != newMode
    override val undoScope: Any? get() = (graphState ?: track.timeline.parentPatch?.graphState)?.undoScopeKey()

    override fun execute() {
        if (oldMode == newMode) return
        disconnected = track.setOutputMode(newMode, graphState)
    }

    override fun undo() {
        if (oldMode == newMode) return
        val gs = graphState ?: track.timeline.parentPatch?.graphState
        if (oldMode.isMidi != newMode.isMidi) {
            track.restoreOutputJack(oldJack, oldMode, gs)
            disconnected.forEach { (outJ, inJ) -> gs?.connect(outJ, inJ) }
        } else {
            track.rowConfig.outputMode = oldMode
        }
    }
}
