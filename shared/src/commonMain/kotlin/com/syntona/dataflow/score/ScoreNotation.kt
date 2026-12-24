package com.syntona.dataflow.score

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.softsynth.ksyn.voices.Articulation
import com.syntona.dataflow.modules.PianoRollTiming
import kotlin.math.roundToInt

enum class NoteLetter(val semitoneOffset: Int, val display: String) {
    C(0, "C"),
    D(2, "D"),
    E(4, "E"),
    F(5, "F"),
    G(7, "G"),
    A(9, "A"),
    B(11, "B"),
}

enum class Accidental(val alter: Int, val glyph: String, val symbol: String) {
    FLAT(-1, SmuflGlyphs.ACCIDENTAL_FLAT, "b"),
    NATURAL(0, SmuflGlyphs.ACCIDENTAL_NATURAL, "n"),
    SHARP(1, SmuflGlyphs.ACCIDENTAL_SHARP, "#"),
}

/** Diatonic pitch spelling separating letter+octave from chromatic alteration. */
data class SpelledPitch(
    val letter: NoteLetter,
    val alter: Int = 0,
    val octave: Int = 4,
) {
    val midiPitch: Int get() = (octave + 1) * 12 + letter.semitoneOffset + alter

    /** Absolute diatonic step (`C4` = 28). */
    val diatonicStep: Int get() = octave * 7 + letter.ordinal

    fun pitchClassName(): String {
        val suffix = when (alter) {
            1 -> "#"
            -1 -> "b"
            else -> ""
        }
        return "${letter.display}$suffix"
    }

    fun displayName(): String = "${pitchClassName()}$octave"

    /** Formats pitch name and MIDI number, e.g. `"C#4, 61"`. */
    fun pitchDisplay(): String = "${displayName()}, $midiPitch"

    companion object {
        private val NATURAL_BY_PC = mapOf(
            0 to NoteLetter.C,
            2 to NoteLetter.D,
            4 to NoteLetter.E,
            5 to NoteLetter.F,
            7 to NoteLetter.G,
            9 to NoteLetter.A,
            11 to NoteLetter.B,
        )
        private val SHARP_PC_LETTERS = mapOf(
            1 to NoteLetter.C,
            3 to NoteLetter.D,
            6 to NoteLetter.F,
            8 to NoteLetter.G,
            10 to NoteLetter.A,
        )
        private val FLAT_PC_LETTERS = mapOf(
            1 to NoteLetter.D,
            3 to NoteLetter.E,
            6 to NoteLetter.G,
            8 to NoteLetter.A,
            10 to NoteLetter.B,
        )

        /**
         * Maps an incoming MIDI pitch number (`0..127`) to a [SpelledPitch] guided by [keySignature].
         * Prefers pitches in the key's diatonic scale first; falls back to naturals for white keys
         * and sharps/flats matching the key signature direction for chromatic tones.
         */
        fun fromMidiPitch(midiPitch: Int, keySignature: KeySignature): SpelledPitch {
            val clamped = midiPitch.coerceIn(0, 127)
            val baseOctave = clamped / 12 - 1

            for (oct in (baseOctave - 1)..(baseOctave + 1)) {
                for (letter in NoteLetter.entries) {
                    val alter = keySignature.defaultAlter(letter)
                    val candidateMidi = (oct + 1) * 12 + letter.semitoneOffset + alter
                    if (candidateMidi == clamped) {
                        return SpelledPitch(letter = letter, alter = alter, octave = oct)
                    }
                }
            }

            val pc = clamped.mod(12)
            NATURAL_BY_PC[pc]?.let { natural ->
                return SpelledPitch(letter = natural, alter = 0, octave = baseOctave)
            }
            return if (keySignature.fifths < 0) {
                SpelledPitch(letter = FLAT_PC_LETTERS.getValue(pc), alter = -1, octave = baseOctave)
            } else {
                SpelledPitch(letter = SHARP_PC_LETTERS.getValue(pc), alter = 1, octave = baseOctave)
            }
        }
    }
}

enum class Clef(
    val glyph: String,
    /** Line index from bottom (0 = bottom line, 4 = top line) where the clef glyph anchor sits. */
    val glyphLineFromBottom: Int,
    /** Diatonic step of the bottom staff line (`line 0`). */
    val bottomLineDiatonicStep: Int,
    val label: String,
) {
    TREBLE(
        glyph = SmuflGlyphs.G_CLEF,
        glyphLineFromBottom = 1, // G4 sits on 2nd line from bottom
        bottomLineDiatonicStep = 4 * 7 + NoteLetter.E.ordinal, // E4
        label = "Treble",
    ),
    BASS(
        glyph = SmuflGlyphs.F_CLEF,
        glyphLineFromBottom = 3, // F3 sits on 4th line from bottom
        bottomLineDiatonicStep = 2 * 7 + NoteLetter.G.ordinal, // G2
        label = "Bass",
    ),
    ALTO(
        glyph = SmuflGlyphs.C_CLEF,
        glyphLineFromBottom = 2, // C4 sits on 3rd (middle) line
        bottomLineDiatonicStep = 3 * 7 + NoteLetter.F.ordinal, // F3
        label = "Alto",
    ),
    TENOR(
        glyph = SmuflGlyphs.C_CLEF,
        glyphLineFromBottom = 3, // C4 sits on 4th line from bottom
        bottomLineDiatonicStep = 3 * 7 + NoteLetter.D.ordinal, // D3
        label = "Tenor",
    ),
    TREBLE_8VB(
        glyph = SmuflGlyphs.G_CLEF_8VB,
        glyphLineFromBottom = 1, // G3 sits on 2nd line from bottom
        bottomLineDiatonicStep = 3 * 7 + NoteLetter.E.ordinal, // E3
        label = "Treble 8vb",
    ),
    TREBLE_8VA(
        glyph = SmuflGlyphs.G_CLEF_8VA,
        glyphLineFromBottom = 1, // G5 sits on 2nd line from bottom
        bottomLineDiatonicStep = 5 * 7 + NoteLetter.E.ordinal, // E5
        label = "Treble 8va",
    ),
    BASS_8VB(
        glyph = SmuflGlyphs.F_CLEF_8VB,
        glyphLineFromBottom = 3, // F2 sits on 4th line from bottom
        bottomLineDiatonicStep = 1 * 7 + NoteLetter.G.ordinal, // G1
        label = "Bass 8vb",
    ),
    BASS_8VA(
        glyph = SmuflGlyphs.F_CLEF_8VA,
        glyphLineFromBottom = 3, // F4 sits on 4th line from bottom
        bottomLineDiatonicStep = 3 * 7 + NoteLetter.G.ordinal, // G3
        label = "Bass 8va",
    );

    /** Staff step offset relative to the bottom line (`0` = bottom line, `4` = middle line `B4`, `8` = top line `F5`). */
    fun staffStepFromBottom(pitch: SpelledPitch): Int = pitch.diatonicStep - bottomLineDiatonicStep

    /** Converts a staff step offset relative to the bottom line into a [SpelledPitch]. */
    fun pitchForStaffStep(
        stepFromBottom: Int,
        keySignature: KeySignature,
        alterOverride: Int? = null,
    ): SpelledPitch {
        val diatonicStep = bottomLineDiatonicStep + stepFromBottom
        val octave = diatonicStep.floorDiv(7)
        val letter = NoteLetter.entries[diatonicStep.mod(7)]
        val alter = alterOverride ?: keySignature.defaultAlter(letter)
        return SpelledPitch(letter = letter, alter = alter, octave = octave)
    }
}

enum class KeySignature(val fifths: Int, val label: String) {
    C_FLAT(-7, "Cb Maj (7b)"),
    G_FLAT(-6, "Gb Maj (6b)"),
    D_FLAT(-5, "Db Maj (5b)"),
    A_FLAT(-4, "Ab Maj (4b)"),
    E_FLAT(-3, "Eb Maj (3b)"),
    B_FLAT(-2, "Bb Maj (2b)"),
    F_MAJOR(-1, "F Maj (1b)"),
    C_MAJOR(0, "C Maj (0)"),
    G_MAJOR(1, "G Maj (1#)"),
    D_MAJOR(2, "D Maj (2#)"),
    A_MAJOR(3, "A Maj (3#)"),
    E_MAJOR(4, "E Maj (4#)"),
    B_MAJOR(5, "B Maj (5#)"),
    F_SHARP(6, "F# Maj (6#)"),
    C_SHARP(7, "C# Maj (7#)");

    /** Default chromatic alteration implied by this key signature for [letter]. */
    fun defaultAlter(letter: NoteLetter): Int {
        if (fifths > 0) {
            for (i in 0 until fifths) {
                if (SHARP_ORDER[i] == letter) return 1
            }
        } else if (fifths < 0) {
            for (i in 0 until -fifths) {
                if (FLAT_ORDER[i] == letter) return -1
            }
        }
        return 0
    }

    /** Ordered staff steps (from bottom line = 0) for key signature glyphs in [clef]. */
    fun staffSteps(clef: Clef): List<Int> {
        val (sharps, flats) = when (clef) {
            Clef.TREBLE, Clef.TREBLE_8VB, Clef.TREBLE_8VA -> TREBLE_SHARP_STEPS to TREBLE_FLAT_STEPS
            Clef.BASS, Clef.BASS_8VB, Clef.BASS_8VA -> BASS_SHARP_STEPS to BASS_FLAT_STEPS
            Clef.ALTO -> ALTO_SHARP_STEPS to ALTO_FLAT_STEPS
            Clef.TENOR -> TENOR_SHARP_STEPS to TENOR_FLAT_STEPS
        }
        return if (fifths > 0) {
            sharps.take(fifths)
        } else if (fifths < 0) {
            flats.take(-fifths)
        } else {
            emptyList()
        }
    }

    /** Ordered staff steps (from bottom line E4 = 0) for key signature glyphs in treble clef. */
    fun trebleStaffSteps(): List<Int> = staffSteps(Clef.TREBLE)

    companion object {
        private val SHARP_ORDER = listOf(
            NoteLetter.F, NoteLetter.C, NoteLetter.G, NoteLetter.D,
            NoteLetter.A, NoteLetter.E, NoteLetter.B
        )
        private val FLAT_ORDER = SHARP_ORDER.reversed()

        // Standard treble-clef sharp positions (F5, C5, G5, D5, A4, E5, B4) relative to bottom line E4
        private val TREBLE_SHARP_STEPS = listOf(8, 5, 9, 6, 3, 7, 4)

        // Standard treble-clef flat positions (B4, E5, A4, D5, G4, C5, F4) relative to bottom line E4
        private val TREBLE_FLAT_STEPS = listOf(4, 7, 3, 6, 2, 5, 1)

        // Standard bass-clef positions relative to bottom line G2
        private val BASS_SHARP_STEPS = listOf(6, 3, 7, 4, 1, 5, 2)
        private val BASS_FLAT_STEPS = listOf(2, 5, 1, 4, 0, 3, -1)

        // Standard alto-clef positions relative to bottom line F3
        private val ALTO_SHARP_STEPS = listOf(7, 4, 8, 5, 2, 6, 3)
        private val ALTO_FLAT_STEPS = listOf(3, 6, 2, 5, 1, 4, 0)

        // Standard tenor-clef positions relative to bottom line D3
        private val TENOR_SHARP_STEPS = listOf(2, 6, 3, 7, 4, 8, 5)
        private val TENOR_FLAT_STEPS = listOf(5, 8, 4, 7, 3, 6, 2)

        val COMMON_PHASE1_PRESETS = listOf(
            F_MAJOR, C_MAJOR, G_MAJOR, D_MAJOR, A_MAJOR, B_FLAT, E_FLAT
        )
    }
}

data class NonDyadicTupletSpec(
    val beatDuration: NoteDuration,
    val actualCount: Int,
    val normalCount: Int,
) {
    /** Exact scaled ticks of one beat unit (`beatDuration.ticks * normalCount / actualCount`). */
    val unitTicks: Int get() = (beatDuration.ticks * normalCount) / actualCount
}

data class TimeSignature(val numerator: Int = 4, val denominator: Int = 4) {
    val label: String get() = "$numerator/$denominator"

    /** Total ticks allowed in one measure for this time signature. */
    val measureCapacityTicks: Int get() = (numerator * (PianoRollTiming.TPB * 4)) / denominator

    val isNonDyadic: Boolean get() = denominator > 0 && (denominator and (denominator - 1)) != 0

    val isCompound: Boolean
        get() = !isNonDyadic && denominator >= 8 && numerator >= 6 && numerator % 3 == 0

    val nonDyadicTupletSpec: NonDyadicTupletSpec?
        get() = when (denominator) {
            3 -> NonDyadicTupletSpec(NoteDuration.HALF, 3, 2)
            5 -> NonDyadicTupletSpec(NoteDuration.QUARTER, 5, 4)
            6 -> NonDyadicTupletSpec(NoteDuration.QUARTER, 3, 2)
            10 -> NonDyadicTupletSpec(NoteDuration.EIGHTH, 5, 4)
            12 -> NonDyadicTupletSpec(NoteDuration.EIGHTH, 3, 2)
            24 -> NonDyadicTupletSpec(NoteDuration.SIXTEENTH, 3, 2)
            else -> null
        }

    fun matchesNonDyadicTuplet(tuplet: ScoreTuplet): Boolean =
        nonDyadicTupletSpec?.let { spec ->
            tuplet.actualCount * spec.normalCount == spec.actualCount * tuplet.normalCount
        } == true

    companion object {
        val DYADIC_DENOMINATORS = listOf(1, 2, 4, 8, 16, 32)
        val NON_DYADIC_DENOMINATORS = listOf(3, 5, 6, 10, 12, 24)
        val VALID_DENOMINATORS = (DYADIC_DENOMINATORS + NON_DYADIC_DENOMINATORS).toSet()
        const val MIN_NUMERATOR = 1
        const val MAX_NUMERATOR = 32

        val COMMON_TIME = TimeSignature(4, 4)
        val THREE_FOUR = TimeSignature(3, 4)
        val TWO_FOUR = TimeSignature(2, 4)
        val TWO_TWO = TimeSignature(2, 2)
        val FIVE_FOUR = TimeSignature(5, 4)
        val THREE_EIGHT = TimeSignature(3, 8)
        val SIX_EIGHT = TimeSignature(6, 8)
        val NINE_EIGHT = TimeSignature(9, 8)
        val TWELVE_EIGHT = TimeSignature(12, 8)
        val PRESETS = listOf(
            TWO_FOUR,
            THREE_FOUR,
            COMMON_TIME,
            FIVE_FOUR,
            TWO_TWO,
            THREE_EIGHT,
            SIX_EIGHT,
            NINE_EIGHT,
            TWELVE_EIGHT,
        )
        val NON_DYADIC_PRESETS = listOf(
            TimeSignature(2, 3),
            TimeSignature(3, 5),
            TimeSignature(4, 5),
            TimeSignature(2, 6),
            TimeSignature(4, 6),
            TimeSignature(5, 6),
            TimeSignature(3, 10),
            TimeSignature(5, 12),
        )

        fun isValid(numerator: Int, denominator: Int): Boolean =
            numerator in MIN_NUMERATOR..MAX_NUMERATOR && denominator in VALID_DENOMINATORS

        /** Parses strings such as `"3/4"` or `"12/8"`; returns `null` when invalid. */
        fun parse(text: String): TimeSignature? {
            val parts = text.trim().split('/')
            if (parts.size != 2) return null
            val num = parts[0].trim().toIntOrNull() ?: return null
            val den = parts[1].trim().toIntOrNull() ?: return null
            return if (isValid(num, den)) TimeSignature(num, den) else null
        }
    }
}

enum class NoteDuration(
    val ticks: Int,
    val noteheadGlyph: String,
    val noteSymbolGlyph: String,
    val restGlyph: String,
    val hasStem: Boolean,
    val flagCount: Int,
    val shortcutChar: Char,
    val displayLabel: String,
) {
    WHOLE(
        ticks = PianoRollTiming.TPB * 4,
        noteheadGlyph = SmuflGlyphs.NOTEHEAD_WHOLE,
        noteSymbolGlyph = SmuflGlyphs.NOTE_WHOLE,
        restGlyph = SmuflGlyphs.REST_WHOLE,
        hasStem = false,
        flagCount = 0,
        shortcutChar = 'w',
        displayLabel = "Whole",
    ),
    HALF(
        ticks = PianoRollTiming.TPB * 2,
        noteheadGlyph = SmuflGlyphs.NOTEHEAD_HALF,
        noteSymbolGlyph = SmuflGlyphs.NOTE_HALF_UP,
        restGlyph = SmuflGlyphs.REST_HALF,
        hasStem = true,
        flagCount = 0,
        shortcutChar = 'h',
        displayLabel = "Half",
    ),
    QUARTER(
        ticks = PianoRollTiming.TPB,
        noteheadGlyph = SmuflGlyphs.NOTEHEAD_BLACK,
        noteSymbolGlyph = SmuflGlyphs.NOTE_QUARTER_UP,
        restGlyph = SmuflGlyphs.REST_QUARTER,
        hasStem = true,
        flagCount = 0,
        shortcutChar = 'q',
        displayLabel = "Quarter",
    ),
    EIGHTH(
        ticks = PianoRollTiming.TPB / 2,
        noteheadGlyph = SmuflGlyphs.NOTEHEAD_BLACK,
        noteSymbolGlyph = SmuflGlyphs.NOTE_8TH_UP,
        restGlyph = SmuflGlyphs.REST_8TH,
        hasStem = true,
        flagCount = 1,
        shortcutChar = 'e',
        displayLabel = "Eighth",
    ),
    SIXTEENTH(
        ticks = PianoRollTiming.TPB / 4,
        noteheadGlyph = SmuflGlyphs.NOTEHEAD_BLACK,
        noteSymbolGlyph = SmuflGlyphs.NOTE_16TH_UP,
        restGlyph = SmuflGlyphs.REST_16TH,
        hasStem = true,
        flagCount = 2,
        shortcutChar = 's',
        displayLabel = "16th",
    ),
    THIRTY_SECOND(
        ticks = PianoRollTiming.TPB / 8,
        noteheadGlyph = SmuflGlyphs.NOTEHEAD_BLACK,
        noteSymbolGlyph = SmuflGlyphs.NOTE_32ND_UP,
        restGlyph = SmuflGlyphs.REST_32ND,
        hasStem = true,
        flagCount = 3,
        shortcutChar = 't',
        displayLabel = "32nd",
    );

    fun totalTicks(isDotted: Boolean): Int = if (isDotted) ticks + ticks / 2 else ticks
}

/** Exact rational tick duration so arbitrary N:M tuplets never accumulate rounding drift. */
data class RationalTicks(
    val num: Long,
    val den: Long = 1L,
) : Comparable<RationalTicks> {
    init {
        require(den > 0L) { "Denominator must be positive: $den" }
    }

    operator fun plus(other: RationalTicks): RationalTicks {
        val g = gcd(den, other.den)
        val d1 = den / g
        val d2 = other.den / g
        val rawNum = num * d2 + other.num * d1
        if (rawNum == 0L) return ZERO
        val g2 = gcd(kotlin.math.abs(rawNum), g)
        return simplified(rawNum / g2, d1 * (other.den / g2))
    }

    operator fun minus(other: RationalTicks): RationalTicks {
        val g = gcd(den, other.den)
        val d1 = den / g
        val d2 = other.den / g
        val rawNum = num * d2 - other.num * d1
        if (rawNum == 0L) return ZERO
        val g2 = gcd(kotlin.math.abs(rawNum), g)
        return simplified(rawNum / g2, d1 * (other.den / g2))
    }

    operator fun times(other: RationalTicks): RationalTicks {
        if (num == 0L || other.num == 0L) return ZERO
        val g1 = gcd(kotlin.math.abs(num), other.den)
        val g2 = gcd(kotlin.math.abs(other.num), den)
        return simplified((num / g1) * (other.num / g2), (den / g2) * (other.den / g1))
    }

    override fun compareTo(other: RationalTicks): Int {
        val g = gcd(den, other.den)
        val left = mulExactOrNull(num, other.den / g)
        val right = mulExactOrNull(other.num, den / g)
        if (left != null && right != null) {
            return left.compareTo(right)
        }
        val q1 = kotlin.math.floor(num.toDouble() / den.toDouble()).toLong()
        val q2 = kotlin.math.floor(other.num.toDouble() / other.den.toDouble()).toLong()
        if (q1 != q2) return q1.compareTo(q2)
        val rem1 = (num - q1 * den).toDouble() / den.toDouble()
        val rem2 = (other.num - q2 * other.den).toDouble() / other.den.toDouble()
        return rem1.compareTo(rem2)
    }

    fun isWholeMultipleOf(stepTicks: Int): Boolean {
        if (stepTicks <= 0) return false
        val s = simplified(num, den)
        return s.den == 1L && s.num % stepTicks.toLong() == 0L
    }

    fun toDoubleTicks(): Double = num.toDouble() / den.toDouble()

    companion object {
        val ZERO = RationalTicks(0L, 1L)

        fun of(ticks: Int): RationalTicks = RationalTicks(ticks.toLong(), 1L)

        fun simplified(rawNum: Long, rawDen: Long): RationalTicks {
            if (rawNum == 0L) return ZERO
            val sign = if (rawDen < 0L) -1L else 1L
            val n = rawNum * sign
            val d = kotlin.math.abs(rawDen)
            val g = gcd(kotlin.math.abs(n), d)
            return RationalTicks(n / g, d / g)
        }

        private fun mulExactOrNull(a: Long, b: Long): Long? {
            if (a == 0L || b == 0L) return 0L
            val product = a * b
            return if (product / b == a) product else null
        }

        private fun gcd(a: Long, b: Long): Long {
            var x = a
            var y = b
            while (y != 0L) {
                val r = x % y
                x = y
                y = r
            }
            return if (x == 0L) 1L else x
        }
    }
}

/**
 * Tuplet scaling metadata attached to contiguous [ScoreItem]s sharing [groupId].
 * Rhythmic durations inside the group are scaled by `normalCount / actualCount`.
 * When [baseTicks] > 0 (tuplet entry mode), the group becomes full once its unscaled
 * tick sum reaches `actualCount * baseTicks`.
 */
data class ScoreTuplet(
    val groupId: String,
    val actualCount: Int,
    val normalCount: Int,
    val baseTicks: Int = 0,
) {
    init {
        require(actualCount >= 2) { "Tuplet actualCount must be >= 2" }
        require(normalCount >= 1) { "Tuplet normalCount must be >= 1" }
    }

    val ratioText: String get() = "$actualCount:$normalCount"

    fun displayText(timeSignature: TimeSignature? = null): String {
        val isCompound = timeSignature?.isCompound == true
        val showSingleDigit = when {
            isCompound && actualCount == 2 && normalCount == 3 -> true
            actualCount >= 3 && (actualCount and (actualCount - 1)) != 0 -> {
                normalCount == highestPowerOf2Below(actualCount)
            }
            else -> false
        }
        return if (showSingleDigit) actualCount.toString() else ratioText
    }

    companion object {
        val PRESETS: List<Pair<Int, Int>> = listOf(
            3 to 2,
            5 to 4,
            6 to 4,
            7 to 4,
            9 to 8,
            11 to 8,
        )

        private fun highestPowerOf2Below(value: Int): Int {
            var p = 1
            while (p * 2 < value) p *= 2
            return p
        }
    }
}

sealed interface ScoreItem {
    val duration: NoteDuration
    val isDotted: Boolean
    val tuplet: ScoreTuplet?

    val totalTicks: Int get() = duration.totalTicks(isDotted)

    fun exactTicks(): RationalTicks {
        val t = tuplet ?: return RationalTicks.of(totalTicks)
        return RationalTicks.simplified(
            totalTicks.toLong() * t.normalCount.toLong(),
            t.actualCount.toLong(),
        )
    }

    fun soundingPitches(): List<SpelledPitch> = when (this) {
        is Note -> listOf(pitch)
        is Chord -> pitches
        is Rest -> emptyList()
    }

    fun noteAmplitude(): Double = when (this) {
        is Note -> amplitude
        is Chord -> amplitude
        is Rest -> 0.0
    }

    fun noteArticulation(): Articulation = when (this) {
        is Note -> if (articulation != Articulation.NORMAL) articulation else if (isStaccato) Articulation.STACCATO else Articulation.NORMAL
        is Chord -> if (articulation != Articulation.NORMAL) articulation else if (isStaccato) Articulation.STACCATO else Articulation.NORMAL
        is Rest -> Articulation.NORMAL
    }

    fun noteStaccato(): Boolean = noteArticulation() == Articulation.STACCATO

    fun tiedMidiPitches(): Set<Int> = when (this) {
        is Note -> if (isTiedToNext) setOf(pitch.midiPitch) else emptySet()
        is Chord -> tiedMidiPitches
        is Rest -> emptySet()
    }

    data class Note(
        val pitch: SpelledPitch,
        override val duration: NoteDuration,
        override val isDotted: Boolean = false,
        val amplitude: Double = ScoreEditing.DEFAULT_NOTE_AMPLITUDE,
        val isStaccato: Boolean = false,
        val isTiedToNext: Boolean = false,
        override val tuplet: ScoreTuplet? = null,
        val articulation: Articulation = if (isStaccato) Articulation.STACCATO else Articulation.NORMAL,
    ) : ScoreItem {
        fun withArticulation(art: Articulation): Note =
            copy(isStaccato = art == Articulation.STACCATO, articulation = art)
    }

    /** Vertically aligned chord of two or more simultaneous pitches sharing one stem/duration. */
    data class Chord(
        val pitches: List<SpelledPitch>,
        override val duration: NoteDuration,
        override val isDotted: Boolean = false,
        val amplitude: Double = ScoreEditing.DEFAULT_NOTE_AMPLITUDE,
        val isStaccato: Boolean = false,
        val tiedMidiPitches: Set<Int> = emptySet(),
        override val tuplet: ScoreTuplet? = null,
        val articulation: Articulation = if (isStaccato) Articulation.STACCATO else Articulation.NORMAL,
    ) : ScoreItem {
        fun withArticulation(art: Articulation): Chord =
            copy(isStaccato = art == Articulation.STACCATO, articulation = art)
    }

    data class Rest(
        override val duration: NoteDuration,
        override val isDotted: Boolean = false,
        override val tuplet: ScoreTuplet? = null,
    ) : ScoreItem
}

/** Musical dynamic markings following SMuFL Leland glyphs and exponential musical gain. */
enum class DynamicMark(
    val label: String,
    val glyph: String,
    val amplitude: Double,
    val isAccentOnly: Boolean = false,
) {
    PPPP("pppp", SmuflGlyphs.DYNAMIC_PPPP, 0.05),
    PPP("ppp", SmuflGlyphs.DYNAMIC_PPP, 0.09),
    PP("pp", SmuflGlyphs.DYNAMIC_PP, 0.14),
    P("p", SmuflGlyphs.DYNAMIC_P, 0.21),
    MP("mp", SmuflGlyphs.DYNAMIC_MP, 0.30),
    MF("mf", SmuflGlyphs.DYNAMIC_MF, 0.42),
    F("f", SmuflGlyphs.DYNAMIC_F, 0.56),
    FF("ff", SmuflGlyphs.DYNAMIC_FF, 0.72),
    FFF("fff", SmuflGlyphs.DYNAMIC_FFF, 0.86),
    FFFF("ffff", SmuflGlyphs.DYNAMIC_FFFF, 0.98),
    FP("fp", SmuflGlyphs.DYNAMIC_FP, 0.21),
    SF("sf", SmuflGlyphs.DYNAMIC_SF, 0.72, isAccentOnly = true),
    SFZ("sfz", SmuflGlyphs.DYNAMIC_SFZ, 0.80, isAccentOnly = true);

    companion object {
        /** Keyboard `'p'` cycle order: `p -> pp -> ppp -> pppp -> mp -> p`. */
        val PIANO_CYCLE: List<DynamicMark> = listOf(P, PP, PPP, PPPP, MP)

        /** Keyboard `'f'` cycle order: `f -> ff -> fff -> ffff -> mf -> f`. */
        val FORTE_CYCLE: List<DynamicMark> = listOf(F, FF, FFF, FFFF, MF)

        fun nextPianoCycle(current: DynamicMark?): DynamicMark {
            val idx = PIANO_CYCLE.indexOf(current)
            return if (idx < 0) P else PIANO_CYCLE[(idx + 1) % PIANO_CYCLE.size]
        }

        fun nextForteCycle(current: DynamicMark?): DynamicMark {
            val idx = FORTE_CYCLE.indexOf(current)
            return if (idx < 0) F else FORTE_CYCLE[(idx + 1) % FORTE_CYCLE.size]
        }
    }
}

/** Vertical side of the staff where a dynamic marking is drawn. */
enum class DynamicPlacement {
    ABOVE,
    BELOW,
}

/** Dynamic marking anchored to an item slot inside a [ScoreMeasure]. */
data class ScoreDynamicMarking(
    val mark: DynamicMark,
    val placement: DynamicPlacement = DynamicPlacement.BELOW,
)

/** Persistent staff-level playing technique / text expression anchored above a staff. */
enum class ScoreTechniqueMark(
    val label: String,
    val displayText: String,
    val targetArticulation: Articulation,
) {
    PIZZICATO("Pizzicato", "pizz.", Articulation.PIZZICATO),
    ARCO("Arco", "arco", Articulation.NORMAL),
    CON_SORDINO("Mute", "con sord.", Articulation.MUTE),
    SENZA_SORDINO("Unmute", "senza sord.", Articulation.NORMAL),
    SON_FILE("Son Filé", "son filé", Articulation.SON_FILE),
    ORDINARIO("Ordinario", "ordinario", Articulation.NORMAL),
}

/** Persistent technique text marking anchored to an item slot inside a [ScoreMeasure]. */
data class ScoreTechniqueMarking(
    val mark: ScoreTechniqueMark,
    val placement: DynamicPlacement = DynamicPlacement.ABOVE,
)

/** Standard metronome tempo marking (e.g. `♩ = 120`, `♩. = 80`). */
data class ScoreTempoMarking(
    val beatUnit: NoteDuration = NoteDuration.QUARTER,
    val isDotted: Boolean = false,
    val bpm: Double = PianoRollTiming.DEFAULT_TEMPO,
) {
    /** Equivalent quarter-note BPM used for engine tick scheduling and `"tempo"` output jack. */
    val quarterBpm: Double
        get() {
            val safeBpm = if (bpm.isFinite()) bpm else PianoRollTiming.DEFAULT_TEMPO
            return (safeBpm * (beatUnit.totalTicks(isDotted).toDouble() / PianoRollTiming.TPB.toDouble()))
                .coerceIn(MIN_QUARTER_BPM, MAX_QUARTER_BPM)
        }

    /** Formats [bpm] without trailing `.0` for whole numbers, or rounded to 1 decimal place otherwise. */
    fun bpmText(): String {
        val safeBpm = if (bpm.isFinite()) bpm else PianoRollTiming.DEFAULT_TEMPO
        val roundedTenths = (safeBpm * 10.0).roundToInt()
        return if (roundedTenths % 10 == 0) {
            (roundedTenths / 10).toString()
        } else {
            val whole = roundedTenths / 10
            val frac = kotlin.math.abs(roundedTenths % 10)
            "$whole.$frac"
        }
    }

    /** Returns the SMuFL note glyph for [beatUnit] (optionally suffixed with an augmentation dot). */
    fun beatUnitGlyph(): String = if (isDotted) {
        "${beatUnit.noteSymbolGlyph}${SmuflGlyphs.AUGMENTATION_DOT}"
    } else {
        beatUnit.noteSymbolGlyph
    }

    companion object {
        const val MIN_BPM = 20.0
        const val MAX_BPM = 400.0
        const val MIN_QUARTER_BPM = 10.0
        const val MAX_QUARTER_BPM = 600.0
        val DEFAULT = ScoreTempoMarking()
        val SUPPORTED_BEAT_UNITS: List<NoteDuration> = listOf(
            NoteDuration.HALF,
            NoteDuration.QUARTER,
            NoteDuration.EIGHTH,
        )

        /**
         * Parses a plain number (`"120"`, `"92.5"`) or optional beat-unit prefix
         * (`"q=120"`, `"q.=90"`, `"h=60"`, `"h.=50"`, `"e=140"`, `"e.=120"`), clamping BPM to [MIN_BPM]..[MAX_BPM].
         */
        fun parse(
            text: String,
            defaultBeatUnit: NoteDuration = NoteDuration.QUARTER,
            defaultDotted: Boolean = false,
        ): ScoreTempoMarking? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            val eqIdx = trimmed.indexOf('=')
            val (unit, dotted, bpmStr) = if (eqIdx >= 0) {
                val prefix = trimmed.substring(0, eqIdx).trim().lowercase()
                val rhs = trimmed.substring(eqIdx + 1).trim()
                val hasDot = prefix.endsWith(".")
                val basePrefix = if (hasDot) prefix.dropLast(1).trim() else prefix
                val parsedUnit = when (basePrefix) {
                    "h", "half" -> NoteDuration.HALF
                    "q", "quarter" -> NoteDuration.QUARTER
                    "e", "eighth" -> NoteDuration.EIGHTH
                    "" -> defaultBeatUnit
                    else -> return null
                }
                Triple(parsedUnit, if (basePrefix.isEmpty()) defaultDotted else hasDot, rhs)
            } else {
                Triple(defaultBeatUnit, defaultDotted, trimmed)
            }
            val parsedBpm = bpmStr.toDoubleOrNull() ?: return null
            if (!parsedBpm.isFinite() || parsedBpm <= 0.0) return null
            return ScoreTempoMarking(
                beatUnit = unit,
                isDotted = dotted,
                bpm = parsedBpm.coerceIn(MIN_BPM, MAX_BPM),
            )
        }
    }
}

