package com.syntona.dataflow.modules

import com.softsynth.ksyn.AudioSample
import com.softsynth.ksyn.ports.UnitInputPort
import com.softsynth.ksyn.ports.UnitOutputPort
import com.softsynth.ksyn.shared.time.TimeStamp
import com.softsynth.ksyn.unitgen.Circuit
import com.softsynth.ksyn.unitgen.PassThrough
import com.softsynth.ksyn.unitgen.UnitGenerator
import com.softsynth.ksyn.voices.PitchedVoice
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.Module

/**
 * A hidden [PatchModule] representing one voice inside a [PolyPatchModule].
 *
 * It contains its own [com.syntona.dataflow.editor.GraphState] where per-voice modules and connections run.
 * Voice audio is routed through [outputPassThrough] to the parent [PolyPatchModule]'s master mixer.
 */
class PolyPatchVoice(
    val voiceIndex: Int,
    val parentPolyPatch: PolyPatchModule
) : PatchModule("voice$voiceIndex"), PitchedVoice {

    val templateToVoiceMap = mutableMapOf<Module, Module>()
    val voiceToTemplateMap = mutableMapOf<Module, Module>()

    val voiceCircuit = Circuit()
    val outputPassThrough = PassThrough()

    private val sender = VoiceInputSender(::findVoiceSpecialInput)

    val currentPitch: Double get() = sender.pitch
    val currentAmplitude: Double get() = sender.amplitude
    val currentDuration: Double get() = sender.duration
    val pitchBend: Double get() = sender.pitchBend

    init {
        voiceCircuit.add(outputPassThrough)
    }

    fun addVoiceUnit(unit: UnitGenerator) {
        if (unit.circuit === voiceCircuit) return
        if (unit.circuit != null) {
            (unit.circuit as? Circuit)?.remove(unit)
            unit.setCircuit(null)
        }
        SynthKSyn.synth.remove(unit)
        voiceCircuit.add(unit)
    }

    fun removeVoiceUnit(unit: UnitGenerator) {
        if (unit.circuit === voiceCircuit) {
            voiceCircuit.remove(unit)
        }
    }

    override fun onChildModuleAdded(module: Module) {
        module.parentPatch = this
        // PolyPatchVoice is an internal voice execution container; it does not expose outer patch jacks
    }

    override fun getOutputPort(): UnitOutputPort {
        return outputPassThrough.output
    }

    override fun getUnitGenerator(): UnitGenerator {
        return voiceCircuit
    }

    override fun getPitchPort(): UnitInputPort? {
        val pitchMod = findVoiceSpecialInput("pitch")
        return (pitchMod as? AudioInputModule)?.passThrough?.input
    }

    override fun noteOn(pitch: Double, amplitude: Double, timeStamp: TimeStamp) {
        postOrRunOnEngine {
            dispatchNoteOn(pitch, amplitude, PolyPatchModule.DEFAULT_NOTE_DURATION_SECONDS, ScoreTime.Zero, timeStamp)
        }
    }

    override fun noteOff(timeStamp: TimeStamp) {
        postOrRunOnEngine {
            dispatchNoteOff(ScoreTime.Zero, timeStamp)
        }
    }

    override fun setPitchBend(pitchBend: Double, timeStamp: TimeStamp) {
        postOrRunOnEngine {
            dispatchSetPitchBend(pitchBend, ScoreTime.Zero, timeStamp)
        }
    }

    override fun setPort(portName: String, value: AudioSample, timeStamp: TimeStamp) {
        postOrRunOnEngine {
            dispatchSetPort(portName, value.toDouble(), ScoreTime.Zero, timeStamp)
        }
    }

    fun setPressure(value: Double, timeStamp: TimeStamp) {
        postOrRunOnEngine {
            dispatchSetPort("pressure", value, ScoreTime.Zero, timeStamp)
        }
    }

    fun setProgram(value: Double, timeStamp: TimeStamp) {
        postOrRunOnEngine {
            dispatchSetPort("program", value, ScoreTime.Zero, timeStamp)
        }
    }

    /** Runs [action] on the DataFlowEngine thread so Compose state and dataflow modules are never touched on the audio thread. */
    private inline fun postOrRunOnEngine(crossinline action: () -> Unit) {
        val e = graphState.engine ?: parentPolyPatch.graphState.engine
        if (e != null) {
            e.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() = action()
                override fun undo() {}
            })
        } else {
            action()
        }
    }

    /** Executes voice dataflow initialization for a note-on on the DataFlowEngine thread. */
    internal fun dispatchNoteOn(
        pitch: Double,
        amplitude: Double,
        duration: Double,
        msgTime: ScoreTime,
        timeStamp: TimeStamp,
    ) {
        SynthKSyn.synth.queueCommand {
            voiceCircuit.isEnabled = true
        }
        sender.noteOn(pitch, amplitude, duration, msgTime)
    }

    /** Executes voice dataflow note-off release on the DataFlowEngine thread. */
    internal fun dispatchNoteOff(msgTime: ScoreTime, timeStamp: TimeStamp) {
        sender.noteOff(msgTime)
    }

    /** Updates per-voice pitch bend on the DataFlowEngine thread. */
    internal fun dispatchSetPitchBend(pitchBend: Double, msgTime: ScoreTime, timeStamp: TimeStamp) {
        sender.bendPitch(pitchBend, msgTime)
    }

    /** Dispatches a named voice control port update on the DataFlowEngine thread. */
    internal fun dispatchSetPort(portName: String, value: Double, msgTime: ScoreTime, timeStamp: TimeStamp) {
        sender.send(portName, value, msgTime)
    }

    fun findVoiceSpecialInput(name: String): Module? {
        val lower = name.lowercase()
        val templateMod = parentPolyPatch.graphState.modules.find { it.name.lowercase() == lower }
        if (templateMod != null) {
            val mapped = templateToVoiceMap[templateMod]
            if (mapped != null) return mapped
        }
        return graphState.modules.find { it.name.lowercase() == lower }
    }

    override fun usePreset(presetIndex: Int) {
        // Presets not used in custom patch voices
    }

    override fun teardown() {
        outputPassThrough.output.disconnectAll()
        outputPassThrough.input.disconnectAll()
        voiceCircuit.remove(outputPassThrough)
        for (unit in voiceCircuit.getUnits().toList()) {
            voiceCircuit.remove(unit)
        }
        super.teardown()
    }
}
