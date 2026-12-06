package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.VoiceOutputJack

/**
 * Places a MIDI voice output port on the parent [PatchModule].
 *
 * [Message.VoiceMessage]s arriving at [input] inside the patch are forwarded
 * out the parent patch's [patchJack].
 */
open class MidiJackOutModule : Module("midiJackOut") {
    val input = addVoiceInput("in")

    private var _name by mutableStateOf("midiJackOut")
    override var name: String
        get() = _name
        set(value) {
            _name = value
            patchJack?.name = value
            (patch as? TrackPatchModule)?.track?.syncOutputNamesForChild(this)
        }

    // Set by the parent PatchModule when this module is added to its graphState
    internal var patch: PatchModule? = null
    var patchJack: VoiceOutputJack? = null

    override fun onMessageReceived(jack: InputJack, msg: Message) {
        if (jack === input && msg is Message.VoiceMessage) {
            patch?.receiveFromMidiJackOutModule(this, msg)
        }
        super.onMessageReceived(jack, msg)
    }

    override fun execute(triggerMessage: Message) {}
}