/** Identifies one rendered staff belonging to an instrument (`staffIdx = 0` primary/upper, `1` lower/bass). */
data class ScoreStaffId(
    val instrumentIdx: Int,
    val staffIdx: Int = 0,
)

/** Broad instrument family governing future idiomatic articulations (e.g. pizzicato for strings). */
enum class InstrumentType(
    val label: String,
    val availableArticulations: List<String>,
) {
    PLUCKED_STRINGS("Plucked Strings", listOf("Natural", "Pizzicato", "Harmonic", "Mute")),
    BOWED_STRINGS("Bowed String", listOf("Arco", "Pizzicato", "Spiccato", "Tremolo")),
    BRASS("Brass", listOf("Open", "Muted", "Staccato", "Marcato")),
    WOODWIND("Woodwind", listOf("Normal", "Staccato", "Legato", "Flutter")),
    KEYBOARDS("Keyboards", listOf("Normal", "Staccato", "Tenuto", "Pedal")),
    PERCUSSIVE("Percussive", listOf("Hit", "Rimshot", "Roll", "Mute")),
    ELECTRONIC("Electronic", listOf("Normal", "Staccato", "Legato", "Glide")),
}

/** Built-in instrument presets with standard playable pitch ranges and types. */
enum class InstrumentPreset(
    val displayName: String,
    val instrumentType: InstrumentType,
    val minMidiPitch: Int,
    val maxMidiPitch: Int,
    val musicXmlSound: String,
    val midiProgram: Int,
) {
    SYNTH("Synth", InstrumentType.ELECTRONIC, 50, 91, "synth.tone.sawtooth", 82),
    VIOLIN("Violin", InstrumentType.BOWED_STRINGS, 55, 105, "strings.violin", 41),
    VIOLA("Viola", InstrumentType.BOWED_STRINGS, 48, 88, "strings.viola", 42),
    CELLO("Cello", InstrumentType.BOWED_STRINGS, 36, 81, "strings.cello", 43),
    GUITAR("Guitar", InstrumentType.PLUCKED_STRINGS, 40, 83, "pluck.guitar.nylon-string", 25),
    PIANO("Piano", InstrumentType.KEYBOARDS, 21, 108, "keyboard.piano", 1),
    TRUMPET("Trumpet", InstrumentType.BRASS, 52, 86, "brass.trumpet.bflat", 57),
    CLARINET("Clarinet", InstrumentType.WOODWIND, 50, 94, "wind.reed.clarinet.bflat", 72),
    OBOE("Oboe", InstrumentType.WOODWIND, 58, 91, "wind.reed.oboe", 69),
}

/** Clef and staff count recommendation derived automatically from an instrument's playable pitch range. */
data class RecommendedStaffSetup(
    val staffCount: Int,
    val clef: Clef,
    val lowerClef: Clef = Clef.BASS,
)

/**
 * Single instrument part inside a multi-instrument score. Supports either 1 staff or 2 staves
 * (e.g. Grand Staff piano with upper [measures]/[clef] and lower [lowerMeasures]/[lowerClef]).
 */
data class ScoreInstrumentPart(
    val id: String,
    val name: String = DEFAULT_NAME,
    val instrumentType: InstrumentType = DEFAULT_TYPE,
    val minMidiPitch: Int = DEFAULT_MIN_MIDI,
    val maxMidiPitch: Int = DEFAULT_MAX_MIDI,
    val staffCount: Int = 1,
    val clef: Clef = Clef.TREBLE,
    val lowerClef: Clef = Clef.BASS,
    val jackName: String = DEFAULT_JACK_NAME,
    val measures: List<ScoreMeasure> = listOf(ScoreMeasure(1, emptyList())),
    val lowerMeasures: List<ScoreMeasure> = listOf(ScoreMeasure(1, emptyList())),
    val isMuted: Boolean = false,
    val isSoloed: Boolean = false,
    val isInputMonitored: Boolean = false,
    val musicXmlSound: String? = null,
    val midiProgram: Int? = null,
) {
    fun measuresForStaff(staffIdx: Int): List<ScoreMeasure> =
        if (staffIdx == 1) lowerMeasures else measures

    fun clefForStaff(staffIdx: Int): Clef =
        if (staffIdx == 1) lowerClef else clef

    fun withStaffMeasures(staffIdx: Int, updated: List<ScoreMeasure>): ScoreInstrumentPart {
        val normalized = ScoreEditing.renumber(updated)
        return if (staffIdx == 1) copy(lowerMeasures = normalized) else copy(measures = normalized)
    }

    fun withStaffClef(staffIdx: Int, updatedClef: Clef): ScoreInstrumentPart =
        if (staffIdx == 1) copy(lowerClef = updatedClef) else copy(clef = updatedClef)

    fun isMidiInRange(midiPitch: Int): Boolean = midiPitch in minMidiPitch..maxMidiPitch

    fun rangeSummary(): String = "${formatMidiPitch(minMidiPitch)} – ${formatMidiPitch(maxMidiPitch)}"

    companion object {
        const val DEFAULT_MIN_MIDI = 50 // D3
        const val DEFAULT_MAX_MIDI = 91 // G6
        const val DEFAULT_NAME = "Synth"
        val DEFAULT_TYPE = InstrumentType.ELECTRONIC
        const val DEFAULT_JACK_NAME = "synth"

        /**
         * Parses a note name (e.g. `"A0"`, `"G3"`, `"C#4"`, `"Eb5"`) or raw MIDI note number (`0..127`).
         */
        fun parsePitchOrMidi(text: String): Int? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            trimmed.toIntOrNull()?.let { midi ->
                return midi.takeIf { it in 0..127 }
            }
            val match = Regex("^([A-Ga-g])([#b]?)(-?[0-9])$").matchEntire(trimmed) ?: return null
            val letter = when (match.groupValues[1].uppercase()) {
                "C" -> NoteLetter.C
                "D" -> NoteLetter.D
                "E" -> NoteLetter.E
                "F" -> NoteLetter.F
                "G" -> NoteLetter.G
                "A" -> NoteLetter.A
                "B" -> NoteLetter.B
                else -> return null
            }
            val alter = when (match.groupValues[2]) {
                "#" -> 1
                "b" -> -1
                else -> 0
            }
            val octave = match.groupValues[3].toIntOrNull() ?: return null
            val midi = (octave + 1) * 12 + letter.semitoneOffset + alter
            return midi.takeIf { it in 0..127 }
        }

        fun formatMidiPitch(midiPitch: Int): String =
            SpelledPitch.fromMidiPitch(midiPitch.coerceIn(0, 127), KeySignature.C_MAJOR).displayName()

        /**
         * Determines whether 1 or 2 staves are needed and the default clef(s) from `[minMidi, maxMidi]`.
         */
        fun recommendStaffSetup(minMidi: Int, maxMidi: Int): RecommendedStaffSetup {
            val low = minOf(minMidi, maxMidi).coerceIn(0, 127)
            val high = maxOf(minMidi, maxMidi).coerceIn(0, 127)
            val span = high - low
            val mid = (low + high) * 0.5
            if (span >= 46 && low <= 48 && high >= 72) {
                return RecommendedStaffSetup(staffCount = 2, clef = Clef.TREBLE, lowerClef = Clef.BASS)
            }
            val chosenClef = when {
                low >= 52 && high >= 76 -> Clef.TREBLE
                low in 45..51 && high in 74..90 -> Clef.ALTO
                low in 38..44 && mid >= 60.0 -> Clef.TREBLE_8VB
                high <= 66 && low < 36 -> Clef.BASS_8VB
                mid < 59.5 -> Clef.BASS
                mid < 63.0 && high < 78 -> Clef.ALTO
                mid >= 82.0 -> Clef.TREBLE_8VA
                else -> Clef.TREBLE
            }
            return RecommendedStaffSetup(staffCount = 1, clef = chosenClef, lowerClef = Clef.BASS)
        }

        /** Allocates a unique output jack name on [ScoreModule] for a newly added instrument. */
        fun uniqueJackName(desiredName: String, existingNames: Collection<String>): String {
            val base = desiredName.trim().ifEmpty { "inst" }
            if (base !in existingNames) return base
            var suffix = 2
            while ("$base $suffix" in existingNames) {
                suffix++
            }
            return "$base $suffix"
        }

        /** Moves the instrument at [fromIndex] to [toIndex], returning an updated roster list. */
        fun reorderInstruments(
            instruments: List<ScoreInstrumentPart>,
            fromIndex: Int,
            toIndex: Int,
        ): List<ScoreInstrumentPart> {
            if (fromIndex !in instruments.indices || toIndex !in instruments.indices || fromIndex == toIndex) {
                return instruments
            }
            val mutable = instruments.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            return mutable
        }

        /** Maps an instrument index from before [reorderInstruments] to its new index afterward. */
        fun remapInstrumentIndex(index: Int, fromIndex: Int, toIndex: Int): Int = when {
            index == fromIndex -> toIndex
            fromIndex < toIndex && index in (fromIndex + 1)..toIndex -> index - 1
            toIndex < fromIndex && index in toIndex until fromIndex -> index + 1
            else -> index
        }
    }
}

/**
 * Coordinates identifying an item-indexed dynamic marking inside a [ScoreMeasure].
 */
data class ScoreDynamicLocation(
    val measureIdx: Int,
    val itemIdx: Int,
    val staff: ScoreStaffId = ScoreStaffId(0, 0),
)

/**
 * Coordinates identifying an item-indexed technique text marking (e.g. `pizz.`, `arco`) inside a [ScoreMeasure].
 */
data class ScoreTechniqueLocation(
    val measureIdx: Int,
    val itemIdx: Int,
    val staff: ScoreStaffId = ScoreStaffId(0, 0),
)

data class ScoreMeasure(
    val number: Int,
    val items: List<ScoreItem>,
    val keySignature: KeySignature? = null,
    val timeSignature: TimeSignature? = null,
    val clefChanges: Map<Int, Clef> = emptyMap(),
    val dynamics: Map<Int, ScoreDynamicMarking> = emptyMap(),
    val techniques: Map<Int, ScoreTechniqueMarking> = emptyMap(),
    /**
     * Manual beaming overrides between adjacent items (`i` links item `i` and `i + 1`).
     * `true` forces a beam across a beat/clef boundary; `false` breaks an automatic beam.
     */
    val beamOverrides: Map<Int, Boolean> = emptyMap(),
    val tempo: ScoreTempoMarking? = null,
)

/** Contiguous group of 2 or more flagged notes/chords rendered under a shared beam. */
data class ScoreBeamGroup(
    val measureIdx: Int,
    val itemIndices: List<Int>,
    val stemDown: Boolean,
)

/** Identifies the opening clef (`0, 0`) or a mid-score clef change before `(measureIdx, itemIdx)`. */
data class ScoreClefLocation(
    val measureIdx: Int,
    val itemIdx: Int,
    val staff: ScoreStaffId = ScoreStaffId(0, 0),
)

/**
 * Identifies an item slot or an individual notehead (`chordNoteIdx != null`) within a chord.
 */
data class ScoreItemLocation(
    val measureIdx: Int,
    val itemIdx: Int,
    val chordNoteIdx: Int? = null,
    val staff: ScoreStaffId = ScoreStaffId(0, 0),
) {
    fun slotLocation(): ScoreItemLocation = if (chordNoteIdx == null) this else copy(chordNoteIdx = null)
}

/** Result of deleting one or more measures, including updated score-opening header state. */
data class ScoreDeleteMeasuresResult(
    val initialKey: KeySignature,
    val initialTime: TimeSignature,
    val initialClef: Clef,
    val measures: List<ScoreMeasure>,
    val indexMap: Map<Int, Int>,
    val initialTempo: ScoreTempoMarking = ScoreTempoMarking.DEFAULT,
)

/** Mode controlling how pitch transposition steps selected notes. */
enum class ScoreTransposeMode {
    /** Step diatonically along the active key signature's scale degrees. */
    DIATONIC_IN_KEY,
    /** Step chromatically by semitones, spelling pitches against the active key signature. */
    CHROMATIC_SEMITONE,
}

/** Pure immutable helpers for editing [ScoreMeasure] lists. */
object ScoreEditing {
    fun renumber(measures: List<ScoreMeasure>): List<ScoreMeasure> {
        val nonEmptyOrSingle = if (measures.isEmpty()) listOf(ScoreMeasure(1, emptyList())) else measures
        return nonEmptyOrSingle.mapIndexed { idx, m ->
            if (m.number == idx + 1) m else m.copy(number = idx + 1)
        }
    }

    fun itemAt(measures: List<ScoreMeasure>, loc: ScoreItemLocation): ScoreItem? =
        measures.getOrNull(loc.measureIdx)?.items?.getOrNull(loc.itemIdx)

    fun pitchAt(measures: List<ScoreMeasure>, loc: ScoreItemLocation): SpelledPitch? = when (val item = itemAt(measures, loc)) {
        is ScoreItem.Note -> item.pitch
        is ScoreItem.Chord -> loc.chordNoteIdx?.let { item.pitches.getOrNull(it) }
        else -> null
    }

    /** Sorts chord pitches low-to-high by diatonic step then MIDI pitch, deduplicating identical steps. */
    fun normalizeChordPitches(pitches: List<SpelledPitch>): List<SpelledPitch> {
        val byStep = LinkedHashMap<Int, SpelledPitch>()
        for (p in pitches) {
            byStep[p.diatonicStep] = p
        }
        return byStep.values.sortedWith(compareBy<SpelledPitch> { it.diatonicStep }.thenBy { it.midiPitch })
    }

    fun withTuplet(item: ScoreItem, tuplet: ScoreTuplet?): ScoreItem = when (item) {
        is ScoreItem.Note -> item.copy(tuplet = tuplet)
        is ScoreItem.Chord -> item.copy(tuplet = tuplet)
        is ScoreItem.Rest -> item.copy(tuplet = tuplet)
    }

    fun measureExactTicks(measure: ScoreMeasure): RationalTicks {
        var total = RationalTicks.ZERO
        for (item in measure.items) {
            total += item.exactTicks()
        }
        return total
    }

    fun itemFromPitches(
        pitches: List<SpelledPitch>,
        duration: NoteDuration,
        isDotted: Boolean = false,
        amplitude: Double = DEFAULT_NOTE_AMPLITUDE,
        isStaccato: Boolean = false,
        tiedMidiPitches: Set<Int> = emptySet(),
        tuplet: ScoreTuplet? = null,
        articulation: Articulation = if (isStaccato) Articulation.STACCATO else Articulation.NORMAL,
    ): ScoreItem? {
        val sorted = normalizeChordPitches(pitches)
        val effArticulation = if (articulation != Articulation.NORMAL) articulation else if (isStaccato) Articulation.STACCATO else Articulation.NORMAL
        val effStaccato = effArticulation == Articulation.STACCATO
        return when {
            sorted.isEmpty() -> null
            sorted.size == 1 -> {
                val p = sorted.first()
                ScoreItem.Note(
                    pitch = p,
                    duration = duration,
                    isDotted = isDotted,
                    amplitude = amplitude,
                    isStaccato = effStaccato,
                    isTiedToNext = p.midiPitch in tiedMidiPitches,
                    tuplet = tuplet,
                    articulation = effArticulation,
                )
            }
            else -> {
                val validMidis = sorted.map { it.midiPitch }.toSet()
                ScoreItem.Chord(
                    pitches = sorted,
                    duration = duration,
                    isDotted = isDotted,
                    amplitude = amplitude,
                    isStaccato = effStaccato,
                    tiedMidiPitches = tiedMidiPitches intersect validMidis,
                    tuplet = tuplet,
                    articulation = effArticulation,
                )
            }
        }
    }

    /**
     * Adds [pitch] vertically aligned to the existing [ScoreItem.Note] or [ScoreItem.Chord] at
     * [slotLoc], returning the updated measures and the location of the added notehead.
     */
    fun addPitchToSlot(
        measures: List<ScoreMeasure>,
        slotLoc: ScoreItemLocation,
        pitch: SpelledPitch,
    ): Pair<List<ScoreMeasure>, ScoreItemLocation> {
        val slot = slotLoc.slotLocation()
        val item = itemAt(measures, slot) ?: return measures to slotLoc
        val (existingPitches, dur, dotted, amp, art) = when (item) {
            is ScoreItem.Note -> Tuple5(listOf(item.pitch), item.duration, item.isDotted, item.amplitude, item.noteArticulation())
            is ScoreItem.Chord -> Tuple5(item.pitches, item.duration, item.isDotted, item.amplitude, item.noteArticulation())
            is ScoreItem.Rest -> return measures to slotLoc
        }
        val combined = normalizeChordPitches(existingPitches + pitch)
        val newItem = itemFromPitches(
            pitches = combined,
            duration = dur,
            isDotted = dotted,
            amplitude = amp,
            tiedMidiPitches = item.tiedMidiPitches(),
            tuplet = item.tuplet,
            articulation = art,
        ) ?: return measures to slotLoc
        val newMeasures = replaceItem(measures, slot, newItem)
        val newLoc = if (newItem is ScoreItem.Chord) {
            val idx = newItem.pitches.indexOfFirst { it.diatonicStep == pitch.diatonicStep }
                .takeIf { it >= 0 }
            slot.copy(chordNoteIdx = idx)
        } else {
            slot
        }
        return newMeasures to newLoc
    }

    private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

    private fun <T> shiftIndexedMapOnInsert(
        map: Map<Int, T>,
        clampedIdx: Int,
        shiftAtIndex: Boolean,
    ): Map<Int, T> {
        if (map.isEmpty()) return map
        return buildMap {
            for ((k, v) in map) {
                val newK = if (k > clampedIdx || (shiftAtIndex && k > 0 && k == clampedIdx)) {
                    k + 1
                } else {
                    k
                }
                put(newK, v)
            }
        }
    }

    private fun <T> shiftIndexedMapOnDelete(
        map: Map<Int, T>,
        removedIndices: List<Int>,
    ): Map<Int, T> {
        if (map.isEmpty() || removedIndices.isEmpty()) return map
        return buildMap {
            for ((k, v) in map.entries.sortedBy { it.key }) {
                if (k == 0) {
                    put(0, v)
                } else {
                    val removedBefore = removedIndices.count { it < k }
                    val newK = (k - removedBefore).coerceAtLeast(0)
                    put(newK, v)
                }
            }
        }
    }

    private fun shiftBeamOverridesOnInsert(
        overrides: Map<Int, Boolean>,
        clampedIdx: Int,
    ): Map<Int, Boolean> {
        if (overrides.isEmpty()) return overrides
        return buildMap {
            for ((k, v) in overrides) {
                when {
                    k < clampedIdx - 1 -> put(k, v)
                    k >= clampedIdx -> put(k + 1, v)
                    // Drop link k == clampedIdx - 1 since the new item sits between those old neighbors
                }
            }
        }
    }

    private fun shiftBeamOverridesOnDelete(
        overrides: Map<Int, Boolean>,
        removedIndices: List<Int>,
    ): Map<Int, Boolean> {
        if (overrides.isEmpty() || removedIndices.isEmpty()) return overrides
        val removedSet = removedIndices.toSet()
        return buildMap {
            for ((k, v) in overrides.entries.sortedBy { it.key }) {
                if (k !in removedSet && (k + 1) !in removedSet) {
                    val newK = k - removedIndices.count { it < k }
                    if (newK >= 0) put(newK, v)
                }
            }
        }
    }

    fun insertItem(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        itemIdx: Int,
        item: ScoreItem,
        appendNewMeasure: Boolean = false,
        shiftClefAtIndex: Boolean = false,
    ): Pair<List<ScoreMeasure>, ScoreItemLocation> {
        val updated = measures.toMutableList()
        if (appendNewMeasure || updated.isEmpty() || measureIdx >= updated.size) {
            val newMIdx = updated.size
            updated.add(ScoreMeasure(newMIdx + 1, listOf(item)))
            return renumber(updated) to ScoreItemLocation(newMIdx, 0)
        }
        val m = updated[measureIdx]
        val clampedIdx = itemIdx.coerceIn(0, m.items.size)
        val newItems = m.items.toMutableList().apply { add(clampedIdx, item) }
        val updatedClefs = shiftIndexedMapOnInsert(m.clefChanges, clampedIdx, shiftClefAtIndex)
        val updatedDynamics = shiftIndexedMapOnInsert(m.dynamics, clampedIdx, shiftClefAtIndex)
        val updatedTechniques = shiftIndexedMapOnInsert(m.techniques, clampedIdx, shiftClefAtIndex)
        val updatedBeams = shiftBeamOverridesOnInsert(m.beamOverrides, clampedIdx)
        updated[measureIdx] = m.copy(
            items = newItems,
            clefChanges = updatedClefs,
            dynamics = updatedDynamics,
            techniques = updatedTechniques,
            beamOverrides = updatedBeams,
        )
        return renumber(updated) to ScoreItemLocation(measureIdx, clampedIdx)
    }

    fun insertItemWithAutoFillRests(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        itemIdx: Int,
        item: ScoreItem,
        initialTimeSignature: TimeSignature,
        appendNewMeasure: Boolean = false,
        shiftClefAtIndex: Boolean = false,
    ): Pair<List<ScoreMeasure>, ScoreItemLocation> {
        if (item is ScoreItem.Rest) {
            return insertItem(
                measures = measures,
                measureIdx = measureIdx,
                itemIdx = itemIdx,
                item = item,
                appendNewMeasure = appendNewMeasure,
                shiftClefAtIndex = shiftClefAtIndex,
            )
        }
        val targetMeasure = measures.getOrNull(measureIdx)
        val effectiveIdx = if (!appendNewMeasure && targetMeasure != null &&
            targetMeasure.items.isNotEmpty() &&
            targetMeasure.items.all { it is ScoreItem.Rest } &&
            measureExactTicks(targetMeasure) >= RationalTicks.of(
                effectiveTimeAtMeasure(measures, initialTimeSignature, measureIdx).measureCapacityTicks
            )
        ) {
            0
        } else {
            itemIdx
        }
        val (insertedMeasures, loc) = insertItem(
            measures = measures,
            measureIdx = measureIdx,
            itemIdx = effectiveIdx,
            item = item,
            appendNewMeasure = appendNewMeasure,
            shiftClefAtIndex = shiftClefAtIndex,
        )
        val effTime = effectiveTimeAtMeasure(insertedMeasures, initialTimeSignature, loc.measureIdx)
        val normalized = normalizeMeasureRestsInList(
            measures = insertedMeasures,
            measureIdx = loc.measureIdx,
            protectedMaxIdx = loc.itemIdx,
            timeSignature = effTime,
        )
        return normalized to loc
    }

    fun replaceItemWithAutoFillRests(
        measures: List<ScoreMeasure>,
        loc: ScoreItemLocation,
        item: ScoreItem,
        initialTimeSignature: TimeSignature,
    ): List<ScoreMeasure> {
        val replaced = replaceItem(measures, loc, item)
        if (item is ScoreItem.Rest || loc.measureIdx !in replaced.indices) return replaced
        val effTime = effectiveTimeAtMeasure(replaced, initialTimeSignature, loc.measureIdx)
        return normalizeMeasureRestsInList(
            measures = replaced,
            measureIdx = loc.measureIdx,
            protectedMaxIdx = loc.itemIdx,
            timeSignature = effTime,
        )
    }

    fun normalizeMeasureRestsInList(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        protectedMaxIdx: Int,
        timeSignature: TimeSignature,
    ): List<ScoreMeasure> {
        val m = measures.getOrNull(measureIdx) ?: return measures
        val usedTupletIds = collectTupletGroupIds(measures)
        val normalized = normalizeMeasureRestsAfterEdit(
            measure = m,
            protectedMaxIdx = protectedMaxIdx,
            timeSignature = timeSignature,
            usedTupletIds = usedTupletIds,
        )
        if (normalized == m) return measures
        return measures.toMutableList().apply { set(measureIdx, normalized) }
    }

    fun normalizeMeasureRestsAfterEdit(
        measure: ScoreMeasure,
        protectedMaxIdx: Int,
        timeSignature: TimeSignature,
        usedTupletIds: MutableSet<String> = collectTupletGroupIds(listOf(measure)),
    ): ScoreMeasure {
        val cap = RationalTicks.of(timeSignature.measureCapacityTicks)
        val items = measure.items.toMutableList()
        val removedIndices = mutableListOf<Int>()
        val originalIndices = MutableList(items.size) { it }

        // First strip any trailing rests at the end of the measure after `protectedMaxIdx`
        // so `fillMeasureWithRests` re-emits them aligned to the new ending position.
        while (items.lastIndex > protectedMaxIdx && items.last() is ScoreItem.Rest) {
            items.removeAt(items.lastIndex)
            removedIndices.add(originalIndices.removeAt(originalIndices.lastIndex))
        }

        // If non-rest items remain after `protectedMaxIdx` and the measure exceeds capacity,
        // trim any rests strictly after `protectedMaxIdx`.
        while (measureExactTicks(measure.copy(items = items)) > cap) {
            val restIdx = (protectedMaxIdx + 1..items.lastIndex).firstOrNull { items[it] is ScoreItem.Rest } ?: break
            items.removeAt(restIdx)
            removedIndices.add(originalIndices.removeAt(restIdx))
        }

        val trimmed = if (removedIndices.isEmpty()) {
            measure
        } else {
            measure.copy(
                items = items,
                clefChanges = shiftIndexedMapOnDelete(measure.clefChanges, removedIndices),
                dynamics = shiftIndexedMapOnDelete(measure.dynamics, removedIndices),
                techniques = shiftIndexedMapOnDelete(measure.techniques, removedIndices),
                beamOverrides = shiftBeamOverridesOnDelete(measure.beamOverrides, removedIndices),
            )
        }
        val trailingTuplet = trimmed.items.lastOrNull()?.tuplet
        val completeTrailingNonDyadic = timeSignature.isNonDyadic &&
            trailingTuplet != null &&
            timeSignature.matchesNonDyadicTuplet(trailingTuplet)
        return fillMeasureWithRests(
            measure = trimmed,
            timeSignature = timeSignature,
            completeIncompleteTuplet = completeTrailingNonDyadic,
            usedTupletIds = usedTupletIds,
        )
    }

    fun replaceItem(
        measures: List<ScoreMeasure>,
        loc: ScoreItemLocation,
        item: ScoreItem,
    ): List<ScoreMeasure> {
        val m = measures.getOrNull(loc.measureIdx) ?: return measures
        if (loc.itemIdx !in m.items.indices) return measures
        val newItems = m.items.toMutableList().apply { set(loc.itemIdx, item) }
        return measures.toMutableList().apply { set(loc.measureIdx, m.copy(items = newItems)) }
    }

    fun setNotePitch(
        measures: List<ScoreMeasure>,
        loc: ScoreItemLocation,
        newPitch: SpelledPitch,
    ): List<ScoreMeasure> = setNotePitchAndTrackLocation(measures, loc, newPitch).first

    /**
     * Updates the pitch at [loc] (either a single [ScoreItem.Note] or an individual notehead
     * inside a [ScoreItem.Chord]) and returns the updated measures paired with the note's
     * post-sort [ScoreItemLocation].
     */
    fun setNotePitchAndTrackLocation(
        measures: List<ScoreMeasure>,
        loc: ScoreItemLocation,
        newPitch: SpelledPitch,
    ): Pair<List<ScoreMeasure>, ScoreItemLocation> {
        val slot = loc.slotLocation()
        return when (val item = itemAt(measures, slot)) {
            is ScoreItem.Note -> {
                if (item.pitch == newPitch) measures to slot
                else replaceItem(
                    measures,
                    slot,
                    item.copy(
                        pitch = newPitch,
                        isTiedToNext = item.isTiedToNext && item.pitch.midiPitch == newPitch.midiPitch,
                    ),
                ) to slot
            }
            is ScoreItem.Chord -> {
                val noteIdx = loc.chordNoteIdx ?: return measures to loc
                if (noteIdx !in item.pitches.indices) return measures to loc
                if (item.pitches[noteIdx] == newPitch) return measures to loc
                val oldMidi = item.pitches[noteIdx].midiPitch
                val keptTies = if (oldMidi == newPitch.midiPitch) {
                    item.tiedMidiPitches
                } else {
                    item.tiedMidiPitches - oldMidi
                }
                val rawList = item.pitches.toMutableList()
                rawList[noteIdx] = newPitch
                // Avoid collapsing another existing notehead while dragging past it cleanly: keep distinct steps
                val normalized = if (rawList.count { it.diatonicStep == newPitch.diatonicStep } > 1) {
                    val others = item.pitches.filterIndexed { idx, _ -> idx != noteIdx }
                    normalizeChordPitches(others + newPitch)
                } else {
                    rawList.sortedWith(compareBy<SpelledPitch> { it.diatonicStep }.thenBy { it.midiPitch })
                }
                val newItem = itemFromPitches(
                    normalized,
                    item.duration,
                    item.isDotted,
                    item.amplitude,
                    item.noteStaccato(),
                    keptTies,
                    item.tuplet,
                    item.noteArticulation(),
                ) ?: return measures to loc
                val nextMeasures = replaceItem(measures, slot, newItem)
                val nextLoc = if (newItem is ScoreItem.Chord) {
                    val newIdx = newItem.pitches.indexOfFirst { it == newPitch }
                        .takeIf { it >= 0 } ?: newItem.pitches.indexOfFirst { it.diatonicStep == newPitch.diatonicStep }
                        .coerceAtLeast(0)
                    slot.copy(chordNoteIdx = newIdx)
                } else {
                    slot
                }
                nextMeasures to nextLoc
            }
            else -> measures to loc
        }
    }

    fun setAccidentalOnSelection(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
        alter: Int,
    ): List<ScoreMeasure> {
        if (selection.isEmpty()) return measures
        val bySlot = selection.groupBy { it.measureIdx to it.itemIdx }
        var anyChanged = false
        val updated = measures.mapIndexed { mIdx, m ->
            var measureChanged = false
            val newItems = m.items.mapIndexed { iIdx, item ->
                val locs = bySlot[mIdx to iIdx] ?: return@mapIndexed item
                when (item) {
                    is ScoreItem.Note -> if (item.pitch.alter != alter) {
                        measureChanged = true
                        anyChanged = true
                        val updatedPitch = item.pitch.copy(alter = alter)
                        item.copy(
                            pitch = updatedPitch,
                            isTiedToNext = item.isTiedToNext && item.pitch.midiPitch == updatedPitch.midiPitch,
                        )
                    } else {
                        item
                    }
                    is ScoreItem.Chord -> {
                        val applyAll = locs.any { it.chordNoteIdx == null }
                        val targetIndices = if (applyAll) item.pitches.indices.toSet() else locs.mapNotNull { it.chordNoteIdx }.toSet()
                        var itemChanged = false
                        val removedTiedMidis = mutableSetOf<Int>()
                        val nextPitches = item.pitches.mapIndexed { pIdx, p ->
                            if (pIdx in targetIndices && p.alter != alter) {
                                itemChanged = true
                                val nextP = p.copy(alter = alter)
                                if (nextP.midiPitch != p.midiPitch) removedTiedMidis.add(p.midiPitch)
                                nextP
                            } else {
                                p
                            }
                        }
                        if (itemChanged) {
                            measureChanged = true
                            anyChanged = true
                            item.copy(
                                pitches = nextPitches,
                                tiedMidiPitches = item.tiedMidiPitches - removedTiedMidis,
                            )
                        } else {
                            item
                        }
                    }
                    is ScoreItem.Rest -> item
                }
            }
            if (measureChanged) m.copy(items = newItems) else m
        }
        return if (anyChanged) updated else measures
    }

