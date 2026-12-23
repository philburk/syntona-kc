package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.softsynth.ksyn.voices.Articulation
import com.softsynth.ksyn.voices.HeldNotes
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message

/**
 * A patch that plays one note at a time, for example a flute or a reed.
 *
 * Unlike a [PolyPatchModule], this is not a template for background voices.
 * The modules inside the patch are the ones that make the sound.
 *
 * It keeps sounding as long as any note is held:
 * - A new note changes the pitch and sends "on". But a [Articulation.LEGATO] note that overlaps
 *   another note only changes the pitch and amplitude.
 * - Releasing the note that is sounding returns to the most recent note that is still held,
 *   by changing the pitch and amplitude.
 * - "off" is only sent when no note is held.
 */
class MonoPatchModule(name: String = "monoPatch") : VoicePatchModule(name, "monoPatch") {

    private val heldNotes = HeldNotes()
    private val sender = VoiceInputSender { inputName ->
        graphState.modules.find {
            (it is InputModule || it is AudioInputModule) && it.name.equals(inputName, ignoreCase = true)
        }
    }
    private val pendingNoteOffs = mutableMapOf<Int, ScheduledEvent>()

    /** The tag of the note that is sounding, or was the last to sound. */
    private var soundingTag: Int? = null

    /** The bend for every note. A bend for one note ends with that note. */
    private var channelBend = 0.0

    init {
        ensureDefaultModulesExist()
        // The user can replace this, for example with a stereo output.
        val output = AudioOutputModule()
        output.name = "output"
        graphState.addModule(output, Offset(450f, 200f))
    }

    override fun onMessageReceived(jack: InputJack, msg: Message) {
        if (jack === voiceInputJack && msg is Message.VoiceMessage) {
            when (msg.opcode) {
                Message.VoiceOpcode.NOTE_ON -> startNote(msg, DEFAULT_NOTE_DURATION_SECONDS)
                Message.VoiceOpcode.NOTE_OFF -> releaseNote(msg.tag, msg.time)
                Message.VoiceOpcode.NOTE -> {
                    val duration = msg.duration.coerceAtLeast(0.0)
                    startNote(msg, duration)
                    scheduleRelease(msg.tag, msg.time + ScoreTime.fromSeconds(duration))
                }
                Message.VoiceOpcode.CONTROL_CHANGE -> setControl(msg, "control${msg.extra.toInt()}")
                Message.VoiceOpcode.PRESSURE -> setControl(msg, "pressure")
                Message.VoiceOpcode.PROGRAM_CHANGE -> setControl(msg, "program")
                Message.VoiceOpcode.PITCH_BEND -> {
                    if (msg.tag == ALL_NOTES_TAG) channelBend = msg.value
                    if (isForSoundingNote(msg.tag)) sender.bendPitch(msg.value, msg.time)
                }
            }
        }
        super.onMessageReceived(jack, msg)
    }

    private fun startNote(msg: Message.VoiceMessage, duration: Double) {
        pendingNoteOffs.remove(msg.tag)?.cancel()
        val wasSounding = heldNotes.current != null
        val mustStopFirst = heldNotes.noteOn(HeldNotes.Note(msg.tag, msg.value, msg.extra, msg.articulation))
        if (mustStopFirst) {
            sender.noteOff(msg.time)
        }
        soundingTag = msg.tag
        sender.pitchBend = channelBend
        if (msg.articulation == Articulation.LEGATO && wasSounding && !mustStopFirst) {
            sender.changeNote(msg.value, msg.extra, msg.time)
        } else {
            sender.noteOn(msg.value, msg.extra, duration, msg.time)
        }
    }

    private fun scheduleRelease(tag: Int, offTime: ScoreTime) {
        val engine = graphState.engine
        if (engine == null) {
            releaseNote(tag, offTime)
            return
        }
        pendingNoteOffs[tag] = engine.schedule(offTime) { releaseNote(tag, offTime) }
    }

    private fun releaseNote(tag: Int, time: ScoreTime) {
        pendingNoteOffs.remove(tag)?.cancel()
        heldNotes.noteOff(tag)
        val engine = graphState.engine
        if (engine == null) {
            resolveHeldNotes(time)
            return
        }
        // Wait for any other notes that start or stop at the same time.
        engine.post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() = resolveHeldNotes(time)
            override fun undo() {}
        })
    }

    private fun resolveHeldNotes(time: ScoreTime) {
        when (val action = heldNotes.resolve()) {
            HeldNotes.Action.Continue -> {}
            is HeldNotes.Action.Stop -> sender.noteOff(time)
            is HeldNotes.Action.Return -> {
                val note = action.note
                soundingTag = note.tag
                sender.pitchBend = channelBend
                sender.changeNote(note.pitch, note.amplitude, time)
            }
        }
    }

    private fun setControl(msg: Message.VoiceMessage, inputName: String) {
        if (isForSoundingNote(msg.tag)) sender.send(inputName, msg.value, msg.time)
    }

    private fun isForSoundingNote(tag: Int): Boolean = tag == ALL_NOTES_TAG || tag == soundingTag

    private fun forgetNotes() {
        pendingNoteOffs.values.forEach { it.cancel() }
        pendingNoteOffs.clear()
        heldNotes.clear()
    }

    override fun onDetached() {
        forgetNotes()
        sender.noteOff(ScoreClock.now())
        super.onDetached()
    }

    override fun teardown() {
        forgetNotes()
        super.teardown()
    }

    private companion object {
        /** Used by messages that apply to every note. */
        const val ALL_NOTES_TAG = -1
    }
}
