package com.syntona.dataflow.score

import com.softsynth.ksyn.voices.Articulation
import kotlin.math.roundToInt

/**
 * Palette categories shown in the left-edge palette strip of [ScoreEditor].
 * Future phases can append additional entries (e.g., Articulations, Dynamics, Clefs).
 */
enum class ScorePaletteKind(
    val title: String,
    val buttonLabel: String,
) {
    NOTES_RESTS(
        title = "Notes/Rests",
        buttonLabel = "Notes/\nRests",
    ),
    ARTICULATIONS(
        title = "Articulations",
        buttonLabel = "Artic.",
    ),
    KEY_SIGNATURES(
        title = "Keys/Times",
        buttonLabel = "Keys/\nTimes",
    ),
    CLEFS(
        title = "Clefs",
        buttonLabel = "Clefs",
    ),
    DYNAMICS(
        title = "Dynamics",
        buttonLabel = "Dynamics",
    ),
    TEMPO(
        title = "Tempo",
        buttonLabel = "Tempo",
    ),
}

/**
 * A selectable entry inside the Notes/Rests popup palette.
 */
data class ScoreNoteRestOption(
    val duration: NoteDuration,
    val isRest: Boolean,
    val glyph: String,
    val shortcutChar: Char,
    val label: String,
)

/**
 * A selectable accidental entry inside the Notes/Rests popup palette ("Accidentals" row).
 */
data class ScoreAccidentalOption(
    val accidental: Accidental,
    val glyph: String,
    val shortcutChar: Char,
    val label: String,
)

/**
 * A selectable entry inside the Key Signatures popup palette.
 */
data class ScoreKeyOption(
    val keySignature: KeySignature,
    val shortName: String,
    val countLabel: String,
)

/**
 * A selectable time signature entry inside the Key Signatures popup palette.
 */
data class ScoreTimeSigOption(
    val timeSignature: TimeSignature,
    val label: String = timeSignature.label,
)

/**
 * A selectable clef entry inside the Clefs popup palette.
 */
data class ScoreClefOption(
    val clef: Clef,
    val label: String = clef.label,
)

/**
 * A selectable dynamic entry inside the Dynamics popup palette.
 */
data class ScoreDynamicOption(
    val mark: DynamicMark,
    val label: String = mark.label,
    val glyph: String = mark.glyph,
)

/**
 * A selectable per-note articulation entry inside the Articulations popup palette.
 */
data class ScoreArticulationOption(
    val articulation: Articulation,
    val glyph: String,
    val label: String,
    val shortcutChar: Char? = null,
)

/**
 * A selectable staff-level technique text expression inside the Articulations popup palette.
 */
data class ScoreTechniqueOption(
    val mark: ScoreTechniqueMark,
    val label: String = mark.displayText,
    val description: String = mark.label,
)

/**
 * A selectable beat-unit option inside the Tempo popup palette (e.g. quarter note, dotted quarter).
 */
data class ScoreTempoBeatOption(
    val beatUnit: NoteDuration,
    val isDotted: Boolean,
    val glyph: String,
    val label: String,
)

/**
 * A standard metronome preset inside the Tempo popup palette.
 */
data class ScoreTempoPreset(
    val label: String,
    val bpm: Double,
)

/**
 * Definitions for popup score palettes.
 */
object ScorePalettes {
    val durations: List<NoteDuration> = listOf(
        NoteDuration.WHOLE,
        NoteDuration.HALF,
        NoteDuration.QUARTER,
        NoteDuration.EIGHTH,
        NoteDuration.SIXTEENTH,
        NoteDuration.THIRTY_SECOND,
    )

    val noteOptions: List<ScoreNoteRestOption> = durations.map { dur ->
        ScoreNoteRestOption(
            duration = dur,
            isRest = false,
            glyph = dur.noteSymbolGlyph,
            shortcutChar = dur.shortcutChar,
            label = "${dur.displayLabel} Note",
        )
    }

    val restOptions: List<ScoreNoteRestOption> = durations.map { dur ->
        ScoreNoteRestOption(
            duration = dur,
            isRest = true,
            glyph = dur.restGlyph,
            shortcutChar = dur.shortcutChar,
            label = "${dur.displayLabel} Rest",
        )
    }

    val accidentalOptions: List<ScoreAccidentalOption> = listOf(
        ScoreAccidentalOption(Accidental.FLAT, Accidental.FLAT.glyph, '2', "Flat"),
        ScoreAccidentalOption(Accidental.SHARP, Accidental.SHARP.glyph, '3', "Sharp"),
        ScoreAccidentalOption(Accidental.NATURAL, Accidental.NATURAL.glyph, '4', "Natural"),
    )