    private fun transposePitch(
        pitch: SpelledPitch,
        keySignature: KeySignature,
        steps: Int,
        mode: ScoreTransposeMode,
    ): SpelledPitch = when (mode) {
        ScoreTransposeMode.DIATONIC_IN_KEY -> {
            val targetStep = pitch.diatonicStep + steps
            val targetOctave = targetStep.floorDiv(7)
            val targetLetter = NoteLetter.entries[targetStep.mod(7)]
            val candidate = SpelledPitch(
                letter = targetLetter,
                alter = keySignature.defaultAlter(targetLetter),
                octave = targetOctave,
            )
            if (candidate.midiPitch in 0..127) candidate else pitch
        }
        ScoreTransposeMode.CHROMATIC_SEMITONE -> {
            val targetMidi = (pitch.midiPitch + steps).coerceIn(0, 127)
            if (targetMidi == pitch.midiPitch) pitch else SpelledPitch.fromMidiPitch(targetMidi, keySignature)
        }
    }

    private fun respellWithoutStepCollision(
        candidate: SpelledPitch,
        usedSteps: Set<Int>,
    ): SpelledPitch {
        if (candidate.diatonicStep !in usedSteps) return candidate
        val targetMidi = candidate.midiPitch
        for (delta in intArrayOf(1, -1)) {
            val altStep = candidate.diatonicStep + delta
            val oct = altStep.floorDiv(7)
            val letter = NoteLetter.entries[altStep.mod(7)]
            val alter = targetMidi - ((oct + 1) * 12 + letter.semitoneOffset)
            if (alter in -1..1 && altStep !in usedSteps) {
                return SpelledPitch(letter = letter, alter = alter, octave = oct)
            }
        }
        return candidate
    }

    /**
     * Transposes selected notes and chords in [measures] by [steps] under [mode], respecting each
     * measure's effective key signature. Preserves outgoing ties when both tied notes move to the
     * same new MIDI pitch and remaps chord note indices after sorting.
     */
    fun transposeSelection(
        measures: List<ScoreMeasure>,
        initialKey: KeySignature,
        selection: Set<ScoreItemLocation>,
        steps: Int,
        mode: ScoreTransposeMode,
    ): Pair<List<ScoreMeasure>, Set<ScoreItemLocation>> {
        if (selection.isEmpty() || steps == 0) return measures to selection
        val bySlot = selection.groupBy { it.measureIdx to it.itemIdx }
        var anyChanged = false
        val changedSlots = mutableSetOf<Pair<Int, Int>>()
        val origTiesBySlot = mutableMapOf<Pair<Int, Int>, Set<Int>>()
        val midiRemapBySlot = mutableMapOf<Pair<Int, Int>, Map<Int, Int>>()
        val remappedSelection = linkedSetOf<ScoreItemLocation>()

        val rawUpdated = measures.mapIndexed { mIdx, m ->
            val activeKey = effectiveKeyAtMeasure(measures, initialKey, mIdx)
            var measureChanged = false
            val newItems = m.items.mapIndexed { iIdx, item ->
                val slotKey = mIdx to iIdx
                val locs = bySlot[slotKey] ?: return@mapIndexed item
                when (item) {
                    is ScoreItem.Note -> {
                        val nextPitch = transposePitch(item.pitch, activeKey, steps, mode)
                        origTiesBySlot[slotKey] = item.tiedMidiPitches()
                        midiRemapBySlot[slotKey] = mapOf(item.pitch.midiPitch to nextPitch.midiPitch)
                        for (loc in locs) remappedSelection.add(loc.copy(chordNoteIdx = null))
                        if (nextPitch != item.pitch) {
                            measureChanged = true
                            anyChanged = true
                            changedSlots.add(slotKey)
                            item.copy(pitch = nextPitch)
                        } else {
                            item
                        }
                    }
                    is ScoreItem.Chord -> {
                        val applyAll = locs.any { it.chordNoteIdx == null }
                        val targetIndices = if (applyAll) {
                            item.pitches.indices.toSet()
                        } else {
                            locs.mapNotNull { it.chordNoteIdx }.toSet()
                        }
                        val nextRaw = MutableList(item.pitches.size) { pIdx ->
                            val orig = item.pitches[pIdx]
                            if (pIdx in targetIndices) transposePitch(orig, activeKey, steps, mode) else orig
                        }
                        if (applyAll && mode == ScoreTransposeMode.CHROMATIC_SEMITONE) {
                            val usedSteps = mutableSetOf<Int>()
                            for (pIdx in nextRaw.indices) {
                                val resolved = respellWithoutStepCollision(nextRaw[pIdx], usedSteps)
                                nextRaw[pIdx] = resolved
                                usedSteps.add(resolved.diatonicStep)
                            }
                        }
                        origTiesBySlot[slotKey] = item.tiedMidiPitches()
                        val midiMap = mutableMapOf<Int, Int>()
                        for (pIdx in item.pitches.indices) {
                            midiMap[item.pitches[pIdx].midiPitch] = nextRaw[pIdx].midiPitch
                        }
                        midiRemapBySlot[slotKey] = midiMap

                        val newItem = itemFromPitches(
                            pitches = nextRaw,
                            duration = item.duration,
                            isDotted = item.isDotted,
                            amplitude = item.amplitude,
                            isStaccato = item.noteStaccato(),
                            tiedMidiPitches = item.tiedMidiPitches,
                            tuplet = item.tuplet,
                            articulation = item.noteArticulation(),
                        )
                        if (newItem == null || newItem == item) {
                            remappedSelection.addAll(locs)
                            item
                        } else {
                            measureChanged = true
                            anyChanged = true
                            changedSlots.add(slotKey)
                            for (loc in locs) {
                                val oldIdx = loc.chordNoteIdx
                                if (oldIdx == null || newItem !is ScoreItem.Chord || oldIdx !in nextRaw.indices) {
                                    remappedSelection.add(loc.copy(chordNoteIdx = null))
                                } else {
                                    val targetP = nextRaw[oldIdx]
                                    val newIdx = newItem.pitches.indexOfFirst { it == targetP }
                                        .takeIf { it >= 0 }
                                        ?: newItem.pitches.indexOfFirst { it.diatonicStep == targetP.diatonicStep }
                                            .coerceAtLeast(0)
                                    remappedSelection.add(loc.copy(chordNoteIdx = newIdx))
                                }
                            }
                            newItem
                        }
                    }
                    is ScoreItem.Rest -> {
                        remappedSelection.addAll(locs)
                        item
                    }
                }
            }
            if (measureChanged) m.copy(items = newItems) else m
        }
        if (!anyChanged) return measures to selection

        val reconciled = rawUpdated.mapIndexed { mIdx, m ->
            var measureChanged = false
            val reconciledItems = m.items.mapIndexed { iIdx, item ->
                val slotKey = mIdx to iIdx
                val nextKey = nextItemLocation(rawUpdated, mIdx, iIdx)?.let { it.measureIdx to it.itemIdx }
                val needsCheck = slotKey in changedSlots || (nextKey != null && nextKey in changedSlots)
                if (!needsCheck) return@mapIndexed item
                val origTies = origTiesBySlot[slotKey] ?: item.tiedMidiPitches()
                if (origTies.isEmpty()) return@mapIndexed item
                val nextMidis = nextItemLocation(rawUpdated, mIdx, iIdx)
                    ?.let { itemAt(rawUpdated, it) }
                    ?.soundingPitches()
                    ?.map { it.midiPitch }
                    ?.toSet()
                    ?: emptySet()
                val midiMap = midiRemapBySlot[slotKey].orEmpty()
                val validTies = origTies.mapNotNullTo(mutableSetOf()) { oldMidi ->
                    val mapped = midiMap[oldMidi] ?: oldMidi
                    if (mapped in nextMidis) mapped else null
                }
                when (item) {
                    is ScoreItem.Note -> {
                        val tied = item.pitch.midiPitch in validTies
                        if (item.isTiedToNext != tied) {
                            measureChanged = true
                            item.copy(isTiedToNext = tied)
                        } else {
                            item
                        }
                    }
                    is ScoreItem.Chord -> {
                        val chordValid = validTies intersect item.pitches.map { it.midiPitch }.toSet()
                        if (item.tiedMidiPitches != chordValid) {
                            measureChanged = true
                            item.copy(tiedMidiPitches = chordValid)
                        } else {
                            item
                        }
                    }
                    is ScoreItem.Rest -> item
                }
            }
            if (measureChanged) m.copy(items = reconciledItems) else m
        }
        return reconciled to remappedSelection
    }

    /**
     * Updates the duration and augmentation dot on every selected note, chord, or rest.
     */
    fun setDurationOnSelection(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
        duration: NoteDuration,
        isDotted: Boolean,
    ): List<ScoreMeasure> {
        if (selection.isEmpty()) return measures
        val slots = selection.mapTo(mutableSetOf()) { it.measureIdx to it.itemIdx }
        var anyChanged = false
        val updated = measures.mapIndexed { mIdx, m ->
            var measureChanged = false
            val newItems = m.items.mapIndexed { sIdx, item ->
                if ((mIdx to sIdx) !in slots) {
                    item
                } else {
                    if (item.duration != duration || item.isDotted != isDotted) {
                        measureChanged = true
                        anyChanged = true
                        when (item) {
                            is ScoreItem.Note -> item.copy(duration = duration, isDotted = isDotted)
                            is ScoreItem.Chord -> item.copy(duration = duration, isDotted = isDotted)
                            is ScoreItem.Rest -> item.copy(duration = duration, isDotted = isDotted)
                        }
                    } else {
                        item
                    }
                }
            }
            if (measureChanged) m.copy(items = newItems) else m
        }
        return if (anyChanged) updated else measures
    }

    fun toggleStaccatoOnSelection(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
    ): List<ScoreMeasure> = toggleArticulationOnSelection(measures, selection, Articulation.STACCATO)

    /**
     * Toggles [articulation] across all sounding items in [selection]: if every selected note/chord
     * already carries [articulation], clears it back to [Articulation.NORMAL]; otherwise sets all
     * selected notes/chords to [articulation].
     */
    fun toggleArticulationOnSelection(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
        articulation: Articulation,
    ): List<ScoreMeasure> {
        if (selection.isEmpty()) return measures
        val slots = selection.mapTo(mutableSetOf()) { it.measureIdx to it.itemIdx }
        val selectedSounding = slots.mapNotNull { (mIdx, iIdx) ->
            when (val item = measures.getOrNull(mIdx)?.items?.getOrNull(iIdx)) {
                is ScoreItem.Note -> item.noteArticulation()
                is ScoreItem.Chord -> item.noteArticulation()
                else -> null
            }
        }
        if (selectedSounding.isEmpty()) return measures
        val targetArticulation = if (selectedSounding.all { it == articulation }) {
            Articulation.NORMAL
        } else {
            articulation
        }
        var anyChanged = false
        val updated = measures.mapIndexed { mIdx, m ->
            var measureChanged = false
            val newItems = m.items.mapIndexed { iIdx, item ->
                if ((mIdx to iIdx) !in slots) return@mapIndexed item
                val next = when (item) {
                    is ScoreItem.Note -> if (item.noteArticulation() != targetArticulation) item.withArticulation(targetArticulation) else item
                    is ScoreItem.Chord -> if (item.noteArticulation() != targetArticulation) item.withArticulation(targetArticulation) else item
                    is ScoreItem.Rest -> item
                }
                if (next !== item) {
                    measureChanged = true
                    anyChanged = true
                }
                next
            }
            if (measureChanged) m.copy(items = newItems) else m
        }
        return if (anyChanged) updated else measures
    }

    const val DEFAULT_NOTE_AMPLITUDE = 0.25

    /**
     * Resets the stored amplitude (recorded velocity) on every selected note or chord to
     * [amplitude] (default [DEFAULT_NOTE_AMPLITUDE] = 0.25), leaving rests and unselected items unchanged.
     */
    fun clearVelocitiesOnSelection(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
        amplitude: Double = DEFAULT_NOTE_AMPLITUDE,
    ): List<ScoreMeasure> {
        if (selection.isEmpty()) return measures
        val slots = selection.mapTo(mutableSetOf()) { it.measureIdx to it.itemIdx }
        var anyChanged = false
        val updated = measures.mapIndexed { mIdx, m ->
            var measureChanged = false
            val newItems = m.items.mapIndexed { iIdx, item ->
                if ((mIdx to iIdx) !in slots) return@mapIndexed item
                val next = when (item) {
                    is ScoreItem.Note -> if (item.amplitude != amplitude) item.copy(amplitude = amplitude) else item
                    is ScoreItem.Chord -> if (item.amplitude != amplitude) item.copy(amplitude = amplitude) else item
                    is ScoreItem.Rest -> item
                }
                if (next !== item) {
                    measureChanged = true
                    anyChanged = true
                }
                next
            }
            if (measureChanged) m.copy(items = newItems) else m
        }
        return if (anyChanged) updated else measures
    }

    data class ScoreDeleteResult(
        val measures: List<ScoreMeasure>,
        val selectedRestLocations: Set<ScoreItemLocation>,
    )

    /**
     * Deletes selected items per Phase 21 rules:
     * - Deleting a note or whole chord replaces it in-place with a rest of the same duration and
     *   adds that rest's location to [ScoreDeleteResult.selectedRestLocations] so a second delete
     *   removes the rest.
     * - Deleting an individual pitch of a chord reduces the chord.
     * - Deleting a rest removes it and shifts following items left into the rest's position.
     */
    fun deleteSelectionItems(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
        autoFillRests: Boolean = false,
        initialTimeSignature: TimeSignature = TimeSignature.COMMON_TIME,
    ): ScoreDeleteResult {
        if (selection.isEmpty()) return ScoreDeleteResult(measures, emptySet())
        val byMeasure = selection.groupBy { it.measureIdx }
        val replacedRests = linkedSetOf<ScoreItemLocation>()
        val updated = measures.mapIndexed { mIdx, m ->
            val measureSelections = byMeasure[mIdx] ?: return@mapIndexed m
            val byItem = measureSelections.groupBy { it.itemIdx }
            val nextItems = ArrayList<ScoreItem>(m.items.size)
            val removedIndices = mutableListOf<Int>()
            val replacedRestTickRanges = mutableListOf<Pair<RationalTicks, RationalTicks>>()
            var runningTick = RationalTicks.ZERO
            for ((iIdx, item) in m.items.withIndex()) {
                val itemDur = item.exactTicks()
                val locs = byItem[iIdx]
                if (locs == null) {
                    nextItems.add(item)
                } else if (item is ScoreItem.Chord && locs.none { it.chordNoteIdx == null }) {
                    val removeSet = locs.mapNotNull { it.chordNoteIdx }.toSet()
                    val remaining = item.pitches.filterIndexed { pIdx, _ -> pIdx !in removeSet }
                    val reduced = itemFromPitches(
                        pitches = remaining,
                        duration = item.duration,
                        isDotted = item.isDotted,
                        amplitude = item.amplitude,
                        isStaccato = item.noteStaccato(),
                        tiedMidiPitches = item.tiedMidiPitches,
                        tuplet = item.tuplet,
                        articulation = item.noteArticulation(),
                    )
                    if (reduced != null) {
                        nextItems.add(reduced)
                    } else {
                        val restIdx = nextItems.size
                        nextItems.add(ScoreItem.Rest(item.duration, isDotted = item.isDotted, tuplet = item.tuplet))
                        val staff = locs.first().staff
                        replacedRests.add(ScoreItemLocation(mIdx, restIdx, staff = staff))
                        replacedRestTickRanges.add(runningTick to (runningTick + itemDur))
                    }
                } else if (item is ScoreItem.Note || item is ScoreItem.Chord) {
                    val restIdx = nextItems.size
                    nextItems.add(ScoreItem.Rest(item.duration, isDotted = item.isDotted, tuplet = item.tuplet))
                    val staff = locs.first().staff
                    replacedRests.add(ScoreItemLocation(mIdx, restIdx, staff = staff))
                    replacedRestTickRanges.add(runningTick to (runningTick + itemDur))
                } else {
                    removedIndices.add(iIdx)
                }
                runningTick += itemDur
            }
            val nextClefs = shiftIndexedMapOnDelete(m.clefChanges, removedIndices)
            val nextDynamics = shiftIndexedMapOnDelete(m.dynamics, removedIndices)
            val nextTechniques = shiftIndexedMapOnDelete(m.techniques, removedIndices)
            val nextBeams = shiftBeamOverridesOnDelete(m.beamOverrides, removedIndices)
            val edited = m.copy(
                items = nextItems,
                clefChanges = nextClefs,
                dynamics = nextDynamics,
                techniques = nextTechniques,
                beamOverrides = nextBeams,
            )
            if (autoFillRests) {
                val effTime = effectiveTimeAtMeasure(measures, initialTimeSignature, mIdx)
                val resolved = fillMeasureWithRests(edited, effTime)
                if (replacedRestTickRanges.isNotEmpty() && resolved != edited) {
                    val staff = measureSelections.first().staff
                    replacedRests.removeAll { it.measureIdx == mIdx }
                    var rTick = RationalTicks.ZERO
                    for ((rIdx, rItem) in resolved.items.withIndex()) {
                        val rEnd = rTick + rItem.exactTicks()
                        if (rItem is ScoreItem.Rest &&
                            replacedRestTickRanges.any { (s, e) -> rTick < e && rEnd > s }
                        ) {
                            replacedRests.add(ScoreItemLocation(mIdx, rIdx, staff = staff))
                        }
                        rTick = rEnd
                    }
                }
                resolved
            } else {
                edited
            }
        }
        return ScoreDeleteResult(renumber(updated), replacedRests)
    }

    fun deleteItems(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
    ): List<ScoreMeasure> {
        if (selection.isEmpty()) return measures
        val byMeasure = selection.groupBy { it.measureIdx }
        val updated = measures.mapIndexed { mIdx, m ->
            val measureSelections = byMeasure[mIdx] ?: return@mapIndexed m
            val byItem = measureSelections.groupBy { it.itemIdx }
            val nextItems = ArrayList<ScoreItem>(m.items.size)
            val removedIndices = mutableListOf<Int>()
            for ((iIdx, item) in m.items.withIndex()) {
                val locs = byItem[iIdx]
                if (locs == null) {
                    nextItems.add(item)
                } else if (item is ScoreItem.Chord && locs.none { it.chordNoteIdx == null }) {
                    val removeSet = locs.mapNotNull { it.chordNoteIdx }.toSet()
                    val remaining = item.pitches.filterIndexed { pIdx, _ -> pIdx !in removeSet }
                    val reduced = itemFromPitches(
                        pitches = remaining,
                        duration = item.duration,
                        isDotted = item.isDotted,
                        amplitude = item.amplitude,
                        isStaccato = item.noteStaccato(),
                        tiedMidiPitches = item.tiedMidiPitches,
                        tuplet = item.tuplet,
                        articulation = item.noteArticulation(),
                    )
                    if (reduced != null) {
                        nextItems.add(reduced)
                    } else {
                        removedIndices.add(iIdx)
                    }
                } else {
                    removedIndices.add(iIdx)
                }
            }
            val nextClefs = shiftIndexedMapOnDelete(m.clefChanges, removedIndices)
            val nextDynamics = shiftIndexedMapOnDelete(m.dynamics, removedIndices)
            val nextTechniques = shiftIndexedMapOnDelete(m.techniques, removedIndices)
            val nextBeams = shiftBeamOverridesOnDelete(m.beamOverrides, removedIndices)
            m.copy(
                items = nextItems,
                clefChanges = nextClefs,
                dynamics = nextDynamics,
                techniques = nextTechniques,
                beamOverrides = nextBeams,
            )
        }
        return renumber(updated)
    }

    private fun retainMatchingOutgoingTies(
        item: ScoreItem,
        validMidis: Set<Int>,
    ): ScoreItem = when (item) {
        is ScoreItem.Note -> {
            val tied = item.isTiedToNext && item.pitch.midiPitch in validMidis
            if (tied == item.isTiedToNext) item else item.copy(isTiedToNext = tied)
        }
        is ScoreItem.Chord -> {
            val kept = item.tiedMidiPitches intersect validMidis
            if (kept == item.tiedMidiPitches) item else item.copy(tiedMidiPitches = kept)
        }
        is ScoreItem.Rest -> item
    }

    fun appendEmptyMeasure(measures: List<ScoreMeasure>): List<ScoreMeasure> =
        renumber(measures + ScoreMeasure(measures.size + 1, emptyList()))

    /**
     * Inserts an empty measure before [insertIdx] (`0..measures.size`), renumbering measures
     * and clearing any cross-barline tie from `insertIdx - 1` into the vacated successor slot.
     */
    fun insertEmptyMeasureAt(
        measures: List<ScoreMeasure>,
        insertIdx: Int,
    ): List<ScoreMeasure> {
        val normalized = renumber(measures)
        val clampedIdx = insertIdx.coerceIn(0, normalized.size)
        val result = normalized.toMutableList()
        if (clampedIdx > 0 && result[clampedIdx - 1].items.isNotEmpty()) {
            val prev = result[clampedIdx - 1]
            val cleanedLast = retainMatchingOutgoingTies(prev.items.last(), emptySet())
            if (cleanedLast !== prev.items.last()) {
                val updatedItems = prev.items.toMutableList().apply { set(lastIndex, cleanedLast) }
                result[clampedIdx - 1] = prev.copy(items = updatedItems)
            }
        }
        result.add(clampedIdx, ScoreMeasure(clampedIdx + 1, emptyList()))
        return renumber(result)
    }

    /**
     * Removes all measures whose 0-based index is in [indicesToDelete]. Always leaves at least
     * one empty measure, promotes the opening key/time/clef from the first surviving measure if
     * measure 0 was deleted, and prunes dangling cross-barline ties.
     */
    fun deleteMeasures(
        initialKey: KeySignature,
        initialTime: TimeSignature,
        initialClef: Clef,
        measures: List<ScoreMeasure>,
        indicesToDelete: Set<Int>,
        initialTempo: ScoreTempoMarking = ScoreTempoMarking.DEFAULT,
    ): ScoreDeleteMeasuresResult {
        val normalized = renumber(measures)
        val validDelete = indicesToDelete.filterTo(mutableSetOf()) { it in normalized.indices }
        if (validDelete.isEmpty()) {
            return ScoreDeleteMeasuresResult(
                initialKey = initialKey,
                initialTime = initialTime,
                initialClef = initialClef,
                measures = normalized,
                indexMap = normalized.indices.associateWith { it },
                initialTempo = initialTempo,
            )
        }
        val keptOrigIndices = normalized.indices.filter { it !in validDelete }
        if (keptOrigIndices.isEmpty()) {
            return ScoreDeleteMeasuresResult(
                initialKey = initialKey,
                initialTime = initialTime,
                initialClef = initialClef,
                measures = clearToSingleEmptyMeasure(),
                indexMap = emptyMap(),
                initialTempo = initialTempo,
            )
        }
        val firstKeptOrig = keptOrigIndices.first()
        val nextInitialKey = if (firstKeptOrig > 0) {
            effectiveKeyAtMeasure(normalized, initialKey, firstKeptOrig)
        } else {
            initialKey
        }
        val nextInitialTime = if (firstKeptOrig > 0) {
            effectiveTimeAtMeasure(normalized, initialTime, firstKeptOrig)
        } else {
            initialTime
        }
        val nextInitialClef = if (firstKeptOrig > 0) {
            effectiveClefAt(normalized, initialClef, firstKeptOrig, itemIdx = 0)
        } else {
            initialClef
        }
        val nextInitialTempo = if (firstKeptOrig > 0) {
            effectiveTempoAtMeasure(normalized, initialTempo, firstKeptOrig)
        } else {
            initialTempo
        }
        val indexMap = keptOrigIndices.withIndex().associate { (newIdx, origIdx) -> origIdx to newIdx }
        val keptMutable = keptOrigIndices.mapIndexed { newIdx, origIdx ->
            val orig = normalized[origIdx]
            if (newIdx == 0 && firstKeptOrig > 0) {
                val trimmedClefs = if (0 in orig.clefChanges) orig.clefChanges - 0 else orig.clefChanges
                orig.copy(keySignature = null, timeSignature = null, clefChanges = trimmedClefs, tempo = null)
            } else {
                orig
            }
        }.toMutableList()
        for ((newIdx, origIdx) in keptOrigIndices.withIndex()) {
            if (origIdx + 1 in validDelete && keptMutable[newIdx].items.isNotEmpty()) {
                val m = keptMutable[newIdx]
                val nextMidis = nextItemLocation(keptMutable, newIdx, m.items.lastIndex)
                    ?.let { itemAt(keptMutable, it) }
                    ?.soundingPitches()
                    ?.map { it.midiPitch }
                    ?.toSet()
                    ?: emptySet()
                val cleanedLast = retainMatchingOutgoingTies(m.items.last(), nextMidis)
                if (cleanedLast !== m.items.last()) {
                    val updatedItems = m.items.toMutableList().apply { set(lastIndex, cleanedLast) }
                    keptMutable[newIdx] = m.copy(items = updatedItems)
                }
            }
        }
        return ScoreDeleteMeasuresResult(
            initialKey = nextInitialKey,
            initialTime = nextInitialTime,
            initialClef = nextInitialClef,
            measures = renumber(keptMutable),
            indexMap = indexMap,
            initialTempo = nextInitialTempo,
        )
    }

    fun padMeasuresToCount(measures: List<ScoreMeasure>, targetCount: Int): List<ScoreMeasure> {
        val normalized = renumber(measures)
        if (normalized.size >= targetCount) return normalized
        val result = normalized.toMutableList()
        while (result.size < targetCount) {
            result.add(ScoreMeasure(result.size + 1, emptyList()))
        }
        return result
    }

    fun clearToSingleEmptyMeasure(): List<ScoreMeasure> =
        listOf(ScoreMeasure(1, emptyList()))

    /** Default cursor placement when step record turns on with no cursor placed yet. */
    fun defaultStepCursor(
        measures: List<ScoreMeasure>,
        initialTimeSignature: TimeSignature = TimeSignature.COMMON_TIME,
    ): ScoreCursorPosition {
        if (measures.isEmpty()) return ScoreCursorPosition(0, 0)
        val lastSoundingIdx = measures.indexOfLast { m -> m.items.any { it !is ScoreItem.Rest } }
        if (lastSoundingIdx < 0) return ScoreCursorPosition(0, 0)
        val m = measures[lastSoundingIdx]
        val lastItemIdx = m.items.indexOfLast { it !is ScoreItem.Rest }
        if (lastItemIdx == m.items.lastIndex && lastSoundingIdx + 1 < measures.size) {
            val cap = effectiveTimeAtMeasure(measures, initialTimeSignature, lastSoundingIdx).measureCapacityTicks
            if (measureExactTicks(m) >= RationalTicks.of(cap)) {
                return ScoreCursorPosition(lastSoundingIdx + 1, 0)
            }
        }
        return ScoreCursorPosition(lastSoundingIdx, lastItemIdx + 1)
    }

    /**
     * Inserts [item] at [cursor] and advances the cursor cleanly.
     * When appending reaches or exceeds [measureCapacityTicks], the cursor advances to the
     * beginning of the next measure (appending a new empty measure if needed).
     */
    fun stepInsertItem(
        measures: List<ScoreMeasure>,
        cursor: ScoreCursorPosition,
        item: ScoreItem,
        measureCapacityTicks: Int,
        autoFillRests: Boolean = false,
        initialTimeSignature: TimeSignature = TimeSignature.COMMON_TIME,
    ): ScoreStepInsertResult {
        val normalized = renumber(measures)
        val mIdx = cursor.measureIdx.coerceIn(0, normalized.lastIndex)
        val iIdx = cursor.itemIdx.coerceIn(0, normalized[mIdx].items.size)
        val (insertedMeasures, loc) = if (autoFillRests) {
            insertItemWithAutoFillRests(
                measures = normalized,
                measureIdx = mIdx,
                itemIdx = iIdx,
                item = item,
                initialTimeSignature = initialTimeSignature,
            )
        } else {
            insertItem(normalized, mIdx, iIdx, item)
        }
        val measure = insertedMeasures[loc.measureIdx]
        val measureTicks = measureExactTicks(measure)
        val atEndOfMeasure = loc.itemIdx == measure.items.lastIndex

        return if (atEndOfMeasure && measureTicks >= RationalTicks.of(measureCapacityTicks)) {
            val nextMeasureIdx = loc.measureIdx + 1
            val finalMeasures = if (nextMeasureIdx >= insertedMeasures.size) {
                val appended = appendEmptyMeasure(insertedMeasures)
                if (autoFillRests) fillMeasuresWithRests(appended, initialTimeSignature) else appended
            } else {
                insertedMeasures
            }
            ScoreStepInsertResult(
                measures = finalMeasures,
                insertedLocation = loc.copy(staff = cursor.staff),
                nextCursor = ScoreCursorPosition(nextMeasureIdx, 0, cursor.staff),
            )
        } else {
            ScoreStepInsertResult(
                measures = insertedMeasures,
                insertedLocation = loc.copy(staff = cursor.staff),
                nextCursor = ScoreCursorPosition(loc.measureIdx, loc.itemIdx + 1, cursor.staff),
            )
        }
    }

    /** Returns the [KeySignature] in effect during [measureIdx] (`0`-based). */
    fun effectiveKeyAtMeasure(
        measures: List<ScoreMeasure>,
        initialKey: KeySignature,
        measureIdx: Int,
    ): KeySignature {
        var effective = measures.firstOrNull()?.keySignature ?: initialKey
        val limit = measureIdx.coerceAtMost(measures.lastIndex)
        for (i in 1..limit) {
            measures[i].keySignature?.let { effective = it }
        }
        return effective
    }

    /**
     * Applies [newKey] to the first measure in [selectedMeasureIndices] and clears explicit
     * key signatures from any later selected measures, without altering any note pitch values.
     */
    fun setKeySignatureOnMeasures(
        initialKey: KeySignature,
        measures: List<ScoreMeasure>,
        selectedMeasureIndices: Set<Int>,
        newKey: KeySignature,
    ): Pair<KeySignature, List<ScoreMeasure>> {
        val normalized = renumber(measures)
        val sortedSelection = selectedMeasureIndices.filter { it in normalized.indices }.sorted()
        if (sortedSelection.isEmpty()) return initialKey to normalized

        val firstIdx = sortedSelection.first()
        val laterIndices = sortedSelection.drop(1).toSet()
        val nextInitialKey = if (firstIdx == 0) newKey else initialKey
        val updated = normalized.mapIndexed { idx, measure ->
            when {
                idx == firstIdx -> measure.copy(keySignature = if (idx == 0) null else newKey)
                idx in laterIndices -> measure.copy(keySignature = null)
                else -> measure
            }
        }
        return nextInitialKey to updated
    }

    /** Returns the [TimeSignature] in effect during [measureIdx] (`0`-based). */
    fun effectiveTimeAtMeasure(
        measures: List<ScoreMeasure>,
        initialTime: TimeSignature,
        measureIdx: Int,
    ): TimeSignature {
        var effective = measures.firstOrNull()?.timeSignature ?: initialTime
        val limit = measureIdx.coerceAtMost(measures.lastIndex)
        for (i in 1..limit) {
            measures[i].timeSignature?.let { effective = it }
        }
        return effective
    }

    /**
     * Inserts, updates, or removes (`newTime == null`) the time signature on the first measure in
     * [selectedMeasureIndices]. Measure 0's opening time signature cannot be removed.
     */
    fun setTimeSignatureOnMeasures(
        initialTime: TimeSignature,
        measures: List<ScoreMeasure>,
        selectedMeasureIndices: Set<Int>,
        newTime: TimeSignature?,
    ): Pair<TimeSignature, List<ScoreMeasure>> {
        val normalized = renumber(measures)
        val firstIdx = selectedMeasureIndices.filter { it in normalized.indices }.minOrNull()
            ?: return initialTime to normalized
        if (newTime == null && firstIdx == 0) {
            return initialTime to normalized
        }
        val nextInitialTime = if (firstIdx == 0 && newTime != null) newTime else initialTime
        val updated = normalized.mapIndexed { idx, measure ->
            if (idx == firstIdx) {
                measure.copy(timeSignature = if (idx == 0) null else newTime)
            } else {
                measure
            }
        }
        return nextInitialTime to updated
    }

