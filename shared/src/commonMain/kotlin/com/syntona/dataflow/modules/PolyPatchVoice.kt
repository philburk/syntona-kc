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
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.Message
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

    var currentPitch: Double = 60.0
    var currentAmplitude: Double = 1.0
    var currentDuration: Double = 1.0
    var pitchBend: Double = 0.0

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
        this.currentPitch = pitch
        this.currentAmplitude = amplitude
        this.currentDuration = duration
        val now = if (msgTime != ScoreTime.Zero) msgTime else ScoreClock.now()

        // 1. Dispatch duration (in seconds)
        val durMod = findVoiceSpecialInput("duration")
        when (durMod) {
            is InputModule -> durMod.receive(Message.FloatValue(now, duration))
            is AudioInputModule -> durMod.passThrough.input.set(0, duration.toFloat())
        }

        // 2. Dispatch amplitude
        val ampMod = findVoiceSpecialInput("amplitude")
        when (ampMod) {
            is InputModule -> ampMod.receive(Message.FloatValue(now, amplitude))
            is AudioInputModule -> ampMod.passThrough.input.set(0, amplitude.toFloat())
        }

        // 3. Dispatch pitch
        val totalPitch = pitch + pitchBend
        val pitchMod = findVoiceSpecialInput("pitch")
        when (pitchMod) {
            is InputModule -> pitchMod.receive(Message.FloatValue(now, totalPitch))
            is AudioInputModule -> pitchMod.passThrough.input.set(0, totalPitch.toFloat())
        }

        // 4. Dispatch gate (high) if legacy/custom gate module exists
        val gateMod = findVoiceSpecialInput("gate")
        when (gateMod) {
            is AudioInputModule -> gateMod.passThrough.input.set(0, 1.0f)
            is InputModule -> gateMod.receive(Message.FloatValue(now, 1.0))
        }

        // 5. Dispatch "on" event last so parameters have settled before envelopes trigger
        val onMod = findVoiceSpecialInput("on")
        when (onMod) {
            is InputModule -> onMod.receive(Message.FloatValue(now, 1.0))
        }
    }

    /** Executes voice dataflow note-off release on the DataFlowEngine thread. */
    internal fun dispatchNoteOff(msgTime: ScoreTime, timeStamp: TimeStamp) {
        val now = if (msgTime != ScoreTime.Zero) msgTime else ScoreClock.now()

        // 1. Dispatch "off" event
        val offMod = findVoiceSpecialInput("off")
        when (offMod) {
            is InputModule -> offMod.receive(Message.FloatValue(now, 0.0))
        }

        // 2. Dispatch gate (low) if legacy/custom gate module exists
        val gateMod = findVoiceSpecialInput("gate")
        when (gateMod) {
            is AudioInputModule -> gateMod.passThrough.input.set(0, 0.0f)
            is InputModule -> gateMod.receive(Message.FloatValue(now, 0.0))
        }
    }

    /** Updates per-voice pitch bend on the DataFlowEngine thread. */
    internal fun dispatchSetPitchBend(pitchBend: Double, msgTime: ScoreTime, timeStamp: TimeStamp) {
        this.pitchBend = pitchBend
        val now = if (msgTime != ScoreTime.Zero) msgTime else ScoreClock.now()
        val totalPitch = currentPitch + pitchBend
        val pitchMod = findVoiceSpecialInput("pitch")
        when (pitchMod) {
            is InputModule -> pitchMod.receive(Message.FloatValue(now, totalPitch))
            is AudioInputModule -> pitchMod.passThrough.input.set(0, totalPitch.toFloat())
        }
    }

    /** Dispatches a named voice control port update on the DataFlowEngine thread. */
    internal fun dispatchSetPort(portName: String, value: Double, msgTime: ScoreTime, timeStamp: TimeStamp) {
        val now = if (msgTime != ScoreTime.Zero) msgTime else ScoreClock.now()
        val mod = findVoiceSpecialInput(portName)
        when (mod) {
            is InputModule -> mod.receive(Message.FloatValue(now, value))
            is AudioInputModule -> mod.passThrough.input.set(0, value.toFloat())
        }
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
