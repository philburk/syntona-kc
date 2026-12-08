package com.syntona.dataflow.editor

import androidx.compose.ui.geometry.Offset
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AudioOutputJack
import com.syntona.dataflow.model.CommandJack
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.SequentialDataInputJack
import com.syntona.dataflow.model.SequentialDataOutputJack
import com.syntona.dataflow.model.VoiceInputJack
import com.syntona.dataflow.model.VoiceOutputJack
import com.syntona.dataflow.modules.AudioInputModule
import com.syntona.dataflow.modules.AudioOutputModule
import com.syntona.dataflow.modules.AudioSectionData
import com.syntona.dataflow.modules.AudioTrack
import com.syntona.dataflow.modules.CommandModule
import com.syntona.dataflow.modules.InputModule
import com.syntona.dataflow.modules.MidiJackInModule
import com.syntona.dataflow.modules.MidiJackOutModule
import com.syntona.dataflow.modules.OutputModule
import com.syntona.dataflow.modules.PatchModule
import com.syntona.dataflow.modules.TimelineModule

object PatchExtractor {

    private enum class BoundaryKind {
        CONTROL,
        AUDIO,
        VOICE
    }

    private fun boundaryKind(conn: GraphState.UIConnection): BoundaryKind = when {
        conn.output is AudioOutputJack -> BoundaryKind.AUDIO
        conn.output is VoiceOutputJack || conn.input is VoiceInputJack -> BoundaryKind.VOICE
        else -> BoundaryKind.CONTROL
    }

    /**
     * Returns true if [modulesToExtract] can be safely extracted from [graphState] into a [PatchModule].
     */
    fun canExtract(graphState: GraphState, modulesToExtract: List<Module>): Boolean {
        val uniqueModules = modulesToExtract.distinct()
        if (uniqueModules.isEmpty()) return false
        if (uniqueModules.any { it !in graphState.modules || !graphState.canDeleteModule(it) }) return false

        val selectedSet = uniqueModules.toSet()
        val crossesUnsupportedBoundary = graphState.connections.any { conn ->
            val crossesBoundary = (conn.output.module in selectedSet) != (conn.input.module in selectedSet)
            crossesBoundary && (
                conn.output is SequentialDataOutputJack ||
                    conn.input is SequentialDataInputJack
                )
        }
        if (crossesUnsupportedBoundary) return false

        if (uniqueModules.any(::hasUnsavedAudioRecording)) return false
        return true
    }

    private fun hasUnsavedAudioRecording(module: Module): Boolean = when (module) {
        is TimelineModule -> module.tracks.filterIsInstance<AudioTrack>().any { track ->
            track.sections.any { sec ->
                val audio = sec.data as? AudioSectionData
                val rec = audio?.recording
                rec != null && rec.length > 0 && audio.wavFileName == null
            }
        }
        is PatchModule -> module.graphState.modules.any(::hasUnsavedAudioRecording)
        else -> false
    }

