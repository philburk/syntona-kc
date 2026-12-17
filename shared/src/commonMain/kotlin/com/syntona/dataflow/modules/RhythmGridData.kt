package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.model.ExponentialTaper
import com.syntona.dataflow.model.Message
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Output modes supported by rhythm grid rows and BeatLine Rhythm tracks.
 */
enum class GridOutputMode(
    val displayName: String,
    val shortTag: String,
    val isMidi: Boolean
) {
    /** MIDI NOTE with fixed pitch; vertical drag edits velocity (0.05..1.0). */
    RHYTHM("Rhythm (Velocity)", "R", isMidi = true),

    /** MIDI NOTE with fixed velocity; vertical drag edits semitone pitch (minPitch..maxPitch). */
    MELODY("Melody (Pitch)", "M", isMidi = true),

    /** MIDI CONTROL_CHANGE for a configured CC number; vertical drag edits value (0.0..1.0). */
    CONTROL("Control (CC)", "C", isMidi = true),

    /** Regular scalar FloatValue message; vertical drag edits value in [minValue, maxValue]. */
    RAW_VALUE("Raw Value", "V", isMidi = false);

    fun next(): GridOutputMode = entries[(ordinal + 1) % entries.size]
}

/**
 * Beat subdivisions supported by BeatLine Rhythm tracks.
 * All denominators divide [PianoRollTiming.TPB] (240) evenly.
 */
enum class GridDivision(
    val label: String,
    val stepsPerBeat: Int
) {
    BEAT("beat", 1),
    BEAT_2("beat/2", 2),
    BEAT_3("beat/3", 3),
    BEAT_4("beat/4", 4),
    BEAT_6("beat/6", 6),
    BEAT_8("beat/8", 8);

    val ticksPerStep: Int
        get() = PianoRollTiming.TPB / stepsPerBeat

    val beatsPerStep: Double
        get() = 1.0 / stepsPerBeat.toDouble()
}

/**
 * State of a single step cell in a rhythm grid.
 * Numeric fields are stored separately from [enabled] so toggling a step off and back on
 * preserves its edited velocity, pitch, CC, and raw values.
 */
data class GridCell(
    val enabled: Boolean = false,
    val velocity: Double = DEFAULT_VELOCITY,
    val pitch: Double = DEFAULT_PITCH,
    val ccValue: Double = DEFAULT_CC_VALUE,
    val rawValue: Double = DEFAULT_RAW_VALUE
) {
    companion object {
        const val DEFAULT_VELOCITY = 0.5
        const val MIN_VELOCITY = 0.05
        const val DEFAULT_PITCH = 60.0
        const val DEFAULT_CC_VALUE = 0.5
        const val DEFAULT_RAW_VALUE = 1.0
    }
}

private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** Converts a MIDI note number to a compact name such as "C4" for pitch 60. */
fun midiPitchToNoteName(pitch: Double): String {
    val midi = round(pitch).toInt().coerceIn(0, 127)
    val note = NOTE_NAMES[midi % 12]
    val octave = (midi / 12) - 1
    return "$note$octave"
}

/** Formats a numeric value concisely for grid cells and tooltips without JVM-only APIs. */
fun formatGridNumber(value: Double): String {
    if (!value.isFinite()) return value.toString()
    if (abs(value) < 1e-9) return "0"
    val roundedInt = round(value)
    if (abs(value - roundedInt) < 1e-6) {
        return roundedInt.toLong().toString()
    }
    val absVal = abs(value)
    val decimals = when {
        absVal >= 100.0 -> 1
        absVal >= 1.0 -> 2
        else -> 2
    }
    val factor = if (decimals == 1) 10.0 else 100.0
    val scaled = round(value * factor) / factor
    val s = scaled.toString()
    return if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
}

/**
 * Per-row (or per-track) configuration defining output message type, ranges, and defaults.
 */
