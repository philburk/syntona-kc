package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.syntona.dataflow.model.Module

/**
 * A patch that is played by the MIDI messages sent to its "input" jack.
 *
 * It has built-in input modules named "on", "off", "pitch", "amplitude", "pressure" and "duration".
 * Those get their values from the notes, so they do not have jacks on the outside of the patch.
 */
abstract class VoicePatchModule(name: String, type: String) : PatchModule(name, type) {
    override val isAllowedInPolyPatch: Boolean
        get() = false

    val voiceInputJack = addVoiceInput("input", isKickable = true)

    /**
     * Add any built-in modules that are missing.
     * Call this when the patch is created, and after loading one that may have been saved without them.
     */
    open fun ensureDefaultModulesExist() {
        ensureInputExists("on", isAudioAllowed = false) { Offset(50f, 50f) }
        ensureInputExists("off", isAudioAllowed = false) { Offset(50f, 100f) }
        ensureInputExists("pitch") { Offset(50f, 150f) }
        ensureInputExists("amplitude") { Offset(50f, 200f) }
        val pressure = ensureInputExists("pressure") { Offset(50f, 250f) }
        ensureInputExists("duration") {
            val pressurePosition = graphState.modulePositions[pressure]
            if (pressurePosition != null) Offset(pressurePosition.x, pressurePosition.y + 50f) else Offset(50f, 300f)
        }
    }

    private fun ensureInputExists(
        name: String,
        isAudioAllowed: Boolean = true,
        getPosition: () -> Offset,
    ): Module {
        val existing = graphState.modules.find {
            (it is InputModule || (isAudioAllowed && it is AudioInputModule)) && it.name == name
        }
        if (existing != null) {
            existing.isIntrinsic = true
            return existing
        }
        val added = InputModule().apply { isIntrinsic = true }
        added.name = name
        graphState.addModule(added, getPosition())
        return added
    }

    override fun isReservedInputName(name: String): Boolean = isSpecialVoiceInput(name)

    protected fun isSpecialVoiceInput(name: String): Boolean {
        val n = name.lowercase()
        if (n in SPECIAL_INPUT_NAMES) return true
        return n.startsWith("control") && n.removePrefix("control").toIntOrNull() != null
    }

    override fun onChildModuleAdded(module: Module) {
        if (isSpecialVoiceInput(module.name)) {
            // These are set by the MIDI messages so they do not need a jack.
            when (module) {
                is AudioInputModule -> module.patch = this
                is InputModule -> module.patch = this
                is CommandModule -> module.patch = this
                is MidiJackInModule -> module.patch = this
                else -> {
                    super.onChildModuleAdded(module)
                    return
                }
            }
            module.parentPatch = this
            return
        }
        super.onChildModuleAdded(module)
    }

    /**
     * Checks if [module] is intrinsic (built-in) to this patch.
     */
    open fun isModuleIntrinsic(module: Module): Boolean =
        module.isIntrinsic ||
            ((module is InputModule || module is AudioInputModule) && module.name.lowercase() in BUILT_IN_INPUT_NAMES)

    override fun canDeleteChildModule(module: Module): Boolean =
        super.canDeleteChildModule(module) && !isModuleIntrinsic(module)

    companion object {
        /** Fallback duration (seconds) dispatched to voices on plain NOTE_ON commands. */
        const val DEFAULT_NOTE_DURATION_SECONDS = 0.3

        private val BUILT_IN_INPUT_NAMES = setOf("on", "off", "pitch", "amplitude", "pressure", "duration")
        private val SPECIAL_INPUT_NAMES = BUILT_IN_INPUT_NAMES + setOf("pitchbend", "gate")
    }
}