    /**
     * Extracts [modulesToExtract] from [graphState] into a new [PatchModule].
     *
     * The candidate sub-patch is deserialized and its boundary ports validated before [graphState]
     * is modified. When [graphState] has an attached [com.syntona.dataflow.engine.DataFlowEngine],
     * the graph swap runs as an undoable [SyntonaCommand].
     *
     * @return the newly created [PatchModule], or null if extraction is unsupported or fails.
     */
    fun extractToPatch(
        graphState: GraphState,
        modulesToExtract: List<Module>,
        density: Float = 1f
    ): PatchModule? {
        val uniqueModules = modulesToExtract.distinct()
        if (!canExtract(graphState, uniqueModules)) return null
        val selectedSet = uniqueModules.toSet()

        // 1. Compute bounding box and snapshot state in graph coordinates
        val minX = uniqueModules.minOf { (graphState.modulePositions[it] ?: Offset.Zero).x }
        val minY = uniqueModules.minOf { (graphState.modulePositions[it] ?: Offset.Zero).y }
        val maxX = uniqueModules.maxOf { (graphState.modulePositions[it] ?: Offset.Zero).x }
        val savedPositions = uniqueModules.associateWith { graphState.modulePositions[it] ?: Offset.Zero }
        val savedConnections = graphState.connections.filter {
            it.output.module in selectedSet || it.input.module in selectedSet
        }

        // 2. Identify external incoming and outgoing connections
        val incomingConns = savedConnections.filter { it.output.module !in selectedSet && it.input.module in selectedSet }
        val outgoingConns = savedConnections.filter { it.output.module in selectedSet && it.input.module !in selectedSet }

        // Group incoming connections by target jack and boundary kind
        val incomingByJackAndKind = incomingConns.groupBy { Pair(it.input, boundaryKind(it)) }
        // Group outgoing connections by source jack and boundary kind
        val outgoingByJackAndKind = outgoingConns.groupBy { Pair(it.output, boundaryKind(it)) }

        // 3. Serialize selected modules to JSON before modifying the parent graph
        val json = GraphSerializer.serialize(graphState, uniqueModules, density, writeAudioFiles = false)

        // 4. Create candidate PatchModule with a unique name and deserialize into it first
        val existingNames = graphState.modules.map { it.name }.toSet()
        var patchName = "patch"
        var suffix = 1
        while (existingNames.contains(patchName)) {
            patchName = "patch$suffix"
            suffix++
        }
        val patch = PatchModule(patchName).apply {
            this.graphState.engine = graphState.engine
        }

        fun abortExtraction(): PatchModule? {
            patch.teardown()
            return null
        }

        val innerOffset = Offset(240f - minX, 80f - minY)
        val createdModules = try {
            GraphSerializer.deserialize(patch.graphState, json, innerOffset, density)
        } catch (_: Exception) {
            return abortExtraction()
        }
        if (createdModules.size != uniqueModules.size) {
            return abortExtraction()
        }
        val oldToNewMap = uniqueModules.indices.associate { i -> uniqueModules[i] to createdModules[i] }

        val patchParentConnections = mutableListOf<GraphState.UIConnection>()

        // 5. Create input modules inside patch and collect parent incoming connections
        val usedInputNames = mutableSetOf<String>()
        val genericInputNames = setOf("in", "input", "input0", "value", "ain", "ainput")

        for ((key, conns) in incomingByJackAndKind) {
            val (oldTargetJack, kind) = key
            val newTargetModule = oldToNewMap[oldTargetJack.module] ?: return abortExtraction()
            val newTargetJack = newTargetModule.inputs.find { it.name == oldTargetJack.name } ?: return abortExtraction()

            val preferredName = if (genericInputNames.contains(oldTargetJack.name.lowercase())) {
                if (kind == BoundaryKind.VOICE) "midiIn" else "in"
            } else {
                oldTargetJack.name
            }
            val finalName = chooseUniqueName(preferredName, usedInputNames)

            val targetPos = patch.graphState.modulePositions[newTargetModule] ?: Offset.Zero
            val inModPos = Offset(30f, targetPos.y)

            val patchJack = (if (kind == BoundaryKind.AUDIO && newTargetJack is AudioInputJack) {
                val aInMod = AudioInputModule()
                aInMod.name = finalName
                patch.graphState.addModule(aInMod, inModPos)
                patch.graphState.connect(aInMod.output, newTargetJack)
                aInMod.patchJack
            } else if (kind == BoundaryKind.VOICE) {
                val midiInMod = MidiJackInModule()
                midiInMod.name = finalName
                patch.graphState.addModule(midiInMod, inModPos)
                patch.graphState.connect(midiInMod.output, newTargetJack)
                midiInMod.patchJack
            } else if (newTargetJack is CommandJack) {
                val cmdMod = CommandModule()
                cmdMod.name = finalName
                patch.graphState.addModule(cmdMod, inModPos)
                patch.graphState.connect(cmdMod.output, newTargetJack)
                cmdMod.patchJack
            } else {
                val inMod = InputModule()
                inMod.name = finalName
                patch.graphState.addModule(inMod, inModPos)
                patch.graphState.connect(inMod.output, newTargetJack)
                inMod.patchJack
            }) ?: return abortExtraction()

            for (conn in conns) {
                if (!graphState.canConnect(conn.output, patchJack)) return abortExtraction()
                patchParentConnections.add(GraphState.UIConnection(conn.output, patchJack))
            }
        }

        // 6. Create output modules inside patch and collect parent outgoing connections
        val usedOutputNames = mutableSetOf<String>()
        val genericOutputNames = setOf("out", "output", "output0", "aout", "aoutput")
        val rightX = (maxX - minX) + 380f

        for ((key, conns) in outgoingByJackAndKind) {
            val (oldSourceJack, kind) = key
            val newSourceModule = oldToNewMap[oldSourceJack.module] ?: return abortExtraction()
            val newSourceJack = newSourceModule.outputs.find { it.name == oldSourceJack.name } ?: return abortExtraction()

            val preferredName = if (genericOutputNames.contains(oldSourceJack.name.lowercase())) {
                if (kind == BoundaryKind.VOICE) "midiOut" else "out"
            } else {
                oldSourceJack.name
            }
            val finalName = chooseUniqueName(preferredName, usedOutputNames)

            val sourcePos = patch.graphState.modulePositions[newSourceModule] ?: Offset.Zero
            val outModPos = Offset(rightX, sourcePos.y)

            val patchJack = (if (kind == BoundaryKind.AUDIO && newSourceJack is AudioOutputJack) {
                val aOutMod = AudioOutputModule()
                aOutMod.name = finalName
                patch.graphState.addModule(aOutMod, outModPos)
                patch.graphState.connect(newSourceJack, aOutMod.input)
                aOutMod.patchJack
            } else if (kind == BoundaryKind.VOICE) {
                val midiOutMod = MidiJackOutModule()
                midiOutMod.name = finalName
                patch.graphState.addModule(midiOutMod, outModPos)
                patch.graphState.connect(newSourceJack, midiOutMod.input)
                midiOutMod.patchJack
            } else {
                val outMod = OutputModule()
                outMod.name = finalName
                patch.graphState.addModule(outMod, outModPos)
                patch.graphState.connect(newSourceJack, outMod.input)
                outMod.patchJack
            }) ?: return abortExtraction()

            for (conn in conns) {
                if (!graphState.canConnect(patchJack, conn.input)) return abortExtraction()
                patchParentConnections.add(GraphState.UIConnection(patchJack, conn.input))
            }
        }

        // 7. Commit graph swap (undoable when engine is present)
        val command = ExtractToPatchCommand(
            graphState = graphState,
            extractedModules = uniqueModules,
            savedPositions = savedPositions,
            savedConnections = savedConnections,
            patch = patch,
            patchPosition = Offset(minX, minY),
            patchConnections = patchParentConnections
        )

        val engine = graphState.engine
        if (engine != null) {
            engine.post(command)
        } else {
            command.execute()
            graphState.tearDownDetachedModules(uniqueModules)
        }
        return patch
    }

