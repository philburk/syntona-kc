package com.syntona.dataflow.editor

import androidx.compose.ui.geometry.Offset
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.Module

/**
 * Deletes modules without tearing them down, so undo can put back the same working modules.
 * Teardown would stop and release their audio units, voices and MIDI subscriptions for good.
 * The modules are torn down when this command leaves the undo history, see [discard].
 */
class DeleteModulesCommand(
    private val graphState: GraphState,
    private val modules: List<Module>,
    private val savedPositions: Map<Module, Offset>,
    private val savedConnections: List<GraphState.UIConnection>
) : SyntonaCommand {
    override val isUndoable: Boolean
        get() = removed.isNotEmpty()

    override val undoScope: Any
        get() = graphState.undoScopeKey()

    private var removed: List<Module> = emptyList()

    override fun execute() {
        val toRemove = modules.distinct().filter { it in graphState.modules && graphState.canDeleteModule(it) }
        if (toRemove.isEmpty()) {
            removed = emptyList()
            return
        }
        removed = toRemove
        graphState.removeModulesDirectly(removed, tearDown = false)
        graphState.detachModules(removed)
    }

    override fun undo() {
        if (removed.isEmpty()) return
        val toRestore = removed
        removed = emptyList()
        graphState.reattachModules(toRestore)
        toRestore.forEach { module ->
            if (module !in graphState.modules) {
                graphState.addModuleDirectly(module, savedPositions[module] ?: Offset.Zero)
            }
        }
        savedConnections.forEach { conn ->
            if (conn.output.module in graphState.modules &&
                conn.input.module in graphState.modules &&
                conn.output in conn.output.module.outputs &&
                conn.input in conn.input.module.inputs
            ) {
                graphState.connectDirectly(conn.output, conn.input)
            }
        }
        toRestore.forEach { graphState.selectModule(it) }
        graphState.markChanged()
    }

    override fun discard() {
        graphState.tearDownDetachedModules(removed)
        removed = emptyList()
    }
}