    /** Returns the [ScoreTempoMarking] in effect during [measureIdx] (`0`-based). */
    fun effectiveTempoAtMeasure(
        measures: List<ScoreMeasure>,
        initialTempo: ScoreTempoMarking,
        measureIdx: Int,
    ): ScoreTempoMarking {
        var effective = measures.firstOrNull()?.tempo ?: initialTempo
        val limit = measureIdx.coerceAtMost(measures.lastIndex)
        for (i in 1..limit) {
            measures[i].tempo?.let { effective = it }
        }
        return effective
    }

    /**
     * Inserts, updates, or removes (`newTempo == null`) the tempo marking on the first measure in
     * [selectedMeasureIndices], clearing redundant tempo markings on subsequent selected measures.
     * Measure 0's opening tempo cannot be removed.
     */
    fun setTempoOnMeasures(
        initialTempo: ScoreTempoMarking,
        measures: List<ScoreMeasure>,
        selectedMeasureIndices: Set<Int>,
        newTempo: ScoreTempoMarking?,
    ): Pair<ScoreTempoMarking, List<ScoreMeasure>> {
        val normalized = renumber(measures)
        val validSelected = selectedMeasureIndices.filter { it in normalized.indices }.sorted()
        val firstIdx = validSelected.firstOrNull() ?: return initialTempo to normalized
        if (newTempo == null && firstIdx == 0) {
            return initialTempo to normalized
        }
        val nextInitialTempo = if (firstIdx == 0 && newTempo != null) newTempo else initialTempo
        val laterSelected = validSelected.drop(1).toSet()
        val updated = normalized.mapIndexed { idx, measure ->
            when {
                idx == firstIdx -> {
                    val assigned = if (idx == 0) {
                        null
                    } else if (newTempo != null && newTempo == effectiveTempoAtMeasure(normalized, initialTempo, idx - 1)) {
                        null
                    } else {
                        newTempo
                    }
                    measure.copy(tempo = assigned)
                }
                idx in laterSelected -> measure.copy(tempo = null)
                else -> measure
            }
        }
        return nextInitialTempo to updated
    }

    /**
     * Returns the [Clef] in effect at `(measureIdx, itemIdx)`.
     * [itemIdx] `0` includes a beat-1 clef change on [measureIdx]; `Int.MAX_VALUE` returns the clef
     * in effect at the end of [measureIdx].
     */
    fun effectiveClefAt(
        measures: List<ScoreMeasure>,
        initialClef: Clef,
        measureIdx: Int,
        itemIdx: Int = Int.MAX_VALUE,
    ): Clef {
        var effective = measures.firstOrNull()?.clefChanges?.get(0) ?: initialClef
        if (measures.isEmpty()) return effective
        val limitM = measureIdx.coerceIn(0, measures.lastIndex)
        for (m in 0..limitM) {
            val measure = measures[m]
            val limitI = if (m < limitM) Int.MAX_VALUE else itemIdx
            for ((idx, clef) in measure.clefChanges.entries.sortedBy { it.key }) {
                if (m == 0 && idx == 0) continue
                if (idx <= limitI) {
                    effective = clef
                }
            }
        }
        return effective
    }

    /** Returns `true` if [measures] has an explicit mid-score clef change stored at [location]. */
    fun hasExplicitClefChangeAt(
        measures: List<ScoreMeasure>,
        location: ScoreClefLocation,
    ): Boolean = measures.getOrNull(location.measureIdx)?.clefChanges?.containsKey(location.itemIdx) == true

    /**
     * Sets or removes (`newClef == null`) a clef change at [location] (`(0, 0)` sets opening clef).
     * Existing note pitches are preserved unchanged.
     */
    fun setClefChange(
        initialClef: Clef,
        measures: List<ScoreMeasure>,
        location: ScoreClefLocation,
        newClef: Clef?,
    ): Pair<Clef, List<ScoreMeasure>> {
        val normalized = renumber(measures)
        if (location.measureIdx !in normalized.indices) return initialClef to normalized
        if (location.measureIdx == 0 && location.itemIdx <= 0) {
            if (newClef == null) return initialClef to normalized
            val m0 = normalized[0]
            val nextMeasures = if (0 in m0.clefChanges) {
                val updatedClefs = m0.clefChanges.toMutableMap().apply { remove(0) }
                normalized.toMutableList().apply { set(0, m0.copy(clefChanges = updatedClefs)) }
            } else {
                normalized
            }
            return newClef to nextMeasures
        }
        val m = normalized[location.measureIdx]
        val clampedItemIdx = location.itemIdx.coerceIn(0, m.items.size)
        val prevEffective = if (clampedItemIdx == 0) {
            effectiveClefAt(normalized, initialClef, location.measureIdx - 1, Int.MAX_VALUE)
        } else {
            effectiveClefAt(normalized, initialClef, location.measureIdx, clampedItemIdx - 1)
        }
        val nextClefs = m.clefChanges.toMutableMap()
        if (newClef == null || newClef == prevEffective) {
            nextClefs.remove(clampedItemIdx)
        } else {
            nextClefs[clampedItemIdx] = newClef
        }
        if (nextClefs == m.clefChanges) return initialClef to normalized
        val nextMeasures = normalized.toMutableList().apply {
            set(location.measureIdx, m.copy(clefChanges = nextClefs))
        }
        return initialClef to nextMeasures
    }

    /**
     * Sets or removes (`marking == null`) a dynamic marking at [location].
     */
    fun setDynamic(
        measures: List<ScoreMeasure>,
        location: ScoreDynamicLocation,
        marking: ScoreDynamicMarking?,
    ): Pair<List<ScoreMeasure>, ScoreDynamicLocation?> {
        val normalized = renumber(measures)
        if (location.measureIdx !in normalized.indices) return normalized to null
        val m = normalized[location.measureIdx]
        val clampedItemIdx = location.itemIdx.coerceIn(0, m.items.size)
        val nextDynamics = m.dynamics.toMutableMap()
        if (marking == null) {
            nextDynamics.remove(clampedItemIdx)
        } else {
            nextDynamics[clampedItemIdx] = marking
        }
        if (nextDynamics == m.dynamics) {
            return normalized to (if (marking == null) null else ScoreDynamicLocation(location.measureIdx, clampedItemIdx))
        }
        val nextMeasures = normalized.toMutableList().apply {
            set(location.measureIdx, m.copy(dynamics = nextDynamics))
        }
        val resultLoc = if (marking == null) null else ScoreDynamicLocation(location.measureIdx, clampedItemIdx)
        return nextMeasures to resultLoc
    }

    /**
     * Deletes every explicit dynamic marking identified in [locations].
     */
    fun deleteDynamics(
        measures: List<ScoreMeasure>,
        locations: Set<ScoreDynamicLocation>,
    ): List<ScoreMeasure> {
        if (locations.isEmpty()) return measures
        val byMeasure = locations.groupBy { it.measureIdx }
        var changed = false
        val updated = measures.mapIndexed { mIdx, m ->
            val targets = byMeasure[mIdx] ?: return@mapIndexed m
            if (m.dynamics.isEmpty()) return@mapIndexed m
            val nextDynamics = m.dynamics.toMutableMap()
            var measureChanged = false
            for (loc in targets) {
                if (nextDynamics.remove(loc.itemIdx) != null) {
                    measureChanged = true
                    changed = true
                }
            }
            if (measureChanged) m.copy(dynamics = nextDynamics) else m
        }
        return if (changed) renumber(updated) else measures
    }

    /**
     * Resolves `(attackDynamicForThisSlot, nextSustainedDynamic)` when stepping across a slot that
     * may carry an explicit [marking] while [currentSustained] is active.
     */
    fun resolvePlaybackDynamicStep(
        marking: ScoreDynamicMarking?,
        currentSustained: DynamicMark?,
    ): Pair<DynamicMark?, DynamicMark?> {
        val mark = marking?.mark ?: return currentSustained to currentSustained
        return when {
            mark == DynamicMark.FP -> DynamicMark.F to DynamicMark.P
            mark.isAccentOnly -> mark to currentSustained
            else -> mark to mark
        }
    }

    /**
     * Returns the sustained [DynamicMark] in effect at `(measureIdx, itemIdx)`.
     */
    fun effectiveDynamicAt(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        itemIdx: Int = Int.MAX_VALUE,
    ): DynamicMark? {
        if (measures.isEmpty()) return null
        val limitM = measureIdx.coerceIn(0, measures.lastIndex)
        var sustained: DynamicMark? = null
        var current: DynamicMark? = null
        for (m in 0..limitM) {
            val measure = measures[m]
            val limitI = if (m < limitM) Int.MAX_VALUE else itemIdx
            for ((idx, dyn) in measure.dynamics.entries.sortedBy { it.key }) {
                if (idx <= limitI) {
                    val (attack, nextSustained) = resolvePlaybackDynamicStep(dyn, sustained)
                    current = attack
                    sustained = nextSustained
                }
            }
        }
        return current ?: sustained
    }

    /**
     * Sets or removes (`marking == null`) a technique text marking at [location].
     */
    fun setTechnique(
        measures: List<ScoreMeasure>,
        location: ScoreTechniqueLocation,
        marking: ScoreTechniqueMarking?,
    ): Pair<List<ScoreMeasure>, ScoreTechniqueLocation?> {
        val normalized = renumber(measures)
        if (location.measureIdx !in normalized.indices) return normalized to null
        val m = normalized[location.measureIdx]
        val clampedItemIdx = location.itemIdx.coerceIn(0, m.items.size)
        val nextTechniques = m.techniques.toMutableMap()
        if (marking == null) {
            nextTechniques.remove(clampedItemIdx)
        } else {
            nextTechniques[clampedItemIdx] = marking
        }
        if (nextTechniques == m.techniques) {
            return normalized to (if (marking == null) null else ScoreTechniqueLocation(location.measureIdx, clampedItemIdx))
        }
        val nextMeasures = normalized.toMutableList().apply {
            set(location.measureIdx, m.copy(techniques = nextTechniques))
        }
        val resultLoc = if (marking == null) null else ScoreTechniqueLocation(location.measureIdx, clampedItemIdx)
        return nextMeasures to resultLoc
    }

    /**
     * Deletes every explicit technique text marking identified in [locations].
     */
    fun deleteTechniques(
        measures: List<ScoreMeasure>,
        locations: Set<ScoreTechniqueLocation>,
    ): List<ScoreMeasure> {
        if (locations.isEmpty()) return measures
        val byMeasure = locations.groupBy { it.measureIdx }
        var changed = false
        val updated = measures.mapIndexed { mIdx, m ->
            val targets = byMeasure[mIdx] ?: return@mapIndexed m
            if (m.techniques.isEmpty()) return@mapIndexed m
            val nextTechniques = m.techniques.toMutableMap()
            var measureChanged = false
            for (loc in targets) {
                if (nextTechniques.remove(loc.itemIdx) != null) {
                    measureChanged = true
                    changed = true
                }
            }
            if (measureChanged) m.copy(techniques = nextTechniques) else m
        }
        return if (changed) renumber(updated) else measures
    }

    /**
     * Returns the persistent staff-level [Articulation] in effect at `(measureIdx, itemIdx)` from
     * technique markings (`pizz.`, `arco`, `con sord.`, `senza sord.`, `son filé`, `ordinario`).
     */
    fun effectiveTechniqueArticulationAt(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        itemIdx: Int = Int.MAX_VALUE,
    ): Articulation {
        if (measures.isEmpty()) return Articulation.NORMAL
        val limitM = measureIdx.coerceIn(0, measures.lastIndex)
        var active = Articulation.NORMAL
        for (m in 0..limitM) {
            val measure = measures[m]
            val limitI = if (m < limitM) Int.MAX_VALUE else itemIdx
            for ((idx, tech) in measure.techniques.entries.sortedBy { it.key }) {
                if (idx <= limitI) {
                    active = tech.mark.targetArticulation
                }
            }
        }
        return active
    }

    /**
     * Resolves the effective [Articulation] for [item] at a slot where [activeTechnique] is in effect:
     * an explicit per-note articulation (`!= NORMAL`) overrides the staff technique.
     */
    fun resolveItemArticulation(item: ScoreItem, activeTechnique: Articulation): Articulation {
        val perNote = item.noteArticulation()
        return if (perNote != Articulation.NORMAL) perNote else activeTechnique
    }

    /**
     * Captures the currently selected notes, chords, and rests in score order along with each
     * item's measure offset relative to the first selected measure (and any explicit clef at that
     * slot) so pasting preserves bar boundaries and mid-score clefs.
     * When only specific noteheads of a [ScoreItem.Chord] are selected, copies only
     * those pitches rather than the entire chord.
     */
    fun copySelectedEntries(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
        baseMeasureIdx: Int? = null,
    ): List<ScoreClipboardItem> {
        if (selection.isEmpty()) return emptyList()
        val bySlot = selection.groupBy { it.slotLocation() }
        val sortedSlots = bySlot.keys.sortedWith(compareBy<ScoreItemLocation> { it.measureIdx }.thenBy { it.itemIdx })
        val firstMeasureIdx = baseMeasureIdx
            ?: sortedSlots.firstOrNull { itemAt(measures, it) != null }?.measureIdx
            ?: return emptyList()
        val copied = mutableListOf<ScoreClipboardItem>()
        for (idx in sortedSlots.indices) {
            val slot = sortedSlots[idx]
            val item = itemAt(measures, slot) ?: continue
            val relMeasure = slot.measureIdx - firstMeasureIdx
            val nextSlot = sortedSlots.getOrNull(idx + 1)
            val isContiguousNext = nextSlot != null &&
                nextSlot.measureIdx == slot.measureIdx &&
                nextSlot.itemIdx == slot.itemIdx + 1
            val beamOverrideAfter = if (isContiguousNext) {
                measures.getOrNull(slot.measureIdx)?.beamOverrides?.get(slot.itemIdx)
            } else {
                null
            }
            val clefBefore = measures
                .getOrNull(slot.measureIdx)
                ?.clefChanges
                ?.get(slot.itemIdx)
                ?.takeIf { slot.itemIdx > 0 || slot.measureIdx > 0 }
            val dynamicAt = measures
                .getOrNull(slot.measureIdx)
                ?.dynamics
                ?.get(slot.itemIdx)
            val techniqueAt = measures
                .getOrNull(slot.measureIdx)
                ?.techniques
                ?.get(slot.itemIdx)
            val locs = bySlot.getValue(slot)
            if (item is ScoreItem.Chord && locs.none { it.chordNoteIdx == null }) {
                val selectedIndices = locs
                    .mapNotNull { it.chordNoteIdx }
                    .filter { it in item.pitches.indices }
                    .distinct()
                    .sorted()
                val pitches = selectedIndices.map { item.pitches[it] }
                itemFromPitches(
                    pitches = pitches,
                    duration = item.duration,
                    isDotted = item.isDotted,
                    amplitude = item.amplitude,
                    isStaccato = item.noteStaccato(),
                    tiedMidiPitches = item.tiedMidiPitches,
                    tuplet = item.tuplet,
                    articulation = item.noteArticulation(),
                )?.let { copied.add(ScoreClipboardItem(it, relMeasure, clefBefore, dynamicAt, beamOverrideAfter, techniqueAt)) }
            } else {
                copied.add(ScoreClipboardItem(item, relMeasure, clefBefore, dynamicAt, beamOverrideAfter, techniqueAt))
            }
        }
        return copied
    }

    /**
     * Builds a typed [ScoreClipboardContent] snapshot from the active editor selection:
     * - Highlighted measures ([selectedMeasures] non-empty) capture every measure's items,
     *   effective opening key/time/clef, and mid-measure/trailing clefs.
     * - Item selections ([selectedLocations] non-empty) capture items + measure offsets + attached clefs.
     * - Standalone clef selection ([selectedClefChange] non-null) captures [ScoreClipboardContent.ClefOnly].
     */
    fun staffIdsFor(instruments: List<ScoreInstrumentPart>): List<ScoreStaffId> = buildList {
        for (iIdx in instruments.indices) {
            add(ScoreStaffId(iIdx, 0))
            if (instruments[iIdx].staffCount >= 2) {
                add(ScoreStaffId(iIdx, 1))
            }
        }
    }

    /** Clears items and item-attached markings in [targetMeasures] on a single staff while pruning outgoing ties. */
    fun clearMeasuresOnStaff(
        measures: List<ScoreMeasure>,
        targetMeasures: Set<Int>,
        autoFillRests: Boolean = false,
        initialTimeSignature: TimeSignature = TimeSignature.COMMON_TIME,
    ): List<ScoreMeasure> {
        if (targetMeasures.isEmpty()) return measures
        val mutable = renumber(measures).toMutableList()
        var changed = false
        for (mIdx in targetMeasures) {
            if (mIdx !in mutable.indices) continue
            val m = mutable[mIdx]
            val cleared = m.copy(
                items = emptyList(),
                clefChanges = m.clefChanges.filterKeys { it == 0 },
                dynamics = emptyMap(),
                techniques = emptyMap(),
                beamOverrides = emptyMap(),
            )
            if (cleared != m) {
                mutable[mIdx] = cleared
                changed = true
            }
        }
        if (!changed) return measures
        for (mIdx in targetMeasures) {
            if (mIdx > 0 && (mIdx - 1) !in targetMeasures) {
                pruneOutgoingTieAtMeasureEnd(mutable, mIdx - 1)
            }
        }
        return if (autoFillRests) {
            fillMeasuresWithRests(mutable, initialTimeSignature)
        } else {
            renumber(mutable)
        }
    }

    private fun pruneOutgoingTieAtMeasureEnd(measures: MutableList<ScoreMeasure>, fromMIdx: Int) {
        if (fromMIdx !in measures.indices) return
        val m = measures[fromMIdx]
        val last = m.items.lastOrNull() ?: return
        val nextMidis = nextItemLocation(measures, fromMIdx, m.items.lastIndex)
            ?.let { itemAt(measures, it) }
            ?.soundingPitches()
            ?.map { it.midiPitch }
            ?.toSet()
            ?: emptySet()
        val cleaned = retainMatchingOutgoingTies(last, nextMidis)
        if (cleaned !== last) {
            val updatedItems = m.items.toMutableList().apply { set(lastIndex, cleaned) }
            measures[fromMIdx] = m.copy(items = updatedItems)
        }
    }

    fun copySelectionContent(
        measures: List<ScoreMeasure>,
        initialClef: Clef,
        initialKeySignature: KeySignature,
        initialTimeSignature: TimeSignature,
        selectedLocations: Set<ScoreItemLocation> = emptySet(),
        selectedMeasures: Set<Int> = emptySet(),
        selectedClefChange: ScoreClefLocation? = null,
        selectedDynamics: Set<ScoreDynamicLocation> = emptySet(),
        selectedTechniques: Set<ScoreTechniqueLocation> = emptySet(),
        initialTempo: ScoreTempoMarking? = null,
    ): ScoreClipboardContent? {
        val validMeasures = selectedMeasures.filter { it in measures.indices }.sorted()
        if (validMeasures.isNotEmpty()) {
            val range = validMeasures.min()..validMeasures.max()
            val copiedMeasures = range.map { mIdx ->
                val m = measures[mIdx]
                ScoreClipboardMeasure(
                    measure = m.copy(
                        items = m.items.toList(),
                        clefChanges = m.clefChanges.toMap(),
                        dynamics = m.dynamics.toMap(),
                        techniques = m.techniques.toMap(),
                        beamOverrides = m.beamOverrides.toMap(),
                    ),
                    openingKey = effectiveKeyAtMeasure(measures, initialKeySignature, mIdx),
                    openingTime = effectiveTimeAtMeasure(measures, initialTimeSignature, mIdx),
                    openingClef = effectiveClefAt(measures, initialClef, mIdx, itemIdx = 0),
                    openingTempo = initialTempo?.let { effectiveTempoAtMeasure(measures, it, mIdx) },
                )
            }
            return ScoreClipboardContent.MeasureRange(copiedMeasures)
        }
        if (selectedLocations.isNotEmpty()) {
            val entries = copySelectedEntries(measures, selectedLocations)
            if (entries.isNotEmpty()) {
                return ScoreClipboardContent.ItemSelection(entries)
            }
        }
        if (selectedDynamics.isNotEmpty()) {
            val sortedDyns = selectedDynamics
                .sortedWith(compareBy<ScoreDynamicLocation> { it.measureIdx }.thenBy { it.itemIdx })
                .mapNotNull { loc ->
                    val marking = measures.getOrNull(loc.measureIdx)?.dynamics?.get(loc.itemIdx)
                        ?: return@mapNotNull null
                    loc to marking
                }
            if (sortedDyns.isNotEmpty()) {
                val baseM = sortedDyns.first().first.measureIdx
                val baseI = sortedDyns.first().first.itemIdx
                val copied = sortedDyns.map { (loc, marking) ->
                    val relM = loc.measureIdx - baseM
                    val relI = if (relM == 0) loc.itemIdx - baseI else loc.itemIdx
                    ScoreClipboardDynamic(
                        relativeMeasureOffset = relM,
                        relativeOrAbsoluteItemIdx = relI,
                        marking = marking,
                    )
                }
                return ScoreClipboardContent.DynamicsOnly(copied)
            }
        }
        if (selectedTechniques.isNotEmpty()) {
            val sortedTechs = selectedTechniques
                .sortedWith(compareBy<ScoreTechniqueLocation> { it.measureIdx }.thenBy { it.itemIdx })
                .mapNotNull { loc ->
                    val marking = measures.getOrNull(loc.measureIdx)?.techniques?.get(loc.itemIdx)
                        ?: return@mapNotNull null
                    loc to marking
                }
            if (sortedTechs.isNotEmpty()) {
                val baseM = sortedTechs.first().first.measureIdx
                val baseI = sortedTechs.first().first.itemIdx
                val copied = sortedTechs.map { (loc, marking) ->
                    val relM = loc.measureIdx - baseM
                    val relI = if (relM == 0) loc.itemIdx - baseI else loc.itemIdx
                    ScoreClipboardTechnique(
                        relativeMeasureOffset = relM,
                        relativeOrAbsoluteItemIdx = relI,
                        marking = marking,
                    )
                }
                return ScoreClipboardContent.TechniquesOnly(copied)
            }
        }
        if (selectedClefChange != null) {
            val clef = effectiveClefAt(measures, initialClef, selectedClefChange.measureIdx, selectedClefChange.itemIdx)
            return ScoreClipboardContent.ClefOnly(clef)
        }
        return null
    }

    /** Convenience helper returning just the copied [ScoreItem]s without measure offsets. */
    fun copySelectedItems(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
    ): List<ScoreItem> = copySelectedEntries(measures, selection).map { it.item }

    /**
     * Inserts flat [itemsToPaste] into [measures] (treating all items as contiguous from the
     * target slot while wrapping across full measures per time signature).
     */
    fun pasteItems(
        measures: List<ScoreMeasure>,
        itemsToPaste: List<ScoreItem>,
        initialTimeSignature: TimeSignature,
        selectedLocations: Set<ScoreItemLocation> = emptySet(),
        cursorPosition: ScoreCursorPosition? = null,
        selectedMeasures: Set<Int> = emptySet(),
        appendMeasureOnFull: Boolean = false,
    ): ScorePasteResult? = pasteClipboardItems(
        measures = measures,
        entries = itemsToPaste.map { ScoreClipboardItem(it, 0) },
        initialTimeSignature = initialTimeSignature,
        selectedLocations = selectedLocations,
        cursorPosition = cursorPosition,
        selectedMeasures = selectedMeasures,
        appendMeasureOnFull = appendMeasureOnFull,
    )

    /**
     * Inserts measure-aware [entries] into [measures] starting at the active [cursorPosition],
     * after the last item in [selectedLocations], into [selectedMeasures], or at the end of
     * existing content (falling back to measure 1 beat 1 if all measures are empty).
     * Measure jumps in [entries] advance to corresponding target measures so incomplete measures
     * (missing rests) preserve their bar alignment and timing, while contiguous items that exceed
     * a measure's capacity still wrap across barlines according to each measure's time signature.
     */
    private fun consumeSelectedItemsForPaste(
        measures: List<ScoreMeasure>,
        selectedLocations: Set<ScoreItemLocation>,
    ): Pair<List<ScoreMeasure>, ScoreItemLocation?> {
        if (selectedLocations.isEmpty()) return measures to null
        val slots = selectedLocations.map { it.slotLocation() }
        val firstSlot = slots.minWith(compareBy<ScoreItemLocation> { it.measureIdx }.thenBy { it.itemIdx })
        val updated = deleteItems(measures, slots.toCollection(linkedSetOf()))
        return updated to firstSlot
    }

    fun pasteClipboardItems(
        measures: List<ScoreMeasure>,
        entries: List<ScoreClipboardItem>,
        initialTimeSignature: TimeSignature,
        selectedLocations: Set<ScoreItemLocation> = emptySet(),
        cursorPosition: ScoreCursorPosition? = null,
        selectedMeasures: Set<Int> = emptySet(),
        appendMeasureOnFull: Boolean = false,
        initialClef: Clef = Clef.TREBLE,
    ): ScorePasteResult? {
        if (entries.isEmpty()) return null
        var current = renumber(measures)
        var afterClef = initialClef
        val firstSelectedSlot = if (cursorPosition == null && selectedLocations.isNotEmpty()) {
            val (afterDelete, slot) = consumeSelectedItemsForPaste(current, selectedLocations)
            current = afterDelete
            slot
        } else {
            null
        }
        val clearSelectedMeasures = cursorPosition == null &&
            firstSelectedSlot == null &&
            selectedMeasures.isNotEmpty()
        if (clearSelectedMeasures) {
            current = current.mapIndexed { idx, m ->
                if (idx in selectedMeasures) {
                    m.copy(
                        items = emptyList(),
                        clefChanges = emptyMap(),
                        dynamics = emptyMap(),
                        techniques = emptyMap(),
                        beamOverrides = emptyMap(),
                    )
                } else {
                    m
                }
            }
        }
        val (startMIdx, startIIdx) = when {
            cursorPosition != null -> {
                if (current.isEmpty()) {
                    0 to 0
                } else {
                    val m = cursorPosition.measureIdx.coerceIn(0, current.lastIndex)
                    m to cursorPosition.itemIdx.coerceIn(0, current[m].items.size)
                }
            }
            firstSelectedSlot != null -> {
                if (current.isEmpty()) {
                    0 to 0
                } else {
                    val m = firstSelectedSlot.measureIdx.coerceIn(0, current.lastIndex)
                    m to firstSelectedSlot.itemIdx.coerceIn(0, current[m].items.size)
                }
            }
            selectedMeasures.isNotEmpty() -> {
                if (current.isEmpty()) {
                    0 to 0
                } else {
                    val m = selectedMeasures.min().coerceIn(0, current.lastIndex)
                    m to 0
                }
            }
            else -> {
                val lastNonEmpty = current.indexOfLast { it.items.isNotEmpty() }
                if (lastNonEmpty >= 0) {
                    lastNonEmpty to current[lastNonEmpty].items.size
                } else {
                    0 to 0
                }
            }
        }

        var mIdx = startMIdx
        var iIdx = startIIdx
        var prevRelMeasure = entries.first().relativeMeasureOffset
        val pastedLocs = linkedSetOf<ScoreItemLocation>()
        var lastInsertedLoc = ScoreItemLocation(0, 0)
        var prevEntry: ScoreClipboardItem? = null
        var prevInsertedLoc: ScoreItemLocation? = null
        val usedGroupIds = collectTupletGroupIds(current)
        val remappedGroupIds = mutableMapOf<String, String>()

        for (entry in entries) {
            val barJump = (entry.relativeMeasureOffset - prevRelMeasure).coerceAtLeast(0)
            if (barJump > 0) {
                mIdx += barJump
                iIdx = 0
                prevRelMeasure = entry.relativeMeasureOffset
            }
            while (mIdx >= current.size) {
                current = appendEmptyMeasure(current)
                iIdx = 0
            }
            val itemToInsert = remapItemTuplet(entry.item, usedGroupIds, remappedGroupIds)
            val curMeasure = current[mIdx]
            if (iIdx >= curMeasure.items.size && curMeasure.items.isNotEmpty()) {
                val capTicks = RationalTicks.of(effectiveTimeAtMeasure(current, initialTimeSignature, mIdx).measureCapacityTicks)
                val curTicks = measureExactTicks(curMeasure)
                if (curTicks + itemToInsert.exactTicks() > capTicks) {
                    mIdx++
                    iIdx = 0
                    if (mIdx >= current.size) {
                        current = appendEmptyMeasure(current)
                    }
                }
            }
            val (next, loc) = insertItem(
                current,
                mIdx,
                iIdx,
                itemToInsert,
                appendNewMeasure = mIdx >= current.size,
                shiftClefAtIndex = true,
            )
            current = next
            if (entry.clefBefore != null && (loc.measureIdx > 0 || loc.itemIdx > 0)) {
                val (updatedClef, updatedMeasures) = setClefChange(
                    afterClef,
                    current,
                    ScoreClefLocation(loc.measureIdx, loc.itemIdx),
                    entry.clefBefore,
                )
                afterClef = updatedClef
                current = updatedMeasures
            }
            if (entry.dynamicAt != null) {
                current = setDynamic(
                    current,
                    ScoreDynamicLocation(loc.measureIdx, loc.itemIdx),
                    entry.dynamicAt,
                ).first
            }
            if (entry.techniqueAt != null) {
                current = setTechnique(
                    current,
                    ScoreTechniqueLocation(loc.measureIdx, loc.itemIdx),
                    entry.techniqueAt,
                ).first
            }
            val prevLocSnapshot = prevInsertedLoc
            val prevBeamOverride = prevEntry?.beamOverrideAfter
            if (prevLocSnapshot != null &&
                prevBeamOverride != null &&
                loc.measureIdx == prevLocSnapshot.measureIdx &&
                loc.itemIdx == prevLocSnapshot.itemIdx + 1
            ) {
                val targetMeasure = current[loc.measureIdx]
                val openingClef = effectiveClefAt(current, afterClef, loc.measureIdx, itemIdx = 0)
                val effTime = effectiveTimeAtMeasure(current, initialTimeSignature, loc.measureIdx)
                val linkIdx = prevLocSnapshot.itemIdx
                val auto = autoBeamedAfter(targetMeasure, openingClef, effTime, linkIdx)
                val nextOverrides = targetMeasure.beamOverrides.toMutableMap()
                if (prevBeamOverride == auto) {
                    nextOverrides.remove(linkIdx)
                } else {
                    nextOverrides[linkIdx] = prevBeamOverride
                }
                if (nextOverrides != targetMeasure.beamOverrides) {
                    current = current.toMutableList().apply {
                        set(loc.measureIdx, targetMeasure.copy(beamOverrides = nextOverrides))
                    }
                }
            }
            pastedLocs.add(loc)
            lastInsertedLoc = loc
            prevEntry = entry
            prevInsertedLoc = loc
            mIdx = loc.measureIdx
            iIdx = loc.itemIdx + 1
        }

        val finalMeasure = current[lastInsertedLoc.measureIdx]
        val finalCap = effectiveTimeAtMeasure(current, initialTimeSignature, lastInsertedLoc.measureIdx).measureCapacityTicks
        val atEndOfMeasure = lastInsertedLoc.itemIdx == finalMeasure.items.lastIndex
        val nextCursor = if (atEndOfMeasure && measureExactTicks(finalMeasure) >= RationalTicks.of(finalCap)) {
            val nextM = lastInsertedLoc.measureIdx + 1
            if (nextM < current.size) {
                ScoreCursorPosition(nextM, 0)
            } else if (appendMeasureOnFull) {
                current = appendEmptyMeasure(current)
                ScoreCursorPosition(nextM, 0)
            } else {
                ScoreCursorPosition(lastInsertedLoc.measureIdx, finalMeasure.items.size)
            }
        } else {
            ScoreCursorPosition(lastInsertedLoc.measureIdx, lastInsertedLoc.itemIdx + 1)
        }

        return ScorePasteResult(
            measures = current,
            pastedLocations = pastedLocs,
            nextCursor = nextCursor,
            initialClef = afterClef,
        )
    }