    private class ExtractToPatchCommand(
        private val graphState: GraphState,
        private val extractedModules: List<Module>,
        private val savedPositions: Map<Module, Offset>,
        private val savedConnections: List<GraphState.UIConnection>,
        private val patch: PatchModule,
        private val patchPosition: Offset,
        private val patchConnections: List<GraphState.UIConnection>
    ) : SyntonaCommand {
        override val isUndoable = true
        override val undoScope: Any
            get() = graphState.undoScopeKey()
        private var isApplied = false

        override fun execute() {
            graphState.removeModulesDirectly(extractedModules, tearDown = false)
            graphState.detachModules(extractedModules)
            graphState.reattachModules(listOf(patch))
            graphState.addModuleDirectly(patch, patchPosition)
            patchConnections.forEach { conn ->
                if (conn.output.module in graphState.modules && conn.input.module in graphState.modules) {
                    graphState.connectDirectly(conn.output, conn.input)
                }
            }
            graphState.clearSelection()
            graphState.selectModule(patch)
            isApplied = true
            graphState.markChanged()
            patch.graphState.markChanged()
        }

        override fun undo() {
            graphState.removeModulesDirectly(listOf(patch), tearDown = false)
            graphState.detachModules(listOf(patch))
            graphState.reattachModules(extractedModules)
            extractedModules.forEach { module ->
                graphState.addModuleDirectly(module, savedPositions[module] ?: Offset.Zero)
            }
            savedConnections.forEach { conn ->
                if (conn.output.module in graphState.modules && conn.input.module in graphState.modules) {
                    graphState.connectDirectly(conn.output, conn.input)
                }
            }
            graphState.clearSelection()
            extractedModules.forEach { graphState.selectModule(it) }
            isApplied = false
            graphState.markChanged()
        }

        override fun discard() {
            if (isApplied) {
                graphState.tearDownDetachedModules(extractedModules)
            } else {
                graphState.tearDownDetachedModules(listOf(patch))
            }
        }
    }

    private fun chooseUniqueName(
        preferredName: String,
        usedNames: MutableSet<String>
    ): String {
        if (!usedNames.contains(preferredName)) {
            usedNames.add(preferredName)
            return preferredName
        }
        var count = 2
        while (usedNames.contains("${preferredName}$count")) {
            count++
        }
        val result = "${preferredName}$count"
        usedNames.add(result)
        return result
    }
}
