package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.VoiceInputJack

/**
 * Places a MIDI voice input port on the parent [PatchModule].
 *
 * Incoming [Message.VoiceMessage]s arriving at the parent patch's [patchJack]
 * are forwarded out [output] inside the patch.
 */
open class MidiJackInModule : Module("midiJackIn") {
    val output = addVoiceOutput("out")

    private var _name by mutableStateOf("midiJackIn")
    override var name: String
        get() = _name
        set(value) {
            _name = value
            patchJack?.name = value
        }

    // Set by the parent PatchModule when this module is added to its graphState
    internal var patch: PatchModule? = null
    var patchJack: VoiceInputJack? = null

    fun receive(msg: Message) {
        if (msg is Message.VoiceMessage) {
            output.send(msg)
        }
    }

    override fun execute(triggerMessage: Message) {}
}
