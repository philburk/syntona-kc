package com.syntona.dataflow.score

/**
 * Common MusicXML 3.1 `<instrument-sound>` + 1-based General MIDI program mapping entry
 * selectable in the New/Edit Instrument dialog and used as export/import metadata.
 */
data class MusicXmlInstrumentEntry(
    val displayName: String,
    val soundId: String,
    val midiProgram: Int,
    val instrumentType: InstrumentType,
    val isSolo: Boolean = true,
    val family: String,
)

/**
 * Catalog of standard MusicXML `<instrument-sound>` IDs, General MIDI program numbers (1..128),
 * and name/type inference rules for legacy patches and abbreviated staff names (e.g. `Vln1`).
 */
object MusicXmlInstrumentCatalog {

    val entries: List<MusicXmlInstrumentEntry> = listOf(
        // Strings
        MusicXmlInstrumentEntry("Solo Violin", "strings.violin", 41, InstrumentType.BOWED_STRINGS, isSolo = true, family = "Strings"),
        MusicXmlInstrumentEntry("Violin Section", "strings.violin", 49, InstrumentType.BOWED_STRINGS, isSolo = false, family = "Strings"),
        MusicXmlInstrumentEntry("Solo Viola", "strings.viola", 42, InstrumentType.BOWED_STRINGS, isSolo = true, family = "Strings"),
        MusicXmlInstrumentEntry("Viola Section", "strings.viola", 49, InstrumentType.BOWED_STRINGS, isSolo = false, family = "Strings"),
        MusicXmlInstrumentEntry("Solo Cello", "strings.cello", 43, InstrumentType.BOWED_STRINGS, isSolo = true, family = "Strings"),
        MusicXmlInstrumentEntry("Cello Section", "strings.cello", 49, InstrumentType.BOWED_STRINGS, isSolo = false, family = "Strings"),
        MusicXmlInstrumentEntry("Solo Contrabass", "strings.contrabass", 44, InstrumentType.BOWED_STRINGS, isSolo = true, family = "Strings"),
        MusicXmlInstrumentEntry("String Ensemble", "strings.group", 49, InstrumentType.BOWED_STRINGS, isSolo = false, family = "Strings"),

        // Keyboards
        MusicXmlInstrumentEntry("Piano", "keyboard.piano", 1, InstrumentType.KEYBOARDS, isSolo = true, family = "Keyboards"),
        MusicXmlInstrumentEntry("Electric Piano", "keyboard.piano.electric", 5, InstrumentType.KEYBOARDS, isSolo = true, family = "Keyboards"),
        MusicXmlInstrumentEntry("Harpsichord", "keyboard.harpsichord", 7, InstrumentType.KEYBOARDS, isSolo = true, family = "Keyboards"),
        MusicXmlInstrumentEntry("Celesta", "keyboard.celesta", 9, InstrumentType.KEYBOARDS, isSolo = true, family = "Keyboards"),
        MusicXmlInstrumentEntry("Pipe Organ", "keyboard.organ.pipe", 20, InstrumentType.KEYBOARDS, isSolo = true, family = "Keyboards"),
        MusicXmlInstrumentEntry("Accordion", "keyboard.accordion", 22, InstrumentType.KEYBOARDS, isSolo = true, family = "Keyboards"),

        // Plucked Strings
        MusicXmlInstrumentEntry("Acoustic Guitar", "pluck.guitar.nylon-string", 25, InstrumentType.PLUCKED_STRINGS, isSolo = true, family = "Plucked Strings"),
        MusicXmlInstrumentEntry("Steel Guitar", "pluck.guitar.steel-string", 26, InstrumentType.PLUCKED_STRINGS, isSolo = true, family = "Plucked Strings"),
        MusicXmlInstrumentEntry("Electric Guitar", "pluck.guitar.electric", 28, InstrumentType.PLUCKED_STRINGS, isSolo = true, family = "Plucked Strings"),
        MusicXmlInstrumentEntry("Bass Guitar", "pluck.bass.electric", 34, InstrumentType.PLUCKED_STRINGS, isSolo = true, family = "Plucked Strings"),
        MusicXmlInstrumentEntry("Concert Harp", "pluck.harp", 47, InstrumentType.PLUCKED_STRINGS, isSolo = true, family = "Plucked Strings"),
        MusicXmlInstrumentEntry("Banjo", "pluck.banjo", 106, InstrumentType.PLUCKED_STRINGS, isSolo = true, family = "Plucked Strings"),

        // Woodwinds
        MusicXmlInstrumentEntry("Piccolo", "wind.flutes.flute.piccolo", 73, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Flute", "wind.flutes.flute", 74, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Oboe", "wind.reed.oboe", 69, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("English Horn", "wind.reed.english-horn", 70, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Clarinet in Bb", "wind.reed.clarinet.bflat", 72, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Bassoon", "wind.reed.bassoon", 71, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Soprano Sax", "wind.reed.saxophone.soprano", 65, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Alto Sax", "wind.reed.saxophone.alto", 66, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Tenor Sax", "wind.reed.saxophone.tenor", 67, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),
        MusicXmlInstrumentEntry("Baritone Sax", "wind.reed.saxophone.baritone", 68, InstrumentType.WOODWIND, isSolo = true, family = "Woodwinds"),

        // Brass
        MusicXmlInstrumentEntry("French Horn", "brass.french-horn", 61, InstrumentType.BRASS, isSolo = true, family = "Brass"),
        MusicXmlInstrumentEntry("Trumpet", "brass.trumpet.bflat", 57, InstrumentType.BRASS, isSolo = true, family = "Brass"),
        MusicXmlInstrumentEntry("Trombone", "brass.trombone", 58, InstrumentType.BRASS, isSolo = true, family = "Brass"),
        MusicXmlInstrumentEntry("Tuba", "brass.tuba", 59, InstrumentType.BRASS, isSolo = true, family = "Brass"),

        // Percussion
        MusicXmlInstrumentEntry("Timpani", "drum.timpani", 48, InstrumentType.PERCUSSIVE, isSolo = true, family = "Percussion"),
        MusicXmlInstrumentEntry("Vibraphone", "pitched-percussion.vibraphone", 12, InstrumentType.PERCUSSIVE, isSolo = true, family = "Percussion"),
        MusicXmlInstrumentEntry("Marimba", "pitched-percussion.marimba", 13, InstrumentType.PERCUSSIVE, isSolo = true, family = "Percussion"),
        MusicXmlInstrumentEntry("Xylophone", "pitched-percussion.xylophone", 14, InstrumentType.PERCUSSIVE, isSolo = true, family = "Percussion"),
        MusicXmlInstrumentEntry("Tubular Bells", "pitched-percussion.tubular-bells", 15, InstrumentType.PERCUSSIVE, isSolo = true, family = "Percussion"),

        // Electronic / Synth
        MusicXmlInstrumentEntry("Synth Lead", "synth.tone.sawtooth", 82, InstrumentType.ELECTRONIC, isSolo = true, family = "Electronic"),
        MusicXmlInstrumentEntry("Synth Square", "synth.tone.square", 81, InstrumentType.ELECTRONIC, isSolo = true, family = "Electronic"),
        MusicXmlInstrumentEntry("Synth Pad", "synth.pad.warm", 90, InstrumentType.ELECTRONIC, isSolo = true, family = "Electronic"),
        MusicXmlInstrumentEntry("Synth Bass", "synth.bass.1", 39, InstrumentType.ELECTRONIC, isSolo = true, family = "Electronic"),
    )

    private val entriesBySoundId: Map<String, MusicXmlInstrumentEntry> =
        entries.groupBy { it.soundId.lowercase() }.mapValues { it.value.first() }

    /** Standard 1-based General MIDI Level 1 program names (indices 0..127 correspond to programs 1..128). */
    val gmProgramNames: List<String> = listOf(
        // 1..8 Piano
        "Acoustic Grand Piano", "Bright Acoustic Piano", "Electric Grand Piano", "Honky-tonk Piano",
        "Electric Piano 1", "Electric Piano 2", "Harpsichord", "Clavi",
        // 9..16 Chromatic Percussion
        "Celesta", "Glockenspiel", "Music Box", "Vibraphone",
        "Marimba", "Xylophone", "Tubular Bells", "Dulcimer",
        // 17..24 Organ
        "Drawbar Organ", "Percussive Organ", "Rock Organ", "Church Organ",
        "Reed Organ", "Accordion", "Harmonica", "Tango Accordion",
        // 25..32 Guitar
        "Acoustic Guitar (nylon)", "Acoustic Guitar (steel)", "Electric Guitar (jazz)", "Electric Guitar (clean)",
        "Electric Guitar (muted)", "Overdriven Guitar", "Distortion Guitar", "Guitar Harmonics",
        // 33..40 Bass
        "Acoustic Bass", "Electric Bass (finger)", "Electric Bass (pick)", "Fretless Bass",
        "Slap Bass 1", "Slap Bass 2", "Synth Bass 1", "Synth Bass 2",
        // 41..48 Strings
        "Violin", "Viola", "Cello", "Contrabass",
        "Tremolo Strings", "Pizzicato Strings", "Orchestral Harp", "Timpani",
        // 49..56 Ensemble
        "String Ensemble 1", "String Ensemble 2", "Synth Strings 1", "Synth Strings 2",
        "Choir Aahs", "Voice Oohs", "Synth Voice", "Orchestra Hit",
        // 57..64 Brass
        "Trumpet", "Trombone", "Tuba", "Muted Trumpet",
        "French Horn", "Brass Section", "Synth Brass 1", "Synth Brass 2",
        // 65..72 Reed
        "Soprano Sax", "Alto Sax", "Tenor Sax", "Baritone Sax",
        "Oboe", "English Horn", "Bassoon", "Clarinet",
        // 73..80 Pipe
        "Piccolo", "Flute", "Recorder", "Pan Flute",
        "Blown Bottle", "Shakuhachi", "Whistle", "Ocarina",
        // 81..88 Synth Lead
        "Lead 1 (square)", "Lead 2 (sawtooth)", "Lead 3 (calliope)", "Lead 4 (chiff)",
        "Lead 5 (charang)", "Lead 6 (voice)", "Lead 7 (fifths)", "Lead 8 (bass + lead)",
        // 89..96 Synth Pad
        "Pad 1 (new age)", "Pad 2 (warm)", "Pad 3 (polysynth)", "Pad 4 (choir)",
        "Pad 5 (bowed)", "Pad 6 (metallic)", "Pad 7 (halo)", "Pad 8 (sweep)",
        // 97..104 Synth Effects
        "FX 1 (rain)", "FX 2 (soundtrack)", "FX 3 (crystal)", "FX 4 (atmosphere)",
        "FX 5 (brightness)", "FX 6 (goblins)", "FX 7 (echoes)", "FX 8 (sci-fi)",
        // 105..112 Ethnic
        "Sitar", "Banjo", "Shamisen", "Koto",
        "Kalimba", "Bag pipe", "Fiddle", "Shanai",
        // 113..120 Percussive
        "Tinkle Bell", "Agogo", "Steel Drums", "Woodblock",
        "Taiko Drum", "Melodic Tom", "Synth Drum", "Reverse Cymbal",
        // 121..128 Sound Effects
        "Guitar Fret Noise", "Breath Noise", "Seashore", "Bird Tweet",
        "Telephone Ring", "Helicopter", "Applause", "Gunshot",
    )

    /** Returns the General MIDI program name for a 1-based [program] in `1..128`, or null if out of range. */
    fun gmProgramName(program: Int?): String? =
        if (program != null && program in 1..128) gmProgramNames[program - 1] else null

    /** Looks up a catalog entry by exact or parent-prefix MusicXML `<instrument-sound>` ID. */
    fun findBySoundId(soundId: String?): MusicXmlInstrumentEntry? {
        val clean = soundId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        entriesBySoundId[clean]?.let { return it }
        return entries.firstOrNull { entry ->
            val key = entry.soundId.lowercase()
            clean.startsWith("$key.") || key.startsWith("$clean.")
        }
    }

    /** Looks up the primary catalog entry whose `midiProgram` matches [program]. */
    fun findByMidiProgram(program: Int?): MusicXmlInstrumentEntry? {
        if (program == null || program !in 1..128) return null
        return entries.firstOrNull { it.midiProgram == program }
    }

    /**
     * Looks up a catalog entry matching both [soundId] and [midiProgram] when both are given
     * (to distinguish solo vs. section strings sharing the same `<instrument-sound>`),
     * falling back to [findBySoundId] or [findByMidiProgram].
     */
    fun findBySoundAndProgram(soundId: String?, midiProgram: Int?): MusicXmlInstrumentEntry? {
        val clean = soundId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (clean != null && midiProgram != null && midiProgram in 1..128) {
            entries.firstOrNull { it.soundId.equals(clean, ignoreCase = true) && it.midiProgram == midiProgram }
                ?.let { return it }
        }
        return findBySoundId(clean) ?: if (clean == null) findByMidiProgram(midiProgram) else null
    }

    // Ordered from more specific patterns to more general ones so e.g. "english horn" matches before "horn"
    // and "electric guitar" matches before "guitar".
    private val nameMatchRules: List<Pair<List<String>, String>> = listOf(
        listOf("string ensemble", "strings ensemble", "string section") to "strings.group",
        listOf("english horn", "cor anglais") to "wind.reed.english-horn",
        listOf("french horn", "horn") to "brass.french-horn",
        listOf("electric piano", "epiano", "rhodes", "wurlitzer") to "keyboard.piano.electric",
        listOf("harpsichord") to "keyboard.harpsichord",
        listOf("celesta") to "keyboard.celesta",
        listOf("organ") to "keyboard.organ.pipe",
        listOf("accordion") to "keyboard.accordion",
        listOf("piano", "pno", "grand") to "keyboard.piano",
        listOf("violin", "vln", "vn") to "strings.violin",
        listOf("viola", "vla", "va") to "strings.viola",
        listOf("cello", "violoncello", "vcl", "vc") to "strings.cello",
        listOf("contrabass", "double bass", "upright bass", "cb") to "strings.contrabass",
        listOf("electric guitar", "egtr") to "pluck.guitar.electric",
        listOf("steel guitar") to "pluck.guitar.steel-string",
        listOf("guitar", "gtr", "gt") to "pluck.guitar.nylon-string",
        listOf("bass guitar", "electric bass", "ebass") to "pluck.bass.electric",
        listOf("harp", "hrp") to "pluck.harp",
        listOf("banjo") to "pluck.banjo",
        listOf("piccolo", "picc") to "wind.flutes.flute.piccolo",
        listOf("flute", "flt", "fl") to "wind.flutes.flute",
        listOf("oboe", "ob") to "wind.reed.oboe",
        listOf("bassoon", "bsn", "fagott") to "wind.reed.bassoon",
        listOf("clarinet", "clar", "cl") to "wind.reed.clarinet.bflat",
        listOf("soprano sax") to "wind.reed.saxophone.soprano",
        listOf("baritone sax", "bari sax") to "wind.reed.saxophone.baritone",
        listOf("tenor sax") to "wind.reed.saxophone.tenor",
        listOf("alto sax", "sax") to "wind.reed.saxophone.alto",
        listOf("trumpet", "trp", "tpt", "tp") to "brass.trumpet.bflat",
        listOf("trombone", "trb", "tbn") to "brass.trombone",
        listOf("tuba", "tba") to "brass.tuba",
        listOf("timpani", "timp") to "drum.timpani",
        listOf("vibraphone", "vibes") to "pitched-percussion.vibraphone",
        listOf("marimba") to "pitched-percussion.marimba",
        listOf("xylophone", "xylo") to "pitched-percussion.xylophone",
        listOf("tubular bells", "chimes") to "pitched-percussion.tubular-bells",
        listOf("synth bass") to "synth.bass.1",
        listOf("synth pad", "pad") to "synth.pad.warm",
        listOf("synth square", "square") to "synth.tone.square",
        listOf("synth") to "synth.tone.sawtooth",
    )

    /**
     * Infers a catalog entry from an instrument's display [name] (handling suffixes/abbreviations such as
     * `"Violin1"` or `"Vln1"`), falling back to [instrumentType], [clef], and [staffCount].
     */
    fun inferFromInstrument(
        name: String,
        instrumentType: InstrumentType,
        clef: Clef,
        staffCount: Int,
    ): MusicXmlInstrumentEntry? {
        inferFromName(name)?.let { return it }

        val fallbackSoundId = when (instrumentType) {
            InstrumentType.BOWED_STRINGS -> when (clef) {
                Clef.ALTO -> "strings.viola"
                Clef.BASS -> "strings.cello"
                else -> "strings.violin"
            }
            InstrumentType.KEYBOARDS -> "keyboard.piano"
            InstrumentType.PLUCKED_STRINGS -> "pluck.guitar.nylon-string"
            InstrumentType.BRASS -> "brass.trumpet.bflat"
            InstrumentType.WOODWIND -> "wind.flutes.flute"
            InstrumentType.PERCUSSIVE -> "drum.timpani"
            InstrumentType.ELECTRONIC -> if (staffCount >= 2) "keyboard.piano" else "synth.tone.sawtooth"
        }
        return findBySoundId(fallbackSoundId)
    }

    /** Matches an instrument [name] (including trailing digits like `Violin1` or `Vln1`) against common names/abbreviations. */
    fun inferFromName(name: String): MusicXmlInstrumentEntry? {
        val normalized = name
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
        if (normalized.isEmpty()) return null

        // Split letters from trailing digits so "violin1" -> "violin 1", "vln1" -> "vln 1".
        val separatedDigits = normalized.replace(Regex("([a-z])([0-9])"), "$1 $2")
        val tokens = separatedDigits.split(' ').filter { it.isNotEmpty() }
        val phrase = tokens.joinToString(" ")

        for ((patterns, soundId) in nameMatchRules) {
            val matched = patterns.any { pattern ->
                if (' ' in pattern) {
                    phrase.contains(pattern)
                } else {
                    tokens.any { tok -> tok == pattern || (pattern.length >= 4 && tok.startsWith(pattern)) }
                }
            }
            if (matched) {
                return findBySoundId(soundId)
            }
        }
        return null
    }
}