    /**
     * Pastes any [ScoreClipboardContent] (whole [ScoreClipboardContent.MeasureRange] with key
     * signatures, time signatures, clefs, items, and empty bars, or [ScoreClipboardContent.ItemSelection])
     * into the score document starting at the active cursor or selection.
     * Standalone [ScoreClipboardContent.ClefOnly] is handled by [setClefChange] at the target clef location.
     */
    fun pasteClipboardContent(
        measures: List<ScoreMeasure>,
        content: ScoreClipboardContent,
        initialClef: Clef,
        initialKeySignature: KeySignature,
        initialTimeSignature: TimeSignature,
        selectedLocations: Set<ScoreItemLocation> = emptySet(),
        cursorPosition: ScoreCursorPosition? = null,
        selectedMeasures: Set<Int> = emptySet(),
        appendMeasureOnFull: Boolean = false,
    ): ScorePasteResult? = when (content) {
        is ScoreClipboardContent.MeasureRange -> pasteMeasureRange(
            measures = measures,
            copiedMeasures = content.measures,
            initialClef = initialClef,
            initialKeySignature = initialKeySignature,
            initialTimeSignature = initialTimeSignature,
            selectedLocations = selectedLocations,
            cursorPosition = cursorPosition,
            selectedMeasures = selectedMeasures,
            appendMeasureOnFull = appendMeasureOnFull,
        )
        is ScoreClipboardContent.ItemSelection -> pasteClipboardItems(
            measures = measures,
            entries = content.items,
            initialTimeSignature = initialTimeSignature,
            selectedLocations = selectedLocations,
            cursorPosition = cursorPosition,
            selectedMeasures = selectedMeasures,
            appendMeasureOnFull = appendMeasureOnFull,
            initialClef = initialClef,
        )?.copy(
            initialKeySignature = initialKeySignature,
            initialTimeSignature = initialTimeSignature,
        )
        is ScoreClipboardContent.DynamicsOnly -> pasteDynamicsOnly(
            measures = measures,
            markings = content.markings,
            cursorPosition = cursorPosition,
            selectedLocations = selectedLocations,
            selectedMeasures = selectedMeasures,
            initialKeySignature = initialKeySignature,
            initialTimeSignature = initialTimeSignature,
            initialClef = initialClef,
        )
        is ScoreClipboardContent.TechniquesOnly -> pasteTechniquesOnly(
            measures = measures,
            markings = content.markings,
            cursorPosition = cursorPosition,
            selectedLocations = selectedLocations,
            selectedMeasures = selectedMeasures,
            initialKeySignature = initialKeySignature,
            initialTimeSignature = initialTimeSignature,
            initialClef = initialClef,
        )
        is ScoreClipboardContent.MultiStaffMeasureRange -> null
        is ScoreClipboardContent.MultiStaffItemSelection -> null
        is ScoreClipboardContent.MultiStaffDynamicsOnly -> null
        is ScoreClipboardContent.MultiStaffTechniquesOnly -> null
        is ScoreClipboardContent.ClefOnly -> null
    }

    /**
     * Builds a typed [ScoreClipboardContent] snapshot across one or more staves in [instruments].
     * Single-staff selections produce single-staff variants (`MeasureRange`, `ItemSelection`, etc.)
     * while selections spanning 2+ staves produce `MultiStaff*` variants with `staffOffset` relative
     * to the topmost copied staff.
     */
    fun copyScoreSelection(
        instruments: List<ScoreInstrumentPart>,
        initialKeySignature: KeySignature,
        initialTimeSignature: TimeSignature,
        initialTempo: ScoreTempoMarking = ScoreTempoMarking.DEFAULT,
        selectedLocations: Set<ScoreItemLocation> = emptySet(),
        selectedMeasures: Set<Int> = emptySet(),
        selectedMeasureStaves: Set<ScoreStaffId> = emptySet(),
        selectedClefChange: ScoreClefLocation? = null,
        selectedDynamics: Set<ScoreDynamicLocation> = emptySet(),
        selectedTechniques: Set<ScoreTechniqueLocation> = emptySet(),
        activeStaff: ScoreStaffId = ScoreStaffId(0, 0),
    ): ScoreClipboardContent? {
        val allStaves = staffIdsFor(instruments)
        if (allStaves.isEmpty()) return null
        val staffOrder = allStaves.withIndex().associate { (idx, id) -> id to idx }
        fun measuresFor(staff: ScoreStaffId): List<ScoreMeasure> =
            instruments[staff.instrumentIdx].measuresForStaff(staff.staffIdx)
        fun clefFor(staff: ScoreStaffId): Clef =
            instruments[staff.instrumentIdx].clefForStaff(staff.staffIdx)

        val maxBarCount = allStaves.maxOf { measuresFor(it).size }
        val validMeasures = selectedMeasures.filter { it in 0 until maxBarCount }.sorted()
        if (validMeasures.isNotEmpty()) {
            val stavesToCopy = when {
                selectedMeasureStaves.any { it in staffOrder } ->
                    selectedMeasureStaves.filter { it in staffOrder }.distinct().sortedBy { staffOrder.getValue(it) }
                else -> {
                    val fromSelection = (selectedLocations.map { it.staff } +
                        selectedDynamics.map { it.staff } +
                        selectedTechniques.map { it.staff })
                        .filter { it in staffOrder }
                        .distinct()
                        .sortedBy { staffOrder.getValue(it) }
                    fromSelection.ifEmpty { allStaves }
                }
            }
            val range = validMeasures.min()..validMeasures.max()
            val copiedByStaff = stavesToCopy.map { staffId ->
                val ms = measuresFor(staffId)
                val initClef = clefFor(staffId)
                val copiedMeasures = range.map { mIdx ->
                    val m = ms.getOrNull(mIdx) ?: ScoreMeasure(mIdx + 1, emptyList())
                    ScoreClipboardMeasure(
                        measure = m.copy(
                            items = m.items.toList(),
                            clefChanges = m.clefChanges.toMap(),
                            dynamics = m.dynamics.toMap(),
                            techniques = m.techniques.toMap(),
                            beamOverrides = m.beamOverrides.toMap(),
                        ),
                        openingKey = effectiveKeyAtMeasure(ms, initialKeySignature, mIdx.coerceAtMost(ms.lastIndex)),
                        openingTime = effectiveTimeAtMeasure(ms, initialTimeSignature, mIdx.coerceAtMost(ms.lastIndex)),
                        openingClef = if (mIdx in ms.indices) {
                            effectiveClefAt(ms, initClef, mIdx, itemIdx = 0)
                        } else {
                            effectiveClefAt(ms, initClef, ms.lastIndex, Int.MAX_VALUE)
                        },
                        openingTempo = effectiveTempoAtMeasure(ms, initialTempo, mIdx.coerceAtMost(ms.lastIndex)),
                    )
                }
                staffId to copiedMeasures
            }
            return if (copiedByStaff.size == 1) {
                ScoreClipboardContent.MeasureRange(copiedByStaff[0].second)
            } else {
                val baseIdx = staffOrder.getValue(copiedByStaff.first().first)
                ScoreClipboardContent.MultiStaffMeasureRange(
                    copiedByStaff.map { (staffId, cms) ->
                        ScoreClipboardStaffMeasures(staffOrder.getValue(staffId) - baseIdx, cms)
                    }
                )
            }
        }

        val validLocs = selectedLocations.filter { loc ->
            loc.staff in staffOrder && itemAt(measuresFor(loc.staff), loc) != null
        }
        if (validLocs.isNotEmpty()) {
            val grouped = validLocs.groupBy { it.staff }
                .entries
                .sortedBy { staffOrder.getValue(it.key) }
            return if (grouped.size == 1) {
                val (staffId, locs) = grouped[0]
                val entries = copySelectedEntries(measuresFor(staffId), locs.toCollection(linkedSetOf()))
                if (entries.isEmpty()) null else ScoreClipboardContent.ItemSelection(entries)
            } else {
                val minMeasureIdx = validLocs.minOf { it.measureIdx }
                val baseIdx = staffOrder.getValue(grouped.first().key)
                val staffItems = grouped.mapNotNull { (staffId, locs) ->
                    val entries = copySelectedEntries(
                        measures = measuresFor(staffId),
                        selection = locs.toCollection(linkedSetOf()),
                        baseMeasureIdx = minMeasureIdx,
                    )
                    if (entries.isEmpty()) null else ScoreClipboardStaffItems(staffOrder.getValue(staffId) - baseIdx, entries)
                }
                if (staffItems.isEmpty()) null else ScoreClipboardContent.MultiStaffItemSelection(staffItems)
            }
        }

        val validDyns = selectedDynamics.filter { loc ->
            loc.staff in staffOrder && measuresFor(loc.staff).getOrNull(loc.measureIdx)?.dynamics?.containsKey(loc.itemIdx) == true
        }
        if (validDyns.isNotEmpty()) {
            val grouped = validDyns.groupBy { it.staff }
                .entries
                .sortedBy { staffOrder.getValue(it.key) }
            val sortedAll = validDyns.sortedWith(
                compareBy<ScoreDynamicLocation> { it.measureIdx }
                    .thenBy { staffOrder.getValue(it.staff) }
                    .thenBy { it.itemIdx }
            )
            val baseM = sortedAll.first().measureIdx
            val baseI = sortedAll.first().itemIdx
            return if (grouped.size == 1) {
                val (staffId, locs) = grouped[0]
                val ms = measuresFor(staffId)
                val copied = locs.sortedWith(compareBy<ScoreDynamicLocation> { it.measureIdx }.thenBy { it.itemIdx })
                    .mapNotNull { loc ->
                        val marking = ms.getOrNull(loc.measureIdx)?.dynamics?.get(loc.itemIdx) ?: return@mapNotNull null
                        val relM = loc.measureIdx - baseM
                        val relI = if (relM == 0) loc.itemIdx - baseI else loc.itemIdx
                        ScoreClipboardDynamic(relM, relI, marking)
                    }
                if (copied.isEmpty()) null else ScoreClipboardContent.DynamicsOnly(copied)
            } else {
                val baseIdx = staffOrder.getValue(grouped.first().key)
                val staffDyns = grouped.mapNotNull { (staffId, locs) ->
                    val ms = measuresFor(staffId)
                    val copied = locs.sortedWith(compareBy<ScoreDynamicLocation> { it.measureIdx }.thenBy { it.itemIdx })
                        .mapNotNull { loc ->
                            val marking = ms.getOrNull(loc.measureIdx)?.dynamics?.get(loc.itemIdx) ?: return@mapNotNull null
                            val relM = loc.measureIdx - baseM
                            val relI = if (relM == 0) loc.itemIdx - baseI else loc.itemIdx
                            ScoreClipboardDynamic(relM, relI, marking)
                        }
                    if (copied.isEmpty()) null else ScoreClipboardStaffDynamics(staffOrder.getValue(staffId) - baseIdx, copied)
                }
                if (staffDyns.isEmpty()) null else ScoreClipboardContent.MultiStaffDynamicsOnly(staffDyns)
            }
        }

        val validTechs = selectedTechniques.filter { loc ->
            loc.staff in staffOrder && measuresFor(loc.staff).getOrNull(loc.measureIdx)?.techniques?.containsKey(loc.itemIdx) == true
        }
        if (validTechs.isNotEmpty()) {
            val grouped = validTechs.groupBy { it.staff }
                .entries
                .sortedBy { staffOrder.getValue(it.key) }
            val sortedAll = validTechs.sortedWith(
                compareBy<ScoreTechniqueLocation> { it.measureIdx }
                    .thenBy { staffOrder.getValue(it.staff) }
                    .thenBy { it.itemIdx }
            )
            val baseM = sortedAll.first().measureIdx
            val baseI = sortedAll.first().itemIdx
            return if (grouped.size == 1) {
                val (staffId, locs) = grouped[0]
                val ms = measuresFor(staffId)
                val copied = locs.sortedWith(compareBy<ScoreTechniqueLocation> { it.measureIdx }.thenBy { it.itemIdx })
                    .mapNotNull { loc ->
                        val marking = ms.getOrNull(loc.measureIdx)?.techniques?.get(loc.itemIdx) ?: return@mapNotNull null
                        val relM = loc.measureIdx - baseM
                        val relI = if (relM == 0) loc.itemIdx - baseI else loc.itemIdx
                        ScoreClipboardTechnique(relM, relI, marking)
                    }
                if (copied.isEmpty()) null else ScoreClipboardContent.TechniquesOnly(copied)
            } else {
                val baseIdx = staffOrder.getValue(grouped.first().key)
                val staffTechs = grouped.mapNotNull { (staffId, locs) ->
                    val ms = measuresFor(staffId)
                    val copied = locs.sortedWith(compareBy<ScoreTechniqueLocation> { it.measureIdx }.thenBy { it.itemIdx })
                        .mapNotNull { loc ->
                            val marking = ms.getOrNull(loc.measureIdx)?.techniques?.get(loc.itemIdx) ?: return@mapNotNull null
                            val relM = loc.measureIdx - baseM
                            val relI = if (relM == 0) loc.itemIdx - baseI else loc.itemIdx
                            ScoreClipboardTechnique(relM, relI, marking)
                        }
                    if (copied.isEmpty()) null else ScoreClipboardStaffTechniques(staffOrder.getValue(staffId) - baseIdx, copied)
                }
                if (staffTechs.isEmpty()) null else ScoreClipboardContent.MultiStaffTechniquesOnly(staffTechs)
            }
        }

        if (selectedClefChange != null && selectedClefChange.staff in staffOrder) {
            val staff = selectedClefChange.staff
            val clef = effectiveClefAt(measuresFor(staff), clefFor(staff), selectedClefChange.measureIdx, selectedClefChange.itemIdx)
            return ScoreClipboardContent.ClefOnly(clef)
        }
        return null
    }

    /**
     * Pastes single-staff or multi-staff [ScoreClipboardContent] across [instruments], replacing
     * selected bars and inserting extra bars across ALL staves when pasting more bars than selected.
     */
    fun pasteScoreClipboardContent(
        instruments: List<ScoreInstrumentPart>,
        content: ScoreClipboardContent,
        initialKeySignature: KeySignature,
        initialTimeSignature: TimeSignature,
        initialTempo: ScoreTempoMarking = ScoreTempoMarking.DEFAULT,
        selectedLocations: Set<ScoreItemLocation> = emptySet(),
        cursorPosition: ScoreCursorPosition? = null,
        selectedMeasures: Set<Int> = emptySet(),
        selectedMeasureStaves: Set<ScoreStaffId> = emptySet(),
        selectedDynamics: Set<ScoreDynamicLocation> = emptySet(),
        selectedTechniques: Set<ScoreTechniqueLocation> = emptySet(),
        activeStaff: ScoreStaffId = ScoreStaffId(0, 0),
        appendMeasureOnFull: Boolean = false,
        autoFillRests: Boolean = false,
    ): ScoreMultiStaffPasteResult? {
        if (content is ScoreClipboardContent.ClefOnly) return null
        val allStaves = staffIdsFor(instruments)
        if (allStaves.isEmpty()) return null
        val staffOrder = allStaves.withIndex().associate { (idx, id) -> id to idx }

        val measuresByStaff = allStaves.associateWithTo(mutableMapOf()) { s ->
            renumber(instruments[s.instrumentIdx].measuresForStaff(s.staffIdx))
        }
        val clefsByStaff = allStaves.associateWithTo(mutableMapOf()) { s ->
            instruments[s.instrumentIdx].clefForStaff(s.staffIdx)
        }
        val currentBarCount = allStaves.maxOf { measuresByStaff.getValue(it).size }.coerceAtLeast(1)
        for (s in allStaves) {
            val ms = measuresByStaff.getValue(s)
            if (ms.size < currentBarCount) {
                measuresByStaff[s] = padMeasuresToCount(ms, currentBarCount)
            }
        }

        fun topStaff(candidates: Collection<ScoreStaffId>): ScoreStaffId? =
            candidates.filter { it in staffOrder }.minByOrNull { staffOrder.getValue(it) }

        fun rebuildInstruments(
            newKey: KeySignature = initialKeySignature,
            newTime: TimeSignature = initialTimeSignature,
            newTempo: ScoreTempoMarking = initialTempo,
            modifiedStaves: Set<ScoreStaffId> = allStaves.toSet(),
            padAll: Boolean = false,
        ): List<ScoreInstrumentPart> {
            val maxLen = allStaves.maxOf { measuresByStaff.getValue(it).size }.coerceAtLeast(1)
            for (s in allStaves) {
                var ms = renumber(measuresByStaff.getValue(s))
                val wasShort = ms.size < maxLen
                if (wasShort) {
                    ms = padMeasuresToCount(ms, maxLen)
                }
                if (autoFillRests && (s in modifiedStaves || (padAll && wasShort))) {
                    ms = fillMeasuresWithRests(ms, newTime)
                }
                measuresByStaff[s] = ms
            }
            return instruments.mapIndexed { iIdx, part ->
                val upperId = ScoreStaffId(iIdx, 0)
                var updated = part.copy(
                    clef = clefsByStaff[upperId] ?: part.clef,
                    measures = measuresByStaff[upperId] ?: part.measures,
                )
                if (part.staffCount >= 2) {
                    val lowerId = ScoreStaffId(iIdx, 1)
                    updated = updated.copy(
                        lowerClef = clefsByStaff[lowerId] ?: part.lowerClef,
                        lowerMeasures = measuresByStaff[lowerId] ?: part.lowerMeasures,
                    )
                }
                updated
            }
        }

        fun tickOffsetBeforeItem(measure: ScoreMeasure, itemIdx: Int): RationalTicks {
            val limit = itemIdx.coerceIn(0, measure.items.size)
            var sum = RationalTicks.ZERO
            for (i in 0 until limit) {
                sum += measure.items[i].exactTicks()
            }
            return sum
        }

        fun itemIdxAtTickOffset(measure: ScoreMeasure, targetOffset: RationalTicks): Int {
            var sum = RationalTicks.ZERO
            for (i in measure.items.indices) {
                if (sum >= targetOffset) return i
                sum += measure.items[i].exactTicks()
            }
            return measure.items.size
        }

        when (content) {
            is ScoreClipboardContent.MeasureRange,
            is ScoreClipboardContent.MultiStaffMeasureRange -> {
                val entries = when (content) {
                    is ScoreClipboardContent.MeasureRange ->
                        if (content.measures.isEmpty()) return null
                        else listOf(ScoreClipboardStaffMeasures(0, content.measures))
                    is ScoreClipboardContent.MultiStaffMeasureRange ->
                        if (content.staves.isEmpty() || content.staves.all { it.measures.isEmpty() }) return null
                        else content.staves.filter { it.measures.isNotEmpty() }
                }
                val anchorStaff = when {
                    selectedMeasures.isNotEmpty() -> topStaff(selectedMeasureStaves)
                        ?: topStaff(selectedLocations.map { it.staff })
                        ?: cursorPosition?.staff?.takeIf { it in staffOrder }
                        ?: activeStaff.takeIf { it in staffOrder }
                        ?: allStaves.first()
                    else -> topStaff(selectedLocations.map { it.staff })
                        ?: cursorPosition?.staff?.takeIf { it in staffOrder }
                        ?: topStaff(selectedMeasureStaves)
                        ?: activeStaff.takeIf { it in staffOrder }
                        ?: allStaves.first()
                }
                val anchorStaffIdx = staffOrder.getValue(anchorStaff)
                val mappedEntries = entries.mapNotNull { entry ->
                    val destStaff = allStaves.getOrNull(anchorStaffIdx + entry.staffOffset) ?: return@mapNotNull null
                    destStaff to entry.measures
                }
                if (mappedEntries.isEmpty()) return null

                // Preserve partial-bar splicing for single-staff MeasureRange when explicitly targeting
                // a mid-bar cursor or partial-bar non-rest note selection with no selectedMeasures.
                if (content is ScoreClipboardContent.MeasureRange && selectedMeasures.isEmpty()) {
                    val anchorMeasures = measuresByStaff.getValue(anchorStaff)
                    val curAtMidBar = cursorPosition != null &&
                        cursorPosition.measureIdx in anchorMeasures.indices &&
                        cursorPosition.itemIdx > 0 &&
                        cursorPosition.itemIdx < anchorMeasures[cursorPosition.measureIdx].items.size
                    val anchorLocs = selectedLocations.filterTo(linkedSetOf()) { it.staff == anchorStaff }
                    val isPartialNonRestSelection = cursorPosition == null &&
                        anchorLocs.isNotEmpty() &&
                        selectedLocations.all { it.staff == anchorStaff } &&
                        run {
                            val byBar = anchorLocs.groupBy { it.measureIdx }
                            val allWholeRests = byBar.all { (mIdx, locs) ->
                                val m = anchorMeasures.getOrNull(mIdx) ?: return@all false
                                val effCap = RationalTicks.of(effectiveTimeAtMeasure(anchorMeasures, initialTimeSignature, mIdx).measureCapacityTicks)
                                m.items.size == 1 &&
                                    m.items[0] is ScoreItem.Rest &&
                                    m.items[0].exactTicks() >= effCap &&
                                    locs.any { it.itemIdx == 0 }
                            }
                            val allFullBars = byBar.all { (mIdx, locs) ->
                                val m = anchorMeasures.getOrNull(mIdx) ?: return@all false
                                val covered = locs.map { it.itemIdx }.toSet()
                                m.items.indices.all { it in covered }
                            }
                            !allWholeRests && !allFullBars
                        }
                    if (curAtMidBar || isPartialNonRestSelection) {
                        val singleRes = pasteMeasureRange(
                            measures = anchorMeasures,
                            copiedMeasures = content.measures,
                            initialClef = clefsByStaff.getValue(anchorStaff),
                            initialKeySignature = initialKeySignature,
                            initialTimeSignature = initialTimeSignature,
                            selectedLocations = anchorLocs,
                            cursorPosition = cursorPosition?.takeIf { it.staff == anchorStaff },
                            selectedMeasures = emptySet(),
                            appendMeasureOnFull = appendMeasureOnFull,
                        ) ?: return null
                        val newKey = singleRes.initialKeySignature ?: initialKeySignature
                        val newTime = singleRes.initialTimeSignature ?: initialTimeSignature
                        singleRes.initialClef?.let { clefsByStaff[anchorStaff] = it }
                        measuresByStaff[anchorStaff] = singleRes.measures
                        val updatedInst = rebuildInstruments(
                            newKey = newKey,
                            newTime = newTime,
                            newTempo = initialTempo,
                            modifiedStaves = setOf(anchorStaff),
                            padAll = true,
                        )
                        return ScoreMultiStaffPasteResult(
                            instruments = updatedInst,
                            initialKeySignature = newKey,
                            initialTimeSignature = newTime,
                            initialTempo = initialTempo,
                            pastedLocations = singleRes.pastedLocations.mapTo(linkedSetOf()) { it.copy(staff = anchorStaff) },
                            pastedMeasures = singleRes.pastedMeasures,
                            pastedStaves = setOf(anchorStaff),
                            nextCursor = singleRes.nextCursor.copy(staff = anchorStaff),
                        )
                    }
                }

                val targetStaffSet = mappedEntries.mapTo(linkedSetOf()) { it.first }
                val primaryCopiedMeasures = mappedEntries.first().second
                val pastedBarCount = mappedEntries.maxOf { it.second.size }
                val anchorMeasures = measuresByStaff.getValue(anchorStaff)

                val (startMIdx, selectedBarCount) = when {
                    selectedMeasures.isNotEmpty() -> {
                        val validSel = selectedMeasures.filter { it in 0 until currentBarCount }
                        if (validSel.isNotEmpty()) {
                            val minM = validSel.min()
                            val maxM = validSel.max()
                            minM to (maxM - minM + 1)
                        } else {
                            0 to 0
                        }
                    }
                    selectedLocations.isNotEmpty() -> {
                        val selBars = selectedLocations.map { it.measureIdx }.filter { it in 0 until currentBarCount }
                        if (selBars.isNotEmpty()) {
                            val minM = selBars.min()
                            val maxM = selBars.max()
                            minM to (maxM - minM + 1)
                        } else {
                            0 to 0
                        }
                    }
                    cursorPosition != null -> {
                        val curM = cursorPosition.measureIdx.coerceIn(0, currentBarCount - 1)
                        val curI = cursorPosition.itemIdx.coerceIn(0, anchorMeasures[curM].items.size)
                        when {
                            curI > 0 && curI == anchorMeasures[curM].items.size -> (curM + 1) to 0
                            targetStaffSet.all { s -> measuresByStaff.getValue(s)[curM].items.isEmpty() } -> curM to 1
                            else -> curM to 0
                        }
                    }
                    else -> {
                        val lastNonEmpty = (currentBarCount - 1 downTo 0).firstOrNull { mIdx ->
                            allStaves.any { s ->
                                val m = measuresByStaff.getValue(s)[mIdx]
                                m.items.isNotEmpty() ||
                                    m.keySignature != null ||
                                    m.timeSignature != null ||
                                    m.clefChanges.isNotEmpty() ||
                                    m.dynamics.isNotEmpty() ||
                                    m.techniques.isNotEmpty() ||
                                    m.tempo != null
                            }
                        } ?: -1
                        val start = if (lastNonEmpty >= 0) lastNonEmpty + 1 else 0
                        start to (currentBarCount - start).coerceIn(0, pastedBarCount)
                    }
                }

                // Snapshot key/time/tempo/clef continuity BEFORE clearing or inserting bars.
                val origFollowIdx = startMIdx + minOf(pastedBarCount, selectedBarCount)
                val hasOrigFollow = origFollowIdx < currentBarCount
                val origFollowKey = if (hasOrigFollow) effectiveKeyAtMeasure(anchorMeasures, initialKeySignature, origFollowIdx) else null
                val origFollowTime = if (hasOrigFollow) effectiveTimeAtMeasure(anchorMeasures, initialTimeSignature, origFollowIdx) else null
                val origFollowTempo = if (hasOrigFollow) effectiveTempoAtMeasure(anchorMeasures, initialTempo, origFollowIdx) else null
                val origFollowClefs = if (hasOrigFollow) {
                    targetStaffSet.associateWith { s ->
                        effectiveClefAt(measuresByStaff.getValue(s), clefsByStaff.getValue(s), origFollowIdx, itemIdx = 0)
                    }
                } else {
                    emptyMap()
                }

                // Insert extra bars across ALL staves when pasting more bars than selected.
                val extraBars = (pastedBarCount - selectedBarCount).coerceAtLeast(0)
                val insertAt = (startMIdx + selectedBarCount).coerceAtMost(currentBarCount)
                if (extraBars > 0) {
                    for (s in allStaves) {
                        val mutable = measuresByStaff.getValue(s).toMutableList()
                        repeat(extraBars) {
                            mutable.add(insertAt, ScoreMeasure(insertAt + 1, emptyList()))
                        }
                        if (s !in targetStaffSet && insertAt > 0) {
                            pruneOutgoingTieAtMeasureEnd(mutable, insertAt - 1)
                        }
                        measuresByStaff[s] = renumber(mutable)
                    }
                }

                // Ensure trailing bars exist if startMIdx + pastedBarCount runs past the end.
                val requiredCount = maxOf(
                    allStaves.maxOf { measuresByStaff.getValue(it).size },
                    startMIdx + pastedBarCount,
                )
                for (s in allStaves) {
                    val ms = measuresByStaff.getValue(s)
                    if (ms.size < requiredCount) {
                        measuresByStaff[s] = padMeasuresToCount(ms, requiredCount)
                    }
                }

                // Clear selected range on targeted staves only.
                val clearEndExclusive = (startMIdx + selectedBarCount).coerceAtMost(requiredCount)
                if (selectedBarCount > 0) {
                    for (s in targetStaffSet) {
                        val mutable = measuresByStaff.getValue(s).toMutableList()
                        for (mIdx in startMIdx until clearEndExclusive) {
                            val m = mutable[mIdx]
                            mutable[mIdx] = m.copy(
                                items = emptyList(),
                                clefChanges = emptyMap(),
                                dynamics = emptyMap(),
                                techniques = emptyMap(),
                                beamOverrides = emptyMap(),
                            )
                        }
                        measuresByStaff[s] = mutable
                    }
                }

                // Determine system-wide opening and per-bar key/time/tempo from primaryCopiedMeasures.
                var afterKey = initialKeySignature
                var afterTime = initialTimeSignature
                var afterTempo = initialTempo
                val sysKeys = arrayOfNulls<KeySignature>(pastedBarCount)
                val sysTimes = arrayOfNulls<TimeSignature>(pastedBarCount)
                val sysTempos = arrayOfNulls<ScoreTempoMarking>(pastedBarCount)

                val pastedLocs = linkedSetOf<ScoreItemLocation>()
                val pastedMeasureSet = (startMIdx until (startMIdx + pastedBarCount)).toCollection(linkedSetOf())

                // Apply each staff's copied measures.
                for ((entryIdx, pair) in mappedEntries.withIndex()) {
                    val (destStaff, copiedMeasures) = pair
                    val mutable = measuresByStaff.getValue(destStaff).toMutableList()
                    var staffClef = clefsByStaff.getValue(destStaff)
                    val usedGroupIds = collectTupletGroupIds(mutable)
                    val remappedGroupIds = mutableMapOf<String, String>()

                    for ((offset, cm) in copiedMeasures.withIndex()) {
                        val targetMIdx = startMIdx + offset
                        val dest = mutable[targetMIdx]
                        val remappedItems = cm.measure.items.map { remapItemTuplet(it, usedGroupIds, remappedGroupIds) }
                        for (i in remappedItems.indices) {
                            pastedLocs.add(ScoreItemLocation(targetMIdx, i, staff = destStaff))
                        }

                        val mergedClefs = cm.measure.clefChanges.filterKeys { it > 0 }.toMutableMap()
                        if (targetMIdx == 0) {
                            staffClef = cm.openingClef
                            mergedClefs.remove(0)
                        } else {
                            val prevClef = effectiveClefAt(mutable, staffClef, targetMIdx - 1, Int.MAX_VALUE)
                            if (cm.openingClef != prevClef) {
                                mergedClefs[0] = cm.openingClef
                            }
                        }

                        var mergedKey: KeySignature? = dest.keySignature
                        var mergedTime: TimeSignature? = dest.timeSignature
                        var mergedTempo: ScoreTempoMarking? = dest.tempo
                        if (entryIdx == 0) {
                            if (targetMIdx == 0) {
                                afterKey = cm.openingKey
                                afterTime = cm.openingTime
                                cm.openingTempo?.let { afterTempo = it }
                                mergedKey = null
                                mergedTime = null
                                mergedTempo = null
                            } else {
                                val prevKey = effectiveKeyAtMeasure(mutable, afterKey, targetMIdx - 1)
                                val prevTime = effectiveTimeAtMeasure(mutable, afterTime, targetMIdx - 1)
                                val prevTempo = effectiveTempoAtMeasure(mutable, afterTempo, targetMIdx - 1)
                                mergedKey = cm.openingKey.takeIf { it != prevKey }
                                mergedTime = cm.openingTime.takeIf { it != prevTime }
                                mergedTempo = cm.openingTempo?.takeIf { it != prevTempo }
                            }
                            sysKeys[offset] = mergedKey
                            sysTimes[offset] = mergedTime
                            sysTempos[offset] = mergedTempo
                        } else {
                            mergedKey = sysKeys[offset]
                            mergedTime = sysTimes[offset]
                            mergedTempo = sysTempos[offset]
                        }

                        mutable[targetMIdx] = dest.copy(
                            items = remappedItems,
                            keySignature = mergedKey,
                            timeSignature = mergedTime,
                            clefChanges = mergedClefs,
                            dynamics = cm.measure.dynamics.toMap(),
                            techniques = cm.measure.techniques.toMap(),
                            beamOverrides = cm.measure.beamOverrides.filterKeys { it in 0 until remappedItems.size - 1 },
                            tempo = mergedTempo,
                        )
                    }

                    // Restore clef continuity at destFollowIdx on this targeted staff.
                    val destFollowIdx = startMIdx + pastedBarCount
                    if (hasOrigFollow && destFollowIdx in mutable.indices) {
                        val followMeasure = mutable[destFollowIdx]
                        val prevClef = effectiveClefAt(mutable, staffClef, destFollowIdx - 1, Int.MAX_VALUE)
                        val nextClefs = followMeasure.clefChanges.toMutableMap()
                        val followClef = origFollowClefs[destStaff]
                        if (followClef != null && followClef != prevClef) {
                            nextClefs[0] = followClef
                        } else if (followClef == prevClef) {
                            nextClefs.remove(0)
                        }
                        mutable[destFollowIdx] = followMeasure.copy(clefChanges = nextClefs)
                    }

                    if (startMIdx > 0) pruneOutgoingTieAtMeasureEnd(mutable, startMIdx - 1)
                    pruneOutgoingTieAtMeasureEnd(mutable, startMIdx + copiedMeasures.size - 1)

                    clefsByStaff[destStaff] = staffClef
                    measuresByStaff[destStaff] = renumber(mutable)
                }

                // Sync system-wide key/time/tempo changes across ALL staves (including non-targeted ones).
                val destFollowIdx = startMIdx + pastedBarCount
                val refMeasures = measuresByStaff.getValue(mappedEntries.first().first)
                val followRestoredKey = if (hasOrigFollow && destFollowIdx in refMeasures.indices) {
                    val prevKey = effectiveKeyAtMeasure(refMeasures, afterKey, destFollowIdx - 1)
                    origFollowKey?.takeIf { it != prevKey }
                } else null
                val followRestoredTime = if (hasOrigFollow && destFollowIdx in refMeasures.indices) {
                    val prevTime = effectiveTimeAtMeasure(refMeasures, afterTime, destFollowIdx - 1)
                    origFollowTime?.takeIf { it != prevTime }
                } else null
                val followRestoredTempo = if (hasOrigFollow && destFollowIdx in refMeasures.indices) {
                    val prevTempo = effectiveTempoAtMeasure(refMeasures, afterTempo, destFollowIdx - 1)
                    origFollowTempo?.takeIf { it != prevTempo }
                } else null

                for (s in allStaves) {
                    val mutable = measuresByStaff.getValue(s).toMutableList()
                    var changed = false
                    for (offset in primaryCopiedMeasures.indices) {
                        val mIdx = startMIdx + offset
                        val m = mutable[mIdx]
                        val nextK = sysKeys[offset]
                        val nextT = sysTimes[offset]
                        val nextTempo = sysTempos[offset]
                        if (m.keySignature != nextK || m.timeSignature != nextT || m.tempo != nextTempo) {
                            mutable[mIdx] = m.copy(keySignature = nextK, timeSignature = nextT, tempo = nextTempo)
                            changed = true
                        }
                    }
                    if (hasOrigFollow && destFollowIdx in mutable.indices) {
                        val fm = mutable[destFollowIdx]
                        if (fm.keySignature != followRestoredKey || fm.timeSignature != followRestoredTime || fm.tempo != followRestoredTempo) {
                            mutable[destFollowIdx] = fm.copy(
                                keySignature = followRestoredKey,
                                timeSignature = followRestoredTime,
                                tempo = followRestoredTempo,
                            )
                            changed = true
                        }
                    }
                    if (changed) {
                        measuresByStaff[s] = renumber(mutable)
                    }
                }

                val modifiedForFill = if (extraBars > 0) allStaves.toSet() else targetStaffSet
                val updatedInstruments = rebuildInstruments(
                    newKey = afterKey,
                    newTime = afterTime,
                    newTempo = afterTempo,
                    modifiedStaves = modifiedForFill,
                    padAll = extraBars > 0,
                )

                val anchorUpdated = measuresByStaff.getValue(anchorStaff)
                val lastM = (startMIdx + primaryCopiedMeasures.lastIndex).coerceAtMost(anchorUpdated.lastIndex)
                val lastCount = primaryCopiedMeasures.last().measure.items.size
                val nextCursor = if (lastCount == 0) {
                    ScoreCursorPosition(lastM, 0, staff = anchorStaff)
                } else {
                    val finalMeasure = anchorUpdated[lastM]
                    val finalCap = effectiveTimeAtMeasure(anchorUpdated, afterTime, lastM).measureCapacityTicks
                    if (measureExactTicks(finalMeasure) >= RationalTicks.of(finalCap)) {
                        val nextM = lastM + 1
                        if (nextM < anchorUpdated.size) {
                            ScoreCursorPosition(nextM, 0, staff = anchorStaff)
                        } else if (appendMeasureOnFull) {
                            ScoreCursorPosition(nextM, 0, staff = anchorStaff)
                        } else {
                            ScoreCursorPosition(lastM, finalMeasure.items.size, staff = anchorStaff)
                        }
                    } else {
                        ScoreCursorPosition(lastM, lastCount.coerceAtMost(finalMeasure.items.size), staff = anchorStaff)
                    }
                }

                return ScoreMultiStaffPasteResult(
                    instruments = updatedInstruments,
                    initialKeySignature = afterKey,
                    initialTimeSignature = afterTime,
                    initialTempo = afterTempo,
                    pastedLocations = pastedLocs,
                    pastedMeasures = pastedMeasureSet,
                    pastedStaves = targetStaffSet,
                    nextCursor = nextCursor,
                )
            }

            is ScoreClipboardContent.ItemSelection,
            is ScoreClipboardContent.MultiStaffItemSelection -> {
                val entries = when (content) {
                    is ScoreClipboardContent.ItemSelection ->
                        if (content.items.isEmpty()) return null
                        else listOf(ScoreClipboardStaffItems(0, content.items))
                    is ScoreClipboardContent.MultiStaffItemSelection ->
                        if (content.staves.isEmpty() || content.staves.all { it.items.isEmpty() }) return null
                        else content.staves.filter { it.items.isNotEmpty() }
                }
                val anchorStaff = topStaff(selectedLocations.map { it.staff })
                    ?: cursorPosition?.staff?.takeIf { it in staffOrder }
                    ?: topStaff(selectedMeasureStaves)
                    ?: activeStaff.takeIf { it in staffOrder }
                    ?: allStaves.first()
                val anchorStaffIdx = staffOrder.getValue(anchorStaff)
                val mappedEntries = entries.mapNotNull { entry ->
                    val destStaff = allStaves.getOrNull(anchorStaffIdx + entry.staffOffset) ?: return@mapNotNull null
                    destStaff to entry.items
                }
                if (mappedEntries.isEmpty()) return null

                val refCursor = cursorPosition?.takeIf { it.staff in staffOrder }
                val refCursorTick = refCursor?.let { cur ->
                    val refM = measuresByStaff.getValue(cur.staff).getOrNull(cur.measureIdx)
                    refM?.let { tickOffsetBeforeItem(it, cur.itemIdx) }
                }
                val pastedLocs = linkedSetOf<ScoreItemLocation>()
                val targetStaffSet = linkedSetOf<ScoreStaffId>()
                var primaryNextCursor: ScoreCursorPosition? = null

                for ((destStaff, staffItems) in mappedEntries) {
                    val staffCursor = refCursor?.let { cur ->
                        val baseMeasure = cur.measureIdx + staffItems.first().relativeMeasureOffset.coerceAtLeast(0)
                        val destMs = measuresByStaff.getValue(destStaff)
                        val alignedItem = if (destStaff == cur.staff) {
                            cur.itemIdx
                        } else if (refCursorTick != null && cur.measureIdx in destMs.indices) {
                            itemIdxAtTickOffset(destMs[cur.measureIdx], refCursorTick)
                        } else {
                            0
                        }
                        ScoreCursorPosition(baseMeasure.coerceAtLeast(0), alignedItem, staff = destStaff)
                    }
                    var destMeasures = measuresByStaff.getValue(destStaff)
                    val neededLen = (staffCursor?.measureIdx ?: 0) + 1
                    if (destMeasures.size < neededLen) {
                        destMeasures = padMeasuresToCount(destMeasures, neededLen)
                    }
                    val firstRel = staffItems.first().relativeMeasureOffset
                    val normalizedEntries = if (firstRel != 0 && staffCursor != null) {
                        staffItems.map { it.copy(relativeMeasureOffset = it.relativeMeasureOffset - firstRel) }
                    } else {
                        staffItems
                    }
                    val res = pasteClipboardItems(
                        measures = destMeasures,
                        entries = normalizedEntries,
                        initialTimeSignature = initialTimeSignature,
                        selectedLocations = selectedLocations.filterTo(linkedSetOf()) { it.staff == destStaff },
                        cursorPosition = staffCursor,
                        selectedMeasures = if (selectedMeasureStaves.isEmpty() || destStaff in selectedMeasureStaves) selectedMeasures else emptySet(),
                        appendMeasureOnFull = appendMeasureOnFull,
                        initialClef = clefsByStaff.getValue(destStaff),
                    ) ?: continue
                    measuresByStaff[destStaff] = res.measures
                    res.initialClef?.let { clefsByStaff[destStaff] = it }
                    res.pastedLocations.forEach { pastedLocs.add(it.copy(staff = destStaff)) }
                    targetStaffSet.add(destStaff)
                    if (primaryNextCursor == null || destStaff == anchorStaff) {
                        primaryNextCursor = res.nextCursor.copy(staff = destStaff)
                    }
                }
                if (targetStaffSet.isEmpty()) return null
                val updatedInstruments = rebuildInstruments(
                    modifiedStaves = targetStaffSet,
                    padAll = true,
                )
                return ScoreMultiStaffPasteResult(
                    instruments = updatedInstruments,
                    initialKeySignature = initialKeySignature,
                    initialTimeSignature = initialTimeSignature,
                    initialTempo = initialTempo,
                    pastedLocations = pastedLocs,
                    pastedStaves = targetStaffSet,
                    nextCursor = primaryNextCursor,
                )
            }

            is ScoreClipboardContent.DynamicsOnly,
            is ScoreClipboardContent.MultiStaffDynamicsOnly -> {
                val entries = when (content) {
                    is ScoreClipboardContent.DynamicsOnly ->
                        if (content.markings.isEmpty()) return null
                        else listOf(ScoreClipboardStaffDynamics(0, content.markings))
                    is ScoreClipboardContent.MultiStaffDynamicsOnly ->
                        if (content.staves.isEmpty() || content.staves.all { it.markings.isEmpty() }) return null
                        else content.staves.filter { it.markings.isNotEmpty() }
                }
                val anchorStaff = topStaff(selectedDynamics.map { it.staff })
                    ?: topStaff(selectedLocations.map { it.staff })
                    ?: cursorPosition?.staff?.takeIf { it in staffOrder }
                    ?: topStaff(selectedMeasureStaves)
                    ?: activeStaff.takeIf { it in staffOrder }
                    ?: allStaves.first()
                val anchorStaffIdx = staffOrder.getValue(anchorStaff)
                val mappedEntries = entries.mapNotNull { entry ->
                    val destStaff = allStaves.getOrNull(anchorStaffIdx + entry.staffOffset) ?: return@mapNotNull null
                    destStaff to entry.markings
                }
                if (mappedEntries.isEmpty()) return null

                val pastedDyns = linkedSetOf<ScoreDynamicLocation>()
                val targetStaffSet = linkedSetOf<ScoreStaffId>()
                var primaryNextCursor: ScoreCursorPosition? = null
                val sharedCursor = cursorPosition?.takeIf { it.staff in staffOrder }

                for ((destStaff, markings) in mappedEntries) {
                    val res = pasteDynamicsOnly(
                        measures = measuresByStaff.getValue(destStaff),
                        markings = markings,
                        cursorPosition = sharedCursor,
                        selectedLocations = selectedLocations.filterTo(linkedSetOf()) { it.staff == destStaff },
                        selectedMeasures = selectedMeasures,
                        initialKeySignature = initialKeySignature,
                        initialTimeSignature = initialTimeSignature,
                        initialClef = clefsByStaff.getValue(destStaff),
                    ) ?: continue
                    measuresByStaff[destStaff] = res.measures
                    res.pastedDynamics.forEach { pastedDyns.add(it.copy(staff = destStaff)) }
                    targetStaffSet.add(destStaff)
                    if (primaryNextCursor == null || destStaff == anchorStaff) {
                        primaryNextCursor = res.nextCursor.copy(staff = destStaff)
                    }
                }
                if (targetStaffSet.isEmpty()) return null
                val updatedInstruments = rebuildInstruments(
                    modifiedStaves = targetStaffSet,
                    padAll = true,
                )
                return ScoreMultiStaffPasteResult(
                    instruments = updatedInstruments,
                    initialKeySignature = initialKeySignature,
                    initialTimeSignature = initialTimeSignature,
                    initialTempo = initialTempo,
                    pastedLocations = emptySet(),
                    pastedStaves = targetStaffSet,
                    pastedDynamics = pastedDyns,
                    nextCursor = primaryNextCursor,
                )
            }

            is ScoreClipboardContent.TechniquesOnly,
            is ScoreClipboardContent.MultiStaffTechniquesOnly -> {
                val entries = when (content) {
                    is ScoreClipboardContent.TechniquesOnly ->
                        if (content.markings.isEmpty()) return null
                        else listOf(ScoreClipboardStaffTechniques(0, content.markings))
                    is ScoreClipboardContent.MultiStaffTechniquesOnly ->
                        if (content.staves.isEmpty() || content.staves.all { it.markings.isEmpty() }) return null
                        else content.staves.filter { it.markings.isNotEmpty() }
                }
                val anchorStaff = topStaff(selectedTechniques.map { it.staff })
                    ?: topStaff(selectedLocations.map { it.staff })
                    ?: cursorPosition?.staff?.takeIf { it in staffOrder }
                    ?: topStaff(selectedMeasureStaves)
                    ?: activeStaff.takeIf { it in staffOrder }
                    ?: allStaves.first()
                val anchorStaffIdx = staffOrder.getValue(anchorStaff)
                val mappedEntries = entries.mapNotNull { entry ->
                    val destStaff = allStaves.getOrNull(anchorStaffIdx + entry.staffOffset) ?: return@mapNotNull null
                    destStaff to entry.markings
                }
                if (mappedEntries.isEmpty()) return null

                val pastedTechs = linkedSetOf<ScoreTechniqueLocation>()
                val targetStaffSet = linkedSetOf<ScoreStaffId>()
                var primaryNextCursor: ScoreCursorPosition? = null
                val sharedCursor = cursorPosition?.takeIf { it.staff in staffOrder }

                for ((destStaff, markings) in mappedEntries) {
                    val res = pasteTechniquesOnly(
                        measures = measuresByStaff.getValue(destStaff),
                        markings = markings,
                        cursorPosition = sharedCursor,
                        selectedLocations = selectedLocations.filterTo(linkedSetOf()) { it.staff == destStaff },
                        selectedMeasures = selectedMeasures,
                        initialKeySignature = initialKeySignature,
                        initialTimeSignature = initialTimeSignature,
                        initialClef = clefsByStaff.getValue(destStaff),
                    ) ?: continue
                    measuresByStaff[destStaff] = res.measures
                    res.pastedTechniques.forEach { pastedTechs.add(it.copy(staff = destStaff)) }
                    targetStaffSet.add(destStaff)
                    if (primaryNextCursor == null || destStaff == anchorStaff) {
                        primaryNextCursor = res.nextCursor.copy(staff = destStaff)
                    }
                }
                if (targetStaffSet.isEmpty()) return null
                val updatedInstruments = rebuildInstruments(
                    modifiedStaves = targetStaffSet,
                    padAll = true,
                )
                return ScoreMultiStaffPasteResult(
                    instruments = updatedInstruments,
                    initialKeySignature = initialKeySignature,
                    initialTimeSignature = initialTimeSignature,
                    initialTempo = initialTempo,
                    pastedLocations = emptySet(),
                    pastedStaves = targetStaffSet,
                    pastedTechniques = pastedTechs,
                    nextCursor = primaryNextCursor,
                )
            }

            is ScoreClipboardContent.ClefOnly -> return null
        }
    }