    val sharpKeyOptions: List<ScoreKeyOption> = listOf(
        ScoreKeyOption(KeySignature.C_MAJOR, "C", "0"),
        ScoreKeyOption(KeySignature.G_MAJOR, "G", "1#"),
        ScoreKeyOption(KeySignature.D_MAJOR, "D", "2#"),
        ScoreKeyOption(KeySignature.A_MAJOR, "A", "3#"),
        ScoreKeyOption(KeySignature.E_MAJOR, "E", "4#"),
        ScoreKeyOption(KeySignature.B_MAJOR, "B", "5#"),
        ScoreKeyOption(KeySignature.F_SHARP, "F#", "6#"),
        ScoreKeyOption(KeySignature.C_SHARP, "C#", "7#"),
    )

    val flatKeyOptions: List<ScoreKeyOption> = listOf(
        ScoreKeyOption(KeySignature.F_MAJOR, "F", "1b"),
        ScoreKeyOption(KeySignature.B_FLAT, "Bb", "2b"),
        ScoreKeyOption(KeySignature.E_FLAT, "Eb", "3b"),
        ScoreKeyOption(KeySignature.A_FLAT, "Ab", "4b"),
        ScoreKeyOption(KeySignature.D_FLAT, "Db", "5b"),
        ScoreKeyOption(KeySignature.G_FLAT, "Gb", "6b"),
        ScoreKeyOption(KeySignature.C_FLAT, "Cb", "7b"),
    )

    val timeSignatureOptions: List<ScoreTimeSigOption> = TimeSignature.PRESETS.map { ScoreTimeSigOption(it) }

    val nonDyadicTimeSignatureOptions: List<ScoreTimeSigOption> =
        TimeSignature.NON_DYADIC_PRESETS.map { ScoreTimeSigOption(it) }

    val primaryClefOptions: List<ScoreClefOption> = listOf(
        Clef.TREBLE,
        Clef.BASS,
        Clef.ALTO,
        Clef.TENOR,
    ).map { ScoreClefOption(it) }

    val octaveClefOptions: List<ScoreClefOption> = listOf(
        Clef.TREBLE_8VB,
        Clef.TREBLE_8VA,
        Clef.BASS_8VB,
        Clef.BASS_8VA,
    ).map { ScoreClefOption(it) }

    val softDynamicOptions: List<ScoreDynamicOption> = listOf(
        DynamicMark.PPPP,
        DynamicMark.PPP,
        DynamicMark.PP,
        DynamicMark.P,
        DynamicMark.MP,
    ).map { ScoreDynamicOption(it) }

    val loudDynamicOptions: List<ScoreDynamicOption> = listOf(
        DynamicMark.MF,
        DynamicMark.F,
        DynamicMark.FF,
        DynamicMark.FFF,
        DynamicMark.FFFF,
    ).map { ScoreDynamicOption(it) }

    val accentDynamicOptions: List<ScoreDynamicOption> = listOf(
        DynamicMark.FP,
        DynamicMark.SF,
        DynamicMark.SFZ,
    ).map { ScoreDynamicOption(it) }

    val dynamicOptions: List<ScoreDynamicOption> =
        softDynamicOptions + loudDynamicOptions + accentDynamicOptions

    val noteArticulationOptions: List<ScoreArticulationOption> = listOf(
        ScoreArticulationOption(Articulation.STACCATO, SmuflGlyphs.ARTIC_STACCATO_ABOVE, "Staccato", '1'),
        ScoreArticulationOption(Articulation.STACCATISSIMO, SmuflGlyphs.ARTIC_STACCATISSIMO_ABOVE, "Staccatissimo"),
        ScoreArticulationOption(Articulation.TENUTO, SmuflGlyphs.ARTIC_TENUTO_ABOVE, "Tenuto"),
        ScoreArticulationOption(Articulation.MARCATO, SmuflGlyphs.ARTIC_MARCATO_ABOVE, "Marcato"),
    )

    val techniqueOptions: List<ScoreTechniqueOption> = listOf(
        ScoreTechniqueOption(ScoreTechniqueMark.PIZZICATO),
        ScoreTechniqueOption(ScoreTechniqueMark.ARCO),
        ScoreTechniqueOption(ScoreTechniqueMark.CON_SORDINO),
        ScoreTechniqueOption(ScoreTechniqueMark.SENZA_SORDINO),
        ScoreTechniqueOption(ScoreTechniqueMark.SON_FILE),
        ScoreTechniqueOption(ScoreTechniqueMark.ORDINARIO),
    )