class GridRowConfig(
    initialLabel: String = "r0",
    initialOutputMode: GridOutputMode = GridOutputMode.RAW_VALUE,
    initialDefaultPitch: Double = GridCell.DEFAULT_PITCH,
    initialDefaultVelocity: Double = GridCell.DEFAULT_VELOCITY,
    initialMinPitch: Double = 48.0,
    initialMaxPitch: Double = 72.0,
    initialNoteDurationMs: Double = 100.0,
    initialNoteGateFraction: Double = 0.8,
    initialCcNumber: Int = 1,
    initialMinValue: Double = 0.0,
    initialMaxValue: Double = 1.0,
    initialIsInteger: Boolean = false,
    initialIsExponential: Boolean = false
) {
    var label by mutableStateOf(initialLabel)
    var outputMode by mutableStateOf(initialOutputMode)
    var defaultPitch by mutableDoubleStateOf(initialDefaultPitch.coerceIn(0.0, 127.0))
    var defaultVelocity by mutableDoubleStateOf(initialDefaultVelocity.coerceIn(GridCell.MIN_VELOCITY, 1.0))
    var minPitch by mutableDoubleStateOf(initialMinPitch.coerceIn(0.0, 127.0))
    var maxPitch by mutableDoubleStateOf(initialMaxPitch.coerceIn(0.0, 127.0))
    var noteDurationMs by mutableDoubleStateOf(initialNoteDurationMs.coerceIn(1.0, 5000.0))
    var noteGateFraction by mutableDoubleStateOf(initialNoteGateFraction.coerceIn(0.05, 1.0))
    var ccNumber by mutableIntStateOf(initialCcNumber.coerceIn(0, 127))
    var minValue by mutableDoubleStateOf(initialMinValue)
    var maxValue by mutableDoubleStateOf(initialMaxValue)
    var isInteger by mutableStateOf(initialIsInteger)
    var isExponential by mutableStateOf(initialIsExponential)

    /** Creates a [GridCell] initialized with this row's defaults. */
    fun defaultCell(enabled: Boolean = false): GridCell {
        val low = minOf(minValue, maxValue)
        val high = maxOf(minValue, maxValue)
        val rawDefault = when {
            1.0 in low..high -> 1.0
            else -> maxValue
        }
        return GridCell(
            enabled = enabled,
            velocity = defaultVelocity,
            pitch = defaultPitch,
            ccValue = GridCell.DEFAULT_CC_VALUE,
            rawValue = if (isInteger) round(rawDefault) else rawDefault
        )
    }

    /** Returns a normalized 0..1 bar height for [cell] according to [outputMode]. */
    fun normalizedValue(cell: GridCell): Float {
        return when (outputMode) {
            GridOutputMode.RHYTHM -> {
                ((cell.velocity - GridCell.MIN_VELOCITY) / (1.0 - GridCell.MIN_VELOCITY))
                    .toFloat().coerceIn(0f, 1f)
            }
            GridOutputMode.MELODY -> {
                val low = minOf(minPitch, maxPitch)
                val high = maxOf(minPitch, maxPitch)
                val span = (high - low).takeIf { it > 0.0 } ?: return 0.5f
                ((cell.pitch - low) / span).toFloat().coerceIn(0f, 1f)
            }
            GridOutputMode.CONTROL -> {
                cell.ccValue.toFloat().coerceIn(0f, 1f)
            }
            GridOutputMode.RAW_VALUE -> {
                ExponentialTaper.valueToFraction(
                    value = cell.rawValue,
                    min = minValue,
                    max = maxValue,
                    isExponential = isExponential
                ).toFloat().coerceIn(0f, 1f)
            }
        }
    }

    /** Returns a copy of [cell] with its active mode's value updated from [norm] in 0..1. */
    fun withNormalizedValue(cell: GridCell, norm: Float): GridCell {
        val u = norm.toDouble().coerceIn(0.0, 1.0)
        return when (outputMode) {
            GridOutputMode.RHYTHM -> {
                val vel = GridCell.MIN_VELOCITY + u * (1.0 - GridCell.MIN_VELOCITY)
                val rounded = round(vel * 100.0) / 100.0
                cell.copy(velocity = rounded.coerceIn(GridCell.MIN_VELOCITY, 1.0))
            }
            GridOutputMode.MELODY -> {
                val low = minOf(minPitch, maxPitch)
                val high = maxOf(minPitch, maxPitch)
                val pitch = round(low + u * (high - low)).coerceIn(0.0, 127.0)
                cell.copy(pitch = pitch)
            }
            GridOutputMode.CONTROL -> {
                val rounded = round(u * 100.0) / 100.0
                cell.copy(ccValue = rounded.coerceIn(0.0, 1.0))
            }
            GridOutputMode.RAW_VALUE -> {
                val raw = ExponentialTaper.fractionToValue(
                    fraction = u,
                    min = minValue,
                    max = maxValue,
                    isExponential = isExponential
                )
                val finalVal = if (isInteger) round(raw) else raw
                cell.copy(rawValue = finalVal)
            }
        }
    }

    /** Concise label drawn inside a cell when cell dimensions allow. */
    fun formatCellShort(cell: GridCell): String {
        return when (outputMode) {
            GridOutputMode.RHYTHM -> "${round(cell.velocity * 100.0).toInt()}"
            GridOutputMode.MELODY -> midiPitchToNoteName(cell.pitch)
            GridOutputMode.CONTROL -> "${round(cell.ccValue * 100.0).toInt()}"
            GridOutputMode.RAW_VALUE -> formatGridNumber(cell.rawValue)
        }
    }

    /** Detailed readout shown in a floating badge while dragging a cell's value. */
    fun formatCellTooltip(cell: GridCell): String {
        return when (outputMode) {
            GridOutputMode.RHYTHM -> "Vel ${formatGridNumber(cell.velocity)}"
            GridOutputMode.MELODY -> "${midiPitchToNoteName(cell.pitch)} (${round(cell.pitch).toInt()})"
            GridOutputMode.CONTROL -> "CC$ccNumber: ${formatGridNumber(cell.ccValue)}"
            GridOutputMode.RAW_VALUE -> formatGridNumber(cell.rawValue)
        }
    }

    /** Builds the outgoing [Message] for an active [cell] at [time]. */
    fun buildMessage(
        time: ScoreTime,
        cell: GridCell,
        durationSec: Double,
        allocateTag: () -> Int
    ): Message {
        return when (outputMode) {
            GridOutputMode.RHYTHM -> Message.VoiceMessage(
                time = time,
                opcode = Message.VoiceOpcode.NOTE,
                tag = allocateTag(),
                value = defaultPitch,
                extra = cell.velocity.coerceIn(0.0, 1.0),
                duration = durationSec.coerceAtLeast(0.001)
            )
            GridOutputMode.MELODY -> Message.VoiceMessage(
                time = time,
                opcode = Message.VoiceOpcode.NOTE,
                tag = allocateTag(),
                value = cell.pitch.coerceIn(0.0, 127.0),
                extra = defaultVelocity.coerceIn(0.0, 1.0),
                duration = durationSec.coerceAtLeast(0.001)
            )
            GridOutputMode.CONTROL -> Message.VoiceMessage(
                time = time,
                opcode = Message.VoiceOpcode.CONTROL_CHANGE,
                tag = -1,
                value = cell.ccValue.coerceIn(0.0, 1.0),
                extra = ccNumber.toDouble()
            )
            GridOutputMode.RAW_VALUE -> Message.FloatValue(
                time = time,
                value = cell.rawValue
            )
        }
    }

    /** Updates scalar range metadata (used when wiring to a target input jack in RAW_VALUE mode). */
    fun adoptScalarRange(min: Double, max: Double, isInteger: Boolean, isExponential: Boolean) {
        this.minValue = min
        this.maxValue = max
        this.isInteger = isInteger
        this.isExponential = isExponential
    }

    fun copy(): GridRowConfig = GridRowConfig(
        initialLabel = label,
        initialOutputMode = outputMode,
        initialDefaultPitch = defaultPitch,
        initialDefaultVelocity = defaultVelocity,
        initialMinPitch = minPitch,
        initialMaxPitch = maxPitch,
        initialNoteDurationMs = noteDurationMs,
        initialNoteGateFraction = noteGateFraction,
        initialCcNumber = ccNumber,
        initialMinValue = minValue,
        initialMaxValue = maxValue,
        initialIsInteger = isInteger,
        initialIsExponential = isExponential
    )
}