    private fun pasteTechniquesOnly(
        measures: List<ScoreMeasure>,
        markings: List<ScoreClipboardTechnique>,
        cursorPosition: ScoreCursorPosition?,
        selectedLocations: Set<ScoreItemLocation>,
        selectedMeasures: Set<Int>,
        initialKeySignature: KeySignature,
        initialTimeSignature: TimeSignature,
        initialClef: Clef,
    ): ScorePasteResult? {
        if (markings.isEmpty()) return null
        var current = renumber(measures)
        val (baseM, baseI) = when {
            cursorPosition != null -> {
                val m = cursorPosition.measureIdx.coerceIn(0, current.lastIndex)
                val i = cursorPosition.itemIdx.coerceIn(0, current[m].items.size)
                m to i
            }
            selectedLocations.isNotEmpty() -> {
                val first = selectedLocations.minWith(compareBy<ScoreItemLocation> { it.measureIdx }.thenBy { it.itemIdx })
                first.measureIdx.coerceIn(0, current.lastIndex) to first.itemIdx.coerceIn(0, current[first.measureIdx.coerceIn(0, current.lastIndex)].items.size)
            }
            selectedMeasures.isNotEmpty() -> {
                selectedMeasures.min().coerceIn(0, current.lastIndex) to 0
            }
            else -> 0 to 0
        }
        val pastedTechs = linkedSetOf<ScoreTechniqueLocation>()
        var lastLoc = ScoreTechniqueLocation(baseM, baseI)
        for (entry in markings) {
            val targetM = baseM + entry.relativeMeasureOffset
            while (targetM >= current.size) {
                current = appendEmptyMeasure(current)
            }
            val rawTargetI = if (entry.relativeMeasureOffset == 0) baseI + entry.relativeOrAbsoluteItemIdx else entry.relativeOrAbsoluteItemIdx
            val (next, placedLoc) = setTechnique(
                current,
                ScoreTechniqueLocation(targetM, rawTargetI),
                entry.marking,
            )
            current = next
            if (placedLoc != null) {
                pastedTechs.add(placedLoc)
                lastLoc = placedLoc
            }
        }
        return ScorePasteResult(
            measures = current,
            pastedLocations = emptySet(),
            nextCursor = ScoreCursorPosition(lastLoc.measureIdx, lastLoc.itemIdx),
            initialClef = initialClef,
            initialKeySignature = initialKeySignature,
            initialTimeSignature = initialTimeSignature,
            pastedTechniques = pastedTechs,
        )
    }

    private fun pasteDynamicsOnly(
        measures: List<ScoreMeasure>,
        markings: List<ScoreClipboardDynamic>,
        cursorPosition: ScoreCursorPosition?,
        selectedLocations: Set<ScoreItemLocation>,
        selectedMeasures: Set<Int>,
        initialKeySignature: KeySignature,
        initialTimeSignature: TimeSignature,
        initialClef: Clef,
    ): ScorePasteResult? {
        if (markings.isEmpty()) return null
        var current = renumber(measures)
        val (baseM, baseI) = when {
            cursorPosition != null -> {
                val m = cursorPosition.measureIdx.coerceIn(0, current.lastIndex)
                val i = cursorPosition.itemIdx.coerceIn(0, current[m].items.size)
                m to i
            }
            selectedLocations.isNotEmpty() -> {
                val first = selectedLocations.minWith(compareBy<ScoreItemLocation> { it.measureIdx }.thenBy { it.itemIdx })
                first.measureIdx.coerceIn(0, current.lastIndex) to first.itemIdx.coerceIn(0, current[first.measureIdx.coerceIn(0, current.lastIndex)].items.size)
            }
            selectedMeasures.isNotEmpty() -> {
                selectedMeasures.min().coerceIn(0, current.lastIndex) to 0
            }
            else -> 0 to 0
        }
        val pastedDyns = linkedSetOf<ScoreDynamicLocation>()
        var lastLoc = ScoreDynamicLocation(baseM, baseI)
        for (entry in markings) {
            val targetM = baseM + entry.relativeMeasureOffset
            while (targetM >= current.size) {
                current = appendEmptyMeasure(current)
            }
            val rawTargetI = if (entry.relativeMeasureOffset == 0) baseI + entry.relativeOrAbsoluteItemIdx else entry.relativeOrAbsoluteItemIdx
            val (next, placedLoc) = setDynamic(
                current,
                ScoreDynamicLocation(targetM, rawTargetI),
                entry.marking,
            )
            current = next
            if (placedLoc != null) {
                pastedDyns.add(placedLoc)
                lastLoc = placedLoc
            }
        }
        return ScorePasteResult(
            measures = current,
            pastedLocations = emptySet(),
            nextCursor = ScoreCursorPosition(lastLoc.measureIdx, lastLoc.itemIdx),
            initialClef = initialClef,
            initialKeySignature = initialKeySignature,
            initialTimeSignature = initialTimeSignature,
            pastedDynamics = pastedDyns,
        )
    }

    private fun pasteMeasureRange(
        measures: List<ScoreMeasure>,
        copiedMeasures: List<ScoreClipboardMeasure>,
        initialClef: Clef,
        initialKeySignature: KeySignature,
        initialTimeSignature: TimeSignature,
        selectedLocations: Set<ScoreItemLocation>,
        cursorPosition: ScoreCursorPosition?,
        selectedMeasures: Set<Int>,
        appendMeasureOnFull: Boolean,
    ): ScorePasteResult? {
        if (copiedMeasures.isEmpty()) return null
        var current = renumber(measures)
        var afterClef = initialClef
        var afterKey = initialKeySignature
        var afterTime = initialTimeSignature

        val replaceSelectedMeasures = selectedMeasures.isNotEmpty()
        var origFollowKey: KeySignature? = null
        var origFollowTime: TimeSignature? = null
        var origFollowClef: Clef? = null
        var origFollowTempo: ScoreTempoMarking? = null
        var hasOrigFollow = false
        var replaceStartMIdx = 0
        if (replaceSelectedMeasures) {
            val selMin = selectedMeasures.min().coerceIn(0, current.lastIndex)
            val selMax = selectedMeasures.max().coerceIn(selMin, current.lastIndex)
            val selectedCount = selMax - selMin + 1
            replaceStartMIdx = selMin
            val origFollowIdx = selMin + minOf(copiedMeasures.size, selectedCount)
            if (origFollowIdx < current.size) {
                hasOrigFollow = true
                origFollowKey = effectiveKeyAtMeasure(current, initialKeySignature, origFollowIdx)
                origFollowTime = effectiveTimeAtMeasure(current, initialTimeSignature, origFollowIdx)
                origFollowClef = effectiveClefAt(current, initialClef, origFollowIdx, itemIdx = 0)
                origFollowTempo = current[origFollowIdx].tempo
            }
            val mutable = current.toMutableList()
            for (idx in selMin..selMax) {
                val m = mutable[idx]
                mutable[idx] = m.copy(
                    items = emptyList(),
                    clefChanges = emptyMap(),
                    dynamics = emptyMap(),
                    techniques = emptyMap(),
                    beamOverrides = emptyMap(),
                )
            }
            val extraBars = (copiedMeasures.size - selectedCount).coerceAtLeast(0)
            if (extraBars > 0) {
                val insertAt = (selMax + 1).coerceAtMost(mutable.size)
                repeat(extraBars) {
                    mutable.add(insertAt, ScoreMeasure(insertAt + 1, emptyList()))
                }
            }
            current = renumber(mutable)
        }
        val firstSelectedSlot = if (cursorPosition == null && !replaceSelectedMeasures) {
            val (afterDelete, slot) = consumeSelectedItemsForPaste(current, selectedLocations)
            current = afterDelete
            slot
        } else {
            null
        }
        val (startMIdx, startIIdx) = when {
            replaceSelectedMeasures -> {
                replaceStartMIdx to 0
            }
            cursorPosition != null -> {
                if (current.isEmpty()) {
                    0 to 0
                } else {
                    val m = cursorPosition.measureIdx.coerceIn(0, current.lastIndex)
                    val i = cursorPosition.itemIdx.coerceIn(0, current[m].items.size)
                    // When the cursor sits after the last item of a non-empty bar (or past the final
                    // barline), start the pasted measure range on the following measure so copied bar 1
                    // retains its key/time/clef headers and new trailing bars are appended automatically.
                    if (i > 0 && i == current[m].items.size) (m + 1) to 0 else m to i
                }
            }
            firstSelectedSlot != null -> {
                if (current.isEmpty()) {
                    0 to 0
                } else {
                    val m = firstSelectedSlot.measureIdx.coerceIn(0, current.lastIndex)
                    m to firstSelectedSlot.itemIdx.coerceIn(0, current[m].items.size)
                }
            }
            selectedLocations.isNotEmpty() -> {
                if (current.isEmpty()) {
                    0 to 0
                } else {
                    val lastM = maxOf(
                        selectedLocations.maxOf { it.measureIdx },
                        selectedMeasures.maxOrNull() ?: -1,
                    ).coerceIn(0, current.lastIndex)
                    (lastM + 1) to 0
                }
            }
            else -> {
                val lastNonEmpty = current.indexOfLast {
                    it.items.isNotEmpty() ||
                        it.keySignature != null ||
                        it.timeSignature != null ||
                        it.clefChanges.isNotEmpty() ||
                        it.dynamics.isNotEmpty() ||
                        it.techniques.isNotEmpty()
                }
                if (lastNonEmpty >= 0) (lastNonEmpty + 1) to 0 else 0 to 0
            }
        }

        val pastedLocs = linkedSetOf<ScoreItemLocation>()
        val pastedMeasureSet = linkedSetOf<Int>()
        val usedGroupIds = collectTupletGroupIds(current)
        val remappedGroupIds = mutableMapOf<String, String>()

        for ((offset, cm) in copiedMeasures.withIndex()) {
            val targetMIdx = startMIdx + offset
            while (targetMIdx >= current.size) {
                current = appendEmptyMeasure(current)
            }
            val insertIIdx = if (offset == 0) startIIdx else 0
            val dest = current[targetMIdx]
            val remappedCopiedItems = cm.measure.items.map { remapItemTuplet(it, usedGroupIds, remappedGroupIds) }
            val insertedCount = remappedCopiedItems.size
            val beforeItems = dest.items.take(insertIIdx)
            val afterItems = dest.items.drop(insertIIdx)
            val mergedItems = beforeItems + remappedCopiedItems + afterItems
            for (i in 0 until insertedCount) {
                pastedLocs.add(ScoreItemLocation(targetMIdx, insertIIdx + i))
            }

            val mergedClefs = mutableMapOf<Int, Clef>()
            for ((k, clef) in dest.clefChanges) {
                when {
                    k < insertIIdx -> mergedClefs[k] = clef
                    k > 0 || insertIIdx > 0 -> mergedClefs[k + insertedCount] = clef
                }
            }
            for ((k, clef) in cm.measure.clefChanges) {
                if (k > 0) {
                    mergedClefs[insertIIdx + k] = clef
                }
            }

            val mergedDynamics = mutableMapOf<Int, ScoreDynamicMarking>()
            for ((k, dyn) in dest.dynamics) {
                if (k < insertIIdx) {
                    mergedDynamics[k] = dyn
                } else {
                    mergedDynamics[k + insertedCount] = dyn
                }
            }
            for ((k, dyn) in cm.measure.dynamics) {
                mergedDynamics[insertIIdx + k] = dyn
            }

            val mergedTechniques = mutableMapOf<Int, ScoreTechniqueMarking>()
            for ((k, tech) in dest.techniques) {
                if (k < insertIIdx) {
                    mergedTechniques[k] = tech
                } else {
                    mergedTechniques[k + insertedCount] = tech
                }
            }
            for ((k, tech) in cm.measure.techniques) {
                mergedTechniques[insertIIdx + k] = tech
            }

            val mergedBeams = mutableMapOf<Int, Boolean>()
            for ((k, beamed) in dest.beamOverrides) {
                when {
                    k < insertIIdx - 1 || (insertedCount == 0 && k < insertIIdx) -> mergedBeams[k] = beamed
                    k >= insertIIdx -> mergedBeams[k + insertedCount] = beamed
                }
            }
            for ((k, beamed) in cm.measure.beamOverrides) {
                if (k in 0 until insertedCount - 1) {
                    mergedBeams[insertIIdx + k] = beamed
                }
            }

            val mergedKey: KeySignature?
            val mergedTime: TimeSignature?
            if (insertIIdx == 0) {
                if (targetMIdx == 0) {
                    afterKey = cm.openingKey
                    afterTime = cm.openingTime
                    afterClef = cm.openingClef
                    mergedKey = null
                    mergedTime = null
                    mergedClefs.remove(0)
                } else {
                    val prevKey = effectiveKeyAtMeasure(current, afterKey, targetMIdx - 1)
                    val prevTime = effectiveTimeAtMeasure(current, afterTime, targetMIdx - 1)
                    val prevClef = effectiveClefAt(current, afterClef, targetMIdx - 1, Int.MAX_VALUE)
                    mergedKey = cm.openingKey.takeIf { it != prevKey }
                    mergedTime = cm.openingTime.takeIf { it != prevTime }
                    if (cm.openingClef != prevClef) {
                        mergedClefs[0] = cm.openingClef
                    } else {
                        mergedClefs.remove(0)
                    }
                }
            } else {
                mergedKey = dest.keySignature
                mergedTime = dest.timeSignature
                val prevClef = effectiveClefAt(current, afterClef, targetMIdx, insertIIdx - 1)
                if (cm.openingClef != prevClef) {
                    mergedClefs[insertIIdx] = cm.openingClef
                }
            }

            current = current.toMutableList().apply {
                set(
                    targetMIdx,
                    dest.copy(
                        items = mergedItems,
                        keySignature = mergedKey,
                        timeSignature = mergedTime,
                        clefChanges = mergedClefs,
                        dynamics = mergedDynamics,
                        techniques = mergedTechniques,
                        beamOverrides = mergedBeams,
                    )
                )
            }
            pastedMeasureSet.add(targetMIdx)
        }

        if (replaceSelectedMeasures) {
            val mutable = current.toMutableList()
            val destFollowIdx = startMIdx + copiedMeasures.size
            if (hasOrigFollow && destFollowIdx in mutable.indices) {
                val followMeasure = mutable[destFollowIdx]
                val prevKey = effectiveKeyAtMeasure(mutable, afterKey, destFollowIdx - 1)
                val prevTime = effectiveTimeAtMeasure(mutable, afterTime, destFollowIdx - 1)
                val prevClef = effectiveClefAt(mutable, afterClef, destFollowIdx - 1, Int.MAX_VALUE)
                val restoredKey = origFollowKey?.takeIf { it != prevKey }
                val restoredTime = origFollowTime?.takeIf { it != prevTime }
                val nextClefs = followMeasure.clefChanges.toMutableMap()
                val followClef = origFollowClef
                if (followClef != null && followClef != prevClef) {
                    nextClefs[0] = followClef
                } else if (followClef == prevClef) {
                    nextClefs.remove(0)
                }
                val restoredTempo = followMeasure.tempo ?: origFollowTempo
                mutable[destFollowIdx] = followMeasure.copy(
                    keySignature = restoredKey,
                    timeSignature = restoredTime,
                    clefChanges = nextClefs,
                    tempo = restoredTempo,
                )
            }
            if (startMIdx > 0) pruneOutgoingTieAtMeasureEnd(mutable, startMIdx - 1)
            pruneOutgoingTieAtMeasureEnd(mutable, startMIdx + copiedMeasures.size - 1)
            current = mutable
        }

        current = renumber(current)
        val lastM = startMIdx + copiedMeasures.lastIndex
        val lastCopiedCount = copiedMeasures.last().measure.items.size
        val nextCursor = if (lastCopiedCount == 0) {
            ScoreCursorPosition(lastM, 0)
        } else {
            val lastItemIdx = if (copiedMeasures.size == 1) startIIdx + lastCopiedCount - 1 else lastCopiedCount - 1
            val finalMeasure = current[lastM]
            val finalCap = effectiveTimeAtMeasure(current, afterTime, lastM).measureCapacityTicks
            val atEndOfMeasure = lastItemIdx == finalMeasure.items.lastIndex
            if (atEndOfMeasure && finalMeasure.items.sumOf { it.totalTicks } >= finalCap) {
                val nextM = lastM + 1
                if (nextM < current.size) {
                    ScoreCursorPosition(nextM, 0)
                } else if (appendMeasureOnFull) {
                    current = appendEmptyMeasure(current)
                    ScoreCursorPosition(nextM, 0)
                } else {
                    ScoreCursorPosition(lastM, finalMeasure.items.size)
                }
            } else {
                ScoreCursorPosition(lastM, lastItemIdx + 1)
            }
        }

        return ScorePasteResult(
            measures = current,
            pastedLocations = pastedLocs,
            nextCursor = nextCursor,
            initialClef = afterClef,
            initialKeySignature = afterKey,
            initialTimeSignature = afterTime,
            pastedMeasures = pastedMeasureSet,
        )
    }