    val tempoBeatOptions: List<ScoreTempoBeatOption> = listOf(
        ScoreTempoBeatOption(NoteDuration.HALF, false, NoteDuration.HALF.noteSymbolGlyph, "Half"),
        ScoreTempoBeatOption(NoteDuration.HALF, true, "${NoteDuration.HALF.noteSymbolGlyph}${SmuflGlyphs.AUGMENTATION_DOT}", "Dotted Half"),
        ScoreTempoBeatOption(NoteDuration.QUARTER, false, NoteDuration.QUARTER.noteSymbolGlyph, "Quarter"),
        ScoreTempoBeatOption(NoteDuration.QUARTER, true, "${NoteDuration.QUARTER.noteSymbolGlyph}${SmuflGlyphs.AUGMENTATION_DOT}", "Dotted Quarter"),
        ScoreTempoBeatOption(NoteDuration.EIGHTH, false, NoteDuration.EIGHTH.noteSymbolGlyph, "Eighth"),
        ScoreTempoBeatOption(NoteDuration.EIGHTH, true, "${NoteDuration.EIGHTH.noteSymbolGlyph}${SmuflGlyphs.AUGMENTATION_DOT}", "Dotted Eighth"),
    )

    val tempoPresets: List<ScoreTempoPreset> = listOf(
        ScoreTempoPreset("Largo", 50.0),
        ScoreTempoPreset("Adagio", 66.0),
        ScoreTempoPreset("Andante", 84.0),
        ScoreTempoPreset("Moderato", 104.0),
        ScoreTempoPreset("Allegro", 120.0),
        ScoreTempoPreset("Vivace", 144.0),
        ScoreTempoPreset("Presto", 176.0),
    )
}

/**
 * Pure geometry helpers for [ScoreHorizontalScrollBar].
 */
object ScoreScrollMath {
    const val MIN_THUMB_FRACTION = 0.05f

    data class ThumbMetrics(
        val thumbX: Float,
        val thumbWidth: Float,
        val trackTravel: Float,
        val maxScrollPx: Float,
    )

    fun computeThumbMetrics(
        trackWidthPx: Float,
        scrollPx: Float,
        maxScrollPx: Float,
    ): ThumbMetrics {
        if (trackWidthPx <= 0f) {
            return ThumbMetrics(thumbX = 0f, thumbWidth = 0f, trackTravel = 0f, maxScrollPx = 0f)
        }
        val safeMax = maxScrollPx.coerceAtLeast(0f)
        val totalWidth = trackWidthPx + safeMax
        val widthFraction = if (totalWidth > 0f) {
            (trackWidthPx / totalWidth).coerceIn(MIN_THUMB_FRACTION, 1f)
        } else {
            1f
        }
        val thumbWidth = trackWidthPx * widthFraction
        val trackTravel = (trackWidthPx - thumbWidth).coerceAtLeast(0f)
        val scrollFraction = if (safeMax > 0f) {
            (scrollPx / safeMax).coerceIn(0f, 1f)
        } else {
            0f
        }
        return ThumbMetrics(
            thumbX = trackTravel * scrollFraction,
            thumbWidth = thumbWidth,
            trackTravel = trackTravel,
            maxScrollPx = safeMax,
        )
    }

    fun scrollForThumbDrag(
        startScrollPx: Float,
        deltaX: Float,
        trackTravelPx: Float,
        maxScrollPx: Float,
    ): Int {
        if (maxScrollPx <= 0f || trackTravelPx <= 0f) return 0
        val dScroll = (deltaX / trackTravelPx) * maxScrollPx
        return (startScrollPx + dScroll).roundToInt().coerceIn(0, maxScrollPx.roundToInt())
    }

    fun scrollForTrackClick(
        clickX: Float,
        thumbWidthPx: Float,
        trackTravelPx: Float,
        maxScrollPx: Float,
    ): Int {
        if (maxScrollPx <= 0f || trackTravelPx <= 0f) return 0
        val fraction = ((clickX - thumbWidthPx * 0.5f) / trackTravelPx).coerceIn(0f, 1f)
        return (fraction * maxScrollPx).roundToInt().coerceIn(0, maxScrollPx.roundToInt())
    }
}
