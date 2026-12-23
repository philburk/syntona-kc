package com.syntona.dataflow.editor

import com.softsynth.ksyn.voices.Articulation
import com.syntona.SyntonaVersion
import com.syntona.dataflow.editor.FileState
import androidx.compose.ui.geometry.Offset
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AutoDisableVoiceMode
import com.syntona.dataflow.model.autoDisableVoiceMode
import com.syntona.dataflow.model.CommandJack
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.isDefaultExponentialName
import com.syntona.dataflow.modules.CommentModule
import com.syntona.dataflow.modules.CommandModule
import com.syntona.dataflow.modules.KeyboardModule
import com.syntona.dataflow.modules.ScopeModule
import com.syntona.dataflow.modules.PatchModule
import com.syntona.dataflow.modules.PolyPatchModule
import com.syntona.dataflow.modules.VoicePatchModule
import com.syntona.dataflow.modules.InputModule
import com.syntona.dataflow.modules.OutputModule
import com.syntona.dataflow.modules.UnitGeneratorModule
import com.syntona.dataflow.modules.AudioInputModule
import com.syntona.dataflow.modules.AudioOutputModule
import com.syntona.dataflow.modules.AudioOutput2Module
import com.syntona.dataflow.modules.LinkModule
import com.syntona.dataflow.modules.KeyMatchModule
import com.syntona.dataflow.modules.KeyNotesModule
import com.syntona.dataflow.modules.DEFAULT_KEY_OFFSET
import com.syntona.dataflow.modules.MIN_KEY_OFFSET
import com.syntona.dataflow.modules.MAX_KEY_OFFSET
import com.syntona.dataflow.modules.MidiInModule
import com.syntona.dataflow.modules.MidiJackInModule
import com.syntona.dataflow.modules.MidiJackOutModule
import com.syntona.dataflow.modules.MidiOutModule
import com.syntona.dataflow.modules.LEGACY_KEY_BASE_PITCH
import com.syntona.dataflow.modules.MAX_KEY_OCTAVE
import com.syntona.dataflow.modules.MIN_KEY_OCTAVE
import com.syntona.dataflow.modules.PlayableKeys
import com.syntona.dataflow.modules.SEMITONES_PER_OCTAVE
import kotlin.math.round
import com.syntona.dataflow.modules.PianoRollModule
import com.syntona.dataflow.modules.PianoRollNote
import com.syntona.dataflow.score.Clef
import com.syntona.dataflow.score.DynamicMark
import com.syntona.dataflow.score.DynamicPlacement
import com.syntona.dataflow.score.InstrumentType
import com.syntona.dataflow.score.KeySignature
import com.syntona.dataflow.score.NoteDuration
import com.syntona.dataflow.score.NoteLetter
import com.syntona.dataflow.score.ScoreData
import com.syntona.dataflow.score.ScoreTechniqueMark
import com.syntona.dataflow.score.ScoreTechniqueMarking
import com.syntona.dataflow.score.ScoreDynamicMarking
import com.syntona.dataflow.score.ScoreEditing
import com.syntona.dataflow.score.ScoreInstrumentPart
import com.syntona.dataflow.score.ScoreItem
import com.syntona.dataflow.score.ScoreMeasure
import com.syntona.dataflow.score.ScoreModule
import com.syntona.dataflow.score.ScoreQuantizeGrid
import com.syntona.dataflow.score.ScoreRecordMode
import com.syntona.dataflow.score.ScoreTempoMarking
import com.syntona.dataflow.score.ScoreTuplet
import com.syntona.dataflow.score.SpelledPitch
import com.syntona.dataflow.score.TimeSignature
import com.syntona.dataflow.modules.Ratio
import com.syntona.dataflow.modules.KnobModule
import com.syntona.dataflow.modules.FaderModule
import com.syntona.dataflow.modules.MatchControlModule
import com.syntona.dataflow.modules.MatchControlSequentialModule
import com.syntona.dataflow.modules.XyPadModule
import com.syntona.dataflow.modules.SequenceModule
import com.syntona.dataflow.modules.StepValueModule
import com.syntona.dataflow.modules.ModuloSelectModule
import com.syntona.dataflow.modules.EquationModule
import com.syntona.dataflow.modules.ScaleModule
import com.syntona.dataflow.modules.BeatClockModule
import com.syntona.dataflow.modules.ChebyshevOscModule
import com.syntona.dataflow.modules.KSynInstrumentModule
import com.syntona.dataflow.modules.MixerModule
import com.syntona.dataflow.modules.TimelineModule
import com.syntona.dataflow.modules.TrackSection
import com.syntona.dataflow.modules.TrackType
import com.syntona.dataflow.modules.PatchTrack
import com.syntona.dataflow.modules.MessageTrack
import com.syntona.dataflow.modules.MessageSectionData
import com.syntona.dataflow.modules.TrackMessageEvent
import com.syntona.dataflow.modules.MidiTrack
import com.syntona.dataflow.modules.MidiSectionData
import com.syntona.dataflow.modules.AudioTrack
import com.syntona.dataflow.modules.AudioSectionData
import com.syntona.dataflow.modules.GridPatternModule
import com.syntona.dataflow.modules.GridCell
import com.syntona.dataflow.modules.GridDivision
import com.syntona.dataflow.modules.GridOutputMode
import com.syntona.dataflow.modules.RhythmSectionData
import com.syntona.dataflow.modules.RhythmTrack
import com.syntona.core.audio.AudioSettings
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.audio.writeWavFile
import com.softsynth.ksyn.util.SampleLoader
import com.syntona.util.SegmentedFloatArray
import com.syntona.dataflow.modules.FloatSampleModule
import com.syntona.dataflow.modules.SamplePlayerModule
import com.syntona.dataflow.modules.RecorderModule
import com.syntona.dataflow.modules.ClockDividerModule
import com.syntona.dataflow.modules.StepperModule
import com.syntona.dataflow.modules.PassModule
import com.syntona.dataflow.modules.EnvSegModule
import com.softsynth.ksyn.data.SegmentedEnvelope
import com.syntona.dataflow.registry.ModuleRegistry
import com.syntona.util.relativizePath
import com.syntona.util.resolvePath

/** Position/size (in dp) of the root patch's own MDI window, which has no module entry of its own. */
data class RootWindowGeometry(val x: Float?, val y: Float?, val width: Float?, val height: Float?)

object GraphSerializer {

    /**
     * Names and writes the WAV files for one save. Audio tracks store their file name in the patch,
     * so a section keeps the same file across saves and reloads; the counter only names sections
     * that have no file yet or whose name another section in this document already claimed, which
     * is what copying a timeline or a section produces.
     */
    private class AudioSaveContext(val basePath: String?, val writeFiles: Boolean) {
        /** Each document keeps its audio in its own folder, so documents sharing a folder cannot collide. */
        private val folder: String = "audio/" + (basePath?.let { documentName(it) } ?: "patch")
        private val claimedNames = mutableSetOf<String>()
        private val namesByClip = mutableMapOf<AudioSectionData, String>()
        private var nextIndex = 1

        /** True once this clip's file has been named in this save, i.e. a section already wrote it. */
        fun isAlreadySaved(data: AudioSectionData): Boolean = namesByClip.containsKey(data)

        /** The name to save this section's audio under, keeping the one it already has when possible. */
        fun claimName(data: AudioSectionData): String {
            // Sections sharing one clip share its file
            namesByClip[data]?.let { return it }
            val existing = data.wavFileName
            if (existing != null && existing.startsWith("$folder/") && claimedNames.add(existing)) {
                namesByClip[data] = existing
                return existing
            }
            // No name yet, taken by another section, or belonging to another document
            while (true) {
                val name = "$folder/take_${nextIndex++}.wav"
                if (claimedNames.add(name)) {
                    namesByClip[data] = name
                    return name
                }
            }
        }

        private fun documentName(path: String): String {
            val fileName = path.replace('\\', '/').substringAfterLast('/')
            val stem = fileName.substringBeforeLast('.', fileName).ifBlank { "patch" }
            return stem.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
        }
    }

    fun serialize(
        graphState: GraphState,
        modules: List<Module>,
        density: Float = 1f,
        rootWindowX: Float? = null,
        rootWindowY: Float? = null,
        rootWindowWidth: Float? = null,
        rootWindowHeight: Float? = null,
        basePath: String? = null,
        writeAudioFiles: Boolean = true
    ): String {
        val raw = buildRawJson(graphState, modules, density, basePath, writeAudioFiles)
        val parsedRoot = try { JsonParser(raw).parse() as? JsonValue.Obj } catch (_: Exception) { null }
            ?: return prettyPrintJson(raw)
        val merged = LinkedHashMap<String, JsonValue>()
        merged["version"] = JsonValue.Str(SyntonaVersion.toString())
        merged["versionCode"] = JsonValue.Num(SyntonaVersion.code.toDouble())
        merged.putAll(parsedRoot.map)
        rootWindowX?.takeIf { it.isFinite() }?.let { merged["windowX"] = JsonValue.Num(it.toDouble()) }
        rootWindowY?.takeIf { it.isFinite() }?.let { merged["windowY"] = JsonValue.Num(it.toDouble()) }
        rootWindowWidth?.takeIf { it.isFinite() }?.let { merged["windowWidth"] = JsonValue.Num(it.toDouble()) }
        rootWindowHeight?.takeIf { it.isFinite() }?.let { merged["windowHeight"] = JsonValue.Num(it.toDouble()) }
        return JsonValue.Obj(merged).stringify(0)
    }

    /** Strips all non-string formatting whitespace from a JSON string. */
    fun minifyJson(json: String): String {
        val sb = StringBuilder(json.length)
        var inString = false
        var i = 0
        while (i < json.length) {
            val c = json[i]
            if (c == '"') {
                inString = !inString
                sb.append(c)
            } else if (inString) {
                if (c == '\\') {
                    sb.append(c)
                    if (i + 1 < json.length) {
                        i++
                        sb.append(json[i])
                    }
                } else {
                    sb.append(c)
                }
            } else {
                if (!c.isWhitespace()) {
                    sb.append(c)
                }
            }
            i++
        }
        return sb.toString()
    }

    /** Reads the root patch window's saved geometry, if any, without touching module data. */
    fun readRootWindowGeometry(json: String): RootWindowGeometry? {
        val root = try { JsonParser(json).parse() as? JsonValue.Obj } catch (_: Exception) { null } ?: return null
        val x = (root.map["windowX"] as? JsonValue.Num)?.value?.toFloat()
        val y = (root.map["windowY"] as? JsonValue.Num)?.value?.toFloat()
        val w = (root.map["windowWidth"] as? JsonValue.Num)?.value?.toFloat()
        val h = (root.map["windowHeight"] as? JsonValue.Num)?.value?.toFloat()
        if (x == null && y == null && w == null && h == null) return null
        return RootWindowGeometry(x, y, w, h)
    }



    fun serializePatch(
        patch: PatchModule,
        density: Float = 1f,
        basePath: String? = null,
        writeAudioFiles: Boolean = true
    ): String = serializePatchRaw(patch, density, basePath, null, writeAudioFiles)

    /** [parentAudioContext] is passed when this patch is part of a larger save, e.g. a patch track. */
    private fun serializePatchRaw(
        patch: PatchModule,
        density: Float,
        basePath: String?,
        parentAudioContext: AudioSaveContext?,
        writeAudioFiles: Boolean = true
    ): String {
        val effectiveBasePath = basePath ?: patch.filePath ?: FileState.currentFilePath
        val raw = buildRawJson(
            patch.graphState, patch.graphState.modules.toList(), density, effectiveBasePath,
            parentAudioContext?.writeFiles ?: writeAudioFiles, parentAudioContext
        )
        val parsed = try { JsonParser(raw).parse() as? JsonValue.Obj } catch (_: Exception) { null }
            ?: return raw
        val merged = LinkedHashMap<String, JsonValue>()
        merged["version"] = JsonValue.Str(SyntonaVersion.toString())
        merged["versionCode"] = JsonValue.Num(SyntonaVersion.code.toDouble())
        val resolvedType = ModuleRegistry.getBundlePath(patch.type) ?: patch.type
        merged["type"] = JsonValue.Str(resolvedType)
        if (patch is PolyPatchModule) {
            merged["maxVoices"] = JsonValue.Num(patch.maxVoices.toDouble())
            if (patch.isStereo) {
                merged["isStereo"] = JsonValue.Bool(true)
            }
        }
        if (patch.title.isNotBlank()) merged["title"] = JsonValue.Str(patch.title)
        if (patch.composer.isNotBlank()) merged["composer"] = JsonValue.Str(patch.composer)
        if (patch.date.isNotBlank()) merged["date"] = JsonValue.Str(patch.date)
        patch.windowX?.takeIf { it.isFinite() }?.let { merged["windowX"] = JsonValue.Num(it.toDouble()) }
        patch.windowY?.takeIf { it.isFinite() }?.let { merged["windowY"] = JsonValue.Num(it.toDouble()) }
        patch.windowWidth?.takeIf { it.isFinite() }?.let { merged["windowWidth"] = JsonValue.Num(it.toDouble()) }
        patch.windowHeight?.takeIf { it.isFinite() }?.let { merged["windowHeight"] = JsonValue.Num(it.toDouble()) }
        merged["patch"] = parsed
        return JsonValue.Obj(merged).stringify(0)
    }