    /**
     * Resolves the target [ScoreClefLocation] from editor selection/cursor state.
     * Priority: explicit selected clef change, first selected item, active insertion cursor
     * (so a mid-measure cursor is not shadowed by single-measure click highlight), selected
     * measure beat 1, or the opening `(0, 0)` clef.
     */
    fun resolveTargetClefLocation(
        selectedClefChange: ScoreClefLocation?,
        selectedLocations: Set<ScoreItemLocation>,
        cursorPosition: ScoreCursorPosition?,
        selectedMeasures: Set<Int>,
    ): ScoreClefLocation {
        selectedClefChange?.let { return it }
        if (selectedLocations.isNotEmpty()) {
            val first = selectedLocations
                .map { it.slotLocation() }
                .minWith(compareBy<ScoreItemLocation> { it.measureIdx }.thenBy { it.itemIdx })
            return ScoreClefLocation(first.measureIdx, first.itemIdx)
        }
        cursorPosition?.let { return ScoreClefLocation(it.measureIdx, it.itemIdx) }
        if (selectedMeasures.isNotEmpty()) {
            return ScoreClefLocation(selectedMeasures.min(), 0)
        }
        return ScoreClefLocation(0, 0)
    }

    /**
     * Computes ordered `(staffStep, accidental)` glyphs for a mid-score key change from
     * [prevKey] to [newKey] in [clef], including cancellation naturals where appropriate.
     */
    fun midMeasureKeyGlyphs(
        prevKey: KeySignature,
        newKey: KeySignature,
        clef: Clef = Clef.TREBLE,
    ): List<Pair<Int, Accidental>> {
        if (newKey == prevKey) return emptyList()
        val prevSteps = prevKey.staffSteps(clef)
        val newSteps = newKey.staffSteps(clef)
        if (newKey.fifths == 0) {
            return prevSteps.map { it to Accidental.NATURAL }
        }
        val newAcc = if (newKey.fifths > 0) Accidental.SHARP else Accidental.FLAT
        if (prevKey.fifths == 0) {
            return newSteps.map { it to newAcc }
        }
        val sameSide = (prevKey.fifths > 0) == (newKey.fifths > 0)
        return if (sameSide) {
            val prevCount = kotlin.math.abs(prevKey.fifths)
            val newCount = kotlin.math.abs(newKey.fifths)
            if (newCount >= prevCount) {
                newSteps.map { it to newAcc }
            } else {
                newSteps.map { it to newAcc } + prevSteps.drop(newCount).map { it to Accidental.NATURAL }
            }
        } else {
            prevSteps.map { it to Accidental.NATURAL } + newSteps.map { it to newAcc }
        }
    }

    /** Returns `true` iff [item] is a non-rest note or chord with at least one flag (8th or faster). */
    fun isBeamableItem(item: ScoreItem): Boolean =
        item !is ScoreItem.Rest && item.duration.flagCount >= 1

    /**
     * Returns whether adjacent items [idx] and `idx + 1` in [measure] should automatically be
     * beamed together according to standard meter beat-grouping conventions and mid-measure clef changes.
     */
    fun autoBeamedAfter(
        measure: ScoreMeasure,
        openingClef: Clef,
        timeSignature: TimeSignature,
        idx: Int,
    ): Boolean {
        if (idx < 0 || idx >= measure.items.lastIndex) return false
        val left = measure.items[idx]
        val right = measure.items[idx + 1]
        if (!isBeamableItem(left) || !isBeamableItem(right)) return false

        // Break auto-beam if a clef change separates these two items
        var clefBeforeRight = openingClef
        for (i in 0..idx) {
            measure.clefChanges[i]?.let { clefBeforeRight = it }
        }
        val clefAtRight = measure.clefChanges[idx + 1]
        if (clefAtRight != null && clefAtRight != clefBeforeRight) return false

        if (left.tuplet != null || right.tuplet != null) {
            return left.tuplet?.groupId == right.tuplet?.groupId
        }

        var boundaryTick = RationalTicks.ZERO
        for (k in 0..idx) {
            boundaryTick += measure.items[k].exactTicks()
        }
        return when {
            // Compound meters (6/8, 9/8, 12/8, etc.): group per dotted beat (3 subdivisions)
            timeSignature.isCompound -> {
                val unitTicks = ((PianoRollTiming.TPB * 4) / timeSignature.denominator).coerceAtLeast(1)
                val compoundBeatTicks = unitTicks * 3
                !boundaryTick.isWholeMultipleOf(compoundBeatTicks)
            }
            // 2/8 and 3/8 beam all flagged eighths/subdivisions across the full bar
            timeSignature.denominator == 8 && timeSignature.numerator in 2..3 -> {
                !boundaryTick.isWholeMultipleOf(timeSignature.measureCapacityTicks.coerceAtLeast(1))
            }
            // 4/4 (Common time) and 2/2 (Cut time): never beam across half-bar, and beam
            // four pure eighth notes across a half-bar while splitting 16ths/dotted on each quarter beat
            (timeSignature.numerator == 4 && timeSignature.denominator == 4) ||
                (timeSignature.numerator == 2 && timeSignature.denominator == 2) -> {
                val beatTicks = PianoRollTiming.TPB
                val halfBarTicks = beatTicks * 2
                if (boundaryTick.isWholeMultipleOf(halfBarTicks)) {
                    false
                } else if (!boundaryTick.isWholeMultipleOf(beatTicks)) {
                    true
                } else {
                    val halfSpan = (boundaryTick.num / (boundaryTick.den * halfBarTicks.toLong()))
                    val halfStart = RationalTicks.of((halfSpan * halfBarTicks).toInt())
                    val halfEnd = halfStart + RationalTicks.of(halfBarTicks)
                    var t = RationalTicks.ZERO
                    for (item in measure.items) {
                        val nextT = t + item.exactTicks()
                        if (nextT > halfStart && t < halfEnd && isBeamableItem(item)) {
                            if (item.tuplet != null || item.duration != NoteDuration.EIGHTH || item.isDotted) {
                                return false
                            }
                        }
                        t = nextT
                    }
                    true
                }
            }
            else -> {
                val beatTicks = when {
                    timeSignature.denominator == 2 -> PianoRollTiming.TPB * 2
                    timeSignature.denominator >= 8 -> PianoRollTiming.TPB
                    else -> (PianoRollTiming.TPB * 4) / timeSignature.denominator
                }.coerceAtLeast(1)
                !boundaryTick.isWholeMultipleOf(beatTicks)
            }
        }
    }

    /** Computes the boolean link status `(i -> i + 1)` across a measure's items. */
    fun effectiveBeamLinks(
        measure: ScoreMeasure,
        openingClef: Clef,
        timeSignature: TimeSignature,
    ): BooleanArray {
        val linkCount = (measure.items.size - 1).coerceAtLeast(0)
        val links = BooleanArray(linkCount)
        for (i in 0 until linkCount) {
            if (!isBeamableItem(measure.items[i]) || !isBeamableItem(measure.items[i + 1])) {
                links[i] = false
            } else {
                val auto = autoBeamedAfter(measure, openingClef, timeSignature, i)
                links[i] = measure.beamOverrides[i] ?: auto
            }
        }
        return links
    }

    /** Computes every contiguous [ScoreBeamGroup] (`size >= 2`) within [measure]. */
    fun computeBeamGroups(
        measure: ScoreMeasure,
        measureIdx: Int,
        openingClef: Clef,
        timeSignature: TimeSignature,
    ): List<ScoreBeamGroup> {
        if (measure.items.size < 2) return emptyList()
        val links = effectiveBeamLinks(measure, openingClef, timeSignature)
        val clefsPerItem = Array(measure.items.size) { openingClef }
        var runningClef = openingClef
        for (i in measure.items.indices) {
            measure.clefChanges[i]?.let { runningClef = it }
            clefsPerItem[i] = runningClef
        }

        val groups = mutableListOf<ScoreBeamGroup>()
        var i = 0
        while (i < links.size) {
            if (!links[i]) {
                i++
                continue
            }
            val start = i
            while (i < links.size && links[i]) {
                i++
            }
            val end = i
            val indices = (start..end).toList()
            var minStep = Int.MAX_VALUE
            var maxStep = Int.MIN_VALUE
            var sumOffset = 0
            for (itemIdx in indices) {
                val clef = clefsPerItem[itemIdx]
                for (pitch in measure.items[itemIdx].soundingPitches()) {
                    val step = clef.staffStepFromBottom(pitch)
                    if (step < minStep) minStep = step
                    if (step > maxStep) maxStep = step
                    sumOffset += step - 4
                }
            }
            val stemDown = if (minStep <= maxStep) {
                val upDist = 4 - minStep
                val downDist = maxStep - 4
                when {
                    downDist > upDist -> true
                    upDist > downDist -> false
                    else -> sumOffset >= 0
                }
            } else {
                false
            }
            groups.add(
                ScoreBeamGroup(
                    measureIdx = measureIdx,
                    itemIndices = indices,
                    stemDown = stemDown,
                )
            )
        }
        return groups
    }

    /**
     * Toggles beaming at [itemIdx] in [measure] per beaming-mode rules:
     * - If [itemIdx] is beamed with the following note, un-beams `itemIdx -> itemIdx + 1` (ignoring preceding beams).
     * - Otherwise, if `itemIdx + 1` is beamable, beams [itemIdx] with `itemIdx + 1`.
     * - If there is no beamable following note and [itemIdx] is beamed from the left, un-beams that trailing note.
     */
    fun toggleBeamClick(
        measure: ScoreMeasure,
        openingClef: Clef,
        timeSignature: TimeSignature,
        itemIdx: Int,
    ): ScoreMeasure {
        if (itemIdx !in measure.items.indices) return measure
        if (!isBeamableItem(measure.items[itemIdx])) return measure

        val links = effectiveBeamLinks(measure, openingClef, timeSignature)
        val hasLeftLink = itemIdx > 0 && links[itemIdx - 1]
        val hasRightLink = itemIdx < links.size && links[itemIdx]
        val canBeamForward = itemIdx < links.size && isBeamableItem(measure.items[itemIdx + 1])

        val desiredChanges = mutableMapOf<Int, Boolean>()
        when {
            hasRightLink -> desiredChanges[itemIdx] = false
            canBeamForward -> desiredChanges[itemIdx] = true
            hasLeftLink -> desiredChanges[itemIdx - 1] = false
            else -> return measure
        }

        val nextOverrides = measure.beamOverrides.toMutableMap()
        for ((linkIdx, desired) in desiredChanges) {
            val auto = autoBeamedAfter(measure, openingClef, timeSignature, linkIdx)
            if (desired == auto) {
                nextOverrides.remove(linkIdx)
            } else {
                nextOverrides[linkIdx] = desired
            }
        }
        return if (nextOverrides == measure.beamOverrides) {
            measure
        } else {
            measure.copy(beamOverrides = nextOverrides)
        }
    }

    /** Applies [toggleBeamClick] to [measures] at [slotLoc], returning an updated list if changed. */
    fun toggleBeamAt(
        measures: List<ScoreMeasure>,
        initialClef: Clef,
        initialTimeSignature: TimeSignature,
        slotLoc: ScoreItemLocation,
    ): List<ScoreMeasure> {
        val m = measures.getOrNull(slotLoc.measureIdx) ?: return measures
        val openingClef = effectiveClefAt(measures, initialClef, slotLoc.measureIdx, itemIdx = 0)
        val effectiveTime = effectiveTimeAtMeasure(measures, initialTimeSignature, slotLoc.measureIdx)
        val updated = toggleBeamClick(m, openingClef, effectiveTime, slotLoc.itemIdx)
        if (updated == m) return measures
        return measures.toMutableList().apply { set(slotLoc.measureIdx, updated) }
    }

    /**
     * Returns the immediately following slot location in the score (either the next item in the
     * same measure or the first item of the next measure when it has items), or `null` if none.
     */
    fun nextItemLocation(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        itemIdx: Int,
    ): ScoreItemLocation? {
        val measure = measures.getOrNull(measureIdx) ?: return null
        if (itemIdx < 0 || itemIdx >= measure.items.size) return null
        if (itemIdx + 1 < measure.items.size) {
            return ScoreItemLocation(measureIdx, itemIdx + 1)
        }
        val nextMeasure = measures.getOrNull(measureIdx + 1) ?: return null
        return if (nextMeasure.items.isNotEmpty()) ScoreItemLocation(measureIdx + 1, 0) else null
    }

    /**
     * Returns `true` when [midiPitch] on item ([measureIdx], [itemIdx]) has an outgoing tie flag
     * AND the immediately following item contains a note matching [midiPitch].
     */
    fun hasActiveTieForPitch(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        itemIdx: Int,
        midiPitch: Int,
    ): Boolean {
        val item = measures.getOrNull(measureIdx)?.items?.getOrNull(itemIdx) ?: return false
        if (midiPitch !in item.tiedMidiPitches()) return false
        val nextLoc = nextItemLocation(measures, measureIdx, itemIdx) ?: return false
        val nextItem = itemAt(measures, nextLoc) ?: return false
        return nextItem.soundingPitches().any { it.midiPitch == midiPitch }
    }

    /**
     * Toggles a tie from the note (or clicked chord notehead) at [slotLoc] to the immediately
     * following item in the score whenever a matching MIDI pitch exists on that next item.
     */
    fun toggleTieAt(
        measures: List<ScoreMeasure>,
        slotLoc: ScoreItemLocation,
    ): List<ScoreMeasure> {
        val slot = slotLoc.slotLocation()
        val item = itemAt(measures, slot) ?: return measures
        val nextItem = nextItemLocation(measures, slot.measureIdx, slot.itemIdx)?.let { itemAt(measures, it) }
        val nextMidis = nextItem?.soundingPitches()?.map { it.midiPitch }?.toSet() ?: emptySet()
        return when (item) {
            is ScoreItem.Note -> when {
                item.isTiedToNext -> replaceItem(measures, slot, item.copy(isTiedToNext = false))
                item.pitch.midiPitch in nextMidis -> replaceItem(measures, slot, item.copy(isTiedToNext = true))
                else -> measures
            }
            is ScoreItem.Chord -> {
                val noteIdx = slotLoc.chordNoteIdx
                val nextTies = if (noteIdx != null && noteIdx in item.pitches.indices) {
                    val targetMidi = item.pitches[noteIdx].midiPitch
                    when {
                        targetMidi in item.tiedMidiPitches -> item.tiedMidiPitches - targetMidi
                        targetMidi in nextMidis -> item.tiedMidiPitches + targetMidi
                        else -> return measures
                    }
                } else {
                    val tieable = item.pitches.map { it.midiPitch }.filter { it in nextMidis }.toSet()
                    if (tieable.isEmpty()) {
                        if (item.tiedMidiPitches.isNotEmpty()) emptySet() else return measures
                    } else if (tieable.all { it in item.tiedMidiPitches }) {
                        item.tiedMidiPitches - tieable
                    } else {
                        item.tiedMidiPitches + tieable
                    }
                }
                if (nextTies == item.tiedMidiPitches) measures
                else replaceItem(measures, slot, item.copy(tiedMidiPitches = nextTies))
            }
            is ScoreItem.Rest -> measures
        }
    }

    /** Returns every distinct tuplet groupId currently present across [measures]. */
    fun collectTupletGroupIds(measures: List<ScoreMeasure>): MutableSet<String> {
        val ids = linkedSetOf<String>()
        for (m in measures) {
            for (item in m.items) {
                item.tuplet?.groupId?.let { ids.add(it) }
            }
        }
        return ids
    }

    /** Allocates a fresh unique tuplet group ID not present in [usedIds] and registers it. */
    fun nextTupletGroupId(usedIds: MutableSet<String>, prefix: String = "t"): String {
        var idx = usedIds.size + 1
        while (true) {
            val candidate = "$prefix$idx"
            if (usedIds.add(candidate)) return candidate
            idx++
        }
    }

    /** Remaps a copied/pasted item's tuplet groupId to a fresh ID per paste batch so pasted tuplets stay distinct. */
    fun remapItemTuplet(
        item: ScoreItem,
        usedIds: MutableSet<String>,
        remap: MutableMap<String, String>,
    ): ScoreItem {
        val t = item.tuplet ?: return item
        val freshId = remap.getOrPut(t.groupId) { nextTupletGroupId(usedIds) }
        return withTuplet(item, t.copy(groupId = freshId))
    }

    /** Computes contiguous [ScoreTupletGroup]s within [measure] together with label text and bracket visibility. */
    fun computeTupletGroups(
        measure: ScoreMeasure,
        measureIdx: Int,
        openingClef: Clef,
        timeSignature: TimeSignature,
    ): List<ScoreTupletGroup> {
        if (measure.items.isEmpty()) return emptyList()
        val links = effectiveBeamLinks(measure, openingClef, timeSignature)
        val measureTicks = measureExactTicks(measure)
        val capacity = RationalTicks.of(timeSignature.measureCapacityTicks)
        val closedByNonDyadicBar = timeSignature.isNonDyadic && measureTicks >= capacity
        val groups = mutableListOf<ScoreTupletGroup>()
        var i = 0
        while (i < measure.items.size) {
            val t = measure.items[i].tuplet
            if (t == null) {
                i++
                continue
            }
            val start = i
            while (i + 1 < measure.items.size && measure.items[i + 1].tuplet?.groupId == t.groupId) {
                i++
            }
            val end = i
            val indices = (start..end).toList()
            val unscaledSum = indices.sumOf { measure.items[it].totalTicks }
            val normallyFull = if (t.baseTicks > 0) {
                unscaledSum >= t.actualCount * t.baseTicks
            } else {
                indices.size >= t.actualCount
            }
            val isFull = normallyFull || closedByNonDyadicBar
            val allNotes = indices.all { measure.items[it] !is ScoreItem.Rest }
            val singleUnbrokenBeam = indices.size >= 2 && (start until end).all { links[it] }
            val drawBracket = !isFull || !(allNotes && singleUnbrokenBeam)
            groups.add(
                ScoreTupletGroup(
                    measureIdx = measureIdx,
                    itemIndices = indices,
                    tuplet = t,
                    displayText = t.displayText(timeSignature),
                    drawBracket = drawBracket,
                    isFull = isFull,
                )
            )
            i++
        }
        return groups
    }

    /**
     * Applies [ratio] (`actualCount to normalCount`) across each contiguous run of selected
     * items per measure, or unwraps them when [ratio] is `null` or when all selected items
     * already share the same ratio.
     */
    fun applyTupletOnSelection(
        measures: List<ScoreMeasure>,
        selection: Set<ScoreItemLocation>,
        ratio: Pair<Int, Int>?,
    ): List<ScoreMeasure> {
        val slotsByMeasure = selection
            .map { it.slotLocation() }
            .filter { loc ->
                loc.measureIdx in measures.indices &&
                    loc.itemIdx in measures[loc.measureIdx].items.indices
            }
            .distinct()
            .groupBy { it.measureIdx }
        if (slotsByMeasure.isEmpty()) return measures

        val alreadyMatchesRatio = ratio != null && slotsByMeasure.all { (mIdx, locs) ->
            locs.all { loc ->
                val t = measures[mIdx].items[loc.itemIdx].tuplet
                t != null && t.actualCount == ratio.first && t.normalCount == ratio.second
            }
        }
        val effectiveRatio = if (alreadyMatchesRatio) null else ratio
        val usedIds = collectTupletGroupIds(measures)

        return renumber(
            measures.mapIndexed { mIdx, measure ->
                val locs = slotsByMeasure[mIdx] ?: return@mapIndexed measure
                val selectedSet = locs.map { it.itemIdx }.sorted()
                if (effectiveRatio == null) {
                    val updatedItems = measure.items.mapIndexed { iIdx, item ->
                        if (iIdx in selectedSet) withTuplet(item, null) else item
                    }
                    measure.copy(items = updatedItems)
                } else {
                    val updatedItems = measure.items.toMutableList()
                    var runStart = 0
                    while (runStart < selectedSet.size) {
                        var runEnd = runStart
                        while (runEnd + 1 < selectedSet.size && selectedSet[runEnd + 1] == selectedSet[runEnd] + 1) {
                            runEnd++
                        }
                        val runIndices = (runStart..runEnd).map { selectedSet[it] }
                        val firstTicks = updatedItems[runIndices.first()].totalTicks
                        val inferredBaseTicks = if (
                            runIndices.size < effectiveRatio.first &&
                            runIndices.all { updatedItems[it].totalTicks == firstTicks }
                        ) {
                            firstTicks
                        } else {
                            0
                        }
                        val groupId = nextTupletGroupId(usedIds)
                        val tuplet = ScoreTuplet(
                            groupId = groupId,
                            actualCount = effectiveRatio.first,
                            normalCount = effectiveRatio.second,
                            baseTicks = inferredBaseTicks,
                        )
                        for (k in runStart..runEnd) {
                            val idx = selectedSet[k]
                            updatedItems[idx] = withTuplet(updatedItems[idx], tuplet)
                        }
                        runStart = runEnd + 1
                    }
                    measure.copy(items = updatedItems)
                }
            }
        )
    }

    /**
     * Fills every measure in [measures] whose total rhythmic duration is strictly less than
     * its effective time-signature capacity by appending rests up to measure capacity.
     */
    fun fillMeasuresWithRests(
        measures: List<ScoreMeasure>,
        initialTimeSignature: TimeSignature,
    ): List<ScoreMeasure> {
        var changed = false
        val usedIds = collectTupletGroupIds(measures)
        val updated = measures.mapIndexed { mIdx, measure ->
            val effTime = effectiveTimeAtMeasure(measures, initialTimeSignature, mIdx)
            val filled = fillMeasureWithRests(measure, effTime, usedTupletIds = usedIds)
            if (filled !== measure && filled != measure) {
                changed = true
            }
            filled
        }
        return if (changed) renumber(updated) else measures
    }

    /**
     * Returns the scaled tick duration still reserved for any incomplete tuplet groups in [measure]
     * so auto-fill rests start at the beat boundary after those open tuplets complete.
     */
    private fun incompleteTupletMissingTicks(measure: ScoreMeasure): RationalTicks {
        val items = measure.items
        var reserved = RationalTicks.ZERO
        var i = 0
        while (i < items.size) {
            val t = items[i].tuplet
            if (t == null) {
                i++
                continue
            }
            val start = i
            while (i + 1 < items.size && items[i + 1].tuplet?.groupId == t.groupId) {
                i++
            }
            val end = i
            val missingUnscaled = if (t.baseTicks > 0) {
                val unscaledSum = (start..end).sumOf { items[it].totalTicks }
                t.actualCount * t.baseTicks - unscaledSum
            } else {
                val count = end - start + 1
                if (count < t.actualCount) (t.actualCount - count) * items[end].totalTicks else 0
            }
            if (missingUnscaled > 0) {
                reserved += RationalTicks.simplified(
                    missingUnscaled.toLong() * t.normalCount.toLong(),
                    t.actualCount.toLong(),
                )
            }
            i++
        }
        return reserved
    }

    /**
     * Resolves rests in [measure] and fills any remaining capacity up to [timeSignature]'s capacity:
     * 1. Merges contiguous runs of non-tuplet rests into the fewest beat-aligned rests (smaller rests first).
     * 2. Strips trailing non-tuplet rests at the end of the measure (deleting any past capacity) and
     *    re-emits beat-aligned rests for any remaining capacity.
     * 3. When [completeIncompleteTuplet] is true, completes an incomplete trailing tuplet with tuplet
     *    rests if it fits within remaining capacity; otherwise reserves the open tuplet's missing
     *    duration before appending trailing plain rests.
     * Overfull measures with no trailing rests are left unchanged.
     */
    fun fillMeasureWithRests(
        measure: ScoreMeasure,
        timeSignature: TimeSignature,
        completeIncompleteTuplet: Boolean = true,
        usedTupletIds: MutableSet<String> = collectTupletGroupIds(listOf(measure)),
    ): ScoreMeasure {
        val base = resolveExistingMeasureRests(measure, timeSignature)
        val capacity = RationalTicks.of(timeSignature.measureCapacityTicks)
        var used = measureExactTicks(base)
        if (used >= capacity) return base

        val appended = mutableListOf<ScoreItem.Rest>()
        if (completeIncompleteTuplet) {
            val lastTuplet = base.items.lastOrNull()?.tuplet
            if (lastTuplet != null) {
                val runStart = (base.items.lastIndex downTo 0)
                    .takeWhile { base.items[it].tuplet?.groupId == lastTuplet.groupId }
                    .last()
                val runItems = base.items.subList(runStart, base.items.size)
                val unscaledSum = runItems.sumOf { it.totalTicks }
                if (lastTuplet.baseTicks > 0) {
                    val targetUnscaled = lastTuplet.actualCount * lastTuplet.baseTicks
                    val missingUnscaled = targetUnscaled - unscaledSum
                    if (missingUnscaled > 0) {
                        val remainingCap = capacity - used
                        val maxUnscaledFitRational = remainingCap * RationalTicks(
                            lastTuplet.actualCount.toLong(),
                            lastTuplet.normalCount.toLong(),
                        )
                        val maxUnscaledFit = (maxUnscaledFitRational.num / maxUnscaledFitRational.den).toInt()
                        val fitsFull = missingUnscaled <= maxUnscaledFit
                        val allowPartialCompletion =
                            timeSignature.isNonDyadic && timeSignature.matchesNonDyadicTuplet(lastTuplet)
                        val fillUnscaled = minOf(missingUnscaled, maxUnscaledFit)
                        if (fillUnscaled > 0 && (fitsFull || allowPartialCompletion)) {
                            var unscaledPos = unscaledSum
                            var remUnscaled = fillUnscaled
                            while (remUnscaled > 0) {
                                val modBase = unscaledPos % lastTuplet.baseTicks
                                val stepMax = if (modBase != 0) {
                                    minOf(lastTuplet.baseTicks - modBase, remUnscaled)
                                } else {
                                    remUnscaled
                                }
                                val spec = if (modBase == 0 && stepMax >= lastTuplet.baseTicks) {
                                    durationForTicks(lastTuplet.baseTicks)
                                } else {
                                    pickAlignedRestSpec(unscaledPos, stepMax, compound = false, compoundBeatTicks = 0)
                                } ?: largestRestSpecAtMost(stepMax) ?: break
                                appended.add(ScoreItem.Rest(spec.duration, isDotted = spec.isDotted, tuplet = lastTuplet))
                                val addedScaled = RationalTicks.simplified(
                                    spec.ticks.toLong() * lastTuplet.normalCount.toLong(),
                                    lastTuplet.actualCount.toLong(),
                                )
                                unscaledPos += spec.ticks
                                remUnscaled -= spec.ticks
                                used += addedScaled
                            }
                        }
                    }
                } else if (runItems.size < lastTuplet.actualCount) {
                    val unitTicks = runItems.last().totalTicks
                    val unitSpec = durationForTicks(unitTicks) ?: largestRestSpecAtMost(unitTicks)
                    if (unitSpec != null) {
                        val unitScaled = RationalTicks.simplified(
                            unitSpec.ticks.toLong() * lastTuplet.normalCount.toLong(),
                            lastTuplet.actualCount.toLong(),
                        )
                        repeat(lastTuplet.actualCount - runItems.size) {
                            if (used + unitScaled <= capacity) {
                                appended.add(ScoreItem.Rest(unitSpec.duration, isDotted = unitSpec.isDotted, tuplet = lastTuplet))
                                used += unitScaled
                            }
                        }
                    }
                }
            }
        } else {
            val reserved = incompleteTupletMissingTicks(base)
            if (reserved > RationalTicks.ZERO) {
                used += reserved
                if (used >= capacity) return base
            }
        }

        val remaining = capacity - used
        if (remaining > RationalTicks.ZERO) {
            if (timeSignature.isNonDyadic) {
                val (tupletRests, leftover) = decomposeNonDyadicRestTicks(used, remaining, timeSignature, usedTupletIds)
                appended.addAll(tupletRests)
                if (leftover > RationalTicks.ZERO) {
                    val afterTupletUsed = capacity - leftover
                    appended.addAll(decomposeRestTicks(afterTupletUsed, leftover, timeSignature))
                }
            } else {
                appended.addAll(decomposeRestTicks(used, remaining, timeSignature))
            }
        }
        return if (appended.isEmpty()) base else base.copy(items = base.items + appended)
    }

    private fun decomposeNonDyadicRestTicks(
        startTickInMeasure: RationalTicks,
        remainingTicks: RationalTicks,
        timeSignature: TimeSignature,
        usedTupletIds: MutableSet<String>,
    ): Pair<List<ScoreItem.Rest>, RationalTicks> {
        val spec = timeSignature.nonDyadicTupletSpec ?: return emptyList<ScoreItem.Rest>() to remainingTicks
        val beatTicks = spec.beatDuration.ticks
        val groupMaxUnscaled = spec.actualCount * beatTicks
        val unscaledRemRational = remainingTicks * RationalTicks(spec.actualCount.toLong(), spec.normalCount.toLong())
        var remUnscaled = (unscaledRemRational.num / unscaledRemRational.den).toInt()
        if (remUnscaled < NoteDuration.THIRTY_SECOND.ticks) {
            return emptyList<ScoreItem.Rest>() to remainingTicks
        }

        val unscaledStartRational = startTickInMeasure * RationalTicks(spec.actualCount.toLong(), spec.normalCount.toLong())
        val alignedToMeasureGrid = unscaledStartRational.den == 1L
        var unscaledCursor = if (alignedToMeasureGrid) unscaledStartRational.num.toInt() else 0

        val result = mutableListOf<ScoreItem.Rest>()
        var currentTuplet: ScoreTuplet? = null
        var groupUsedUnscaled = 0
        var leftover = remainingTicks

        while (remUnscaled > 0) {
            if (currentTuplet == null ||
                groupUsedUnscaled >= groupMaxUnscaled ||
                (alignedToMeasureGrid && groupUsedUnscaled > 0 && unscaledCursor % groupMaxUnscaled == 0)
            ) {
                currentTuplet = ScoreTuplet(
                    groupId = nextTupletGroupId(usedTupletIds),
                    actualCount = spec.actualCount,
                    normalCount = spec.normalCount,
                    baseTicks = beatTicks,
                )
                groupUsedUnscaled = 0
            }
            val roomInGroup = groupMaxUnscaled - groupUsedUnscaled
            val modBeat = unscaledCursor % beatTicks
            val picked = if (modBeat != 0) {
                val stepMax = minOf(beatTicks - modBeat, roomInGroup, remUnscaled)
                pickAlignedRestSpec(unscaledCursor, stepMax, compound = false, compoundBeatTicks = 0)
                    ?: largestRestSpecAtMost(stepMax)
            } else {
                if (remUnscaled >= beatTicks && roomInGroup >= beatTicks) {
                    durationForTicks(beatTicks)
                } else {
                    val stepMax = minOf(roomInGroup, remUnscaled)
                    pickAlignedRestSpec(unscaledCursor, stepMax, compound = false, compoundBeatTicks = 0)
                        ?: largestRestSpecAtMost(stepMax)
                }
            } ?: break

            result.add(ScoreItem.Rest(picked.duration, isDotted = picked.isDotted, tuplet = currentTuplet))
            unscaledCursor += picked.ticks
            groupUsedUnscaled += picked.ticks
            remUnscaled -= picked.ticks
            leftover -= RationalTicks.simplified(
                picked.ticks.toLong() * spec.normalCount.toLong(),
                spec.actualCount.toLong(),
            )
        }
        return result to leftover
    }

