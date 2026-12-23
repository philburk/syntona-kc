package com.syntona.dataflow.modules

import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module

/**
 * Plays notes by sending values to the special input modules of a voice, such as "pitch" and "on".
 *
 * @param findInput returns the input module with this name, or null if there is none
 */
internal class VoiceInputSender(private val findInput: (String) -> Module?) {
    var pitch: Double = 60.0
        private set
    var amplitude: Double = 1.0
        private set
    var duration: Double = 1.0
        private set

    /** In semitones, added to the pitch of each note. */
    var pitchBend: Double = 0.0

    /** Start a note. The "on" is sent last so the other values have settled before envelopes trigger. */
    fun noteOn(pitch: Double, amplitude: Double, duration: Double, msgTime: ScoreTime) {
        this.duration = duration
        val now = timeOrNow(msgTime)
        send("duration", duration, now)
        changeNote(pitch, amplitude, now)
        send("gate", 1.0, now) // only in legacy or custom patches
        trigger("on", 1.0, now)
    }

    /** Change the pitch and amplitude without starting a new note. */
    fun changeNote(pitch: Double, amplitude: Double, msgTime: ScoreTime) {
        this.pitch = pitch
        this.amplitude = amplitude
        val now = timeOrNow(msgTime)
        send("amplitude", amplitude, now)
        send("pitch", pitch + pitchBend, now)
    }

    fun noteOff(msgTime: ScoreTime) {
        val now = timeOrNow(msgTime)
        trigger("off", 0.0, now)
        send("gate", 0.0, now)
    }

    fun bendPitch(pitchBend: Double, msgTime: ScoreTime) {
        this.pitchBend = pitchBend
        send("pitch", pitch + pitchBend, timeOrNow(msgTime))
    }

    /** Send to a control or audio input. */
    fun send(name: String, value: Double, msgTime: ScoreTime) {
        when (val input = findInput(name)) {
            is InputModule -> input.receive(Message.FloatValue(timeOrNow(msgTime), value))
            is AudioInputModule -> input.passThrough.input.set(0, value.toFloat())
            else -> {}
        }
    }

    /** Send an event, which only makes sense for a control input. */
    private fun trigger(name: String, value: Double, now: ScoreTime) {
        (findInput(name) as? InputModule)?.receive(Message.FloatValue(now, value))
    }

    private fun timeOrNow(time: ScoreTime): ScoreTime =
        if (time != ScoreTime.Zero) time else ScoreClock.now()
}