    // Builds compact JSON. Recursive PatchModule calls stay on this raw path so only the
    // outermost serialize() call pays for the parse+pretty-print pass.
    private fun buildRawJson(
        graphState: GraphState,
        modules: List<Module>,
        density: Float,
        basePath: String? = null,
        writeAudioFiles: Boolean = true,
        parentAudioContext: AudioSaveContext? = null
    ): String = buildString {
        val effectiveBasePath = basePath ?: graphState.parentPatch?.filePath ?: FileState.currentFilePath
        // Shared with nested patches so that every section in one document gets a distinct file
        val audioContext = parentAudioContext ?: AudioSaveContext(effectiveBasePath, writeAudioFiles)
        val internalConns = graphState.connections.filter { conn ->
            modules.any { it === conn.output.module } &&
            modules.any { it === conn.input.module }
        }
        append("{\"modules\":[")
        modules.forEachIndexed { i, module ->
            if (i > 0) append(",")
            val pos = graphState.modulePositions[module] ?: Offset.Zero
            val xDpStr = formatDpCoordinate(pos.x)
            val yDpStr = formatDpCoordinate(pos.y)
            val resolvedType = ModuleRegistry.getBundlePath(module.type) ?: module.type
            append("{\"id\":$i,\"type\":\"${resolvedType.jsonEscape}\",\"name\":\"${module.name.jsonEscape}\"")
            append(",\"x\":$xDpStr,\"y\":$yDpStr")
            // Every editable jack is written out. Deciding what to omit by comparing against
            // hardcoded defaults does not work: modules override min/max/kickable in their own
            // constructors, and a missing field on load means "keep the module's own default",
            // so anything omitted that does not match is silently lost. Redundant fields cost
            // almost nothing once the file is compressed for sharing.
            if (module is InputModule) {
                val jackName = module.name
                val min = module.patchJack?.min ?: module.defaultMin
                val max = module.patchJack?.max ?: module.defaultMax
                val kickable = module.patchJack?.isKickable ?: module.defaultIsKickable
                val integer = module.patchJack?.isInteger ?: module.defaultIsInteger
                val exponential = module.patchJack?.isExponential ?: module.defaultIsExponential
                val fields = mutableListOf<String>()
                val holdsValue = module.hasValue || (module.patchJack != null && module.patchJack?.lastMessage is Message.FloatValue)
                if (holdsValue) {
                    val v = module.patchJack?.getValue() ?: module.defaultValue
                    fields.add("\"v\":${formatJsonNumber(v)}")
                }
                fields.add("\"min\":${formatJsonNumber(min)}")
                fields.add("\"max\":${formatJsonNumber(max)}")
                fields.add("\"kickable\":$kickable")
                if (integer) fields.add("\"integer\":true")
                if (exponential) {
                    fields.add("\"exponential\":true")
                } else if (isDefaultExponentialName(jackName)) {
                    fields.add("\"exponential\":false")
                }
                append(",\"jacks\":{\"${jackName.jsonEscape}\":{")
                append(fields.joinToString(","))
                append("}}")
            } else if (module is AudioInputModule) {
                val jackName = module.name
                val min = module.patchJack?.min ?: module.defaultMin
                val max = module.patchJack?.max ?: module.defaultMax
                val kickable = module.patchJack?.isKickable ?: module.defaultIsKickable
                val add = module.patchJack?.isValueAdded ?: module.defaultAdd
                val integer = module.patchJack?.isInteger ?: module.defaultIsInteger
                val exponential = module.patchJack?.isExponential ?: module.defaultIsExponential
                val fields = mutableListOf<String>()
                val holdsValue = module.hasValue || (module.patchJack != null && module.patchJack?.lastMessage is Message.FloatValue)
                if (holdsValue) {
                    val v = module.patchJack?.getValue() ?: module.defaultValue
                    fields.add("\"v\":${formatJsonNumber(v)}")
                }
                fields.add("\"min\":${formatJsonNumber(min)}")
                fields.add("\"max\":${formatJsonNumber(max)}")
                fields.add("\"kickable\":$kickable")
                fields.add("\"add\":$add")
                if (integer) fields.add("\"integer\":true")
                if (exponential) {
                    fields.add("\"exponential\":true")
                } else if (isDefaultExponentialName(jackName)) {
                    fields.add("\"exponential\":false")
                }
                append(",\"jacks\":{\"${jackName.jsonEscape}\":{")
                append(fields.joinToString(","))
                append("}}")
            } else {
                val valueJacks = module.inputs.filter { it !is CommandJack }
                if (valueJacks.isNotEmpty()) {
                    append(",\"jacks\":{")
                    valueJacks.forEachIndexed { j, jack ->
                        if (j > 0) append(",")
                        append("\"${jack.name.jsonEscape}\":{")
                        val fields = mutableListOf<String>()
                        // "v" is restored by delivering a message, which fires execute() on a kickable
                        // jack. Only jacks that actually hold a value get one, so loading a patch does
                        // not trigger modules that were merely sitting there.
                        val holdsValue = jack.lastMessage is Message.FloatValue ||
                            jack is AudioInputJack ||
                            ((module is KnobModule || module is FaderModule) && jack.name == "in") ||
                            (module is XyPadModule && (jack.name == "x" || jack.name == "y")) ||
                            (module is MatchControlModule && jack === module.valueIn) ||
                            (module is MatchControlSequentialModule && jack in module.stepInputs) ||
                            (module is SequenceModule && jack.name.startsWith("in") &&
                                jack.name.substring(2).toIntOrNull() != null)
                        val v = if (module is XyPadModule) {
                            if (jack.name == "x") module.x else module.y
                        } else if (module is MixerModule && jack.name.startsWith("gain")) {
                            val idx = jack.name.substring(4).toIntOrNull()
                            if (idx != null && idx in 0 until module.numInputs) module.getChannelGain(idx) else jack.getValue()
                        } else {
                            jack.getValue()
                        }
                        if (holdsValue) fields.add("\"v\":${formatJsonNumber(v)}")
                        fields.add("\"min\":${formatJsonNumber(jack.min)}")
                        fields.add("\"max\":${formatJsonNumber(jack.max)}")
                        fields.add("\"kickable\":${jack.isKickable}")
                        if (jack.isInteger) fields.add("\"integer\":true")
                        if (jack.isExponential) {
                            fields.add("\"exponential\":true")
                        } else if (isDefaultExponentialName(jack.name)) {
                            fields.add("\"exponential\":false")
                        }
                        if (jack is AudioInputJack) fields.add("\"add\":${jack.isValueAdded}")
                        append(fields.joinToString(","))
                        append("}")
                    }
                    append("}")
                }
            }
            if (module is CommentModule) {
                append(",\"text\":\"${module.text.jsonEscape}\"")
                append(",\"w\":${formatJsonNumber(module.width)},\"h\":${formatJsonNumber(module.height)}")
            }
            if (module is XyPadModule) {
                append(",\"w\":${formatJsonNumber(module.width)},\"h\":${formatJsonNumber(module.height)}")
            }
            if (module is EquationModule) {
                append(",\"equation\":\"${module.equation.jsonEscape}\"")
                append(",\"w\":${formatJsonNumber(module.width)},\"h\":${formatJsonNumber(module.height)}")
            }
            if (module is ScaleModule) {
                append(",\"scale\":\"${module.scaleString.jsonEscape}\"")
            }
            if (module is KeyboardModule) {
                append(",\"w\":${formatJsonNumber(module.width)},\"h\":${formatJsonNumber(module.height)}")
            }
            if (module is ScopeModule) {
                append(",\"w\":${formatJsonNumber(module.width)},\"h\":${formatJsonNumber(module.height)}")
            }
            if (module is LinkModule) {
                append(",\"filePath\":\"${relativizePath(module.filePath, effectiveBasePath).jsonEscape}\"")
                append(",\"buttonText\":\"${module.buttonText.jsonEscape}\"")
            }
            if (module is KeyMatchModule) {
                append(",\"keyChar\":\"${module.keyChar.toString().jsonEscape}\"")
            }
            if (module is MidiInModule) {
                append(",\"device\":\"${module.deviceName.jsonEscape}\"")
                append(",\"channelFilter\":${module.channelFilter}")
            }
            if (module is MidiOutModule) {
                append(",\"device\":\"${module.deviceName.jsonEscape}\"")
                append(",\"channel\":${module.channel}")
            }
            if (module is BeatClockModule) {
                append(",\"division\":\"${module.division.jsonEscape}\"")
            }
            if (module is ChebyshevOscModule) {
                append(",\"order\":${module.order}")
            }
            if (module is KSynInstrumentModule && module.presetName.isNotEmpty()) {
                append(",\"preset\":\"${module.presetName.jsonEscape}\"")
            }
            if (module is MixerModule) {
                if ((0 until module.numInputs).any { module.isChannelMuted(it) }) {
                    val mutedStr = (0 until module.numInputs).joinToString(",") { "${module.isChannelMuted(it)}" }
                    append(",\"muted\":[$mutedStr]")
                }
                if ((0 until module.numInputs).any { module.isChannelSoloed(it) }) {
                    val soloedStr = (0 until module.numInputs).joinToString(",") { "${module.isChannelSoloed(it)}" }
                    append(",\"soloed\":[$soloedStr]")
                }
            }
            if (module is TimelineModule) {
                append(",\"width\":${formatJsonNumber(module.width)}")
                append(",\"maxTime\":${formatJsonNumber(module.maxTime)}")
                append(",\"loopStart\":${formatJsonNumber(module.loopStart)}")
                append(",\"loopEnd\":${formatJsonNumber(module.loopEnd)}")
                append(",\"loopMode\":${module.loopMode}")
                append(",\"zoom\":${formatJsonNumber(module.zoom)}")
                append(",\"seekTime\":${formatJsonNumber(module.seekTime)}")
                append(",\"triggers\":[")
                module.triggers.forEachIndexed { i, trig ->
                    if (i > 0) append(",")
                    append("{\"id\":${trig.id},\"time\":${formatJsonNumber(trig.time)},\"jack\":\"${trig.outputJack.name.jsonEscape}\"}")
                }
                append("]")
                append(",\"tracks\":[")
                module.tracks.filterIsInstance<AudioTrack>().forEach { it.flushPendingRecordStop() }
                module.tracks.forEachIndexed { ti, track ->
                    if (ti > 0) append(",")
                    append("{\"id\":${track.id},\"type\":\"${track.type.name}\",\"name\":\"${track.name.jsonEscape}\"")
                    append(",\"muted\":${track.isMuted},\"soloed\":${track.isSoloed}")
                    append(",\"armed\":${track.isRecordArmed},\"monitored\":${track.isInputMonitored}")
                    if (track is MidiTrack) {
                        append(",\"noteMode\":\"${track.noteOutputMode.name}\"")
                    }
                    if (track is RhythmTrack) {
                        val cfg = track.rowConfig
                        append(",\"division\":\"${track.division.name}\"")
                        append(",\"mode\":\"${cfg.outputMode.name}\"")
                        append(",\"pitch\":${formatJsonNumber(cfg.defaultPitch)}")
                        append(",\"velocity\":${formatJsonNumber(cfg.defaultVelocity)}")
                        append(",\"minPitch\":${formatJsonNumber(cfg.minPitch)}")
                        append(",\"maxPitch\":${formatJsonNumber(cfg.maxPitch)}")
                        append(",\"gate\":${formatJsonNumber(cfg.noteGateFraction)}")
                        append(",\"cc\":${cfg.ccNumber}")
                        append(",\"min\":${formatJsonNumber(cfg.minValue)}")
                        append(",\"max\":${formatJsonNumber(cfg.maxValue)}")
                        append(",\"int\":${cfg.isInteger}")
                        append(",\"exp\":${cfg.isExponential}")
                    }
                    track.inputJack?.let { append(",\"inJack\":\"${it.name.jsonEscape}\"") }
                    track.outputJack?.let { append(",\"outJack\":\"${it.name.jsonEscape}\"") }
                    if (track is PatchTrack) {
                        val patchJson = serializePatchRaw(track.patch, density, effectiveBasePath, audioContext)
                        append(",\"patch\":$patchJson")
                        // Saved so connections keep matching, whatever order the jacks were made in
                        append(",\"outJacks\":[")
                        track.outputJackNamesInOrder().forEachIndexed { oi, names ->
                            if (oi > 0) append(",")
                            append("[")
                            names.forEachIndexed { ni, jackName ->
                                if (ni > 0) append(",")
                                append("\"${jackName.jsonEscape}\"")
                            }
                            append("]")
                        }
                        append("]")
                    }
                    append(",\"sections\":[")
                    track.sections.forEachIndexed { si, sec ->
                        if (si > 0) append(",")
                        append("{\"id\":${sec.id},\"start\":${formatJsonNumber(sec.start)},\"duration\":${formatJsonNumber(sec.duration)},\"repeats\":${sec.repeats},\"name\":\"${sec.name.jsonEscape}\"")
                        val msgData = sec.data as? MessageSectionData
                        if (msgData != null) {
                            append(",\"min\":${formatJsonNumber(msgData.min)},\"max\":${formatJsonNumber(msgData.max)}")
                            append(",\"events\":[")
                            msgData.events.forEachIndexed { ei, ev ->
                                if (ei > 0) append(",")
                                append("{\"time\":${formatJsonNumber(ev.time)},\"value\":${formatJsonNumber(ev.value)}}")
                            }
                            append("]")
                        }
                        val midiData = sec.data as? MidiSectionData
                        if (midiData != null) {
                            append(",\"notes\":[")
                            midiData.pianoRoll.notes.forEachIndexed { ni, n ->
                                if (ni > 0) append(",")
                                append("[${n.id},${n.startTicks},${n.durationTicks},${n.parentId},${n.ratio.n},${n.ratio.d},${formatJsonNumber(n.rootPitch)},${formatJsonNumber(n.amplitude)}]")
                            }
                            append("]")
                            if (midiData.voiceEvents.isNotEmpty()) {
                                append(",\"voiceEvents\":[")
                                midiData.voiceEvents.forEachIndexed { vi, ve ->
                                    if (vi > 0) append(",")
                                    append("[${formatJsonNumber(ve.time)},\"${ve.opcode.name}\",${ve.tag},${formatJsonNumber(ve.value)},${formatJsonNumber(ve.extra)}]")
                                }
                                append("]")
                            }
                        }
                        val audioData = sec.data as? AudioSectionData
                        if (audioData != null) {
                            val rec = audioData.recording
                            if (audioData.isAliasFor(sec)) {
                                append(",\"audioAlias\":true")
                            }
                            if (rec != null && rec.length > 0 && audioContext.writeFiles && !effectiveBasePath.isNullOrBlank()) {
                                val alreadySaved = audioContext.isAlreadySaved(audioData)
                                val wavRel = audioContext.claimName(audioData)
                                audioData.wavFileName = wavRel
                                val absWavPath = resolvePath(wavRel, effectiveBasePath)
                                // Only write audio that is new, re-recorded, renamed, or going to a new
                                // location, and only once for a clip several sections share
                                if (!alreadySaved && (audioData.needsWavWrite || audioData.savedWavPath != absWavPath)) {
                                    try {
                                        val count = rec.length
                                        val samples = FloatArray(count)
                                        rec.read(0, samples, 0, count)
                                        val sRate = if (rec.frameRate > 0.0) rec.frameRate.toInt() else SynthKSyn.synth.frameRate
                                        writeWavFile(absWavPath, samples, sRate, 1)
                                        audioData.savedWavPath = absWavPath
                                        audioData.needsWavWrite = false
                                    } catch (e: Exception) {
                                        println("Failed to write audio track WAV to $absWavPath: ${e.message}")
                                    }
                                }
                                append(",\"wavFile\":\"${wavRel.jsonEscape}\"")
                            } else if (audioData.wavFileName != null) {
                                append(",\"wavFile\":\"${audioData.wavFileName!!.jsonEscape}\"")
                            }
                        }
                        val rhythmData = sec.data as? RhythmSectionData
                        if (rhythmData != null && rhythmData.cellsByTick.isNotEmpty()) {
                            append(",\"cells\":[")
                            rhythmData.cellsByTick.entries.sortedBy { it.key }.forEachIndexed { ci, (tick, cell) ->
                                if (ci > 0) append(",")
                                append("[$tick,${cell.enabled},${formatJsonNumber(cell.velocity)},${formatJsonNumber(cell.pitch)},${formatJsonNumber(cell.ccValue)},${formatJsonNumber(cell.rawValue)}]")
                            }
                            append("]")
                        }
                        append("}")
                    }
                    append("]}")
                }
                append("]")
            }
            if (module is KeyNotesModule) {
                append(",\"row1Keys\":\"${module.row1Keys.jsonEscape}\"")
                append(",\"row2Keys\":\"${module.row2Keys.jsonEscape}\"")
                append(",\"row3Keys\":\"${module.row3Keys.jsonEscape}\"")
                append(",\"row4Keys\":\"${module.row4Keys.jsonEscape}\"")
            }
            if (module is PianoRollModule) {
                append(",\"noteMode\":\"${module.noteOutputMode.name}\"")
                append(",\"playStart\":${module.playStartTicks}")
                module.windowX?.takeIf { it.isFinite() }?.let { append(",\"windowX\":${formatJsonNumber(it)}") }
                module.windowY?.takeIf { it.isFinite() }?.let { append(",\"windowY\":${formatJsonNumber(it)}") }
                module.windowWidth?.takeIf { it.isFinite() }?.let { append(",\"windowWidth\":${formatJsonNumber(it)}") }
                module.windowHeight?.takeIf { it.isFinite() }?.let { append(",\"windowHeight\":${formatJsonNumber(it)}") }
                append(",\"notes\":[")
                module.notes.forEachIndexed { j, n ->
                    if (j > 0) append(",")
                    append("[${n.id},${n.startTicks},${n.durationTicks},${n.parentId},${n.ratio.n},${n.ratio.d},${formatJsonNumber(n.rootPitch)},${formatJsonNumber(n.amplitude)}]")
                }
                append("]")
            }
            if (module is ScoreModule) {
                append(",\"clef\":\"${module.scoreData.clef.name}\"")
                append(",\"key\":\"${module.scoreData.keySignature.name}\"")
                append(",\"timeNum\":${module.scoreData.timeSignature.numerator}")
                append(",\"timeDen\":${module.scoreData.timeSignature.denominator}")
                val openingTempo = module.scoreData.tempo
                if (openingTempo != ScoreTempoMarking.DEFAULT) {
                    append(",\"tempoBpm\":${formatJsonNumber(openingTempo.bpm)}")
                    if (openingTempo.beatUnit != NoteDuration.QUARTER) {
                        append(",\"tempoBeatUnit\":\"${openingTempo.beatUnit.name}\"")
                    }
                    if (openingTempo.isDotted) {
                        append(",\"tempoDotted\":true")
                    }
                }
                if (!module.autoFillRests) {
                    append(",\"autoFillRests\":false")
                }
                if (module.loopMode) {
                    append(",\"loopMode\":true")
                }
                if (module.loopStartMeasure != 0) {
                    append(",\"loopStartMeasure\":${module.loopStartMeasure}")
                }
                if (module.loopEndMeasure != ScoreModule.DEFAULT_LOOP_END_MEASURE) {
                    append(",\"loopEndMeasure\":${module.loopEndMeasure}")
                }
                if (module.loopLockedOffsets.isNotEmpty()) {
                    append(",\"loopLockedOffsets\":[${module.loopLockedOffsets.sorted().joinToString(",")}]")
                }
                if (module.recordMode != ScoreRecordMode.REPLACE) {
                    append(",\"recordMode\":\"${module.recordMode.name}\"")
                }
                if (module.recordLatencyMs != 0.0) {
                    append(",\"recordLatencyMs\":${formatJsonNumber(module.recordLatencyMs)}")
                }
                if (module.recordQuantizeGrid != ScoreQuantizeGrid.SIXTEENTH) {
                    append(",\"recordQuantizeGrid\":\"${module.recordQuantizeGrid.name}\"")
                }
                if (!module.recordDetectTriplets) {
                    append(",\"recordDetectTriplets\":false")
                }
                module.windowX?.takeIf { it.isFinite() }?.let { append(",\"windowX\":${formatJsonNumber(it)}") }
                module.windowY?.takeIf { it.isFinite() }?.let { append(",\"windowY\":${formatJsonNumber(it)}") }
                module.windowWidth?.takeIf { it.isFinite() }?.let { append(",\"windowWidth\":${formatJsonNumber(it)}") }
                module.windowHeight?.takeIf { it.isFinite() }?.let { append(",\"windowHeight\":${formatJsonNumber(it)}") }
                append(",\"measures\":")
                appendScoreMeasuresJson(module.scoreData.measures)
                val instruments = module.scoreData.instruments
                val hasMultiOrCustomInstrument = instruments.size > 1 || instruments.any { inst ->
                    inst.name != ScoreInstrumentPart.DEFAULT_NAME ||
                        inst.instrumentType != ScoreInstrumentPart.DEFAULT_TYPE ||
                        inst.minMidiPitch != ScoreInstrumentPart.DEFAULT_MIN_MIDI ||
                        inst.maxMidiPitch != ScoreInstrumentPart.DEFAULT_MAX_MIDI ||
                        inst.staffCount != 1 ||
                        inst.jackName != ScoreInstrumentPart.DEFAULT_JACK_NAME ||
                        inst.isMuted ||
                        inst.isSoloed ||
                        inst.isInputMonitored ||
                        inst.musicXmlSound != null ||
                        inst.midiProgram != null ||
                        inst.id != "inst-1"
                }
                if (hasMultiOrCustomInstrument) {
                    append(",\"instruments\":[")
                    instruments.forEachIndexed { instIdx, inst ->
                        if (instIdx > 0) append(",")
                        append("{\"id\":\"${inst.id.jsonEscape}\"")
                        append(",\"name\":\"${inst.name.jsonEscape}\"")
                        append(",\"jackName\":\"${inst.jackName.jsonEscape}\"")
                        append(",\"type\":\"${inst.instrumentType.name}\"")
                        append(",\"minMidi\":${inst.minMidiPitch}")
                        append(",\"maxMidi\":${inst.maxMidiPitch}")
                        append(",\"staffCount\":${inst.staffCount}")
                        append(",\"clef\":\"${inst.clef.name}\"")
                        append(",\"lowerClef\":\"${inst.lowerClef.name}\"")
                        if (inst.isMuted) append(",\"muted\":true")
                        if (inst.isSoloed) append(",\"soloed\":true")
                        if (inst.isInputMonitored) append(",\"monitored\":true")
                        inst.musicXmlSound?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            append(",\"musicXmlSound\":\"${it.jsonEscape}\"")
                        }
                        inst.midiProgram?.takeIf { it in 1..128 }?.let {
                            append(",\"midiProgram\":$it")
                        }
                        append(",\"measures\":")
                        appendScoreMeasuresJson(inst.measures)
                        if (inst.staffCount >= 2) {
                            append(",\"lowerMeasures\":")
                            appendScoreMeasuresJson(inst.lowerMeasures)
                        }
                        append("}")
                    }
                    append("]")
                }
            }
            if (module is EnvSegModule) {
                val env = module.envelope
                val data = DoubleArray(env.numFrames * 2)
                env.read(data)
                val dataJson = data.joinToString(prefix = "[", postfix = "]") { formatJsonNumber(it) }
                append(",\"envData\":$dataJson")
                append(",\"sustainBegin\":${env.sustainBegin}")
                append(",\"sustainEnd\":${env.sustainEnd}")
                append(",\"releaseBegin\":${env.releaseBegin}")
                append(",\"releaseEnd\":${env.releaseEnd}")
            }
            module.autoDisableVoiceMode?.takeIf { it != AutoDisableVoiceMode.AUTO }?.let { mode ->
                append(",\"autoDisableVoice\":\"${mode.name}\"")
            }
            if (module is PolyPatchModule) {
                append(",\"maxVoices\":${module.maxVoices}")
                if (module.isStereo) {
                    append(",\"isStereo\":true")
                }
            }
            if (module is StepValueModule) {
                append(",\"stepValues\":[")
                module.values.forEachIndexed { idx, strVal ->
                    if (idx > 0) append(",")
                    append("\"${strVal.jsonEscape}\"")
                }
                append("]")
            }
            if (module is GridPatternModule) {
                append(",\"activePattern\":${module.activePatternIndex}")
                module.editPatternIndex?.let { append(",\"editPattern\":$it") }
                append(",\"quantizeSwitch\":${module.quantizePatternSwitch}")
                append(",\"rows\":[")
                module.rowConfigs.forEachIndexed { r, cfg ->
                    if (r > 0) append(",")
                    append("{\"label\":\"${cfg.label.jsonEscape}\"")
                    append(",\"mode\":\"${cfg.outputMode.name}\"")
                    append(",\"pitch\":${formatJsonNumber(cfg.defaultPitch)}")
                    append(",\"velocity\":${formatJsonNumber(cfg.defaultVelocity)}")
                    append(",\"minPitch\":${formatJsonNumber(cfg.minPitch)}")
                    append(",\"maxPitch\":${formatJsonNumber(cfg.maxPitch)}")
                    append(",\"durMs\":${formatJsonNumber(cfg.noteDurationMs)}")
                    append(",\"cc\":${cfg.ccNumber}")
                    append(",\"min\":${formatJsonNumber(cfg.minValue)}")
                    append(",\"max\":${formatJsonNumber(cfg.maxValue)}")
                    append(",\"int\":${cfg.isInteger}")
                    append(",\"exp\":${cfg.isExponential}}")
                }
                append("]")
                append(",\"patterns\":[")
                for (p in 0 until GridPatternModule.NUM_PATTERNS) {
                    if (p > 0) append(",")
                    append("[")
                    var firstCell = true
                    for (r in 0 until module.rows) {
                        val defaultCell = module.rowConfigs[r].defaultCell(enabled = false)
                        for (c in 0 until module.cols) {
                            val cell = module.getCell(r, c, p)
                            if (cell != defaultCell) {
                                if (!firstCell) append(",")
                                firstCell = false
                                append("[$r,$c,${cell.enabled},${formatJsonNumber(cell.velocity)},${formatJsonNumber(cell.pitch)},${formatJsonNumber(cell.ccValue)},${formatJsonNumber(cell.rawValue)}]")
                            }
                        }
                    }
                    append("]")
                }
                append("]")
            }
            if (module is FloatSampleModule) {
                module.filePath?.let { append(",\"filePath\":\"${relativizePath(it, effectiveBasePath).jsonEscape}\"") }
            }
            if (module is SamplePlayerModule) {
                module.filePath?.let { append(",\"filePath\":\"${relativizePath(it, effectiveBasePath).jsonEscape}\"") }
            }
            if (module is RecorderModule) {
                module.filePath?.let { append(",\"filePath\":\"${relativizePath(it, effectiveBasePath).jsonEscape}\"") }
            }
            // Recursively embed patch contents so jacks are restored on paste/load
            if (module is PatchModule) {
                module.windowX?.takeIf { it.isFinite() }?.let { append(",\"windowX\":${formatJsonNumber(it)}") }
                module.windowY?.takeIf { it.isFinite() }?.let { append(",\"windowY\":${formatJsonNumber(it)}") }
                module.windowWidth?.takeIf { it.isFinite() }?.let { append(",\"windowWidth\":${formatJsonNumber(it)}") }
                module.windowHeight?.takeIf { it.isFinite() }?.let { append(",\"windowHeight\":${formatJsonNumber(it)}") }
                append(",\"windowOpen\":${module.isWindowOpen}")
                val rPath = module.resourcePath
                val fPath = module.filePath
                if (rPath != null) {
                    append(",\"resourcePath\":\"${rPath.jsonEscape}\"")
                }
                if (fPath != null) {
                    append(",\"filePath\":\"${relativizePath(fPath, effectiveBasePath).jsonEscape}\"")
                }
                if (fPath != null && !module.isModified) {
                    // referenced external file
                } else {
                    append(",\"patch\":")
                    append(
                        buildRawJson(
                            module.graphState, module.graphState.modules.toList(), density,
                            module.filePath ?: effectiveBasePath, writeAudioFiles, audioContext
                        )
                    )
                }
            }
            append("}")
        }
        append("],\"connections\":[")
        internalConns.forEachIndexed { i, conn ->
            if (i > 0) append(",")
            val fromIdx = modules.indexOfFirst { it === conn.output.module }
            val toIdx = modules.indexOfFirst { it === conn.input.module }
            append("{\"from\":$fromIdx,\"fromJack\":\"${conn.output.name.jsonEscape}\"")
            append(",\"to\":$toIdx,\"toJack\":\"${conn.input.name.jsonEscape}\"}")
        }
        append("]}")
    }

    private fun StringBuilder.appendScoreMeasuresJson(measures: List<ScoreMeasure>) {
        append("[")
        measures.forEachIndexed { mIdx, measure ->
            if (mIdx > 0) append(",")
            append("{\"num\":${measure.number}")
            measure.keySignature?.let { append(",\"key\":\"${it.name}\"") }
            measure.timeSignature?.let {
                append(",\"timeNum\":${it.numerator},\"timeDen\":${it.denominator}")
            }
            measure.tempo?.let { t ->
                val dottedFlag = if (t.isDotted) 1 else 0
                append(",\"tempo\":[${formatJsonNumber(t.bpm)},\"${t.beatUnit.name}\",$dottedFlag]")
            }
            if (measure.clefChanges.isNotEmpty()) {
                append(",\"clefs\":[")
                measure.clefChanges.entries.sortedBy { it.key }.forEachIndexed { cIdx, (iIdx, clef) ->
                    if (cIdx > 0) append(",")
                    append("[$iIdx,\"${clef.name}\"]")
                }
                append("]")
            }
            if (measure.dynamics.isNotEmpty()) {
                append(",\"dynamics\":[")
                measure.dynamics.entries.sortedBy { it.key }.forEachIndexed { dIdx, (iIdx, dyn) ->
                    if (dIdx > 0) append(",")
                    append("[$iIdx,\"${dyn.mark.name}\",\"${dyn.placement.name}\"]")
                }
                append("]")
            }
            if (measure.techniques.isNotEmpty()) {
                append(",\"techniques\":[")
                measure.techniques.entries.sortedBy { it.key }.forEachIndexed { tIdx, (iIdx, tech) ->
                    if (tIdx > 0) append(",")
                    append("[$iIdx,\"${tech.mark.name}\",\"${tech.placement.name}\"]")
                }
                append("]")
            }
            val articulationEntries = measure.items.mapIndexedNotNull { iIdx, item ->
                val art = item.noteArticulation()
                if (art != Articulation.NORMAL && art != Articulation.STACCATO) iIdx to art else null
            }
            if (articulationEntries.isNotEmpty()) {
                append(",\"articulations\":[")
                articulationEntries.forEachIndexed { aIdx, (iIdx, art) ->
                    if (aIdx > 0) append(",")
                    append("[$iIdx,\"${art.name}\"]")
                }
                append("]")
            }
            if (measure.beamOverrides.isNotEmpty()) {
                append(",\"beams\":[")
                measure.beamOverrides.entries.sortedBy { it.key }.forEachIndexed { bIdx, (iIdx, beamed) ->
                    if (bIdx > 0) append(",")
                    val flag = if (beamed) 1 else 0
                    append("[$iIdx,$flag]")
                }
                append("]")
            }
            val tupletEntries = measure.items.mapIndexedNotNull { iIdx, item ->
                item.tuplet?.let { iIdx to it }
            }
            if (tupletEntries.isNotEmpty()) {
                append(",\"tuplets\":[")
                tupletEntries.forEachIndexed { entryIdx, (iIdx, t) ->
                    if (entryIdx > 0) append(",")
                    append("[$iIdx,\"${t.groupId.jsonEscape}\",${t.actualCount},${t.normalCount},${t.baseTicks}]")
                }
                append("]")
            }
            append(",\"items\":[")
            measure.items.forEachIndexed { iIdx, item ->
                if (iIdx > 0) append(",")
                when (item) {
                    is ScoreItem.Note -> {
                        val dotted = if (item.isDotted) 1 else 0
                        val staccato = if (item.isStaccato) 1 else 0
                        val tiedSuffix = if (item.isTiedToNext) ",1" else ""
                        append("[\"N\",\"${item.pitch.letter.name}\",${item.pitch.alter},${item.pitch.octave},\"${item.duration.name}\",$dotted,${formatJsonNumber(item.amplitude)},$staccato$tiedSuffix]")
                    }
                    is ScoreItem.Chord -> {
                        val dotted = if (item.isDotted) 1 else 0
                        val staccato = if (item.isStaccato) 1 else 0
                        val tiedSuffix = if (item.tiedMidiPitches.isNotEmpty()) {
                            ",[" + item.tiedMidiPitches.sorted().joinToString(",") + "]"
                        } else {
                            ""
                        }
                        append("[\"C\",[")
                        item.pitches.forEachIndexed { pIdx, p ->
                            if (pIdx > 0) append(",")
                            append("[\"${p.letter.name}\",${p.alter},${p.octave}]")
                        }
                        append("],\"${item.duration.name}\",$dotted,${formatJsonNumber(item.amplitude)},$staccato$tiedSuffix]")
                    }
                    is ScoreItem.Rest -> {
                        val dotted = if (item.isDotted) 1 else 0
                        append("[\"R\",\"${item.duration.name}\",$dotted]")
                    }
                }
            }
            append("]}")
        }
        append("]")
    }

    private fun parseScoreMeasuresJson(measuresArr: List<JsonValue>): List<ScoreMeasure> {
        val loadedMeasures = mutableListOf<ScoreMeasure>()
        for ((mIdx, mVal) in measuresArr.withIndex()) {
            val mObj = mVal as? JsonValue.Obj ?: continue
            val mNum = (mObj.map["num"] as? JsonValue.Num)?.value?.toInt() ?: (mIdx + 1)
            val mKeyStr = (mObj.map["key"] as? JsonValue.Str)?.value
            val mKey = mKeyStr?.let { name -> KeySignature.entries.firstOrNull { it.name == name } }
            val mTimeNum = (mObj.map["timeNum"] as? JsonValue.Num)?.value?.toInt()
            val mTimeDen = (mObj.map["timeDen"] as? JsonValue.Num)?.value?.toInt()
            val mTime = if (mTimeNum != null && mTimeDen != null && TimeSignature.isValid(mTimeNum, mTimeDen)) {
                TimeSignature(mTimeNum, mTimeDen)
            } else {
                null
            }
            val tempoArr = (mObj.map["tempo"] as? JsonValue.Arr)?.items
            val mTempo = if (tempoArr != null) {
                val tBpm = (tempoArr.getOrNull(0) as? JsonValue.Num)?.value
                val tUnitStr = (tempoArr.getOrNull(1) as? JsonValue.Str)?.value
                val tUnit = tUnitStr?.let { u -> NoteDuration.entries.firstOrNull { it.name == u } } ?: NoteDuration.QUARTER
                val tDotted = ((tempoArr.getOrNull(2) as? JsonValue.Num)?.value?.toInt() ?: 0) != 0
                if (tBpm != null && tBpm.isFinite() && tBpm > 0.0) {
                    ScoreTempoMarking(
                        beatUnit = tUnit,
                        isDotted = tDotted,
                        bpm = tBpm.coerceIn(ScoreTempoMarking.MIN_BPM, ScoreTempoMarking.MAX_BPM),
                    )
                } else {
                    null
                }
            } else {
                null
            }
            val clefsArr = (mObj.map["clefs"] as? JsonValue.Arr)?.items
            val mClefs = if (clefsArr != null) {
                buildMap {
                    for (cVal in clefsArr) {
                        val cPair = (cVal as? JsonValue.Arr)?.items ?: continue
                        val cIdx = (cPair.getOrNull(0) as? JsonValue.Num)?.value?.toInt() ?: continue
                        val cName = (cPair.getOrNull(1) as? JsonValue.Str)?.value ?: continue
                        val clef = Clef.entries.firstOrNull { it.name == cName } ?: continue
                        if (cIdx >= 0) put(cIdx, clef)
                    }
                }
            } else {
                emptyMap()
            }
            val dynArr = (mObj.map["dynamics"] as? JsonValue.Arr)?.items
            val mDynamics = if (dynArr != null) {
                buildMap {
                    for (dVal in dynArr) {
                        val dTuple = (dVal as? JsonValue.Arr)?.items ?: continue
                        val dIdx = (dTuple.getOrNull(0) as? JsonValue.Num)?.value?.toInt() ?: continue
                        val markName = (dTuple.getOrNull(1) as? JsonValue.Str)?.value ?: continue
                        val mark = DynamicMark.entries.firstOrNull { it.name == markName } ?: continue
                        val placementName = (dTuple.getOrNull(2) as? JsonValue.Str)?.value
                        val placement = placementName?.let { p ->
                            DynamicPlacement.entries.firstOrNull { it.name == p }
                        } ?: DynamicPlacement.BELOW
                        if (dIdx >= 0) put(dIdx, ScoreDynamicMarking(mark, placement))
                    }
                }
            } else {
                emptyMap()
            }
            val techArr = (mObj.map["techniques"] as? JsonValue.Arr)?.items
            val mTechniques = if (techArr != null) {
                buildMap {
                    for (tVal in techArr) {
                        val tTuple = (tVal as? JsonValue.Arr)?.items ?: continue
                        val tIdx = (tTuple.getOrNull(0) as? JsonValue.Num)?.value?.toInt() ?: continue
                        val markName = (tTuple.getOrNull(1) as? JsonValue.Str)?.value ?: continue
                        val mark = ScoreTechniqueMark.entries.firstOrNull { it.name == markName } ?: continue
                        val placementName = (tTuple.getOrNull(2) as? JsonValue.Str)?.value
                        val placement = placementName?.let { p ->
                            DynamicPlacement.entries.firstOrNull { it.name == p }
                        } ?: DynamicPlacement.ABOVE
                        if (tIdx >= 0) put(tIdx, ScoreTechniqueMarking(mark, placement))
                    }
                }
            } else {
                emptyMap()
            }
            val beamsArr = (mObj.map["beams"] as? JsonValue.Arr)?.items
            val mBeams = if (beamsArr != null) {
                buildMap {
                    for (bVal in beamsArr) {
                        val bPair = (bVal as? JsonValue.Arr)?.items ?: continue
                        val bIdx = (bPair.getOrNull(0) as? JsonValue.Num)?.value?.toInt() ?: continue
                        val bFlag = when (val raw = bPair.getOrNull(1)) {
                            is JsonValue.Num -> raw.value.toInt() != 0
                            is JsonValue.Bool -> raw.value
                            else -> continue
                        }
                        if (bIdx >= 0) put(bIdx, bFlag)
                    }
                }
            } else {
                emptyMap()
            }
            val itemsArr = (mObj.map["items"] as? JsonValue.Arr)?.items ?: emptyList()
            val loadedItems = mutableListOf<ScoreItem>()
            for (itemVal in itemsArr) {
                val arr = (itemVal as? JsonValue.Arr)?.items ?: continue
                val kind = (arr.getOrNull(0) as? JsonValue.Str)?.value ?: continue
                when (kind) {
                    "N" -> {
                        val letterName = (arr.getOrNull(1) as? JsonValue.Str)?.value ?: continue
                        val letter = NoteLetter.entries.firstOrNull { it.name == letterName } ?: continue
                        val alter = (arr.getOrNull(2) as? JsonValue.Num)?.value?.toInt()?.coerceIn(-1, 1) ?: 0
                        val octave = (arr.getOrNull(3) as? JsonValue.Num)?.value?.toInt()?.coerceIn(0, 9) ?: 4
                        val durName = (arr.getOrNull(4) as? JsonValue.Str)?.value ?: continue
                        val dur = NoteDuration.entries.firstOrNull { it.name == durName } ?: continue
                        val isDotted = ((arr.getOrNull(5) as? JsonValue.Num)?.value?.toInt() ?: 0) != 0
                        val amp = (arr.getOrNull(6) as? JsonValue.Num)?.value ?: 0.25
                        val isStaccato = ((arr.getOrNull(7) as? JsonValue.Num)?.value?.toInt() ?: 0) != 0
                        val isTiedToNext = ((arr.getOrNull(8) as? JsonValue.Num)?.value?.toInt() ?: 0) != 0
                        loadedItems.add(
                            ScoreItem.Note(
                                pitch = SpelledPitch(letter = letter, alter = alter, octave = octave),
                                duration = dur,
                                isDotted = isDotted,
                                amplitude = amp,
                                isStaccato = isStaccato,
                                isTiedToNext = isTiedToNext,
                            )
                        )
                    }
                    "C" -> {
                        val pitchArr = (arr.getOrNull(1) as? JsonValue.Arr)?.items ?: continue
                        val chordPitches = mutableListOf<SpelledPitch>()
                        for (pVal in pitchArr) {
                            val pFields = (pVal as? JsonValue.Arr)?.items ?: continue
                            val letterName = (pFields.getOrNull(0) as? JsonValue.Str)?.value ?: continue
                            val letter = NoteLetter.entries.firstOrNull { it.name == letterName } ?: continue
                            val alter = (pFields.getOrNull(1) as? JsonValue.Num)?.value?.toInt()?.coerceIn(-1, 1) ?: 0
                            val octave = (pFields.getOrNull(2) as? JsonValue.Num)?.value?.toInt()?.coerceIn(0, 9) ?: 4
                            chordPitches.add(SpelledPitch(letter = letter, alter = alter, octave = octave))
                        }
                        val durName = (arr.getOrNull(2) as? JsonValue.Str)?.value ?: continue
                        val dur = NoteDuration.entries.firstOrNull { it.name == durName } ?: continue
                        val isDotted = ((arr.getOrNull(3) as? JsonValue.Num)?.value?.toInt() ?: 0) != 0
                        val amp = (arr.getOrNull(4) as? JsonValue.Num)?.value ?: 0.25
                        val isStaccato = ((arr.getOrNull(5) as? JsonValue.Num)?.value?.toInt() ?: 0) != 0
                        val tiedArr = (arr.getOrNull(6) as? JsonValue.Arr)?.items
                        val tiedMidis = tiedArr
                            ?.mapNotNull { (it as? JsonValue.Num)?.value?.toInt() }
                            ?.toSet()
                            ?: emptySet()
                        ScoreEditing.itemFromPitches(
                            pitches = chordPitches,
                            duration = dur,
                            isDotted = isDotted,
                            amplitude = amp,
                            isStaccato = isStaccato,
                            tiedMidiPitches = tiedMidis,
                        )?.let { loadedItems.add(it) }
                    }
                    "R" -> {
                        val durName = (arr.getOrNull(1) as? JsonValue.Str)?.value ?: continue
                        val dur = NoteDuration.entries.firstOrNull { it.name == durName } ?: continue
                        val isDotted = ((arr.getOrNull(2) as? JsonValue.Num)?.value?.toInt() ?: 0) != 0
                        loadedItems.add(ScoreItem.Rest(duration = dur, isDotted = isDotted))
                    }
                }
            }
            val tupletsArr = (mObj.map["tuplets"] as? JsonValue.Arr)?.items
            if (tupletsArr != null) {
                for (tVal in tupletsArr) {
                    val tArr = (tVal as? JsonValue.Arr)?.items ?: continue
                    val tIdx = (tArr.getOrNull(0) as? JsonValue.Num)?.value?.toInt() ?: continue
                    val groupId = (tArr.getOrNull(1) as? JsonValue.Str)?.value ?: continue
                    val actual = (tArr.getOrNull(2) as? JsonValue.Num)?.value?.toInt() ?: continue
                    val normal = (tArr.getOrNull(3) as? JsonValue.Num)?.value?.toInt() ?: continue
                    val baseTicks = (tArr.getOrNull(4) as? JsonValue.Num)?.value?.toInt() ?: 0
                    if (tIdx in loadedItems.indices && actual >= 2 && normal >= 1 && groupId.isNotEmpty()) {
                        loadedItems[tIdx] = ScoreEditing.withTuplet(
                            loadedItems[tIdx],
                            ScoreTuplet(groupId = groupId, actualCount = actual, normalCount = normal, baseTicks = baseTicks),
                        )
                    }
                }
            }
            val articArr = (mObj.map["articulations"] as? JsonValue.Arr)?.items
            if (articArr != null) {
                for (aVal in articArr) {
                    val aPair = (aVal as? JsonValue.Arr)?.items ?: continue
                    val aIdx = (aPair.getOrNull(0) as? JsonValue.Num)?.value?.toInt() ?: continue
                    val artName = (aPair.getOrNull(1) as? JsonValue.Str)?.value ?: continue
                    val art = Articulation.entries.firstOrNull { it.name == artName } ?: continue
                    if (aIdx in loadedItems.indices) {
                        loadedItems[aIdx] = when (val item = loadedItems[aIdx]) {
                            is ScoreItem.Note -> item.withArticulation(art)
                            is ScoreItem.Chord -> item.withArticulation(art)
                            is ScoreItem.Rest -> item
                        }
                    }
                }
            }
            loadedMeasures.add(
                ScoreMeasure(
                    number = mNum,
                    items = loadedItems,
                    keySignature = mKey,
                    timeSignature = mTime,
                    clefChanges = mClefs,
                    dynamics = mDynamics,
                    techniques = mTechniques,
                    beamOverrides = mBeams,
                    tempo = mTempo,
                )
            )
        }
        return loadedMeasures
    }

    private fun prettyPrintJson(json: String): String {
        val root = try { JsonParser(json).parse() } catch (_: Exception) { return json }
        return root.stringify(0)
    }

    private fun isVersionBefore0_7_3(rootObj: JsonValue.Obj, parentIsLegacy: Boolean? = null): Boolean {
        val versionCode = (rootObj.map["versionCode"] as? JsonValue.Num)?.value?.toInt()
        val version073Code = (0 shl 24) + (7 shl 16) + 3 // 0.7.3
        if (versionCode != null) {
            return versionCode < version073Code
        }
        val versionStr = (rootObj.map["version"] as? JsonValue.Str)?.value
        if (versionStr != null) {
            val parsed = parseVersionToCode(versionStr)
            if (parsed != null) {
                return parsed < version073Code
            }
        }
        if (parentIsLegacy != null) {
            return parentIsLegacy
        }
        return true
    }

    private fun parseVersionToCode(versionStr: String): Int? {
        val match = Regex("""^(\d+)\.(\d+)(?:\.(\d+))?""").find(versionStr.trim()) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val rev = match.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
        return (major shl 24) + (minor shl 16) + rev
    }

    fun deserialize(
        graphState: GraphState,
        json: String,
        offset: Offset = Offset.Zero,
        density: Float = 1f,
        problems: MutableList<String>? = null,
        basePath: String? = null
    ): List<Module> {
        val problemsList = problems ?: mutableListOf()
        val rootVal = try {
            JsonParser(json).parse() as? JsonValue.Obj
        } catch (e: Exception) {
            problemsList.add("Failed to parse JSON: ${e.message}")
            null
        } ?: return emptyList()
        val type = (rootVal.map["type"] as? JsonValue.Str)?.value
        val finalType = type?.substringAfterLast('.')
        val patch = graphState.parentPatch
        if (patch != null) {
            (rootVal.map["title"] as? JsonValue.Str)?.value?.let { patch.title = it }
            (rootVal.map["composer"] as? JsonValue.Str)?.value?.let { patch.composer = it }
            (rootVal.map["date"] as? JsonValue.Str)?.value?.let { patch.date = it }
            (rootVal.map["windowX"] as? JsonValue.Num)?.value?.let { patch.windowX = it.toFloat() }
            (rootVal.map["windowY"] as? JsonValue.Num)?.value?.let { patch.windowY = it.toFloat() }
            (rootVal.map["windowWidth"] as? JsonValue.Num)?.value?.let { patch.windowWidth = it.toFloat() }
            (rootVal.map["windowHeight"] as? JsonValue.Num)?.value?.let { patch.windowHeight = it.toFloat() }
        }
        val isLegacyVersion = isVersionBefore0_7_3(rootVal)
        val result = if (finalType == "patch" || finalType == "polyPatch" || finalType == "monoPatch") {
            val innerPatchObj = rootVal.map["patch"] as? JsonValue.Obj
            if (innerPatchObj != null) {
                deserializeObj(graphState, innerPatchObj, offset, density, problemsList, basePath, isLegacyVersion)
            } else {
                deserializeObj(graphState, rootVal, offset, density, problemsList, basePath, isLegacyVersion)
            }
        } else {
            deserializeObj(graphState, rootVal, offset, density, problemsList, basePath, isLegacyVersion)
        }
        if (problemsList.isNotEmpty()) {
            FileState.loadingProblemsReport = problemsList.joinToString("\n")
        }
        return result
    }

    private fun deserializeObj(
        graphState: GraphState,
        rootObj: JsonValue.Obj,
        offset: Offset,
        density: Float = 1f,
        problems: MutableList<String>,
        basePath: String? = null,
        isLegacyVersion: Boolean = false
    ): List<Module> {
        val effectiveBasePath = basePath ?: graphState.parentPatch?.filePath ?: FileState.currentFilePath
        graphState.isDeserializing = true
        try {
            val modulesArr = (rootObj.map["modules"] as? JsonValue.Arr)?.items ?: return emptyList()
            val connectionsArr = (rootObj.map["connections"] as? JsonValue.Arr)?.items ?: return emptyList()

            val monoRdrToSegEnv = mutableMapOf<Int, Int>()
            val segEnvToMonoRdr = mutableMapOf<Int, Int>()
            for (item in connectionsArr) {
                val obj = item as? JsonValue.Obj ?: continue
                val fromIdx = (obj.map["from"] as? JsonValue.Num)?.value?.toInt() ?: continue
                val fromJack = (obj.map["fromJack"] as? JsonValue.Str)?.value ?: continue
                val toIdx = (obj.map["to"] as? JsonValue.Num)?.value?.toInt() ?: continue
                val toJack = (obj.map["toJack"] as? JsonValue.Str)?.value ?: continue

                val rawFromType = ((modulesArr.getOrNull(fromIdx) as? JsonValue.Obj)?.map?.get("type") as? JsonValue.Str)?.value ?: ""
                val rawToType = ((modulesArr.getOrNull(toIdx) as? JsonValue.Obj)?.map?.get("type") as? JsonValue.Str)?.value ?: ""
                val fromType = ModuleRegistry.resolveLegacyTypeName(rawFromType)
                val toType = ModuleRegistry.resolveLegacyTypeName(rawToType)

                val isSegEnv = rawFromType == "segEnv" || rawFromType == "ksyn.data.segEnv" || fromType == "segEnv" || fromType == "ksyn.data.segEnv"
                val isMonoRdr = rawToType == "monoRdr" || rawToType == "ksyn.data.monoRdr" || toType == "monoRdr" || toType == "ksyn.data.monoRdr"

                if (isSegEnv && isMonoRdr &&
                    (fromJack.equals("out", ignoreCase = true) || fromJack.equals("output", ignoreCase = true)) &&
                    (toJack.equals("data", ignoreCase = true) || toJack.equals("dataQueue", ignoreCase = true))) {
                    monoRdrToSegEnv[toIdx] = fromIdx
                    segEnvToMonoRdr[fromIdx] = toIdx
                }
            }

            val created = mutableListOf<Module?>()
            val succeeded = mutableListOf<Module>()

        for ((idx, item) in modulesArr.withIndex()) {
            val obj = item as? JsonValue.Obj
            val rawTypeName = (obj?.map?.get("type") as? JsonValue.Str)?.value
            val typeName = rawTypeName?.let { ModuleRegistry.resolveLegacyTypeName(it) }
            val x = (obj?.map?.get("x") as? JsonValue.Num)?.value?.toFloat() ?: 100f
            val y = (obj?.map?.get("y") as? JsonValue.Num)?.value?.toFloat() ?: 100f
            val jacks = obj?.map?.get("jacks") as? JsonValue.Obj

            if (idx in monoRdrToSegEnv) {
                // Merged into corresponding segEnv -> EnvSegModule
                created.add(null)
                continue
            }

            val isMergedSegEnv = idx in segEnvToMonoRdr
            val creator = if (isMergedSegEnv) {
                { EnvSegModule() }
            } else {
                typeName?.let { ModuleRegistry.findCreator(it) }
            }
            if (creator == null) {
                problems.add("Module type '$typeName' not found in registry (name: '${obj?.map?.get("name") ?: "unknown"}').")
                created.add(null)
                continue
            }

            val module = creator()
            if (isMergedSegEnv && module is EnvSegModule) {
                val monoRdrIdx = segEnvToMonoRdr[idx]
                val monoRdrObj = monoRdrIdx?.let { modulesArr.getOrNull(it) as? JsonValue.Obj }
                val monoRdrJacks = monoRdrObj?.map?.get("jacks") as? JsonValue.Obj
                if (monoRdrJacks != null) {
                    for ((jackName, jackValue) in monoRdrJacks.map) {
                        val targetJack = when {
                            jackName.equals("rate", ignoreCase = true) -> module.speed
                            jackName.equals("amplitude", ignoreCase = true) -> module.amplitude
                            else -> resolveLegacyInputJack(module, jackName)
                        }
                        if (targetJack != null) {
                            when (jackValue) {
                                is JsonValue.Num -> targetJack.setValue(jackValue.value)
                                is JsonValue.Obj -> {
                                    (jackValue.map["min"] as? JsonValue.Num)?.value?.let { targetJack.min = it }
                                    (jackValue.map["max"] as? JsonValue.Num)?.value?.let { targetJack.max = it }
                                    (jackValue.map["v"] as? JsonValue.Num)?.value?.let { targetJack.setValue(it) }
                                    if (targetJack is AudioInputJack) {
                                        (jackValue.map["add"] as? JsonValue.Bool)?.value?.let { targetJack.isValueAdded = it }
                                    }
                                }
                                else -> {}
                            }
                        }
                    }
                }
            }
            (obj?.map?.get("name") as? JsonValue.Str)?.value?.let { rawName ->
                val rawShortType = rawTypeName?.substringAfterLast('.')
                val isPatchPortModule = module is InputModule ||
                    module is AudioInputModule ||
                    module is OutputModule ||
                    module is AudioOutputModule ||
                    module is AudioOutput2Module ||
                    module is CommandModule ||
                    module is MidiJackInModule ||
                    module is MidiJackOutModule
                module.name = if (!isPatchPortModule && rawName == rawShortType) {
                    ModuleRegistry.resolveLegacyModuleName(rawName)
                } else {
                    rawName
                }
            }
            if (module is CommentModule) {
                (obj?.map?.get("text") as? JsonValue.Str)?.value?.let { module.text = it }
                (obj?.map?.get("w") as? JsonValue.Num)?.value?.let { module.width = it.toFloat() }
                (obj?.map?.get("h") as? JsonValue.Num)?.value?.let { module.height = it.toFloat() }
            }
            if (module is XyPadModule) {
                (obj?.map?.get("w") as? JsonValue.Num)?.value?.let { module.width = it.toFloat() }
                (obj?.map?.get("h") as? JsonValue.Num)?.value?.let { module.height = it.toFloat() }
            }
            if (module is EquationModule) {
                (obj?.map?.get("equation") as? JsonValue.Str)?.value?.let { module.compile(it) }
                (obj?.map?.get("w") as? JsonValue.Num)?.value?.let { module.width = it.toFloat() }
                (obj?.map?.get("h") as? JsonValue.Num)?.value?.let { module.height = it.toFloat() }
            }
            if (module is ScaleModule) {
                (obj?.map?.get("scale") as? JsonValue.Str)?.value?.let { module.updateScale(it) }
            }
            if (module is KeyboardModule) {
                (obj?.map?.get("w") as? JsonValue.Num)?.value?.let { module.width = it.toFloat() }
                (obj?.map?.get("h") as? JsonValue.Num)?.value?.let { module.height = it.toFloat() }
            }
            if (module is ScopeModule) {
                (obj?.map?.get("w") as? JsonValue.Num)?.value?.let { module.width = it.toFloat() }
                (obj?.map?.get("h") as? JsonValue.Num)?.value?.let { module.height = it.toFloat() }
            }
            if (module is LinkModule) {
                (obj?.map?.get("filePath") as? JsonValue.Str)?.value?.let { module.filePath = it }
                (obj?.map?.get("buttonText") as? JsonValue.Str)?.value?.let { module.buttonText = it }
            }
            if (module is KeyMatchModule) {
                (obj?.map?.get("keyChar") as? JsonValue.Str)?.value?.firstOrNull()?.let { module.keyChar = it }
            }
            if (module is MidiInModule) {
                // loadDevice, not selectDevice: a patch saved with no device picks up the one
                // last chosen on this machine.
                module.loadDevice((obj?.map?.get("device") as? JsonValue.Str)?.value ?: "")
                (obj?.map?.get("channelFilter") as? JsonValue.Num)?.value?.toInt()?.let { module.selectChannelFilter(it) }
            }
            if (module is MidiOutModule) {
                module.loadDevice((obj?.map?.get("device") as? JsonValue.Str)?.value ?: "")
                (obj?.map?.get("channel") as? JsonValue.Num)?.value?.toInt()?.let { module.selectChannel(it) }
            }
            if (module is BeatClockModule) {
                (obj?.map?.get("division") as? JsonValue.Str)?.value?.let { rawDiv ->
                    module.division = if (isLegacyVersion) {
                        BeatClockModule.reverseDivision(rawDiv)
                    } else {
                        BeatClockModule.normalizeDivision(rawDiv)
                    }
                }
            }
            if (module is ChebyshevOscModule) {
                (obj?.map?.get("order") as? JsonValue.Num)?.value?.let { module.order = it.toInt() }
            }
            if (module is KSynInstrumentModule) {
                when (val presetVal = obj?.map?.get("preset")) {
                    is JsonValue.Str -> module.presetName = presetVal.value
                    is JsonValue.Num -> module.presetIndex = presetVal.value.toInt()
                    else -> {}
                }
            }
            if (module is MixerModule) {
                (obj?.map?.get("muted") as? JsonValue.Arr)?.items?.forEachIndexed { chIdx, item ->
                    if (chIdx in 0 until module.numInputs) {
                        module.setChannelMuted(chIdx, (item as? JsonValue.Bool)?.value ?: false)
                    }
                }
                (obj?.map?.get("soloed") as? JsonValue.Arr)?.items?.forEachIndexed { chIdx, item ->
                    if (chIdx in 0 until module.numInputs) {
                        module.setChannelSoloed(chIdx, (item as? JsonValue.Bool)?.value ?: false)
                    }
                }
            }
            if (module is TimelineModule) {
                (obj?.map?.get("width") as? JsonValue.Num)?.value?.let { module.width = it }
                (obj?.map?.get("maxTime") as? JsonValue.Num)?.value?.let { module.maxTime = it }
                (obj?.map?.get("loopStart") as? JsonValue.Num)?.value?.let { module.loopStart = it }
                (obj?.map?.get("loopEnd") as? JsonValue.Num)?.value?.let { module.loopEnd = it }
                (obj?.map?.get("loopMode") as? JsonValue.Bool)?.value?.let { module.loopMode = it }
                (obj?.map?.get("zoom") as? JsonValue.Num)?.value?.let { module.zoom = it.toFloat() }
                (obj?.map?.get("seekTime") as? JsonValue.Num)?.value?.let { module.seekTime = it }

                module.clearTriggers()

                (obj?.map?.get("triggers") as? JsonValue.Arr)?.items?.forEach { trigVal ->
                    val trigObj = trigVal as? JsonValue.Obj ?: return@forEach
                    val id = (trigObj.map["id"] as? JsonValue.Num)?.value?.toInt() ?: return@forEach
                    val time = (trigObj.map["time"] as? JsonValue.Num)?.value ?: return@forEach
                    val jackName = (trigObj.map["jack"] as? JsonValue.Str)?.value ?: return@forEach
                    module.addTriggerDirect(id, time, jackName)
                }

                module.clearTracks()
                // Sections that name the same WAV file share one clip again, as they did when saved
                val clipsByWavFile = mutableMapOf<String, AudioSectionData>()
                val loadedAudioSections = mutableListOf<Triple<TrackSection, AudioSectionData, Boolean>>()
                (obj?.map?.get("tracks") as? JsonValue.Arr)?.items?.forEach { trackVal ->
                    val trackObj = trackVal as? JsonValue.Obj ?: return@forEach
                    val id = (trackObj.map["id"] as? JsonValue.Num)?.value?.toInt() ?: return@forEach
                    val typeStr = (trackObj.map["type"] as? JsonValue.Str)?.value ?: return@forEach
                    val type = try { TrackType.valueOf(typeStr) } catch (e: Exception) { TrackType.MESSAGE }
                    val name = (trackObj.map["name"] as? JsonValue.Str)?.value ?: type.displayName
                    val inJackName = (trackObj.map["inJack"] as? JsonValue.Str)?.value
                    val outJackName = (trackObj.map["outJack"] as? JsonValue.Str)?.value
                    val initialGridMode = (trackObj.map["mode"] as? JsonValue.Str)?.value?.let { s ->
                        GridOutputMode.entries.firstOrNull { it.name == s }
                    } ?: GridOutputMode.RHYTHM

                    val track = module.addTrackDirect(id, type, name, inJackName, outJackName, initialGridMode)
                    track.isMuted = (trackObj.map["muted"] as? JsonValue.Bool)?.value ?: false
                    track.isSoloed = (trackObj.map["soloed"] as? JsonValue.Bool)?.value ?: false
                    track.isRecordArmed = (trackObj.map["armed"] as? JsonValue.Bool)?.value ?: false
                    track.isInputMonitored = (trackObj.map["monitored"] as? JsonValue.Bool)?.value ?: false
                    if (track is MidiTrack) {
                        val modeStr = (trackObj.map["noteMode"] as? JsonValue.Str)?.value
                        track.noteOutputMode = modeStr?.let { s ->
                            PianoRollModule.NoteOutputMode.entries.firstOrNull { it.name == s }
                        } ?: PianoRollModule.NoteOutputMode.NOTE_ON_OFF
                    }
                    if (track is RhythmTrack) {
                        val divStr = (trackObj.map["division"] as? JsonValue.Str)?.value
                        track.division = divStr?.let { s ->
                            GridDivision.entries.firstOrNull { it.name == s }
                        } ?: GridDivision.BEAT_4
                        val cfg = track.rowConfig
                        cfg.label = name
                        (trackObj.map["pitch"] as? JsonValue.Num)?.value?.let { cfg.defaultPitch = it.coerceIn(0.0, 127.0) }
                        (trackObj.map["velocity"] as? JsonValue.Num)?.value?.let { cfg.defaultVelocity = it.coerceIn(GridCell.MIN_VELOCITY, 1.0) }
                        (trackObj.map["minPitch"] as? JsonValue.Num)?.value?.let { cfg.minPitch = it.coerceIn(0.0, 127.0) }
                        (trackObj.map["maxPitch"] as? JsonValue.Num)?.value?.let { cfg.maxPitch = it.coerceIn(0.0, 127.0) }
                        (trackObj.map["gate"] as? JsonValue.Num)?.value?.let { cfg.noteGateFraction = it.coerceIn(0.05, 1.0) }
                        (trackObj.map["cc"] as? JsonValue.Num)?.value?.toInt()?.let { cfg.ccNumber = it.coerceIn(0, 127) }
                        (trackObj.map["min"] as? JsonValue.Num)?.value?.let { cfg.minValue = it }
                        (trackObj.map["max"] as? JsonValue.Num)?.value?.let { cfg.maxValue = it }
                        (trackObj.map["int"] as? JsonValue.Bool)?.value?.let { cfg.isInteger = it }
                        (trackObj.map["exp"] as? JsonValue.Bool)?.value?.let { cfg.isExponential = it }
                    }

                    if (track is PatchTrack) {
                        val patchObj = trackObj.map["patch"] as? JsonValue.Obj
                        if (patchObj != null) {
                            track.patch.graphState.isDeserializing = true
                            try {
                                track.patch.graphState.removeModulesDirectly(track.patch.graphState.modules.toList())
                                val patchJson = patchObj.stringify(0)
                                deserialize(track.patch.graphState, patchJson, density = density, basePath = basePath)
                                track.ensureDefaultCommandModules()
                                val storedJackNames = (trackObj.map["outJacks"] as? JsonValue.Arr)?.items
                                if (storedJackNames != null) {
                                    track.applyOutputJackNames(
                                        storedJackNames.map { entry ->
                                            (entry as? JsonValue.Arr)?.items.orEmpty()
                                                .mapNotNull { (it as? JsonValue.Str)?.value }
                                        }
                                    )
                                } else {
                                    // Saved before jack names were stored, so rebuild the old ones
                                    track.applyLegacyOutputJackNames()
                                }
                            } finally {
                                track.patch.graphState.isDeserializing = false
                            }
                        }
                    }

                    (trackObj.map["sections"] as? JsonValue.Arr)?.items?.forEach { secVal ->
                        val secObj = secVal as? JsonValue.Obj ?: return@forEach
                        val sId = (secObj.map["id"] as? JsonValue.Num)?.value?.toInt() ?: return@forEach
                        val start = (secObj.map["start"] as? JsonValue.Num)?.value ?: 0.0
                        val dur = (secObj.map["duration"] as? JsonValue.Num)?.value ?: 1.0
                        val reps = (secObj.map["repeats"] as? JsonValue.Num)?.value?.toInt() ?: 1
                        val sName = (secObj.map["name"] as? JsonValue.Str)?.value ?: ""
                        val sec = track.addSectionDirect(sId, start, dur, reps, sName)

                        val eventsArr = (secObj.map["events"] as? JsonValue.Arr)?.items?.mapNotNull { it as? JsonValue.Obj }
                        if (eventsArr != null) {
                            val minVal = (secObj.map["min"] as? JsonValue.Num)?.value ?: 0.0
                            val maxVal = (secObj.map["max"] as? JsonValue.Num)?.value ?: 1.0
                            val parsedEvents = eventsArr.mapNotNull { evObj ->
                                val t = (evObj.map["time"] as? JsonValue.Num)?.value ?: return@mapNotNull null
                                val v = (evObj.map["value"] as? JsonValue.Num)?.value ?: return@mapNotNull null
                                TrackMessageEvent(t, v)
                            }
                            sec.data = MessageSectionData(
                                initialEvents = parsedEvents,
                                initialMin = minVal,
                                initialMax = maxVal
                            )
                        }

                        val notesArr = (secObj.map["notes"] as? JsonValue.Arr)?.items?.mapNotNull { it as? JsonValue.Arr }
                        val voiceEventsArr = (secObj.map["voiceEvents"] as? JsonValue.Arr)?.items?.mapNotNull { it as? JsonValue.Arr }
                        if (notesArr != null || voiceEventsArr != null || track is MidiTrack) {
                            val midiData = MidiSectionData()
                            val parsedNotes = mutableListOf<PianoRollNote>()
                            notesArr?.forEach { noteRow ->
                                val items = noteRow.items
                                if (items.size >= 7) {
                                    val nid = (items[0] as? JsonValue.Num)?.value?.toInt() ?: return@forEach
                                    val st = (items[1] as? JsonValue.Num)?.value?.toInt() ?: 0
                                    val dur = (items[2] as? JsonValue.Num)?.value?.toInt() ?: 240
                                    val pid = (items[3] as? JsonValue.Num)?.value?.toInt() ?: -1
                                    val rn = (items[4] as? JsonValue.Num)?.value?.toInt() ?: 1
                                    val rd = (items[5] as? JsonValue.Num)?.value?.toInt() ?: 1
                                    val rp = (items[6] as? JsonValue.Num)?.value ?: 60.0
                                    val amp = (items.getOrNull(7) as? JsonValue.Num)?.value ?: PianoRollModule.NOTE_AMPLITUDE
                                    parsedNotes.add(
                                        PianoRollNote(
                                            id = nid,
                                            startTicks = st,
                                            durationTicks = dur,
                                            parentId = pid,
                                            ratio = Ratio(rn, rd),
                                            rootPitch = rp,
                                            amplitude = amp,
                                        )
                                    )
                                }
                            }
                            midiData.pianoRoll.notes = parsedNotes
                            midiData.pianoRoll.resetNextNoteId()
                            voiceEventsArr?.forEach { row ->
                                val items = row.items
                                if (items.size >= 5) {
                                    val t = (items[0] as? JsonValue.Num)?.value ?: 0.0
                                    val opStr = (items[1] as? JsonValue.Str)?.value ?: ""
                                    val opcode = runCatching { Message.VoiceOpcode.valueOf(opStr) }.getOrNull() ?: return@forEach
                                    val tag = (items[2] as? JsonValue.Num)?.value?.toInt() ?: -1
                                    val value = (items[3] as? JsonValue.Num)?.value ?: 0.0
                                    val extra = (items[4] as? JsonValue.Num)?.value ?: 0.0
                                    midiData.addVoiceEvent(t, opcode, tag, value, extra)
                                }
                            }
                            sec.data = midiData
                            (track as? MidiTrack)?.bindSectionData(midiData)
                        }

                        val wavRel = (secObj.map["wavFile"] as? JsonValue.Str)?.value
                        if (wavRel != null || track is AudioTrack) {
                            val shared = wavRel?.let { clipsByWavFile[it] }
                            val audioData = shared ?: AudioSectionData(wavFileName = wavRel)
                            val isAlias = (secObj.map["audioAlias"] as? JsonValue.Bool)?.value == true
                            loadedAudioSections.add(Triple(sec, audioData, isAlias))
                            if (wavRel != null) clipsByWavFile[wavRel] = audioData
                            if (wavRel != null && shared == null) {
                                val absWavPath = resolvePath(wavRel, effectiveBasePath)
                                val bytes = readBinaryFileDirect(absWavPath)
                                if (bytes != null) {
                                    try {
                                        val loaded = SampleLoader.loadFloatSample(bytes).toMono()
                                        val frames = loaded.numFrames
                                        val data = FloatArray(frames)
                                        loaded.read(0, data, 0, frames)
                                        val newRec = SegmentedFloatArray().apply {
                                            frameRate = loaded.frameRate
                                        }
                                        var rem = frames
                                        while (rem > 0) {
                                            val chunk = minOf(rem, newRec.segmentSize)
                                            newRec.extend(chunk)
                                            rem -= chunk
                                        }
                                        newRec.write(0, data)
                                        audioData.recording = newRec
                                        audioData.isLoadedFromFile = true
                                        audioData.savedWavPath = absWavPath
                                        audioData.needsWavWrite = false
                                        audioData.updateThumbnail()
                                    } catch (e: Exception) {
                                        println("Failed to decode WAV from $absWavPath: ${e.message}")
                                    }
                                }
                            }
                            sec.data = audioData
                        }

                        val cellsArr = (secObj.map["cells"] as? JsonValue.Arr)?.items?.mapNotNull { it as? JsonValue.Arr }
                        if (cellsArr != null || track is RhythmTrack) {
                            val rhythmData = RhythmSectionData()
                            cellsArr?.forEach { cellRow ->
                                val items = cellRow.items
                                if (items.size >= 6) {
                                    val tick = (items[0] as? JsonValue.Num)?.value?.toInt() ?: return@forEach
                                    val enabled = (items[1] as? JsonValue.Bool)?.value ?: false
                                    val vel = (items[2] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_VELOCITY
                                    val pitch = (items[3] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_PITCH
                                    val ccVal = (items[4] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_CC_VALUE
                                    val rawVal = (items[5] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_RAW_VALUE
                                    rhythmData.setCell(
                                        tick,
                                        GridCell(
                                            enabled = enabled,
                                            velocity = vel,
                                            pitch = pitch,
                                            ccValue = ccVal,
                                            rawValue = rawVal
                                        )
                                    )
                                }
                            }
                            sec.data = rhythmData
                        }
                    }
                }
                // A clip that several sections share belongs to the one that is not an alias
                loadedAudioSections.groupBy { it.second }.forEach { (clip, sharers) ->
                    clip.ownerSection = if (sharers.size > 1) {
                        (sharers.firstOrNull { !it.third } ?: sharers.first()).first
                    } else {
                        null
                    }
                }
            }
            if (module is KeyNotesModule) {
                (obj?.map?.get("row1Keys") as? JsonValue.Str)?.value?.let { module.row1Keys = it }
                (obj?.map?.get("row2Keys") as? JsonValue.Str)?.value?.let { module.row2Keys = it }
                (obj?.map?.get("row3Keys") as? JsonValue.Str)?.value?.let { module.row3Keys = it }
                (obj?.map?.get("row4Keys") as? JsonValue.Str)?.value?.let { module.row4Keys = it }

                val jacksMap = jacks?.map
                if (jacksMap?.containsKey("offset") != true) {
                    if (jacksMap?.containsKey("octave") == true) {
                        val octaveVal = ((jacksMap["octave"] as? JsonValue.Obj)?.map?.get("v") as? JsonValue.Num)?.value
                        if (octaveVal != null) {
                            module.offsetIn.setValue((octaveVal * SEMITONES_PER_OCTAVE).coerceIn(MIN_KEY_OFFSET, MAX_KEY_OFFSET))
                        }
                    } else if (obj?.map?.containsKey("startingNote") == true) {
                        val legacyBase = (obj.map["startingNote"] as? JsonValue.Num)?.value ?: DEFAULT_KEY_OFFSET.toDouble()
                        module.offsetIn.setValue(legacyBase.coerceIn(MIN_KEY_OFFSET, MAX_KEY_OFFSET))
                    }
                }
            }

            // Patches saved before the amplitude and octave jacks existed keep the pitch they
            // played at: keyNotes stored an absolute "startingNote" and the keyboards were fixed
            // at 60. The absence of a saved octave jack is what marks a patch as one of those.
            if (module is PlayableKeys && jacks?.map?.containsKey("octave") != true) {
                val legacyBase = (obj?.map?.get("startingNote") as? JsonValue.Num)?.value
                    ?: LEGACY_KEY_BASE_PITCH
                val octave = round(legacyBase / SEMITONES_PER_OCTAVE)
                module.octaveIn.setValue(octave.coerceIn(MIN_KEY_OCTAVE, MAX_KEY_OCTAVE))
            }

            if (module is PolyPatchModule) {
                val maxV = (obj?.map?.get("maxVoices") as? JsonValue.Num)?.value?.toInt()
                val isStereo = (obj?.map?.get("isStereo") as? JsonValue.Bool)?.value ?: false
                if (maxV != null) {
                    module.initializeVoices(maxV, isStereo = isStereo)
                }
            }

            if (module is StepValueModule) {
                (obj?.map?.get("stepValues") as? JsonValue.Arr)?.items?.forEachIndexed { idx, item ->
                    val strVal = (item as? JsonValue.Str)?.value ?: (item as? JsonValue.Num)?.value?.toString()
                    if (strVal != null && idx < module.numOutputs) {
                        module.setStepValue(idx, strVal)
                    }
                }
            }

            if (module is GridPatternModule) {
                (obj?.map?.get("rows") as? JsonValue.Arr)?.items?.forEachIndexed { r, rowVal ->
                    if (r >= module.rows) return@forEachIndexed
                    val rowObj = rowVal as? JsonValue.Obj ?: return@forEachIndexed
                    val cfg = module.rowConfigs[r]
                    (rowObj.map["label"] as? JsonValue.Str)?.value?.let { cfg.label = it }
                    (rowObj.map["pitch"] as? JsonValue.Num)?.value?.let { cfg.defaultPitch = it.coerceIn(0.0, 127.0) }
                    (rowObj.map["velocity"] as? JsonValue.Num)?.value?.let { cfg.defaultVelocity = it.coerceIn(GridCell.MIN_VELOCITY, 1.0) }
                    (rowObj.map["minPitch"] as? JsonValue.Num)?.value?.let { cfg.minPitch = it.coerceIn(0.0, 127.0) }
                    (rowObj.map["maxPitch"] as? JsonValue.Num)?.value?.let { cfg.maxPitch = it.coerceIn(0.0, 127.0) }
                    (rowObj.map["durMs"] as? JsonValue.Num)?.value?.let { cfg.noteDurationMs = it.coerceIn(1.0, 5000.0) }
                    (rowObj.map["cc"] as? JsonValue.Num)?.value?.toInt()?.let { cfg.ccNumber = it.coerceIn(0, 127) }
                    (rowObj.map["min"] as? JsonValue.Num)?.value?.let { cfg.minValue = it }
                    (rowObj.map["max"] as? JsonValue.Num)?.value?.let { cfg.maxValue = it }
                    (rowObj.map["int"] as? JsonValue.Bool)?.value?.let { cfg.isInteger = it }
                    (rowObj.map["exp"] as? JsonValue.Bool)?.value?.let { cfg.isExponential = it }
                    val mode = (rowObj.map["mode"] as? JsonValue.Str)?.value?.let { s ->
                        GridOutputMode.entries.firstOrNull { it.name == s }
                    } ?: GridOutputMode.RAW_VALUE
                    module.setRowOutputMode(r, mode, graphState = null)
                }
                (obj?.map?.get("patterns") as? JsonValue.Arr)?.items?.forEachIndexed { p, patVal ->
                    if (p >= GridPatternModule.NUM_PATTERNS) return@forEachIndexed
                    module.clearPattern(p)
                    val cellArr = (patVal as? JsonValue.Arr)?.items ?: return@forEachIndexed
                    for (entryVal in cellArr) {
                        val items = (entryVal as? JsonValue.Arr)?.items ?: continue
                        if (items.size >= 7) {
                            val r = (items[0] as? JsonValue.Num)?.value?.toInt() ?: continue
                            val c = (items[1] as? JsonValue.Num)?.value?.toInt() ?: continue
                            val enabled = (items[2] as? JsonValue.Bool)?.value ?: false
                            val vel = (items[3] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_VELOCITY
                            val pitch = (items[4] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_PITCH
                            val ccVal = (items[5] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_CC_VALUE
                            val rawVal = (items[6] as? JsonValue.Num)?.value ?: GridCell.DEFAULT_RAW_VALUE
                            module.setCell(r, c, GridCell(enabled, vel, pitch, ccVal, rawVal), p)
                        }
                    }
                }
                (obj?.map?.get("quantizeSwitch") as? JsonValue.Bool)?.value?.let { module.quantizePatternSwitch = it }
                module.setEditPattern((obj?.map?.get("editPattern") as? JsonValue.Num)?.value?.toInt())
            }

            // A module whose audio file cannot be read keeps a silent buffer while still showing
            // the file name, so say so rather than leaving the user with unexplained silence.
            fun reportUnloadedAudio(loaded: Boolean, path: String, resolved: String) {
                if (!loaded) {
                    problems.add(
                        "${module.type} '${module.name}': could not load audio file \"$path\" " +
                            "(looked for $resolved). It will play silence."
                    )
                }
            }

            if (module is FloatSampleModule) {
                (obj?.map?.get("filePath") as? JsonValue.Str)?.value?.let { path ->
                    val resolved = resolvePath(path, effectiveBasePath)
                    reportUnloadedAudio(module.loadWavFile(resolved), path, resolved)
                }
            }

            if (module is SamplePlayerModule) {
                (obj?.map?.get("filePath") as? JsonValue.Str)?.value?.let { path ->
                    val resolved = resolvePath(path, effectiveBasePath)
                    reportUnloadedAudio(module.loadWavFile(resolved), path, resolved)
                }
            }

            if (module is RecorderModule) {
                (obj?.map?.get("filePath") as? JsonValue.Str)?.value?.let { path ->
                    val resolved = resolvePath(path, effectiveBasePath)
                    reportUnloadedAudio(module.loadWavFile(resolved), path, resolved)
                }
            }

            if (module is EnvSegModule) {
                val envDataArr = (obj?.map?.get("envData") as? JsonValue.Arr)?.items
                if (envDataArr != null) {
                    val doubles = DoubleArray(envDataArr.size) { arrIdx ->
                        (envDataArr[arrIdx] as? JsonValue.Num)?.value ?: 0.0
                    }
                    val env = SegmentedEnvelope(doubles)
                    (obj.map["sustainBegin"] as? JsonValue.Num)?.value?.let { env.sustainBegin = it.toInt() }
                    (obj.map["sustainEnd"] as? JsonValue.Num)?.value?.let { env.sustainEnd = it.toInt() }
                    (obj.map["releaseBegin"] as? JsonValue.Num)?.value?.let { env.releaseBegin = it.toInt() }
                    (obj.map["releaseEnd"] as? JsonValue.Num)?.value?.let { env.releaseEnd = it.toInt() }
                    module.envelope = env
                }
                if (isMergedSegEnv) {
                    val incomingJacksToSegEnv = connectionsArr.mapNotNull { connItem ->
                        val connObj = connItem as? JsonValue.Obj ?: return@mapNotNull null
                        val toIdx = (connObj.map["to"] as? JsonValue.Num)?.value?.toInt() ?: return@mapNotNull null
                        val toJack = (connObj.map["toJack"] as? JsonValue.Str)?.value ?: return@mapNotNull null
                        if (toIdx == idx) toJack else null
                    }
                    val hasQueue = incomingJacksToSegEnv.any { it.equals("queue", ignoreCase = true) }
                    val hasOtherCommand = incomingJacksToSegEnv.any {
                        it.equals("queueOn", ignoreCase = true) ||
                        it.equals("queueOff", ignoreCase = true) ||
                        it.equals("loop", ignoreCase = true) ||
                        it.equals("queueLoop", ignoreCase = true)
                    }
                    if (hasQueue && !hasOtherCommand) {
                        module.envelope.sustainBegin = -1
                        module.envelope.sustainEnd = -1
                        module.isLooping = false
                    }
                }
            }

            (obj?.map?.get("autoDisableVoice") as? JsonValue.Str)?.value?.let { modeStr ->
                val mode = try {
                    AutoDisableVoiceMode.valueOf(modeStr.uppercase())
                } catch (_: Exception) {
                    null
                }
                module.autoDisableVoiceMode = mode
            }

            // x/y are stored as dp; store directly in GraphState
            graphState.addModule(module, Offset(x + offset.x, y + offset.y))
            if (module !is PatchModule) {
                applyModuleJacks(module, obj, jacks)
            }
            if (module is GridPatternModule) {
                (obj?.map?.get("activePattern") as? JsonValue.Num)?.value?.toInt()?.let {
                    module.selectPattern(it, immediate = true)
                }
            }
            // Restore patch internals before parent connections so jacks (in1, out1, …) exist
            if (module is PatchModule) {
                (obj?.map?.get("windowX") as? JsonValue.Num)?.value?.let { module.windowX = it.toFloat() }
                (obj?.map?.get("windowY") as? JsonValue.Num)?.value?.let { module.windowY = it.toFloat() }
                (obj?.map?.get("windowWidth") as? JsonValue.Num)?.value?.let { module.windowWidth = it.toFloat() }
                (obj?.map?.get("windowHeight") as? JsonValue.Num)?.value?.let { module.windowHeight = it.toFloat() }
                (obj?.map?.get("windowOpen") as? JsonValue.Bool)?.value?.let { module.isWindowOpen = it }

                val resourcePath = (obj?.map?.get("resourcePath") as? JsonValue.Str)?.value
                val rawFilePath = (obj?.map?.get("filePath") as? JsonValue.Str)?.value
                val resolvedResourcePath = resourcePath ?: resourceRelativePath(rawFilePath)
                val resolvedFilePath = rawFilePath?.let { resolvePath(it, effectiveBasePath) }

                if (resolvedResourcePath != null) {
                    module.resourcePath = resolvedResourcePath
                    module.filePath = null
                    val patchObj = obj?.map?.get("patch") as? JsonValue.Obj
                    if (patchObj != null) {
                        module.graphState.isDeserializing = true
                        try {
                            module.graphState.removeModulesDirectly(module.graphState.modules.toList())
                            if (module is PolyPatchModule) {
                                module.clearVoices()
                            }
                            deserializeObj(module.graphState, patchObj, Offset.Zero, density, problems, resolvedFilePath ?: effectiveBasePath, isLegacyVersion)
                            if (module is VoicePatchModule) {
                                module.ensureDefaultModulesExist()
                            }
                        } finally {
                            module.graphState.isDeserializing = false
                        }
                    } else {
                        val fileContent = (resolvedFilePath?.let { readFileDirect(it) })
                            ?: readResourceFileDirect(resolvedResourcePath)
                        if (fileContent != null) {
                            val childRootVal = try { JsonParser(fileContent).parse() as? JsonValue.Obj } catch (_: Exception) { null }
                            if (childRootVal != null) {
                                if (module.windowWidth == null) {
                                    (childRootVal.map["windowWidth"] as? JsonValue.Num)?.value?.let { module.windowWidth = it.toFloat() }
                                    (childRootVal.map["windowHeight"] as? JsonValue.Num)?.value?.let { module.windowHeight = it.toFloat() }
                                    (childRootVal.map["windowX"] as? JsonValue.Num)?.value?.let { module.windowX = it.toFloat() }
                                    (childRootVal.map["windowY"] as? JsonValue.Num)?.value?.let { module.windowY = it.toFloat() }
                                }
                                module.graphState.isDeserializing = true
                                try {
                                    module.graphState.removeModulesDirectly(module.graphState.modules.toList())
                                    if (module is PolyPatchModule) {
                                        module.clearVoices()
                                    }
                                    val childIsLegacy = isVersionBefore0_7_3(childRootVal, parentIsLegacy = isLegacyVersion)
                                    val innerPatchObj = childRootVal.map["patch"] as? JsonValue.Obj
                                    if (innerPatchObj != null) {
                                        deserializeObj(module.graphState, innerPatchObj, Offset.Zero, density, problems, resolvedFilePath ?: effectiveBasePath, childIsLegacy)
                                    } else {
                                        deserializeObj(module.graphState, childRootVal, Offset.Zero, density, problems, resolvedFilePath ?: effectiveBasePath, childIsLegacy)
                                    }
                                    if (module is VoicePatchModule) {
                                        module.ensureDefaultModulesExist()
                                    }
                                } finally {
                                    module.graphState.isDeserializing = false
                                }
                            }
                        }
                    }
                } else if (resolvedFilePath != null) {
                    module.filePath = resolvedFilePath
                    module.resourcePath = null
                    val fileContent = readFileDirect(resolvedFilePath)
                    if (fileContent != null) {
                        val childRootVal = try { JsonParser(fileContent).parse() as? JsonValue.Obj } catch (_: Exception) { null }
                        if (childRootVal != null) {
                            if (module.windowWidth == null) {
                                (childRootVal.map["windowWidth"] as? JsonValue.Num)?.value?.let { module.windowWidth = it.toFloat() }
                                (childRootVal.map["windowHeight"] as? JsonValue.Num)?.value?.let { module.windowHeight = it.toFloat() }
                                (childRootVal.map["windowX"] as? JsonValue.Num)?.value?.let { module.windowX = it.toFloat() }
                                (childRootVal.map["windowY"] as? JsonValue.Num)?.value?.let { module.windowY = it.toFloat() }
                            }
                            module.graphState.isDeserializing = true
                            try {
                                module.graphState.removeModulesDirectly(module.graphState.modules.toList())
                                if (module is PolyPatchModule) {
                                    module.clearVoices()
                                }
                                val childIsLegacy = isVersionBefore0_7_3(childRootVal, parentIsLegacy = isLegacyVersion)
                                val innerPatchObj = childRootVal.map["patch"] as? JsonValue.Obj
                                if (innerPatchObj != null) {
                                    deserializeObj(module.graphState, innerPatchObj, Offset.Zero, density, problems, resolvedFilePath, childIsLegacy)
                                } else {
                                    deserializeObj(module.graphState, childRootVal, Offset.Zero, density, problems, resolvedFilePath, childIsLegacy)
                                }
                                if (module is VoicePatchModule) {
                                    module.ensureDefaultModulesExist()
                                }
                            } finally {
                                module.graphState.isDeserializing = false
                            }
                        }
                    } else {
                        val patchObj = obj.map["patch"] as? JsonValue.Obj
                        if (patchObj != null) {
                            module.graphState.isDeserializing = true
                            try {
                                module.graphState.removeModulesDirectly(module.graphState.modules.toList())
                                if (module is PolyPatchModule) {
                                    module.clearVoices()
                                }
                                deserializeObj(module.graphState, patchObj, Offset.Zero, density, problems, resolvedFilePath, isLegacyVersion)
                                if (module is VoicePatchModule) {
                                    module.ensureDefaultModulesExist()
                                }
                            } finally {
                                module.graphState.isDeserializing = false
                            }
                        }
                        if (com.syntona.getPlatform().isWeb) {
                            module.detachFile()
                        }
                    }
                } else {
                    val patchObj = obj?.map?.get("patch") as? JsonValue.Obj
                    if (patchObj != null) {
                        module.graphState.isDeserializing = true
                        try {
                            module.graphState.removeModulesDirectly(module.graphState.modules.toList())
                            if (module is PolyPatchModule) {
                                module.clearVoices()
                            }
                            deserializeObj(module.graphState, patchObj, Offset.Zero, density, problems, effectiveBasePath, isLegacyVersion)
                            if (module is VoicePatchModule) {
                                module.ensureDefaultModulesExist()
                            }
                        } finally {
                            module.graphState.isDeserializing = false
                        }
                    }
                }
                applyModuleJacks(module, obj, jacks)
                module.isModified = false
            }
            if (module is PianoRollModule) {
                (obj?.map?.get("bpm") as? JsonValue.Num)?.value?.let { legacyBpm ->
                    if (jacks?.map?.containsKey("tempo") != true) {
                        module.tempo.setValue(legacyBpm)
                    }
                }
                val modeStr = (obj?.map?.get("noteMode") as? JsonValue.Str)?.value
                if (modeStr != null) {
                    PianoRollModule.NoteOutputMode.entries.firstOrNull { it.name == modeStr }?.let {
                        module.noteOutputMode = it
                    }
                }
                (obj?.map?.get("playStart") as? JsonValue.Num)?.value?.toInt()?.let { module.playStartTicks = it }
                (obj?.map?.get("windowX") as? JsonValue.Num)?.value?.let { module.windowX = it.toFloat() }
                (obj?.map?.get("windowY") as? JsonValue.Num)?.value?.let { module.windowY = it.toFloat() }
                (obj?.map?.get("windowWidth") as? JsonValue.Num)?.value?.let { module.windowWidth = it.toFloat() }
                (obj?.map?.get("windowHeight") as? JsonValue.Num)?.value?.let { module.windowHeight = it.toFloat() }
                val notesArr = (obj?.map?.get("notes") as? JsonValue.Arr)?.items
                if (notesArr != null) {
                    val parsedNotes = mutableListOf<PianoRollNote>()
                    for (row in notesArr) {
                        val fields = (row as? JsonValue.Arr)?.items
                        if (fields == null || fields.size < 7) {
                            problems.add("pianoRoll '${module.name}': skipping malformed note entry.")
                            continue
                        }
                        val nums = fields.map { (it as? JsonValue.Num)?.value }
                        if (nums.any { it == null }) {
                            problems.add("pianoRoll '${module.name}': skipping non-numeric note entry.")
                            continue
                        }
                        parsedNotes.add(
                            PianoRollNote(
                                id = nums[0]!!.toInt(),
                                startTicks = nums[1]!!.toInt(),
                                durationTicks = nums[2]!!.toInt(),
                                parentId = nums[3]!!.toInt(),
                                ratio = Ratio(nums[4]!!.toInt(), nums[5]!!.toInt()),
                                rootPitch = nums[6]!!,
                                amplitude = nums.getOrNull(7) ?: PianoRollModule.NOTE_AMPLITUDE,
                            )
                        )
                    }
                    module.notes = parsedNotes
                    // Defensive: orphaned parent references become root notes at their current pitch.
                    for (note in module.notes) {
                        if (!note.isRoot && module.findNote(note.parentId) == null) {
                            problems.add("pianoRoll '${module.name}': note ${note.id} references missing parent ${note.parentId}; converting to root.")
                            note.rootPitch = 60.0 + note.ratio.semitones
                            note.parentId = -1
                            note.ratio = Ratio.UNISON
                        }
                    }
                    module.resetNextNoteId()
                }
            }
            if (module is ScoreModule) {
                val clefStr = (obj?.map?.get("clef") as? JsonValue.Str)?.value
                if (clefStr != null) {
                    Clef.entries.firstOrNull { it.name == clefStr }?.let {
                        module.scoreData.clef = it
                    }
                }
                val keyStr = (obj?.map?.get("key") as? JsonValue.Str)?.value
                if (keyStr != null) {
                    KeySignature.entries.firstOrNull { it.name == keyStr }?.let {
                        module.scoreData.keySignature = it
                    }
                }
                val num = (obj?.map?.get("timeNum") as? JsonValue.Num)?.value?.toInt()
                val den = (obj?.map?.get("timeDen") as? JsonValue.Num)?.value?.toInt()
                if (num != null && den != null && TimeSignature.isValid(num, den)) {
                    module.scoreData.timeSignature = TimeSignature(num, den)
                }
                val savedTempoBpm = (obj?.map?.get("tempoBpm") as? JsonValue.Num)?.value
                val legacyTempoBpm = if (savedTempoBpm == null) {
                    (jacks?.map?.get("tempo") as? JsonValue.Num)?.value
                } else {
                    null
                }
                val resolvedTempoBpm = savedTempoBpm ?: legacyTempoBpm
                if (resolvedTempoBpm != null && resolvedTempoBpm.isFinite() && resolvedTempoBpm > 0.0) {
                    val unitStr = (obj?.map?.get("tempoBeatUnit") as? JsonValue.Str)?.value
                    val beatUnit = unitStr?.let { u -> NoteDuration.entries.firstOrNull { it.name == u } }
                        ?: NoteDuration.QUARTER
                    val isDotted = (obj?.map?.get("tempoDotted") as? JsonValue.Bool)?.value ?: false
                    module.scoreData.tempo = ScoreTempoMarking(
                        beatUnit = beatUnit,
                        isDotted = isDotted,
                        bpm = resolvedTempoBpm.coerceIn(ScoreTempoMarking.MIN_BPM, ScoreTempoMarking.MAX_BPM),
                    )
                }
                (obj?.map?.get("autoFillRests") as? JsonValue.Bool)?.value?.let {
                    module.autoFillRests = it
                }
                (obj?.map?.get("windowX") as? JsonValue.Num)?.value?.let { module.windowX = it.toFloat() }
                (obj?.map?.get("windowY") as? JsonValue.Num)?.value?.let { module.windowY = it.toFloat() }
                (obj?.map?.get("windowWidth") as? JsonValue.Num)?.value?.let { module.windowWidth = it.toFloat() }
                (obj?.map?.get("windowHeight") as? JsonValue.Num)?.value?.let { module.windowHeight = it.toFloat() }

                val instrumentsArr = (obj?.map?.get("instruments") as? JsonValue.Arr)?.items
                if (!instrumentsArr.isNullOrEmpty()) {
                    val loadedInstruments = mutableListOf<ScoreInstrumentPart>()
                    for ((instIdx, instVal) in instrumentsArr.withIndex()) {
                        val instObj = instVal as? JsonValue.Obj ?: continue
                        val id = (instObj.map["id"] as? JsonValue.Str)?.value ?: "inst-${instIdx + 1}"
                        val name = (instObj.map["name"] as? JsonValue.Str)?.value ?: "Instrument ${instIdx + 1}"
                        val jackName = (instObj.map["jackName"] as? JsonValue.Str)?.value
                            ?: if (instIdx == 0) ScoreInstrumentPart.DEFAULT_JACK_NAME else "out_${instIdx + 1}"
                        val typeStr = (instObj.map["type"] as? JsonValue.Str)?.value
                        val instType = InstrumentType.entries.firstOrNull { it.name == typeStr } ?: ScoreInstrumentPart.DEFAULT_TYPE
                        val minMidi = ((instObj.map["minMidi"] as? JsonValue.Num)?.value?.toInt()
                            ?: ScoreInstrumentPart.DEFAULT_MIN_MIDI).coerceIn(0, 127)
                        val maxMidi = ((instObj.map["maxMidi"] as? JsonValue.Num)?.value?.toInt()
                            ?: ScoreInstrumentPart.DEFAULT_MAX_MIDI).coerceIn(minMidi, 127)
                        val staffCount = ((instObj.map["staffCount"] as? JsonValue.Num)?.value?.toInt() ?: 1).coerceIn(1, 2)
                        val upperClef = Clef.entries.firstOrNull {
                            it.name == (instObj.map["clef"] as? JsonValue.Str)?.value
                        } ?: Clef.TREBLE
                        val lowerClef = Clef.entries.firstOrNull {
                            it.name == (instObj.map["lowerClef"] as? JsonValue.Str)?.value
                        } ?: Clef.BASS
                        val upperArr = (instObj.map["measures"] as? JsonValue.Arr)?.items
                        val upperMeasures = if (upperArr != null) {
                            parseScoreMeasuresJson(upperArr)
                        } else {
                            listOf(ScoreMeasure(1, emptyList()))
                        }
                        val lowerArr = (instObj.map["lowerMeasures"] as? JsonValue.Arr)?.items
                        val lowerMeasures = if (staffCount >= 2) {
                            if (lowerArr != null) {
                                parseScoreMeasuresJson(lowerArr)
                            } else {
                                upperMeasures.ifEmpty { listOf(ScoreMeasure(1, emptyList())) }.map { m ->
                                    ScoreMeasure(
                                        number = m.number,
                                        items = emptyList(),
                                        keySignature = m.keySignature,
                                        timeSignature = m.timeSignature,
                                    )
                                }
                            }
                        } else {
                            emptyList()
                        }
                        val isMuted = (instObj.map["muted"] as? JsonValue.Bool)?.value ?: false
                        val isSoloed = (instObj.map["soloed"] as? JsonValue.Bool)?.value ?: false
                        val isInputMonitored = (instObj.map["monitored"] as? JsonValue.Bool)?.value ?: false
                        val musicXmlSound = (instObj.map["musicXmlSound"] as? JsonValue.Str)?.value
                            ?.trim()?.takeIf { it.isNotEmpty() }
                        val midiProgram = (instObj.map["midiProgram"] as? JsonValue.Num)?.value
                            ?.toInt()?.takeIf { it in 1..128 }
                        loadedInstruments.add(
                            ScoreInstrumentPart(
                                id = id,
                                name = name,
                                jackName = jackName,
                                instrumentType = instType,
                                minMidiPitch = minMidi,
                                maxMidiPitch = maxMidi,
                                staffCount = staffCount,
                                clef = upperClef,
                                lowerClef = lowerClef,
                                measures = upperMeasures.ifEmpty { listOf(ScoreMeasure(1, emptyList())) },
                                lowerMeasures = lowerMeasures,
                                isMuted = isMuted,
                                isSoloed = isSoloed,
                                isInputMonitored = isInputMonitored,
                                musicXmlSound = musicXmlSound,
                                midiProgram = midiProgram,
                            )
                        )
                    }
                    if (loadedInstruments.isNotEmpty()) {
                        module.scoreData.replaceAllInstruments(loadedInstruments)
                        module.syncInstrumentOutputs()
                    }
                } else {
                    val measuresArr = (obj?.map?.get("measures") as? JsonValue.Arr)?.items
                    val loadedMeasures = if (measuresArr != null) {
                        parseScoreMeasuresJson(measuresArr)
                    } else {
                        module.scoreData.measures.toList()
                    }
                    val singleInst = ScoreInstrumentPart(
                        id = "inst-1",
                        clef = module.scoreData.clef,
                        measures = loadedMeasures.ifEmpty { listOf(ScoreMeasure(1, emptyList())) },
                    )
                    module.scoreData.replaceAllInstruments(listOf(singleInst))
                    module.syncInstrumentOutputs()
                }
                (obj?.map?.get("loopMode") as? JsonValue.Bool)?.value?.let {
                    module.loopMode = it
                }
                val rawLoopStart = (obj?.map?.get("loopStartMeasure") as? JsonValue.Num)?.value?.toInt()
                val rawLoopEnd = (obj?.map?.get("loopEndMeasure") as? JsonValue.Num)?.value?.toInt()
                if (rawLoopStart != null || rawLoopEnd != null) {
                    val lastIdx = (module.scoreData.maxMeasureCount() - 1).coerceAtLeast(0)
                    val s = (rawLoopStart ?: module.loopStartMeasure).coerceIn(0, lastIdx)
                    val e = (rawLoopEnd ?: module.loopEndMeasure).coerceIn(s, lastIdx)
                    module.setLoopRange(s, e)
                }
                (obj?.map?.get("loopLockedOffsets") as? JsonValue.Arr)?.items
                    ?.mapNotNull { (it as? JsonValue.Num)?.value?.toInt() }
                    ?.let { module.updateLoopLockedOffsets(it.toSet()) }
                (obj?.map?.get("recordMode") as? JsonValue.Str)?.value?.let { modeName ->
                    ScoreRecordMode.entries.firstOrNull { it.name == modeName }?.let {
                        module.recordMode = it
                    }
                }
                (obj?.map?.get("recordLatencyMs") as? JsonValue.Num)?.value?.let {
                    module.recordLatencyMs = it.coerceIn(ScoreModule.MIN_LATENCY_MS, ScoreModule.MAX_LATENCY_MS)
                }
                (obj?.map?.get("recordQuantizeGrid") as? JsonValue.Str)?.value?.let { gridName ->
                    ScoreQuantizeGrid.entries.firstOrNull { it.name == gridName }?.let {
                        module.recordQuantizeGrid = it
                    }
                }
                (obj?.map?.get("recordDetectTriplets") as? JsonValue.Bool)?.value?.let {
                    module.recordDetectTriplets = it
                }
            }
            created.add(module)
            succeeded.add(module)
        }

        for ((monoRdrIdx, segEnvIdx) in monoRdrToSegEnv) {
            if (monoRdrIdx < created.size && segEnvIdx < created.size) {
                created[monoRdrIdx] = created[segEnvIdx]
            }
        }

        for (item in connectionsArr) {
            val obj = item as? JsonValue.Obj ?: continue
            val fromIdx = (obj.map["from"] as? JsonValue.Num)?.value?.toInt()
            val fromJack = (obj.map["fromJack"] as? JsonValue.Str)?.value
            val toIdx = (obj.map["to"] as? JsonValue.Num)?.value?.toInt()
            val toJack = (obj.map["toJack"] as? JsonValue.Str)?.value

            if (fromIdx == null || fromJack == null || toIdx == null || toJack == null) {
                problems.add("Connection entry is missing required fields (from: $fromIdx, fromJack: $fromJack, to: $toIdx, toJack: $toJack).")
                continue
            }

            val fromModule = created.getOrNull(fromIdx)
            if (fromModule == null) {
                problems.add("Connection source module ID $fromIdx not found.")
                continue
            }
            val toModule = created.getOrNull(toIdx)
            if (toModule == null) {
                problems.add("Connection target module ID $toIdx not found.")
                continue
            }
            if (fromModule === toModule) {
                // Skip internal connection between merged modules
                continue
            }
            val output = resolveLegacyOutputJack(fromModule, fromJack)
            if (output == null) {
                problems.add("Output jack '$fromJack' not found on module '${fromModule.name}' (type: ${fromModule.type}).")
                continue
            }
            val input = resolveLegacyInputJack(toModule, toJack)
            if (input == null) {
                problems.add("Input jack '$toJack' not found on module '${toModule.name}' (type: ${toModule.type}).")
                continue
            }
            graphState.connect(output, input)
        }
        for (module in created) {
            if (module is FloatSampleModule) {
                module.sendSample()
            } else if (module is RecorderModule) {
                module.sendData()
            }
        }
        return succeeded
        } finally {
            graphState.isDeserializing = false
        }
    }

    private fun applyModuleJacks(module: Module, obj: JsonValue.Obj?, jacks: JsonValue.Obj?) {
        jacks?.map?.forEach { (jackName, jackValue) ->
            if (module is InputModule) {
                when (jackValue) {
                    is JsonValue.Num -> {
                        module.defaultValue = jackValue.value
                        module.hasValue = true
                        module.patchJack?.setValue(jackValue.value)
                    }
                    is JsonValue.Obj -> {
                        (jackValue.map["min"] as? JsonValue.Num)?.value?.let {
                            module.defaultMin = it
                            module.patchJack?.min = it
                        }
                        (jackValue.map["max"] as? JsonValue.Num)?.value?.let {
                            module.defaultMax = it
                            module.patchJack?.max = it
                        }
                        (jackValue.map["v"] as? JsonValue.Num)?.value?.let {
                            module.defaultValue = it
                            module.hasValue = true
                            module.patchJack?.setValue(it)
                        }
                        (jackValue.map["kickable"] as? JsonValue.Bool)?.value?.let {
                            module.defaultIsKickable = it
                            module.patchJack?.isKickable = it
                        }
                        (jackValue.map["integer"] as? JsonValue.Bool)?.value?.let {
                            module.defaultIsInteger = it
                            module.patchJack?.isInteger = it
                        }
                        (jackValue.map["exponential"] as? JsonValue.Bool)?.value?.let {
                            module.defaultIsExponential = it
                            module.patchJack?.isExponential = it
                        }
                    }
                    else -> {}
                }
                return@forEach
            }
            if (module is AudioInputModule) {
                when (jackValue) {
                    is JsonValue.Num -> {
                        module.defaultValue = jackValue.value
                        module.hasValue = true
                        module.patchJack?.setValue(jackValue.value)
                    }
                    is JsonValue.Obj -> {
                        (jackValue.map["min"] as? JsonValue.Num)?.value?.let {
                            module.defaultMin = it
                            module.patchJack?.min = it
                        }
                        (jackValue.map["max"] as? JsonValue.Num)?.value?.let {
                            module.defaultMax = it
                            module.patchJack?.max = it
                        }
                        (jackValue.map["v"] as? JsonValue.Num)?.value?.let {
                            module.defaultValue = it
                            module.hasValue = true
                            module.patchJack?.setValue(it)
                        }
                        (jackValue.map["kickable"] as? JsonValue.Bool)?.value?.let {
                            module.defaultIsKickable = it
                            module.patchJack?.isKickable = it
                        }
                        (jackValue.map["add"] as? JsonValue.Bool)?.value?.let {
                            module.defaultAdd = it
                            module.patchJack?.isValueAdded = it
                        }
                        (jackValue.map["integer"] as? JsonValue.Bool)?.value?.let {
                            module.defaultIsInteger = it
                            module.patchJack?.isInteger = it
                        }
                        (jackValue.map["exponential"] as? JsonValue.Bool)?.value?.let {
                            module.defaultIsExponential = it
                            module.patchJack?.isExponential = it
                        }
                    }
                    else -> {}
                }
                return@forEach
            }
            val inputJack = resolveLegacyInputJack(module, jackName) ?: return@forEach
            if (module is RecorderModule && (jackName == "latencyMs" || jackName == "latency")) {
                val measuredFrames = AudioSettings.measuredLatencyForActiveDevices()
                if (measuredFrames >= 0) {
                    // Measured latency is available for current devices; keep measured latency instead of file value
                    return@forEach
                }
            }
            if (module is StepValueModule && jackName.startsWith("in") && jackName.substring(2).toIntOrNull() != null) {
                val hasStepValues = obj?.map?.containsKey("stepValues") == true
                if (hasStepValues) {
                    // stepValues is authoritative; do not run inputJack.setValue on step inputs
                    return@forEach
                }
                val idx = jackName.substring(2).toIntOrNull()
                if (idx != null && idx in 0 until module.numOutputs) {
                    when (jackValue) {
                        is JsonValue.Num -> module.setStepValue(idx, jackValue.value.toString())
                        is JsonValue.Obj -> {
                            (jackValue.map["v"] as? JsonValue.Num)?.value?.let { module.setStepValue(idx, it.toString()) }
                        }
                        else -> {}
                    }
                }
            }
            when (jackValue) {
                is JsonValue.Num -> inputJack.setValue(jackValue.value)
                is JsonValue.Obj -> {
                    (jackValue.map["min"] as? JsonValue.Num)?.value?.let { inputJack.min = it }
                    (jackValue.map["max"] as? JsonValue.Num)?.value?.let { inputJack.max = it }
                    (jackValue.map["v"] as? JsonValue.Num)?.value?.let { inputJack.setValue(it) }
                    (jackValue.map["kickable"] as? JsonValue.Bool)?.value?.let { inputJack.isKickable = it }
                    (jackValue.map["integer"] as? JsonValue.Bool)?.value?.let { inputJack.isInteger = it }
                    (jackValue.map["exponential"] as? JsonValue.Bool)?.value?.let { inputJack.isExponential = it }
                    if (inputJack is AudioInputJack) {
                        (jackValue.map["add"] as? JsonValue.Bool)?.value?.let { inputJack.isValueAdded = it }
                    }
                }
                else -> {}
            }
        }
    }
}

private const val MAX_EXACT_JSON_INT = 9_007_199_254_740_992.0
private const val MAX_EXACT_FLOAT_INT = 16_777_216f

internal fun formatJsonNumber(value: Double): String {
    if (!value.isFinite() || value == 0.0) return "0"
    return if (value % 1.0 == 0.0 && value >= -MAX_EXACT_JSON_INT && value <= MAX_EXACT_JSON_INT) {
        value.toLong().toString()
    } else {
        value.toString()
    }
}

internal fun formatJsonNumber(value: Float): String {
    if (!value.isFinite() || value == 0f) return "0"
    return if (value % 1f == 0f && value >= -MAX_EXACT_FLOAT_INT && value <= MAX_EXACT_FLOAT_INT) {
        value.toLong().toString()
    } else {
        value.toString()
    }
}

private fun formatDpCoordinate(dp: Float): String {
    if (!dp.isFinite()) return "0"
    if (kotlin.math.abs(dp) >= MAX_EXACT_FLOAT_INT) return formatJsonNumber(dp)
    return if (dp % 1f == 0f) dp.toInt().toString() else formatJsonNumber(kotlin.math.round(dp * 10f) / 10f)
}

internal val String.jsonEscape: String
    get() = buildString(length) {
        for (ch in this@jsonEscape) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
    }

sealed class JsonValue {
    abstract fun stringify(indentLevel: Int): String

    object Null : JsonValue() {
        override fun stringify(indentLevel: Int): String = "null"
    }
    data class Bool(val value: Boolean) : JsonValue() {
        override fun stringify(indentLevel: Int): String = value.toString()
    }
    data class Num(val value: Double) : JsonValue() {
        override fun stringify(indentLevel: Int): String = formatJsonNumber(value)
    }
    data class Str(val value: String) : JsonValue() {
        override fun stringify(indentLevel: Int): String = "\"${value.jsonEscape}\""
    }
    data class Arr(val items: List<JsonValue>) : JsonValue() {
        override fun stringify(indentLevel: Int): String {
            if (items.isEmpty()) return "[]"
            val allPrimitives = items.all { it is Num || it is Str || it is Bool || it is Null }
            if (allPrimitives && items.size <= 32) {
                return items.joinToString(prefix = "[", postfix = "]") { it.stringify(0) }
            }
            val indent = "  ".repeat(indentLevel)
            val innerIndent = "  ".repeat(indentLevel + 1)
            return buildString {
                append("[\n")
                items.forEachIndexed { i, item ->
                    if (i > 0) append(",\n")
                    append(innerIndent)
                    append(item.stringify(indentLevel + 1))
                }
                append("\n")
                append(indent)
                append("]")
            }
        }
    }
    data class Obj(val map: Map<String, JsonValue>) : JsonValue() {
        override fun stringify(indentLevel: Int): String {
            if (map.isEmpty()) return "{}"
            val indent = "  ".repeat(indentLevel)
            val innerIndent = "  ".repeat(indentLevel + 1)
            return buildString {
                append("{\n")
                var first = true
                for ((key, value) in map) {
                    if (!first) append(",\n")
                    first = false
                    append(innerIndent)
                    append("\"${key.jsonEscape}\": ")
                    append(value.stringify(indentLevel + 1))
                }
                append("\n")
                append(indent)
                append("}")
            }
        }
    }
}

class JsonParser(private val input: String) {
    private var pos = 0

    fun parse(): JsonValue {
        skipWs()
        return parseValue()
    }

    private fun parseValue(): JsonValue {
        skipWs()
        return when (peek()) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't', 'f' -> parseBool()
            'n' -> parseNull()
            else -> parseNumber()
        }
    }

    private fun parseObject(): JsonValue.Obj {
        expect('{')
        val map = mutableMapOf<String, JsonValue>()
        skipWs()
        if (peek() == '}') { advance(); return JsonValue.Obj(map) }
        while (true) {
            skipWs()
            val key = parseString().value
            skipWs()
            expect(':')
            map[key] = parseValue()
            skipWs()
            if (peek() == '}') { advance(); break }
            expect(',')
        }
        return JsonValue.Obj(map)
    }

    private fun parseArray(): JsonValue.Arr {
        expect('[')
        val items = mutableListOf<JsonValue>()
        skipWs()
        if (peek() == ']') { advance(); return JsonValue.Arr(items) }
        while (true) {
            items.add(parseValue())
            skipWs()
            if (peek() == ']') { advance(); break }
            expect(',')
        }
        return JsonValue.Arr(items)
    }

    private fun parseString(): JsonValue.Str {
        expect('"')
        val sb = StringBuilder()
        while (pos < input.length && input[pos] != '"') {
            if (input[pos] == '\\') {
                pos++
                val esc = input.getOrNull(pos)
                    ?: throw IllegalArgumentException("Unterminated escape in string at pos $pos")
                when (esc) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (pos + 4 >= input.length) {
                            throw IllegalArgumentException("Invalid \\u escape at pos $pos")
                        }
                        val hex = input.substring(pos + 1, pos + 5)
                        val code = hex.toIntOrNull(16)
                            ?: throw IllegalArgumentException("Invalid \\u escape '\\u$hex' at pos $pos")
                        sb.append(code.toChar())
                        pos += 4
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(input[pos])
            }
            pos++
        }
        expect('"')
        return JsonValue.Str(sb.toString())
    }

    private fun parseBool(): JsonValue.Bool {
        return when {
            input.startsWith("true", pos) -> {
                pos += 4
                JsonValue.Bool(true)
            }
            input.startsWith("false", pos) -> {
                pos += 5
                JsonValue.Bool(false)
            }
            else -> throw IllegalArgumentException("Expected boolean at pos $pos")
        }
    }

    private fun parseNull(): JsonValue.Null {
        if (!input.startsWith("null", pos)) {
            throw IllegalArgumentException("Expected 'null' at pos $pos")
        }
        pos += 4
        return JsonValue.Null
    }

    private fun parseNumber(): JsonValue.Num {
        val start = pos
        if (pos < input.length && input[pos] == '-') pos++
        while (pos < input.length && input[pos].isDigit()) pos++
        if (pos < input.length && input[pos] == '.') {
            pos++
            while (pos < input.length && input[pos].isDigit()) pos++
        }
        if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
            pos++
            if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
            while (pos < input.length && input[pos].isDigit()) pos++
        }
        return JsonValue.Num(input.substring(start, pos).toDouble())
    }

    private fun skipWs() { while (pos < input.length && input[pos].isWhitespace()) pos++ }
    private fun peek(): Char = input.getOrElse(pos) { ' ' }
    private fun advance() { pos++ }
    private fun expect(c: Char) {
        if (pos >= input.length || input[pos] != c)
            throw IllegalArgumentException("Expected '$c' at pos $pos, got '${input.getOrNull(pos)}'")
        pos++
    }
}

internal fun resolveLegacyInputJack(module: Module, serializedName: String): com.syntona.dataflow.model.InputJack? {
    if (module is EnvSegModule) {
        when {
            serializedName.equals("queueOn", ignoreCase = true) || serializedName.equals("on", ignoreCase = true) -> return module.onIn
            serializedName.equals("queueOff", ignoreCase = true) || serializedName.equals("off", ignoreCase = true) -> return module.offIn
            serializedName.equals("loop", ignoreCase = true) || serializedName.equals("queueLoop", ignoreCase = true) -> {
                module.loopInput.isChecked = true
                return module.onIn
            }
            serializedName.equals("queue", ignoreCase = true) -> return module.onIn
            serializedName.equals("looping", ignoreCase = true) -> return module.loopInput
            serializedName.equals("rate", ignoreCase = true) || serializedName.equals("speed", ignoreCase = true) -> return module.speed
            serializedName.equals("amplitude", ignoreCase = true) -> return module.amplitude
        }
    }
    if (module is SamplePlayerModule) {
        when {
            serializedName.equals("on", ignoreCase = true) -> return module.onIn
            serializedName.equals("off", ignoreCase = true) -> return module.offIn
            serializedName.equals("stop", ignoreCase = true) -> return module.stopIn
            serializedName.equals("loop", ignoreCase = true) || serializedName.equals("queueLoop", ignoreCase = true) -> {
                module.loopInput.isChecked = true
                return module.onIn
            }
            serializedName.equals("looping", ignoreCase = true) -> return module.loopInput
            serializedName.equals("rate", ignoreCase = true) || serializedName.equals("speed", ignoreCase = true) -> return module.speed
            serializedName.equals("amplitude", ignoreCase = true) -> return module.amplitude
        }
    }

    // 1. Direct match
    module.inputs.find { it.name == serializedName }?.let { return it }

    // 2. Coerced name
    val coerced = when {
        serializedName == "rate(hz)" -> "rateHz"
        serializedName == "delay(ms)" -> "delayMs"
        serializedName == "inc" -> "kick"
        serializedName == "rate" -> "speed"
        serializedName == "loop" -> "looping"
        serializedName == "enable" -> "enabled"
        module is ClockDividerModule && serializedName.equals("N", ignoreCase = true) -> "divisor"
        module is StepperModule && (serializedName.equals("N", ignoreCase = true) || serializedName.equals("limit", ignoreCase = true)) -> "length"
        module is com.syntona.dataflow.modules.PackNoteModule && serializedName.equals("duration", ignoreCase = true) -> "durationMs"
        serializedName.startsWith("input", ignoreCase = true) -> "in" + serializedName.substring(5)
        else -> null
    }
    if (coerced != null) {
        module.inputs.find { it.name == coerced }?.let { return it }
    }

    // 3. Case-insensitive match
    module.inputs.find { it.name.equals(serializedName, ignoreCase = true) }?.let { return it }
    if (coerced != null) {
        module.inputs.find { it.name.equals(coerced, ignoreCase = true) }?.let { return it }
    }

    // 4. Special cases
    if (module is SequenceModule && (serializedName == "in" || serializedName == "kick")) {
        return module.kick
    }
    if (module is UnitGeneratorModule && module.unit is com.softsynth.ksyn.unitgen.UnitGate) {
        if (serializedName.equals("trigger", ignoreCase = true)) {
            module.triggerJack?.let { return it }
            module.onJack?.let { return it }
        }
    }
    if (module is ClockDividerModule && (serializedName.equals("N", ignoreCase = true) || serializedName.equals("divisor", ignoreCase = true))) {
        return module.divisor
    }
    if (module is StepperModule) {
        if (serializedName.equals("loop", ignoreCase = true) || serializedName.equals("looping", ignoreCase = true)) {
            return module.loop
        }
        if (serializedName.equals("N", ignoreCase = true) || serializedName.equals("limit", ignoreCase = true) || serializedName.equals("length", ignoreCase = true)) {
            return module.length
        }
    }
    if (module is PassModule && (serializedName.equals("enable", ignoreCase = true) || serializedName.equals("enabled", ignoreCase = true))) {
        return module.enabled
    }
    if (module is ModuloSelectModule && (serializedName.equals("in", ignoreCase = true) || serializedName.equals("inc", ignoreCase = true) || serializedName.equals("kick", ignoreCase = true))) {
        return module.input
    }

    return null
}

internal fun resolveLegacyOutputJack(module: Module, serializedName: String): com.syntona.dataflow.model.OutputJack? {
    if (module is EnvSegModule && (serializedName.equals("output", ignoreCase = true) || serializedName.equals("out", ignoreCase = true))) {
        return module.output
    }

    // 1. Direct match
    module.outputs.find { it.name == serializedName }?.let { return it }

    // 2. Coerced name
    val coerced = when {
        serializedName == "value" -> "out"
        serializedName.startsWith("output", ignoreCase = true) -> "out" + serializedName.substring(6)
        serializedName.startsWith("value", ignoreCase = true) -> "out" + serializedName.substring(5)
        serializedName.startsWith("out", ignoreCase = true) -> "value" + serializedName.substring(3)
        else -> null
    }
    if (coerced != null) {
        module.outputs.find { it.name == coerced }?.let { return it }
    }

    // 3. Case-insensitive match
    module.outputs.find { it.name.equals(serializedName, ignoreCase = true) }?.let { return it }
    if (coerced != null) {
        module.outputs.find { it.name.equals(coerced, ignoreCase = true) }?.let { return it }
    }

    // 4. Special cases
    if (module is SequenceModule && serializedName == "all") {
        return module.mainOutput
    }
    if (module is ScoreModule && serializedName.equals("out", ignoreCase = true)) {
        return module.output
    }

    return null
}