    private fun resolveExistingMeasureRests(
        measure: ScoreMeasure,
        timeSignature: TimeSignature,
    ): ScoreMeasure {
        val items = measure.items
        if (items.isEmpty()) return measure
        val lastNonPlainRestIdx = items.indexOfLast { !(it is ScoreItem.Rest && it.tuplet == null) }
        val hasTrailingPlainRests = lastNonPlainRestIdx < items.lastIndex

        val newItems = ArrayList<ScoreItem>(items.size)
        val indexMap = IntArray(items.size) { -1 }
        var changed = hasTrailingPlainRests
        var runningTick = RationalTicks.ZERO
        var i = 0
        while (i <= lastNonPlainRestIdx) {
            val item = items[i]
            if (item is ScoreItem.Rest && item.tuplet == null) {
                var j = i + 1
                while (j <= lastNonPlainRestIdx) {
                    val next = items[j]
                    if (next is ScoreItem.Rest && next.tuplet == null &&
                        j !in measure.clefChanges && j !in measure.dynamics && j !in measure.techniques
                    ) {
                        j++
                    } else {
                        break
                    }
                }
                var runTicks = RationalTicks.ZERO
                for (k in i until j) runTicks += items[k].exactTicks()
                val runItems = items.subList(i, j)
                val merged = if (j - i >= 2) {
                    decomposeRestTicks(runningTick, runTicks, timeSignature)
                } else {
                    runItems
                }
                val replacement = if (merged != runItems) {
                    changed = true
                    merged
                } else {
                    runItems
                }
                val newStart = newItems.size
                newItems.addAll(replacement)
                indexMap[i] = newStart
                for (k in (i + 1) until j) {
                    indexMap[k] = (newStart + (k - i)).coerceAtMost(newItems.lastIndex)
                }
                runningTick += runTicks
                i = j
            } else {
                indexMap[i] = newItems.size
                newItems.add(item)
                runningTick += item.exactTicks()
                i++
            }
        }
        if (!changed) return measure

        val nextClefs = if (measure.clefChanges.isEmpty()) {
            emptyMap()
        } else {
            buildMap {
                for ((idx, clef) in measure.clefChanges) {
                    val mapped = if (idx == 0 && newItems.isEmpty()) 0 else indexMap.getOrNull(idx) ?: -1
                    if (mapped >= 0) put(mapped, clef)
                }
            }
        }
        val nextDynamics = if (measure.dynamics.isEmpty()) {
            emptyMap()
        } else {
            buildMap {
                for ((idx, dyn) in measure.dynamics) {
                    val mapped = if (idx == 0 && newItems.isEmpty()) 0 else indexMap.getOrNull(idx) ?: -1
                    if (mapped >= 0) put(mapped, dyn)
                }
            }
        }
        val nextTechniques = if (measure.techniques.isEmpty()) {
            emptyMap()
        } else {
            buildMap {
                for ((idx, tech) in measure.techniques) {
                    val mapped = if (idx == 0 && newItems.isEmpty()) 0 else indexMap.getOrNull(idx) ?: -1
                    if (mapped >= 0) put(mapped, tech)
                }
            }
        }
        val nextBeams = if (measure.beamOverrides.isEmpty()) {
            emptyMap()
        } else {
            buildMap {
                for ((idx, beamed) in measure.beamOverrides) {
                    val mapped = indexMap.getOrNull(idx) ?: -1
                    if (mapped >= 0 && mapped < newItems.lastIndex) put(mapped, beamed)
                }
            }
        }
        return measure.copy(
            items = newItems,
            clefChanges = nextClefs,
            dynamics = nextDynamics,
            techniques = nextTechniques,
            beamOverrides = nextBeams,
        )
    }

    /**
     * Decomposes [remainingTicks] starting at [startTickInMeasure] into idiomatic rests ordered
     * by beat alignment so rests neither cross strong beat/bar boundaries nor overflow.
     */
    fun decomposeRestTicks(
        startTickInMeasure: RationalTicks,
        remainingTicks: RationalTicks,
        timeSignature: TimeSignature,
    ): List<ScoreItem.Rest> {
        if (remainingTicks <= RationalTicks.ZERO) return emptyList()
        val compound = timeSignature.denominator == 8 &&
            timeSignature.numerator >= 6 &&
            timeSignature.numerator % 3 == 0
        val compoundBeatTicks = NoteDuration.QUARTER.totalTicks(isDotted = true) // 360

        val result = mutableListOf<ScoreItem.Rest>()
        var cursor = startTickInMeasure
        var rem = remainingTicks

        while (rem > RationalTicks.ZERO) {
            val picked = if (cursor.den == 1L && rem.den == 1L) {
                val pos = cursor.num.toInt()
                val remInt = rem.num.toInt()
                pickAlignedRestSpec(pos, remInt, compound, compoundBeatTicks)
                    ?: largestRestSpecAtMost(remInt)
            } else {
                val wholeFloor = (rem.num / rem.den).toInt()
                if (wholeFloor > 0) largestRestSpecAtMost(wholeFloor) else null
            } ?: break

            result.add(ScoreItem.Rest(duration = picked.duration, isDotted = picked.isDotted))
            val delta = RationalTicks.of(picked.ticks)
            cursor += delta
            rem -= delta
        }
        return result
    }

    private data class RestSpec(val duration: NoteDuration, val isDotted: Boolean, val ticks: Int)

    private fun pickAlignedRestSpec(
        pos: Int,
        remInt: Int,
        compound: Boolean,
        compoundBeatTicks: Int,
    ): RestSpec? {
        if (compound) {
            val compoundCandidates = listOf(
                RestSpec(NoteDuration.QUARTER, true, compoundBeatTicks),
                RestSpec(NoteDuration.EIGHTH, false, NoteDuration.EIGHTH.ticks),
                RestSpec(NoteDuration.SIXTEENTH, false, NoteDuration.SIXTEENTH.ticks),
                RestSpec(NoteDuration.THIRTY_SECOND, false, NoteDuration.THIRTY_SECOND.ticks),
            )
            for (c in compoundCandidates) {
                val ticks = c.ticks
                if (ticks > remInt || pos % ticks != 0) continue
                if (ticks < compoundBeatTicks && (pos % compoundBeatTicks) + ticks > compoundBeatTicks) continue
                return c
            }
            return null
        }

        for (dur in NoteDuration.entries) {
            val ticks = dur.ticks
            if (ticks <= remInt && pos % ticks == 0) {
                return RestSpec(dur, false, ticks)
            }
        }
        return null
    }

    private val ALL_REST_SPECS_DESC: List<RestSpec> = listOf(
        RestSpec(NoteDuration.WHOLE, true, NoteDuration.WHOLE.totalTicks(true)),
        RestSpec(NoteDuration.WHOLE, false, NoteDuration.WHOLE.ticks),
        RestSpec(NoteDuration.HALF, true, NoteDuration.HALF.totalTicks(true)),
        RestSpec(NoteDuration.HALF, false, NoteDuration.HALF.ticks),
        RestSpec(NoteDuration.QUARTER, true, NoteDuration.QUARTER.totalTicks(true)),
        RestSpec(NoteDuration.QUARTER, false, NoteDuration.QUARTER.ticks),
        RestSpec(NoteDuration.EIGHTH, true, NoteDuration.EIGHTH.totalTicks(true)),
        RestSpec(NoteDuration.EIGHTH, false, NoteDuration.EIGHTH.ticks),
        RestSpec(NoteDuration.SIXTEENTH, true, NoteDuration.SIXTEENTH.totalTicks(true)),
        RestSpec(NoteDuration.SIXTEENTH, false, NoteDuration.SIXTEENTH.ticks),
        RestSpec(NoteDuration.THIRTY_SECOND, true, NoteDuration.THIRTY_SECOND.totalTicks(true)),
        RestSpec(NoteDuration.THIRTY_SECOND, false, NoteDuration.THIRTY_SECOND.ticks),
    )

    private fun durationForTicks(ticks: Int): RestSpec? =
        ALL_REST_SPECS_DESC.firstOrNull { it.ticks == ticks }

    private fun largestRestSpecAtMost(maxTicks: Int): RestSpec? =
        ALL_REST_SPECS_DESC.firstOrNull { it.ticks <= maxTicks }
}

/** Contiguous tuplet group inside one measure with precomputed label text and bracket rules. */
data class ScoreTupletGroup(
    val measureIdx: Int,
    val itemIndices: List<Int>,
    val tuplet: ScoreTuplet,
    val displayText: String,
    val drawBracket: Boolean,
    val isFull: Boolean,
)

/** Insertion cursor identifying a measure slot (`itemIdx` in `0..measure.items.size`). */
data class ScoreCursorPosition(
    val measureIdx: Int,
    val itemIdx: Int,
    val staff: ScoreStaffId = ScoreStaffId(0, 0),
)

/** Result of [ScoreEditing.stepInsertItem]. */
data class ScoreStepInsertResult(
    val measures: List<ScoreMeasure>,
    val insertedLocation: ScoreItemLocation,
    val nextCursor: ScoreCursorPosition,
)

/** Single entry stored in [ScoreClipboard], retaining its relative measure offset and optional clef/dynamic/technique/beam at it. */
data class ScoreClipboardItem(
    val item: ScoreItem,
    val relativeMeasureOffset: Int = 0,
    val clefBefore: Clef? = null,
    val dynamicAt: ScoreDynamicMarking? = null,
    val beamOverrideAfter: Boolean? = null,
    val techniqueAt: ScoreTechniqueMarking? = null,
)

/** Relative measure/slot snapshot for copying standalone dynamic markings. */
data class ScoreClipboardDynamic(
    val relativeMeasureOffset: Int,
    val relativeOrAbsoluteItemIdx: Int,
    val marking: ScoreDynamicMarking,
)

/** Relative measure/slot snapshot for copying standalone technique text markings. */
data class ScoreClipboardTechnique(
    val relativeMeasureOffset: Int,
    val relativeOrAbsoluteItemIdx: Int,
    val marking: ScoreTechniqueMarking,
)

/** Snapshot of a single copied measure, including its effective opening key/time/clef/tempo and internal clefs. */
data class ScoreClipboardMeasure(
    val measure: ScoreMeasure,
    val openingKey: KeySignature,
    val openingTime: TimeSignature,
    val openingClef: Clef,
    val openingTempo: ScoreTempoMarking? = null,
)

/** Per-staff measure range slice with [staffOffset] relative to the topmost copied staff. */
data class ScoreClipboardStaffMeasures(
    val staffOffset: Int,
    val measures: List<ScoreClipboardMeasure>,
)

/** Per-staff item selection slice with [staffOffset] relative to the topmost copied staff. */
data class ScoreClipboardStaffItems(
    val staffOffset: Int,
    val items: List<ScoreClipboardItem>,
)

/** Per-staff dynamics slice with [staffOffset] relative to the topmost copied staff. */
data class ScoreClipboardStaffDynamics(
    val staffOffset: Int,
    val markings: List<ScoreClipboardDynamic>,
)

/** Per-staff techniques slice with [staffOffset] relative to the topmost copied staff. */
data class ScoreClipboardStaffTechniques(
    val staffOffset: Int,
    val markings: List<ScoreClipboardTechnique>,
)

/** Typed payload stored in [ScoreClipboard] covering whole measures, selected items, dynamics, techniques, or a standalone clef across one or more staves. */
sealed interface ScoreClipboardContent {
    data class MeasureRange(val measures: List<ScoreClipboardMeasure>) : ScoreClipboardContent
    data class MultiStaffMeasureRange(val staves: List<ScoreClipboardStaffMeasures>) : ScoreClipboardContent
    data class ItemSelection(val items: List<ScoreClipboardItem>) : ScoreClipboardContent
    data class MultiStaffItemSelection(val staves: List<ScoreClipboardStaffItems>) : ScoreClipboardContent
    data class DynamicsOnly(val markings: List<ScoreClipboardDynamic>) : ScoreClipboardContent
    data class MultiStaffDynamicsOnly(val staves: List<ScoreClipboardStaffDynamics>) : ScoreClipboardContent
    data class TechniquesOnly(val markings: List<ScoreClipboardTechnique>) : ScoreClipboardContent
    data class MultiStaffTechniquesOnly(val staves: List<ScoreClipboardStaffTechniques>) : ScoreClipboardContent
    data class ClefOnly(val clef: Clef) : ScoreClipboardContent
}

/** Result of [ScoreEditing.pasteScoreClipboardContent]. */
data class ScoreMultiStaffPasteResult(
    val instruments: List<ScoreInstrumentPart>,
    val initialKeySignature: KeySignature,
    val initialTimeSignature: TimeSignature,
    val initialTempo: ScoreTempoMarking,
    val pastedLocations: Set<ScoreItemLocation>,
    val pastedMeasures: Set<Int> = emptySet(),
    val pastedStaves: Set<ScoreStaffId> = emptySet(),
    val pastedDynamics: Set<ScoreDynamicLocation> = emptySet(),
    val pastedTechniques: Set<ScoreTechniqueLocation> = emptySet(),
    val nextCursor: ScoreCursorPosition? = null,
)

/** Result of [ScoreEditing.pasteItems], [ScoreEditing.pasteClipboardItems], or [ScoreEditing.pasteClipboardContent]. */
data class ScorePasteResult(
    val measures: List<ScoreMeasure>,
    val pastedLocations: Set<ScoreItemLocation>,
    val nextCursor: ScoreCursorPosition,
    val initialClef: Clef? = null,
    val initialKeySignature: KeySignature? = null,
    val initialTimeSignature: TimeSignature? = null,
    val pastedMeasures: Set<Int> = emptySet(),
    val pastedDynamics: Set<ScoreDynamicLocation> = emptySet(),
    val pastedTechniques: Set<ScoreTechniqueLocation> = emptySet(),
)

/** Shared clipboard across all [ScoreModule] editors so notes, measures, clefs, and signatures can be copied and pasted between scores. */
internal object ScoreClipboard {
    var content by mutableStateOf<ScoreClipboardContent?>(null)
        private set

    val items: List<ScoreClipboardItem>
        get() = when (val c = content) {
            is ScoreClipboardContent.ItemSelection -> c.items
            is ScoreClipboardContent.MultiStaffItemSelection -> c.staves.firstOrNull()?.items.orEmpty()
            is ScoreClipboardContent.MeasureRange -> c.measures.flatMapIndexed { idx, cm ->
                cm.measure.items.map { ScoreClipboardItem(it, idx) }
            }
            is ScoreClipboardContent.MultiStaffMeasureRange -> c.staves.firstOrNull()?.measures?.flatMapIndexed { idx, cm ->
                cm.measure.items.map { ScoreClipboardItem(it, idx) }
            }.orEmpty()
            is ScoreClipboardContent.DynamicsOnly,
            is ScoreClipboardContent.MultiStaffDynamicsOnly,
            is ScoreClipboardContent.TechniquesOnly,
            is ScoreClipboardContent.MultiStaffTechniquesOnly,
            is ScoreClipboardContent.ClefOnly,
            null -> emptyList()
        }

    val isNotEmpty: Boolean
        get() = when (val c = content) {
            is ScoreClipboardContent.MeasureRange -> c.measures.isNotEmpty()
            is ScoreClipboardContent.MultiStaffMeasureRange -> c.staves.any { it.measures.isNotEmpty() }
            is ScoreClipboardContent.ItemSelection -> c.items.isNotEmpty()
            is ScoreClipboardContent.MultiStaffItemSelection -> c.staves.any { it.items.isNotEmpty() }
            is ScoreClipboardContent.DynamicsOnly -> c.markings.isNotEmpty()
            is ScoreClipboardContent.MultiStaffDynamicsOnly -> c.staves.any { it.markings.isNotEmpty() }
            is ScoreClipboardContent.TechniquesOnly -> c.markings.isNotEmpty()
            is ScoreClipboardContent.MultiStaffTechniquesOnly -> c.staves.any { it.markings.isNotEmpty() }
            is ScoreClipboardContent.ClefOnly -> true
            null -> false
        }

    fun copy(copied: List<ScoreClipboardItem>) {
        if (copied.isNotEmpty()) {
            content = ScoreClipboardContent.ItemSelection(copied.toList())
        }
    }

    fun copyContent(newContent: ScoreClipboardContent?) {
        if (newContent == null) return
        val nonEmpty = when (newContent) {
            is ScoreClipboardContent.MeasureRange -> newContent.measures.isNotEmpty()
            is ScoreClipboardContent.MultiStaffMeasureRange -> newContent.staves.any { it.measures.isNotEmpty() }
            is ScoreClipboardContent.ItemSelection -> newContent.items.isNotEmpty()
            is ScoreClipboardContent.MultiStaffItemSelection -> newContent.staves.any { it.items.isNotEmpty() }
            is ScoreClipboardContent.DynamicsOnly -> newContent.markings.isNotEmpty()
            is ScoreClipboardContent.MultiStaffDynamicsOnly -> newContent.staves.any { it.markings.isNotEmpty() }
            is ScoreClipboardContent.TechniquesOnly -> newContent.markings.isNotEmpty()
            is ScoreClipboardContent.MultiStaffTechniquesOnly -> newContent.staves.any { it.markings.isNotEmpty() }
            is ScoreClipboardContent.ClefOnly -> true
        }
        if (nonEmpty) {
            content = newContent
        }
    }

    fun clear() {
        content = null
    }
}

/** Observable multi-instrument score document supporting multiple instruments, per-instrument staves/clefs/ranges, and synchronized playback. */
class ScoreData {
    var keySignature by mutableStateOf(KeySignature.C_MAJOR)
    var timeSignature by mutableStateOf(TimeSignature.COMMON_TIME)
    var tempo by mutableStateOf(ScoreTempoMarking.DEFAULT)
    val instruments = mutableStateListOf<ScoreInstrumentPart>()
    val measures = mutableStateListOf<ScoreMeasure>()

    var clef: Clef
        get() = instruments.firstOrNull()?.clef ?: Clef.TREBLE
        set(value) {
            val first = instruments.firstOrNull() ?: return
            if (first.clef != value) {
                instruments[0] = first.copy(clef = value)
            }
        }

    init {
        loadEmpty()
    }

    private fun syncPrimaryMeasuresFromInstruments() {
        val primary = instruments.firstOrNull()?.measures ?: listOf(ScoreMeasure(1, emptyList()))
        measures.clear()
        measures.addAll(primary)
    }

    fun maxMeasureCount(): Int {
        var maxCount = 1
        for (inst in instruments) {
            if (inst.measures.size > maxCount) maxCount = inst.measures.size
            if (inst.staffCount == 2 && inst.lowerMeasures.size > maxCount) maxCount = inst.lowerMeasures.size
        }
        return maxCount
    }

    fun instrumentAt(idx: Int): ScoreInstrumentPart? = instruments.getOrNull(idx)

    fun allStaffIds(): List<ScoreStaffId> = buildList {
        for (iIdx in instruments.indices) {
            add(ScoreStaffId(iIdx, 0))
            if (instruments[iIdx].staffCount >= 2) {
                add(ScoreStaffId(iIdx, 1))
            }
        }
    }

    fun staffMeasures(staff: ScoreStaffId): List<ScoreMeasure> {
        val part = instruments.getOrNull(staff.instrumentIdx) ?: return measures
        return part.measuresForStaff(staff.staffIdx)
    }

    fun staffClef(staff: ScoreStaffId): Clef {
        val part = instruments.getOrNull(staff.instrumentIdx) ?: return clef
        return part.clefForStaff(staff.staffIdx)
    }

    fun replaceMeasures(newMeasures: List<ScoreMeasure>) {
        replaceStaffMeasures(ScoreStaffId(0, 0), newMeasures)
    }

    fun replaceStaffMeasures(staff: ScoreStaffId, newMeasures: List<ScoreMeasure>) {
        val part = instruments.getOrNull(staff.instrumentIdx) ?: return
        val normalized = ScoreEditing.renumber(newMeasures)
        instruments[staff.instrumentIdx] = part.withStaffMeasures(staff.staffIdx, normalized)
        synchronizeMeasureCounts(minCount = normalized.size)
        syncPrimaryMeasuresFromInstruments()
    }

    fun setStaffClef(staff: ScoreStaffId, newClef: Clef) {
        val part = instruments.getOrNull(staff.instrumentIdx) ?: return
        instruments[staff.instrumentIdx] = part.withStaffClef(staff.staffIdx, newClef)
    }

    fun createSyncedEmptyMeasures(templateCount: Int = maxMeasureCount()): List<ScoreMeasure> {
        val reference = instruments.firstOrNull()?.measures.orEmpty()
        return (0 until templateCount.coerceAtLeast(1)).map { mIdx ->
            val refM = reference.getOrNull(mIdx)
            ScoreMeasure(
                number = mIdx + 1,
                items = emptyList(),
                keySignature = refM?.keySignature,
                timeSignature = refM?.timeSignature,
            )
        }
    }

    fun nextInstrumentId(): String {
        var idx = instruments.size + 1
        while (instruments.any { it.id == "inst-$idx" }) {
            idx++
        }
        return "inst-$idx"
    }

    fun allocateJackName(desiredName: String): String =
        ScoreInstrumentPart.uniqueJackName(desiredName, instruments.map { it.jackName })

    fun addInstrument(part: ScoreInstrumentPart): Int {
        val count = maxMeasureCount()
        val paddedUpper = if (part.measures.size == 1 && part.measures[0].items.isEmpty() && count > 1) {
            createSyncedEmptyMeasures(count)
        } else {
            ScoreEditing.padMeasuresToCount(part.measures, count)
        }
        val paddedLower = if (part.staffCount >= 2) {
            if (part.lowerMeasures.size == 1 && part.lowerMeasures[0].items.isEmpty() && count > 1) {
                createSyncedEmptyMeasures(count)
            } else {
                ScoreEditing.padMeasuresToCount(part.lowerMeasures, count)
            }
        } else {
            listOf(ScoreMeasure(1, emptyList()))
        }
        val resolved = part.copy(
            measures = paddedUpper,
            lowerMeasures = paddedLower,
        )
        instruments.add(resolved)
        synchronizeMeasureCounts(minCount = count)
        syncPrimaryMeasuresFromInstruments()
        return instruments.lastIndex
    }

    fun replaceAllInstruments(newInstruments: List<ScoreInstrumentPart>) {
        val nonEmpty = if (newInstruments.isEmpty()) {
            listOf(ScoreInstrumentPart(id = "inst-1", measures = listOf(ScoreMeasure(1, emptyList()))))
        } else {
            newInstruments.map { part ->
                part.copy(
                    measures = ScoreEditing.renumber(part.measures),
                    lowerMeasures = if (part.staffCount >= 2) ScoreEditing.renumber(part.lowerMeasures) else part.lowerMeasures,
                )
            }
        }
        instruments.clear()
        instruments.addAll(nonEmpty)
        synchronizeMeasureCounts()
        syncPrimaryMeasuresFromInstruments()
    }

    private fun synchronizeMeasureCounts(minCount: Int = 1) {
        val targetCount = maxOf(minCount, maxMeasureCount())
        for (idx in instruments.indices) {
            val part = instruments[idx]
            val upper = if (part.measures.size < targetCount) {
                ScoreEditing.padMeasuresToCount(part.measures, targetCount)
            } else {
                part.measures
            }
            val lower = if (part.staffCount >= 2 && part.lowerMeasures.size < targetCount) {
                ScoreEditing.padMeasuresToCount(part.lowerMeasures, targetCount)
            } else {
                part.lowerMeasures
            }
            if (upper !== part.measures || lower !== part.lowerMeasures) {
                instruments[idx] = part.copy(measures = upper, lowerMeasures = lower)
            }
        }
    }

    private fun resetSingleInstrument(
        key: KeySignature,
        time: TimeSignature,
        initialMeasures: List<ScoreMeasure>,
    ) {
        keySignature = key
        timeSignature = time
        tempo = ScoreTempoMarking.DEFAULT
        instruments.clear()
        instruments.add(
            ScoreInstrumentPart(
                id = "inst-1",
                name = ScoreInstrumentPart.DEFAULT_NAME,
                instrumentType = ScoreInstrumentPart.DEFAULT_TYPE,
                minMidiPitch = ScoreInstrumentPart.DEFAULT_MIN_MIDI,
                maxMidiPitch = ScoreInstrumentPart.DEFAULT_MAX_MIDI,
                staffCount = 1,
                clef = Clef.TREBLE,
                lowerClef = Clef.BASS,
                jackName = ScoreInstrumentPart.DEFAULT_JACK_NAME,
                measures = initialMeasures,
                lowerMeasures = listOf(ScoreMeasure(1, emptyList())),
            )
        )
        syncPrimaryMeasuresFromInstruments()
    }

    fun loadEmpty() {
        resetSingleInstrument(
            key = KeySignature.C_MAJOR,
            time = TimeSignature.COMMON_TIME,
            initialMeasures = (1..DEFAULT_MEASURE_COUNT).map { ScoreMeasure(it, emptyList()) },
        )
    }

    fun loadDefaultSample() {
        resetSingleInstrument(
            key = KeySignature.D_MAJOR,
            time = TimeSignature.COMMON_TIME,
            initialMeasures = defaultPhase1Measures(),
        )
    }

    companion object {
        const val DEFAULT_MEASURE_COUNT = 8

        /** Sample stave demonstrating key signature, time signature, and all common note & rest durations. */
        fun defaultPhase1Measures(): List<ScoreMeasure> = listOf(
            // Measure 1 (4/4): Quarter, Quarter, Eighth, Eighth, Quarter (shows D major F# in key sig & C# next bar)
            ScoreMeasure(
                number = 1,
                items = listOf(
                    ScoreItem.Note(SpelledPitch(NoteLetter.D, 0, 4), NoteDuration.QUARTER),
                    ScoreItem.Note(SpelledPitch(NoteLetter.E, 0, 4), NoteDuration.QUARTER),
                    ScoreItem.Note(SpelledPitch(NoteLetter.F, 1, 4), NoteDuration.EIGHTH),
                    ScoreItem.Note(SpelledPitch(NoteLetter.G, 0, 4), NoteDuration.EIGHTH),
                    ScoreItem.Note(SpelledPitch(NoteLetter.A, 0, 4), NoteDuration.QUARTER),
                ),
            ),
            // Measure 2 (4/4): Half (middle line B4, stem down), Quarter with inline accidental (G#4), Quarter Rest
            ScoreMeasure(
                number = 2,
                items = listOf(
                    ScoreItem.Note(SpelledPitch(NoteLetter.B, 0, 4), NoteDuration.HALF),
                    ScoreItem.Note(SpelledPitch(NoteLetter.G, 1, 4), NoteDuration.QUARTER),
                    ScoreItem.Rest(NoteDuration.QUARTER),
                ),
            ),
            // Measure 3 (4/4): Dotted Quarter (C#5), Eighth (D5), Eighth on upper ledger (A5), Eighth Rest, 2x 16th + 16th Rest
            ScoreMeasure(
                number = 3,
                items = listOf(
                    ScoreItem.Note(SpelledPitch(NoteLetter.C, 1, 5), NoteDuration.QUARTER, isDotted = true),
                    ScoreItem.Note(SpelledPitch(NoteLetter.D, 0, 5), NoteDuration.EIGHTH),
                    ScoreItem.Note(SpelledPitch(NoteLetter.A, 0, 5), NoteDuration.EIGHTH),
                    ScoreItem.Rest(NoteDuration.EIGHTH),
                    ScoreItem.Note(SpelledPitch(NoteLetter.E, 0, 5), NoteDuration.SIXTEENTH),
                    ScoreItem.Note(SpelledPitch(NoteLetter.D, 0, 5), NoteDuration.SIXTEENTH),
                    ScoreItem.Note(SpelledPitch(NoteLetter.C, 1, 5), NoteDuration.SIXTEENTH),
                    ScoreItem.Rest(NoteDuration.SIXTEENTH),
                ),
            ),
            // Measure 4 (4/4): Middle C ledger line Half Note + Half Rest
            ScoreMeasure(
                number = 4,
                items = listOf(
                    ScoreItem.Note(SpelledPitch(NoteLetter.C, 0, 4), NoteDuration.HALF),
                    ScoreItem.Rest(NoteDuration.HALF),
                ),
            ),
            // Measure 5 (4/4): Whole Note
            ScoreMeasure(
                number = 5,
                items = listOf(
                    ScoreItem.Note(SpelledPitch(NoteLetter.D, 0, 4), NoteDuration.WHOLE),
                ),
            ),
            // Measure 6 (4/4): Whole Rest
            ScoreMeasure(
                number = 6,
                items = listOf(
                    ScoreItem.Rest(NoteDuration.WHOLE),
                ),
            ),
        )
    }
}

/**
 * Recognizes standard chord symbols (e.g. `"C#m7"`, `"G7"`, `"Cmaj7"`, `"F/C"`) from a set
 * of vertical chord pitches and the active [KeySignature].
 */
object ScoreChordAnalyzer {
    private data class ChordTemplate(
        val intervals: Set<Int>,
        val suffix: String,
        val priority: Int,
    )

    private val TEMPLATES = listOf(
        // Triads
        ChordTemplate(setOf(0, 4, 7), "", 100),
        ChordTemplate(setOf(0, 3, 7), "m", 98),
        ChordTemplate(setOf(0, 3, 6), "dim", 88),
        ChordTemplate(setOf(0, 4, 8), "aug", 82),
        ChordTemplate(setOf(0, 2, 7), "sus2", 78),
        ChordTemplate(setOf(0, 5, 7), "sus4", 80),
        ChordTemplate(setOf(0, 4, 6), "(b5)", 65),
        // Sixths & Sevenths
        ChordTemplate(setOf(0, 4, 7, 10), "7", 99),
        ChordTemplate(setOf(0, 4, 7, 11), "maj7", 97),
        ChordTemplate(setOf(0, 3, 7, 10), "m7", 96),
        ChordTemplate(setOf(0, 3, 7, 11), "m(maj7)", 85),
        ChordTemplate(setOf(0, 3, 6, 10), "m7b5", 89),
        ChordTemplate(setOf(0, 3, 6, 9), "dim7", 84),
        ChordTemplate(setOf(0, 4, 7, 9), "6", 76),
        ChordTemplate(setOf(0, 3, 7, 9), "m6", 74),
        ChordTemplate(setOf(0, 5, 7, 10), "7sus4", 82),
        ChordTemplate(setOf(0, 4, 8, 10), "aug7", 75),
        ChordTemplate(setOf(0, 4, 8, 11), "aug(maj7)", 72),
        ChordTemplate(setOf(0, 2, 4, 7), "add9", 79),
        ChordTemplate(setOf(0, 2, 3, 7), "m(add9)", 77),
        // Extended & omitted fifths / dyads
        ChordTemplate(setOf(0, 2, 4, 7, 10), "9", 90),
        ChordTemplate(setOf(0, 2, 4, 7, 11), "maj9", 88),
        ChordTemplate(setOf(0, 2, 3, 7, 10), "m9", 87),
        ChordTemplate(setOf(0, 4, 10), "7(no5)", 70),
        ChordTemplate(setOf(0, 4, 11), "maj7(no5)", 68),
        ChordTemplate(setOf(0, 3, 10), "m7(no5)", 68),
        ChordTemplate(setOf(0, 7), "5", 72),
    )

    fun recognizeChordName(pitches: List<SpelledPitch>, keySignature: KeySignature): String? {
        if (pitches.size < 2) return null
        val sortedByMidi = pitches.sortedBy { it.midiPitch }
        val bassPitch = sortedByMidi.first()
        val bassPc = bassPitch.midiPitch.mod(12)
        val pcSet = sortedByMidi.map { it.midiPitch.mod(12) }.toSet()
        if (pcSet.size < 2) return null

        val keyScale = NoteLetter.entries.associateBy(
            { (it.semitoneOffset + keySignature.defaultAlter(it)).mod(12) },
            { SpelledPitch(it, keySignature.defaultAlter(it), 4).pitchClassName() },
        )

        fun spellPitchClass(pc: Int): String {
            keyScale[pc]?.let { return it }
            sortedByMidi.firstOrNull { it.midiPitch.mod(12) == pc }?.let { return it.pitchClassName() }
            return SpelledPitch.fromMidiPitch(60 + pc, keySignature).pitchClassName()
        }

        var bestName: String? = null
        var bestScore = Int.MIN_VALUE

        for (candidateRoot in pcSet) {
            val intervals = pcSet.map { (it - candidateRoot).mod(12) }.toSet()
            val template = TEMPLATES.firstOrNull { it.intervals == intervals } ?: continue
            var score = template.priority
            if (candidateRoot == bassPc) {
                score += 40
            }
            if (candidateRoot in keyScale) {
                score += 18
            }
            val matchingNote = sortedByMidi.firstOrNull { it.midiPitch.mod(12) == candidateRoot }
            if (matchingNote != null && keyScale[candidateRoot] == matchingNote.pitchClassName()) {
                score += 8
            }
            if (score > bestScore) {
                bestScore = score
                val rootName = spellPitchClass(candidateRoot)
                bestName = if (candidateRoot == bassPc) {
                    "$rootName${template.suffix}"
                } else {
                    "$rootName${template.suffix}/${spellPitchClass(bassPc)}"
                }
            }
        }
        return bestName
    }
}
