package com.syntona.dataflow.score

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.softsynth.ksyn.voices.Articulation
import com.syntona.core.audio.AudioSettings
import com.syntona.core.audio.SynthKSyn
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.EngineAware
import com.syntona.dataflow.engine.KickJackCommand
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.VoiceOutputJack
import com.syntona.dataflow.modules.PianoRollTiming
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Staff notation score module under `music.compose`.
 * Displays a stave with key signature, time signature, notes, and rests rendered via SMuFL (Leland),
 * accepts MIDI Voice input on [input] for step recording, and outputs timed [Message.VoiceMessage] events on [output].
 */
class ScoreModule : Module("score"), EngineAware {
    val start = addCommandInput("start")
    val stop = addCommandInput("stop")
    val speed = addInput("speed").also {
        it.min = MIN_SPEED
        it.max = MAX_SPEED
        it.setValue(DEFAULT_SPEED)
    }
    val input = addVoiceInput("in")
    private val primaryOutput = addVoiceOutput(ScoreInstrumentPart.DEFAULT_JACK_NAME)
    val output: VoiceOutputJack get() = outputForInstrument(0)
    val tempo = addOutput("tempo")

    val scoreData = ScoreData()

    private val instrumentOutputs = linkedMapOf<String, VoiceOutputJack>().apply {
        scoreData.instruments.firstOrNull()?.let { put(it.id, primaryOutput) }
    }

    var windowX: Float? = null
    var windowY: Float? = null
    var windowWidth: Float? = null
    var windowHeight: Float? = null

    var isPlaying by mutableStateOf(false)
        private set

    var activeItemIndex by mutableStateOf<Int?>(null)
        private set

    var activeItemsByStaff by mutableStateOf<Map<ScoreStaffId, Int>>(emptyMap())
        private set

    var isStepRecording by mutableStateOf(false)
        private set

    var cursorPosition by mutableStateOf<ScoreCursorPosition?>(null)
        internal set

    var stepRecordDuration by mutableStateOf(NoteDuration.QUARTER)
    var stepRecordArticulation by mutableStateOf(Articulation.NORMAL)
    var stepRecordStaccato: Boolean
        get() = stepRecordArticulation == Articulation.STACCATO
        set(value) {
            stepRecordArticulation = if (value) {
                Articulation.STACCATO
            } else if (stepRecordArticulation == Articulation.STACCATO) {
                Articulation.NORMAL
            } else {
                stepRecordArticulation
            }
        }
    var stepRecordDotted by mutableStateOf(false)
    var stepRecordTupletRatio by mutableStateOf<Pair<Int, Int>?>(null)
    var autoFillRests by mutableStateOf(true)
    var loopMode by mutableStateOf(false)
    var loopStartMeasure by mutableStateOf(0)
        private set
    var loopEndMeasure by mutableStateOf(DEFAULT_LOOP_END_MEASURE)
        private set

    /**
     * 0-based measure offsets relative to [loopStartMeasure] that are locked against real-time
     * recording overwrites while looping. Travels with the left edge of the loop.
     */
    var loopLockedOffsets by mutableStateOf<Set<Int>>(emptySet())
        private set

    fun toggleLoopMode() {
        loopMode = !loopMode
    }

    /** Returns the clamped contiguous 0-based measure range currently targeted for looping. */
    fun effectiveLoopRange(measureCount: Int = scoreData.maxMeasureCount()): IntRange {
        val lastIdx = (measureCount - 1).coerceAtLeast(0)
        val start = loopStartMeasure.coerceIn(0, lastIdx)
        val end = loopEndMeasure.coerceIn(start, lastIdx)
        return start..end
    }

    /** Sets the contiguous 0-based inclusive measure loop range, clamped to existing measures. */
    fun setLoopRange(startMeasureIdx: Int, endMeasureIdx: Int) {
        val lastIdx = (scoreData.maxMeasureCount() - 1).coerceAtLeast(0)
        val clampedStart = startMeasureIdx.coerceIn(0, lastIdx)
        val clampedEnd = endMeasureIdx.coerceIn(clampedStart, lastIdx)
        loopStartMeasure = clampedStart
        loopEndMeasure = clampedEnd
        val maxOffset = clampedEnd - clampedStart
        if (loopLockedOffsets.any { it !in 0..maxOffset }) {
            loopLockedOffsets = loopLockedOffsets.filterTo(linkedSetOf()) { it in 0..maxOffset }
        }
    }

    /** Returns `true` if 0-based [measureIdx] is inside the active loop and currently locked. */
    fun isMeasureLockedInLoop(measureIdx: Int, measureCount: Int = scoreData.maxMeasureCount()): Boolean {
        if (!loopMode) return false
        return isLoopOffsetLocked(measureIdx, measureCount)
    }

    /**
     * Returns `true` if 0-based [measureIdx] is within [effectiveLoopRange] and its relative
     * offset is locked (regardless of whether [loopMode] is enabled).
     */
    fun isLoopOffsetLocked(measureIdx: Int, measureCount: Int = scoreData.maxMeasureCount()): Boolean {
        val range = effectiveLoopRange(measureCount)
        if (measureIdx !in range) return false
        return (measureIdx - range.first) in loopLockedOffsets
    }

    /** Toggles the loop lock state for 0-based [measureIdx] if it lies inside [effectiveLoopRange]. */
    fun toggleLoopMeasureLock(measureIdx: Int) {
        val range = effectiveLoopRange()
        if (measureIdx !in range) return
        val offset = measureIdx - range.first
        loopLockedOffsets = if (offset in loopLockedOffsets) {
            loopLockedOffsets - offset
        } else {
            loopLockedOffsets + offset
        }
    }

    /** Sets the loop lock state for 0-based [measureIdx] if it lies inside [effectiveLoopRange]. */
    fun setLoopMeasureLocked(measureIdx: Int, locked: Boolean) {
        val range = effectiveLoopRange()
        if (measureIdx !in range) return
        val offset = measureIdx - range.first
        loopLockedOffsets = if (locked) loopLockedOffsets + offset else loopLockedOffsets - offset
    }

    /** Replaces [loopLockedOffsets] with valid offsets inside the current [effectiveLoopRange]. */
    fun updateLoopLockedOffsets(offsets: Set<Int>) {
        val range = effectiveLoopRange()
        val maxOffset = range.last - range.first
        loopLockedOffsets = offsets.filterTo(linkedSetOf()) { it in 0..maxOffset }
    }

    /** 0-based instrument index currently armed for real-time MIDI recording, or `null` if none. */
    var recordArmedInstrumentIdx by mutableStateOf<Int?>(null)
        private set

    var isRealTimeRecording by mutableStateOf(false)
        private set

    var recordMode by mutableStateOf(ScoreRecordMode.REPLACE)
    var recordLatencyMs by mutableStateOf(estimatedOutputLatencyMs())
    var recordQuantizeGrid by mutableStateOf(ScoreQuantizeGrid.SIXTEENTH)
    var recordDetectTriplets by mutableStateOf(true)

    /** 0-based measure currently capturing real-time MIDI events before its barline commit. */
    var activeRecordingMeasureIdx by mutableStateOf<Int?>(null)
        private set

    /**
     * Optional UI hook invoked when a real-time recorded measure commits, allowing [ScoreEditor]
     * to record an undoable command for `(staffId, beforeMeasures, afterMeasures)`.
     */
    var onRealTimeMeasuresCommitted: ((ScoreStaffId, List<ScoreMeasure>, List<ScoreMeasure>) -> Unit)? = null

    /** Exclusively toggles real-time record-arming for [instrumentIdx] (at most one instrument armed). */
    fun toggleRecordArm(instrumentIdx: Int) {
        if (instrumentIdx !in scoreData.instruments.indices) {
            recordArmedInstrumentIdx = null
            return
        }
        recordArmedInstrumentIdx = if (recordArmedInstrumentIdx == instrumentIdx) null else instrumentIdx
    }

    /** Sets the armed instrument index directly (clamped or cleared when invalid). */
    fun setRecordArmedInstrument(instrumentIdx: Int?) {
        recordArmedInstrumentIdx = instrumentIdx?.takeIf { it in scoreData.instruments.indices }
    }

    /** Returns `true` if [instrumentIdx] should sound (not muted and passes solo filtering). */
    fun isInstrumentAudible(instrumentIdx: Int): Boolean {
        val part = scoreData.instruments.getOrNull(instrumentIdx) ?: return false
        val anySoloed = scoreData.instruments.any { it.isSoloed }
        val isSoloActive = if (anySoloed) part.isSoloed else true
        return !part.isMuted && isSoloActive
    }

    /** Toggles Mute for [instrumentIdx], silencing any ringing playback notes if it becomes inaudible. */
    fun toggleMute(instrumentIdx: Int) {
        val part = scoreData.instruments.getOrNull(instrumentIdx) ?: return
        scoreData.instruments[instrumentIdx] = part.copy(isMuted = !part.isMuted)
        silenceInaudibleIfPlaying()
    }

    /** Toggles Solo for [instrumentIdx], silencing any ringing playback notes on non-soloed instruments. */
    fun toggleSolo(instrumentIdx: Int) {
        val part = scoreData.instruments.getOrNull(instrumentIdx) ?: return
        scoreData.instruments[instrumentIdx] = part.copy(isSoloed = !part.isSoloed)
        silenceInaudibleIfPlaying()
    }

    /** Exclusively toggles live MIDI input monitoring (`I`) for [instrumentIdx] (at most one instrument monitored). */
    fun toggleInputMonitor(instrumentIdx: Int) {
        val target = scoreData.instruments.getOrNull(instrumentIdx) ?: return
        val nextEnabled = !target.isInputMonitored
        for (i in scoreData.instruments.indices) {
            val part = scoreData.instruments[i]
            val shouldMonitor = nextEnabled && i == instrumentIdx
            if (part.isInputMonitored != shouldMonitor) {
                scoreData.instruments[i] = part.copy(isInputMonitored = shouldMonitor)
            }
        }
    }

    private fun silenceInaudibleIfPlaying() {
        if (!isPlaying) return
        val now = ScoreClock.now()
        val e = engine
        if (e != null) {
            e.post(SilenceInaudibleScoreInstrumentsCommand(this, now))
        } else {
            silenceInaudibleInstruments(now)
        }
    }

    internal fun silenceInaudibleInstruments(now: ScoreTime) {
        for (i in scoreData.instruments.indices) {
            if (!isInstrumentAudible(i)) {
                silenceActivePlaybackNotesForInstrument(i, now)
            }
        }
    }

    /**
     * Estimates output audio latency as 3/4 of the measured round-trip latency for active devices,
     * falling back to `0.0 ms` when no calibration is stored.
     */
    fun estimatedOutputLatencyMs(): Double {
        val measuredFrames = AudioSettings.measuredLatencyForActiveDevices()
        if (measuredFrames <= 0) return 0.0
        val sampleRate = runCatching { SynthKSyn.synth.frameRate.toDouble() }
            .getOrDefault(44100.0)
            .takeIf { it > 0.0 } ?: 44100.0
        val roundTripMs = measuredFrames * 1000.0 / sampleRate
        return ((roundTripMs * OUTPUT_LATENCY_FRACTION) * 10.0).roundToInt() / 10.0
    }

    init {
        if (autoFillRests) {
            fillEmptyMeasuresWithRests()
        }
    }

    fun fillEmptyMeasuresWithRests() {
        for (staff in scoreData.allStaffIds()) {
            val ms = scoreData.staffMeasures(staff)
            val filled = ScoreEditing.fillMeasuresWithRests(ms, scoreData.timeSignature)
            if (filled !== ms) {
                scoreData.replaceStaffMeasures(staff, filled)
            }
        }
    }

    /**
     * Resolves the [ScoreTuplet] to attach to a newly inserted item at [measureIdx]/[insertIdx].
     * Continues an immediately preceding incomplete tuplet group when [stepRecordTupletRatio]
     * matches, or when [stepRecordTupletRatio] is `null` and either [joinPrecedingIncomplete] is
     * true or the insertion falls before subsequent items in the same measure. Otherwise begins a
     * new group keyed off [baseTicks] when [stepRecordTupletRatio] is active.
     */
    fun resolveTupletForInsertion(
        measures: List<ScoreMeasure>,
        measureIdx: Int,
        insertIdx: Int,
        baseTicks: Int,
        joinPrecedingIncomplete: Boolean = false,
    ): ScoreTuplet? {
        val ratio = stepRecordTupletRatio
        val measure = measures.getOrNull(measureIdx)
        val prevIdx = insertIdx - 1
        if (measure != null && prevIdx in measure.items.indices) {
            val prevTuplet = measure.items[prevIdx].tuplet
            if (prevTuplet != null) {
                val canJoinPreceding = if (ratio != null) {
                    prevTuplet.actualCount == ratio.first && prevTuplet.normalCount == ratio.second
                } else {
                    joinPrecedingIncomplete || insertIdx < measure.items.size
                }
                if (canJoinPreceding) {
                    var groupStart = prevIdx
                    while (groupStart > 0 && measure.items[groupStart - 1].tuplet?.groupId == prevTuplet.groupId) {
                        groupStart--
                    }
                    var groupEnd = prevIdx
                    while (groupEnd + 1 < measure.items.size &&
                        measure.items[groupEnd + 1].tuplet?.groupId == prevTuplet.groupId
                    ) {
                        groupEnd++
                    }
                    // When auto-fill rests populated trailing rests inside this tuplet, check whether
                    // the prefix up to `prevIdx` still has room in the tuplet group.
                    val prefixEnd = if (ratio != null && (prevIdx + 1..groupEnd).all { measure.items[it] is ScoreItem.Rest }) {
                        prevIdx
                    } else {
                        groupEnd
                    }
                    val unscaledSum = (groupStart..prefixEnd).sumOf { measure.items[it].totalTicks }
                    val targetSum = if (prevTuplet.baseTicks > 0) {
                        prevTuplet.actualCount * prevTuplet.baseTicks
                    } else {
                        Int.MAX_VALUE
                    }
                    val isGroupFull = if (prevTuplet.baseTicks > 0) {
                        unscaledSum >= targetSum
                    } else {
                        (prefixEnd - groupStart + 1) >= prevTuplet.actualCount
                    }
                    if (!isGroupFull) {
                        return prevTuplet
                    }
                }
            }
        }
        val activeRatio = ratio ?: return null
        val usedIds = ScoreEditing.collectTupletGroupIds(measures)
        return ScoreTuplet(
            groupId = ScoreEditing.nextTupletGroupId(usedIds),
            actualCount = activeRatio.first,
            normalCount = activeRatio.second,
            baseTicks = baseTicks.coerceAtLeast(1),
        )
    }

    var lastStepRecordedText by mutableStateOf<String?>(null)
        internal set

    var stepRecordRevision by mutableStateOf(0)
        internal set

    private data class OpenRecordedNote(
        val tag: Int,
        val midiPitch: Int,
        var startTick: Double,
        val amplitude: Double,
        val staffIdx: Int,
    )

    private data class SoundingNote(
        val pitch: Double,
        val token: Long,
    )

    private var engine: DataFlowEngine? = null
    private val scheduledEvents = mutableListOf<ScheduledEvent>()
    private val noteOffCleanupEvents = mutableSetOf<ScheduledEvent>()
    private val soundingNotesByOutput = linkedMapOf<VoiceOutputJack, MutableMap<Int, SoundingNote>>() // jack -> (tag -> sounding note)
    private val monitoredNoteTagsByInstrument = mutableMapOf<Int, MutableSet<Int>>()

    // Active playback cycle clock state (used for real-time MIDI timestamping & live mid-loop edits)
    private var playbackCycleStartTime: ScoreTime = ScoreTime(0L)
    private var playbackCycleStartTick: RationalTicks = RationalTicks.ZERO
    private var playbackCycleStartTickDouble: Double = 0.0
    private var playbackCycleEndTick: RationalTicks = RationalTicks.ZERO
    private var playbackTotalScoreEndTick: RationalTicks = RationalTicks.ZERO
    private var playbackNsPerTick: Double = 0.0
    private var playbackMeasureStartTicks: List<RationalTicks> = emptyList()
    private var playbackMeasureEndTicks: List<RationalTicks> = emptyList()
    private var playbackMeasureNsPerTick: List<Double> = emptyList()
    private var playbackMeasureEffectiveBpm: List<Double> = emptyList()
    private var nextSoundingNoteToken: Long = 0L
    private var lastSentTempoBpm: Double? = null

    fun currentSpeedFactor(): Double {
        val raw = speed.getDoubleValue(DEFAULT_SPEED)
        return if (raw.isFinite()) raw.coerceIn(MIN_SPEED, MAX_SPEED) else DEFAULT_SPEED
    }

    fun effectiveTempoMarkingAtMeasure(measureIdx: Int): ScoreTempoMarking {
        val maxCount = scoreData.maxMeasureCount().coerceAtLeast(1)
        val limit = measureIdx.coerceIn(0, maxCount - 1)
        var effective = scoreData.instruments.firstNotNullOfOrNull { it.measures.firstOrNull()?.tempo }
            ?: scoreData.tempo
        for (mIdx in 1..limit) {
            scoreData.instruments.firstNotNullOfOrNull { it.measures.getOrNull(mIdx)?.tempo }
                ?.let { effective = it }
        }
        return effective
    }

    fun effectiveQuarterBpmAtMeasure(measureIdx: Int): Double =
        effectiveTempoMarkingAtMeasure(measureIdx).quarterBpm * currentSpeedFactor()

    // Real-time MIDI recording buffers (deferred commit at measure barlines / loop wrap / stop)
    private val openRecordedNotes = linkedMapOf<Int, OpenRecordedNote>()
    private val bufferedNotesByStaffMeasure = linkedMapOf<Pair<Int, Int>, MutableList<RecordedRawNote>>()
    private val carriedNotesByStaffMeasure = linkedMapOf<Pair<Int, Int>, MutableList<RecordedRawNote>>()
    private val punchedReplaceMeasures = mutableSetOf<Pair<Int, Int>>()

    fun outputForInstrument(instrumentIdx: Int): VoiceOutputJack {
        val part = scoreData.instruments.getOrNull(instrumentIdx) ?: return primaryOutput
        return instrumentOutputs[part.id] ?: primaryOutput
    }

    fun syncInstrumentOutputs() {
        val parts = scoreData.instruments.toList()
        if (parts.isEmpty()) return

        val activeIds = parts.map { it.id }.toSet()
        val staleIds = instrumentOutputs.keys.filter { it !in activeIds }
        for (staleId in staleIds) {
            val staleJack = instrumentOutputs.remove(staleId)
            if (staleJack != null) {
                detachAndRemoveOutput(staleJack)
            }
        }

        // Preserve each instrument's VoiceOutputJack across reorders and edits so wires
        // remain attached to their intended instrument; reuse primaryOutput only if it is
        // currently unassigned in outputs.
        for (part in parts) {
            if (part.id !in instrumentOutputs) {
                val canReusePrimary = primaryOutput in outputs && primaryOutput !in instrumentOutputs.values
                if (canReusePrimary) {
                    instrumentOutputs[part.id] = primaryOutput
                } else {
                    val existingNames = outputs.map { it.name }
                    val jackName = ScoreInstrumentPart.uniqueJackName(part.jackName, existingNames)
                    instrumentOutputs[part.id] = addVoiceOutput(jackName)
                }
            }
        }

        // Synchronize jack names (including renames of existing instruments).
        val assignedNames = outputs.filter { it !in instrumentOutputs.values }.map { it.name }.toMutableSet()
        for (iIdx in scoreData.instruments.indices) {
            val part = scoreData.instruments[iIdx]
            val jack = instrumentOutputs[part.id] ?: continue
            val uniqueName = ScoreInstrumentPart.uniqueJackName(part.jackName, assignedNames)
            assignedNames.add(uniqueName)
            if (uniqueName != part.jackName) {
                scoreData.instruments[iIdx] = part.copy(jackName = uniqueName)
            }
            if (jack.name != uniqueName) {
                jack.name = uniqueName
            }
        }

        // Match module output jack vertical order to the score instrument order.
        reorderOutputs(scoreData.instruments.mapNotNull { instrumentOutputs[it.id] })
        val armed = recordArmedInstrumentIdx
        if (armed != null && armed !in scoreData.instruments.indices) {
            recordArmedInstrumentIdx = null
        }
    }

    private fun detachAndRemoveOutput(jack: VoiceOutputJack) {
        val activeNotes = soundingNotesByOutput.remove(jack)
        if (!activeNotes.isNullOrEmpty()) {
            val now = ScoreClock.now()
            for ((tag, sounding) in activeNotes) {
                jack.send(
                    Message.VoiceMessage(
                        time = now,
                        opcode = Message.VoiceOpcode.NOTE_OFF,
                        tag = tag,
                        value = sounding.pitch,
                        extra = 0.0,
                    )
                )
            }
        }
        removeOutput(jack)
        parentPatch?.graphState?.let { gs ->
            val toDisconnect = gs.connections.filter { conn -> conn.output == jack }
            toDisconnect.forEach { conn -> gs.disconnect(conn.output, conn.input) }
            if (gs.engine == null) {
                gs.jackOffsets.remove(jack)
                gs.jackBounds.remove(jack)
                gs.jackMarkerCenters.remove(jack)
            }
        }
    }

    override fun setEngine(engine: DataFlowEngine) {
        this.engine = engine
    }

    fun getEngine(): DataFlowEngine? = engine

    fun setStepRecordingEnabled(enabled: Boolean) {
        if (enabled) {
            if (isRealTimeRecording) {
                val e = engine
                if (e != null) {
                    e.post(ToggleRealTimeRecordCommand(this, ScoreClock.now(), enable = false))
                } else {
                    stopRealTimeRecording(ScoreClock.now())
                }
            }
            if (cursorPosition == null) {
                cursorPosition = ScoreEditing.defaultStepCursor(scoreData.measures, scoreData.timeSignature)
            }
        }
        isStepRecording = enabled
        if (!enabled) {
            lastStepRecordedText = null
        }
    }

    fun exitStepRecording() {
        setStepRecordingEnabled(false)
    }

    fun placeCursor(position: ScoreCursorPosition?) {
        cursorPosition = position
    }

    /**
     * Toggles real-time MIDI recording into the armed instrument while playing/looping.
     * Auto-arms instrument 0 if none is armed, starts playback if stopped, or punches in/out live.
     */
    fun requestRealTimeRecordToggle(now: ScoreTime = ScoreClock.now()) {
        val e = engine
        if (isRealTimeRecording) {
            if (e != null) {
                e.post(ToggleRealTimeRecordCommand(this, now, enable = false))
            } else {
                stopRealTimeRecording(now)
            }
        } else {
            if (e != null) {
                e.post(ToggleRealTimeRecordCommand(this, now, enable = true))
            } else {
                startRealTimeRecording(now)
            }
        }
    }

    internal fun startRealTimeRecording(now: ScoreTime = ScoreClock.now()) {
        isStepRecording = false
        lastStepRecordedText = null
        if (recordArmedInstrumentIdx == null && scoreData.instruments.isNotEmpty()) {
            recordArmedInstrumentIdx = 0
        }
        openRecordedNotes.clear()
        bufferedNotesByStaffMeasure.clear()
        carriedNotesByStaffMeasure.clear()
        punchedReplaceMeasures.clear()
        isRealTimeRecording = true
        if (!isPlaying) {
            startPlayback(now, startCursor = cursorPosition)
        } else {
            notifyScoreEditedWhilePlaying(now)
        }
    }

    internal fun stopRealTimeRecording(now: ScoreTime = ScoreClock.now()) {
        if (!isRealTimeRecording) return
        flushAllRecordedNotes(now)
        punchedReplaceMeasures.clear()
        isRealTimeRecording = false
        activeRecordingMeasureIdx = null
    }

    override fun onMessageReceived(jack: InputJack, msg: Message) {
        if (jack === speed && msg is Message.FloatValue) {
            if (isPlaying) {
                resyncPlaybackTempo(msg.time, emitTempo = true)
            }
        } else if (jack === input && msg is Message.VoiceMessage) {
            val stepHandledInst = if (isStepRecording && !isRealTimeRecording) {
                val targetStaff = cursorPosition?.staff ?: ScoreStaffId(0, 0)
                handleIncomingVoiceMessage(msg)
                if (!isPlaying) targetStaff.instrumentIdx else null
            } else {
                null
            }
            val realTimeHandledInst = if (isRealTimeRecording) {
                val armIdx = recordArmedInstrumentIdx
                handleRealTimeVoiceMessage(msg)
                armIdx
            } else {
                null
            }
            forwardMonitoredVoiceMessage(msg, skipInstrumentIdx = realTimeHandledInst ?: stepHandledInst)
        }
        super.onMessageReceived(jack, msg)
    }

    private fun isVoiceNoteOff(msg: Message.VoiceMessage): Boolean =
        msg.opcode == Message.VoiceOpcode.NOTE_OFF ||
            (msg.opcode == Message.VoiceOpcode.NOTE_ON && msg.extra <= 0.0)

    private fun forwardMonitoredVoiceMessage(msg: Message.VoiceMessage, skipInstrumentIdx: Int?) {
        val noteOff = isVoiceNoteOff(msg)
        for (instIdx in scoreData.instruments.indices) {
            if (instIdx == skipInstrumentIdx) continue
            val part = scoreData.instruments[instIdx]
            val trackedTags = monitoredNoteTagsByInstrument.getOrPut(instIdx) { mutableSetOf() }
            val shouldSend = if (noteOff) {
                part.isInputMonitored || msg.tag in trackedTags
            } else {
                part.isInputMonitored && isInstrumentAudible(instIdx)
            }
            if (!shouldSend) continue
            outputForInstrument(instIdx).send(msg)
            if (noteOff) {
                trackedTags.remove(msg.tag)
            } else if (msg.opcode == Message.VoiceOpcode.NOTE_ON) {
                trackedTags.add(msg.tag)
            }
        }
    }

    private fun handleIncomingVoiceMessage(msg: Message.VoiceMessage) {
        val targetStaff = cursorPosition?.staff ?: ScoreStaffId(0, 0)
        val targetOutput = outputForInstrument(targetStaff.instrumentIdx)
        if (!isPlaying) {
            targetOutput.send(msg)
        }
        val isNoteOn = (msg.opcode == Message.VoiceOpcode.NOTE_ON || msg.opcode == Message.VoiceOpcode.NOTE) &&
            msg.extra > 0.0
        if (!isNoteOn) return

        if (!msg.value.isFinite()) return
        val midiPitch = msg.value.roundToInt().coerceIn(0, 127)
        val cmd = StepRecordScoreNoteCommand(
            module = this,
            midiPitch = midiPitch,
            amplitude = msg.extra,
        )
        val e = engine
        if (e != null) {
            e.post(cmd)
        } else {
            cmd.execute()
        }
    }

    private fun handleRealTimeVoiceMessage(msg: Message.VoiceMessage) {
        val armIdx = recordArmedInstrumentIdx ?: return
        val inst = scoreData.instruments.getOrNull(armIdx) ?: return
        val noteOff = isVoiceNoteOff(msg)
        if (noteOff || isInstrumentAudible(armIdx)) {
            outputForInstrument(armIdx).send(msg)
        }
        if (!isPlaying || playbackNsPerTick <= 0.0 || playbackMeasureStartTicks.isEmpty()) return

        val tick = mapMessageTimeToTick(msg.time)
        val isNoteOff = msg.opcode == Message.VoiceOpcode.NOTE_OFF ||
            (msg.opcode == Message.VoiceOpcode.NOTE_ON && msg.extra <= 0.0)
        if (!msg.value.isFinite()) return
        val midiPitch = msg.value.roundToInt().coerceIn(0, 127)

        if (isNoteOff) {
            val open = openRecordedNotes.remove(msg.tag)
                ?: openRecordedNotes.entries.firstOrNull { it.value.midiPitch == midiPitch }
                    ?.let { openRecordedNotes.remove(it.key) }
            if (open != null) {
                val minDur = recordQuantizeGrid.ticks * 0.5
                val endTick = if (tick >= open.startTick) {
                    maxOf(tick, open.startTick + minDur)
                } else {
                    // Note-off arrived right after a loop wrap; close at cycle end
                    maxOf(playbackCycleEndTick.toDoubleTicks(), open.startTick + minDur)
                }
                bufferRecordedNote(open.staffIdx, RecordedRawNote(open.startTick, endTick, open.midiPitch, open.amplitude))
            }
            return
        }

        val isNoteAttack = (msg.opcode == Message.VoiceOpcode.NOTE_ON || msg.opcode == Message.VoiceOpcode.NOTE) &&
            msg.extra > 0.0
        if (!isNoteAttack) return

        val punchMeasure = measureIndexForTick(tick)
        if (isMeasureLockedInLoop(punchMeasure, playbackMeasureStartTicks.size)) {
            return
        }

        if (recordMode == ScoreRecordMode.REPLACE) {
            if (punchedReplaceMeasures.add(armIdx to punchMeasure)) {
                silenceActivePlaybackNotesForInstrument(armIdx, msg.time)
            }
        }

        val amp = if (msg.extra.isFinite()) msg.extra.coerceIn(0.05, 1.0) else ScoreEditing.DEFAULT_NOTE_AMPLITUDE
        val staffIdx = if (inst.staffCount >= 2 && midiPitch < ScoreTranscriber.GRAND_STAFF_SPLIT_MIDI) 1 else 0

        if (msg.opcode == Message.VoiceOpcode.NOTE && msg.duration.isFinite() && msg.duration > 0.0) {
            val activeNsPerTick = playbackMeasureNsPerTick.getOrElse(punchMeasure) { playbackNsPerTick }
            val durTicks = (msg.duration * 1_000_000_000.0) / activeNsPerTick
            val endTick = tick + maxOf(durTicks, recordQuantizeGrid.ticks * 0.5)
            bufferRecordedNote(staffIdx, RecordedRawNote(tick, endTick, midiPitch, amp))
        } else {
            // Close any previously open note on the same tag before re-opening
            openRecordedNotes.remove(msg.tag)?.let { prev ->
                val prevEnd = maxOf(tick, prev.startTick + recordQuantizeGrid.ticks * 0.5)
                bufferRecordedNote(prev.staffIdx, RecordedRawNote(prev.startTick, prevEnd, prev.midiPitch, prev.amplitude))
            }
            openRecordedNotes[msg.tag] = OpenRecordedNote(
                tag = msg.tag,
                midiPitch = midiPitch,
                startTick = tick,
                amplitude = amp,
                staffIdx = staffIdx,
            )
        }
    }

    private fun mapMessageTimeToTick(msgTime: ScoreTime): Double {
        val latencyNs = if (recordLatencyMs.isFinite()) (recordLatencyMs * 1_000_000.0).roundToLong() else 0L
        val adjustedNs = msgTime.nanoseconds - latencyNs
        val elapsedNs = (adjustedNs - playbackCycleStartTime.nanoseconds).toDouble()
        val cycleStartD = playbackCycleStartTickDouble
        val cycleEndD = playbackCycleEndTick.toDoubleTicks()
        var tick = if (playbackMeasureNsPerTick.isNotEmpty() && playbackMeasureStartTicks.size == playbackMeasureNsPerTick.size) {
            elapsedNanosToTick(
                elapsedNs = elapsedNs,
                fromTick = cycleStartD,
                startTicks = playbackMeasureStartTicks,
                endTicks = playbackMeasureEndTicks,
                nsPerTickByMeasure = playbackMeasureNsPerTick,
            )
        } else {
            cycleStartD + (elapsedNs / playbackNsPerTick)
        }
        val snapTol = recordQuantizeGrid.ticks * 0.5

        if (loopMode && playbackMeasureStartTicks.isNotEmpty()) {
            val loopRange = effectiveLoopRange(playbackMeasureStartTicks.size)
            val loopStartD = playbackMeasureStartTicks[loopRange.first].toDoubleTicks()
            val loopEndD = playbackMeasureEndTicks[loopRange.last].toDoubleTicks()
            if (tick < cycleStartD && cycleStartD - tick <= snapTol * 1.5) {
                tick = cycleStartD
            } else if (tick >= loopEndD - snapTol && tick <= loopEndD + snapTol * 1.5) {
                tick = loopStartD
            }
        }
        return tick.coerceAtLeast(0.0)
    }

    private fun measureIndexForTick(tick: Double): Int {
        if (playbackMeasureStartTicks.isEmpty()) return 0
        val snapTol = recordQuantizeGrid.ticks * 0.5
        for (mIdx in playbackMeasureStartTicks.indices) {
            val mEnd = playbackMeasureEndTicks[mIdx].toDoubleTicks()
            if (tick < mEnd - snapTol) return mIdx
        }
        return if (loopMode) {
            val loopRange = effectiveLoopRange(playbackMeasureStartTicks.size)
            val loopEndD = playbackMeasureEndTicks[loopRange.last].toDoubleTicks()
            if (tick >= loopEndD - snapTol) loopRange.first else playbackMeasureStartTicks.lastIndex
        } else {
            playbackMeasureStartTicks.lastIndex
        }
    }

    private fun bufferRecordedNote(staffIdx: Int, note: RecordedRawNote) {
        val mIdx = measureIndexForTick(note.startTick)
        bufferedNotesByStaffMeasure.getOrPut(staffIdx to mIdx) { mutableListOf() }.add(note)
    }

    internal fun commitRecordedMeasure(measureIdx: Int, atTick: Double? = null) {
        val armIdx = recordArmedInstrumentIdx ?: return
        val inst = scoreData.instruments.getOrNull(armIdx) ?: return
        if (measureIdx !in playbackMeasureStartTicks.indices) return

        val mStart = playbackMeasureStartTicks[measureIdx].toDoubleTicks()
        val mEnd = playbackMeasureEndTicks[measureIdx].toDoubleTicks()
        val cutTick = atTick ?: mEnd

        val loopRange = if (loopMode) effectiveLoopRange(playbackMeasureStartTicks.size) else null
        val isLoopEndMeasure = loopRange != null && measureIdx == loopRange.last
        val snapTol = recordQuantizeGrid.ticks * 0.5

        if (isMeasureLockedInLoop(measureIdx, playbackMeasureStartTicks.size)) {
            val openIter = openRecordedNotes.entries.iterator()
            while (openIter.hasNext()) {
                val open = openIter.next().value
                if (open.startTick >= mStart - snapTol && open.startTick < mEnd) {
                    if (atTick == null && !isLoopEndMeasure) {
                        open.startTick = mEnd
                    } else if (atTick == null) {
                        openIter.remove()
                    }
                }
            }
            for (staffIdx in 0 until inst.staffCount) {
                bufferedNotesByStaffMeasure.remove(staffIdx to measureIdx)
                carriedNotesByStaffMeasure.remove(staffIdx to measureIdx)
            }
            punchedReplaceMeasures.remove(armIdx to measureIdx)
            return
        }

        // Split any still-held notes that started inside this measure so they transcribe cleanly
        // and carry their sustained tail into the next measure (unless at the end of a loop, where
        // held notes stop at the loop boundary instead of wrapping into measure 1 of the loop).
        val liveCarriedByStaff = mutableMapOf<Int, MutableSet<Int>>()
        val openIter = openRecordedNotes.entries.iterator()
        while (openIter.hasNext()) {
            val open = openIter.next().value
            if (open.startTick >= mStart - snapTol && open.startTick < mEnd) {
                if (open.startTick >= mEnd - snapTol) {
                    // Attack started slightly early for Beat 1 of the next measure; leave this measure untouched.
                    if (atTick == null) {
                        if (isLoopEndMeasure) {
                            openIter.remove()
                        } else {
                            open.startTick = mEnd
                        }
                    }
                    continue
                }
                val endForBar = when {
                    atTick != null -> maxOf(cutTick, open.startTick + snapTol)
                    isLoopEndMeasure -> mEnd
                    // Held past a normal barline -> extend past mEnd so ScoreTranscriber marks tieOutToNextMeasure
                    else -> mEnd + recordQuantizeGrid.ticks
                }
                bufferedNotesByStaffMeasure.getOrPut(open.staffIdx to measureIdx) { mutableListOf() }
                    .add(RecordedRawNote(open.startTick, endForBar, open.midiPitch, open.amplitude))
                if (atTick == null) {
                    if (isLoopEndMeasure) {
                        openIter.remove()
                    } else {
                        liveCarriedByStaff.getOrPut(open.staffIdx) { mutableSetOf() }.add(open.midiPitch)
                        open.startTick = mEnd
                    }
                }
            }
        }

        for (staffIdx in 0 until inst.staffCount) {
            val buffered = bufferedNotesByStaffMeasure.remove(staffIdx to measureIdx).orEmpty()
            val carried = carriedNotesByStaffMeasure.remove(staffIdx to measureIdx).orEmpty()
            val combinedNew = buffered + carried
            if (combinedNew.isEmpty()) continue

            val (notesInThisBar, earlyForNextBar) = combinedNew.partition { it.startTick < mEnd - snapTol }
            if (earlyForNextBar.isNotEmpty() && !isLoopEndMeasure) {
                val nextMeasureIdx = measureIdx + 1
                if (nextMeasureIdx in playbackMeasureStartTicks.indices) {
                    carriedNotesByStaffMeasure.getOrPut(staffIdx to nextMeasureIdx) { mutableListOf() }
                        .addAll(earlyForNextBar)
                }
            }
            if (notesInThisBar.isEmpty()) continue

            val staffId = ScoreStaffId(armIdx, staffIdx)
            val beforeMeasures = scoreData.staffMeasures(staffId).toList()
            val existingMeasure = beforeMeasures.getOrNull(measureIdx)
            val effectiveTime = ScoreEditing.effectiveTimeAtMeasure(beforeMeasures, scoreData.timeSignature, measureIdx)
            val effectiveKey = ScoreEditing.effectiveKeyAtMeasure(beforeMeasures, scoreData.keySignature, measureIdx)
            val existingTupletIds = ScoreEditing.collectTupletGroupIds(beforeMeasures)

            val notesToTranscribe = when (recordMode) {
                ScoreRecordMode.REPLACE -> notesInThisBar
                ScoreRecordMode.MERGE -> {
                    val existingRaw = existingMeasure?.let {
                        ScoreTranscriber.extractRawNotesFromMeasure(it, mStart)
                    }.orEmpty()
                    existingRaw + notesInThisBar
                }
            }

            val (transcribed, carriedToNext) = ScoreTranscriber.transcribeMeasure(
                rawNotes = notesToTranscribe,
                measureNumber = measureIdx + 1,
                measureStartTick = mStart,
                timeSignature = effectiveTime,
                keySignature = effectiveKey,
                quantizeGrid = recordQuantizeGrid,
                detectTriplets = recordDetectTriplets,
                existingTupletIds = existingTupletIds,
                existingMeasure = existingMeasure,
                allowTieOut = !isLoopEndMeasure,
            )

            val filteredCarry = carriedToNext.filter { it.midiPitch !in liveCarriedByStaff[staffIdx].orEmpty() }
            if (filteredCarry.isNotEmpty() && !isLoopEndMeasure) {
                val nextMeasureIdx = measureIdx + 1
                if (nextMeasureIdx in playbackMeasureStartTicks.indices) {
                    carriedNotesByStaffMeasure.getOrPut(staffIdx to nextMeasureIdx) { mutableListOf() }
                        .addAll(filteredCarry)
                }
            }

            val updatedMeasures = beforeMeasures.toMutableList()
            while (updatedMeasures.size <= measureIdx) {
                updatedMeasures.add(ScoreMeasure(updatedMeasures.size + 1, emptyList()))
            }
            updatedMeasures[measureIdx] = transcribed
            scoreData.replaceStaffMeasures(staffId, updatedMeasures)
            com.syntona.dataflow.editor.FileState.markDirty()
            engine?.recordUndoable(
                ReplaceScoreMeasuresCommand(scoreData, beforeMeasures, updatedMeasures, staff = staffId),
                undoScope = parentPatch?.graphState?.undoScopeKey(),
            )
            onRealTimeMeasuresCommitted?.invoke(staffId, beforeMeasures, updatedMeasures)
        }
        punchedReplaceMeasures.remove(armIdx to measureIdx)
    }

    private fun silenceActivePlaybackNotesForInstrument(instrumentIdx: Int, now: ScoreTime) {
        val outJack = outputForInstrument(instrumentIdx)
        val activeNotes = soundingNotesByOutput[outJack] ?: return
        for ((tag, sounding) in activeNotes) {
            outJack.send(
                Message.VoiceMessage(
                    time = now,
                    opcode = Message.VoiceOpcode.NOTE_OFF,
                    tag = tag,
                    value = sounding.pitch,
                    extra = 0.0,
                )
            )
        }
        activeNotes.clear()
    }

    private fun flushAllRecordedNotes(now: ScoreTime) {
        val currentTick = if (playbackNsPerTick > 0.0 && playbackMeasureStartTicks.isNotEmpty()) {
            mapMessageTimeToTick(now)
        } else {
            playbackCycleEndTick.toDoubleTicks()
        }
        // Close any still-open notes at currentTick
        for (open in openRecordedNotes.values.toList()) {
            val endTick = maxOf(currentTick, open.startTick + recordQuantizeGrid.ticks * 0.5)
            bufferRecordedNote(open.staffIdx, RecordedRawNote(open.startTick, endTick, open.midiPitch, open.amplitude))
        }
        openRecordedNotes.clear()

        val dirtyMeasures = (bufferedNotesByStaffMeasure.keys + carriedNotesByStaffMeasure.keys)
            .map { it.second }
            .distinct()
            .sorted()
        for (mIdx in dirtyMeasures) {
            commitRecordedMeasure(mIdx, atTick = currentTick)
        }
        bufferedNotesByStaffMeasure.clear()
        carriedNotesByStaffMeasure.clear()
    }

    /**
     * Notifies [ScoreModule] that the score's opening or per-measure tempo markings changed.
     * Emits the updated effective tempo on [tempo] output jack and reschedules active playback if running.
     */
    fun notifyTempoChanged(now: ScoreTime = ScoreClock.now()) {
        if (isPlaying) {
            val e = engine
            if (e != null) {
                resyncPlaybackTempo(now, emitTempo = true)
            }
            return
        }
        val bpm = effectiveQuarterBpmAtMeasure(0)
        if (lastSentTempoBpm != bpm) {
            lastSentTempoBpm = bpm
            tempo.send(Message.FloatValue(now, bpm))
        }
    }

    private fun resyncPlaybackTempo(now: ScoreTime, emitTempo: Boolean) {
        if (!isPlaying) return
        val e = engine ?: return
        if (playbackNsPerTick <= 0.0) return

        val effectiveNow = if (now == ScoreTime.Zero && playbackCycleStartTime > ScoreTime.Zero) ScoreClock.now() else now
        val elapsedNs = (effectiveNow.nanoseconds - playbackCycleStartTime.nanoseconds).coerceAtLeast(0L).toDouble()
        val currentTickDouble = if (playbackMeasureNsPerTick.isNotEmpty() && playbackMeasureStartTicks.size == playbackMeasureNsPerTick.size) {
            elapsedNanosToTick(
                elapsedNs = elapsedNs,
                fromTick = playbackCycleStartTickDouble,
                startTicks = playbackMeasureStartTicks,
                endTicks = playbackMeasureEndTicks,
                nsPerTickByMeasure = playbackMeasureNsPerTick,
            )
        } else {
            playbackCycleStartTickDouble + elapsedNs / playbackNsPerTick
        }

        if (emitTempo) {
            val mIdx = measureIndexAtOrBeforeTickDouble(currentTickDouble, playbackMeasureStartTicks, playbackMeasureEndTicks)
            val newBpm = effectiveQuarterBpmAtMeasure(mIdx)
            if (lastSentTempoBpm != newBpm) {
                lastSentTempoBpm = newBpm
                tempo.send(Message.FloatValue(effectiveNow, newBpm))
            }
        }

        scheduledEvents.forEach { it.cancel() }
        scheduledEvents.clear()

        scheduleCycleFromCurrentTick(
            cycleOriginTime = effectiveNow,
            cycleStartTick = playbackCycleStartTick,
            originTickDouble = currentTickDouble,
            skipAtOrBeforeTick = currentTickDouble,
            engine = e,
        )
    }

    /**
     * Re-synchronizes upcoming scheduled events in the active playback cycle after an interactive
     * edit (e.g., moving, adding, or deleting notes while looping) without stopping playback or
     * cutting off currently ringing notes.
     */
    fun notifyScoreEditedWhilePlaying(now: ScoreTime = ScoreClock.now()) {
        if (!isPlaying) return
        val e = engine ?: return
        if (playbackNsPerTick <= 0.0) return

        val elapsedNs = (now.nanoseconds - playbackCycleStartTime.nanoseconds).coerceAtLeast(0L).toDouble()
        val currentTickDouble = if (playbackMeasureNsPerTick.isNotEmpty() && playbackMeasureStartTicks.size == playbackMeasureNsPerTick.size) {
            elapsedNanosToTick(
                elapsedNs = elapsedNs,
                fromTick = playbackCycleStartTickDouble,
                startTicks = playbackMeasureStartTicks,
                endTicks = playbackMeasureEndTicks,
                nsPerTickByMeasure = playbackMeasureNsPerTick,
            )
        } else {
            playbackCycleStartTickDouble + elapsedNs / playbackNsPerTick
        }

        // Cancel only future un-fired note-start/measure/cycle-end events; keep active note-off cleanups intact.
        scheduledEvents.forEach { it.cancel() }
        scheduledEvents.clear()

        scheduleCycleFromCurrentTick(
            cycleOriginTime = playbackCycleStartTime,
            cycleStartTick = playbackCycleStartTick,
            originTickDouble = playbackCycleStartTickDouble,
            skipAtOrBeforeTick = currentTickDouble,
            engine = e,
        )
    }

    override fun execute(triggerMessage: Message) {
        val now = triggerMessage.time
        when {
            start.isKicked -> startPlayback(now, startCursor = null)
            stop.isKicked -> stopPlayback(now)
        }
    }

    /**
     * Toggles playback from the UI Play button or Spacebar.
     * Starts from [cursorPosition] (or from the beginning when `cursorPosition == null`).
     */
    fun requestPlayToggle() {
        val e = engine ?: return
        if (isPlaying) {
            e.post(KickJackCommand(stop, ScoreClock.now()))
        } else {
            e.post(PlayScoreFromCursorCommand(this, ScoreClock.now()))
        }
    }

    /**
     * Stops playback if running and moves the cursor to the beginning of the score.
     */
    fun requestRewind() {
        if (isPlaying) {
            val e = engine
            if (e != null) {
                e.post(KickJackCommand(stop, ScoreClock.now()))
            } else {
                stopPlayback(ScoreClock.now())
            }
        }
        cursorPosition = ScoreCursorPosition(0, 0)
    }

    internal fun startPlaybackFromCursor(now: ScoreTime = ScoreClock.now()) {
        startPlayback(now, startCursor = cursorPosition, snapOutsideLoopToLoopStart = true)
    }

    /**
     * Sounds a short preview of [pitch] through [instrumentIdx]'s output jack. Safe to call from the UI thread.
     */
    fun previewPitch(
        pitch: Double,
        isStaccato: Boolean = false,
        instrumentIdx: Int = 0,
        articulation: Articulation = if (isStaccato) Articulation.STACCATO else Articulation.NORMAL,
    ) {
        val e = engine ?: return
        val effArt = if (articulation != Articulation.NORMAL) {
            articulation
        } else if (isStaccato) {
            Articulation.STACCATO
        } else {
            Articulation.NORMAL
        }
        val durationMs = if (effArt == Articulation.STACCATO || effArt == Articulation.STACCATISSIMO) {
            STACCATO_PREVIEW_DURATION_MS
        } else {
            PREVIEW_DURATION_MS
        }
        e.post(PreviewScoreNoteCommand(outputForInstrument(instrumentIdx), pitch, durationMs, effArt))
    }

    private fun startPlayback(
        now: ScoreTime,
        startCursor: ScoreCursorPosition? = null,
        explicitStartTick: RationalTicks? = null,
        keepRealTimeRecording: Boolean = false,
        snapOutsideLoopToLoopStart: Boolean = false,
    ) {
        if (isPlaying) stopPlayback(now, keepRealTimeRecording = keepRealTimeRecording || isRealTimeRecording)
        val e = engine ?: return

        val rawTempo = effectiveQuarterBpmAtMeasure(0)
        val tempoVal = if (rawTempo.isFinite()) rawTempo.coerceAtLeast(1.0) else PianoRollTiming.DEFAULT_TEMPO
        val nsPerTick = PianoRollTiming.nanosPerTick(tempoVal)
        val staffIds = scoreData.allStaffIds()
        if (!isRealTimeRecording && staffIds.none { staff -> scoreData.staffMeasures(staff).any { it.items.isNotEmpty() } }) return

        val maxMeasureCount = scoreData.maxMeasureCount().coerceAtLeast(1)
        val targetCursor = if (explicitStartTick == null) {
            startCursor?.let { raw ->
                val targetStaff = raw.staff.takeIf { it in staffIds } ?: ScoreStaffId(0, 0)
                val staffMeasures = scoreData.staffMeasures(targetStaff)
                val clampedM = raw.measureIdx.coerceIn(0, staffMeasures.lastIndex)
                val clampedI = raw.itemIdx.coerceIn(0, staffMeasures[clampedM].items.size)
                ScoreCursorPosition(clampedM, clampedI, targetStaff)
            }
        } else {
            null
        }
        if (targetCursor != null && !loopMode && !isRealTimeRecording) {
            val cursorStaffMeasures = scoreData.staffMeasures(targetCursor.staff)
            val hasRemainingOnCursorStaff = (targetCursor.measureIdx..cursorStaffMeasures.lastIndex).any { mIdx ->
                val startSlot = if (mIdx == targetCursor.measureIdx) targetCursor.itemIdx else 0
                startSlot < cursorStaffMeasures[mIdx].items.size
            }
            val hasLaterMeasureOnOtherStaff = (targetCursor.measureIdx + 1 until maxMeasureCount).any { mIdx ->
                staffIds.any { s -> scoreData.staffMeasures(s).getOrNull(mIdx)?.items?.isNotEmpty() == true }
            }
            if (!hasRemainingOnCursorStaff && !hasLaterMeasureOnOtherStaff) return
        }

        isPlaying = true
        playbackNsPerTick = nsPerTick

        val cursorStartTick = if (explicitStartTick != null) {
            explicitStartTick
        } else if (targetCursor != null) {
            resolveCursorStartTick(targetCursor, staffIds, maxMeasureCount)
        } else {
            RationalTicks.ZERO
        }

        val ok = scheduleCycleFromCurrentTick(
            cycleOriginTime = now,
            cycleStartTick = cursorStartTick,
            skipAtOrBeforeTick = null,
            engine = e,
            allowEmptyCursorAbort = targetCursor != null && !loopMode && !isRealTimeRecording,
            snapOutsideLoopToLoopStart = snapOutsideLoopToLoopStart,
        )
        if (!ok) {
            isPlaying = false
        }
    }

    private fun resolveCursorStartTick(
        targetCursor: ScoreCursorPosition,
        staffIds: List<ScoreStaffId>,
        maxMeasureCount: Int,
    ): RationalTicks {
        var effectiveTime = scoreData.instruments.firstOrNull()?.measures?.firstOrNull()?.timeSignature
            ?: scoreData.timeSignature
        var tickCursor = RationalTicks.ZERO
        for (mIdx in 0 until maxMeasureCount) {
            if (mIdx > 0) {
                scoreData.instruments.firstNotNullOfOrNull { it.measures.getOrNull(mIdx)?.timeSignature }
                    ?.let { effectiveTime = it }
            }
            val measureCapacityTicks = RationalTicks.of(effectiveTime.measureCapacityTicks.coerceAtLeast(0))
            val measureStartTick = tickCursor
            var maxStaffEndTick = measureStartTick
            for (staff in staffIds) {
                val measure = scoreData.staffMeasures(staff).getOrNull(mIdx)
                var staffCursor = measureStartTick
                val items = measure?.items.orEmpty()
                for ((slotIdx, item) in items.withIndex()) {
                    if (staff == targetCursor.staff && mIdx == targetCursor.measureIdx && slotIdx >= targetCursor.itemIdx) {
                        return staffCursor
                    }
                    staffCursor += item.exactTicks()
                }
                if (staff == targetCursor.staff && mIdx == targetCursor.measureIdx && targetCursor.itemIdx >= items.size) {
                    return staffCursor
                }
                if (staffCursor > maxStaffEndTick) maxStaffEndTick = staffCursor
            }
            tickCursor = maxOf(measureStartTick + measureCapacityTicks, maxStaffEndTick)
        }
        return RationalTicks.ZERO
    }

    /**
     * Scans [scoreData] and schedules playback events for the active cycle starting at [cycleStartTick]
     * anchored at [cycleOriginTime]. When [skipAtOrBeforeTick] is non-null (live mid-cycle edit),
     * only future slots strictly after [skipAtOrBeforeTick] are scheduled.
     */
    private fun scheduleCycleFromCurrentTick(
        cycleOriginTime: ScoreTime,
        cycleStartTick: RationalTicks,
        originTickDouble: Double? = null,
        skipAtOrBeforeTick: Double?,
        engine: DataFlowEngine,
        allowEmptyCursorAbort: Boolean = false,
        snapOutsideLoopToLoopStart: Boolean = false,
    ): Boolean {
        val staffIds = scoreData.allStaffIds()
        val maxMeasureCount = scoreData.maxMeasureCount().coerceAtLeast(1)
        val speedFactor = currentSpeedFactor()

        data class PlaybackSlot(
            val staff: ScoreStaffId,
            val targetOutput: VoiceOutputJack,
            val loc: ScoreItemLocation,
            val itemIdx: Int,
            val item: ScoreItem,
            val onsetTick: RationalTicks,
            val endTick: RationalTicks,
            val attackDyn: DynamicMark?,
            val articulation: Articulation,
        )

        var effectiveTime = scoreData.instruments.firstOrNull()?.measures?.firstOrNull()?.timeSignature
            ?: scoreData.timeSignature
        var effectiveTempo = scoreData.instruments.firstNotNullOfOrNull { it.measures.firstOrNull()?.tempo }
            ?: scoreData.tempo
        var tickCursor = RationalTicks.ZERO

        val slotsByStaff = linkedMapOf<ScoreStaffId, MutableList<PlaybackSlot>>()
        val slotLookupByStaff = linkedMapOf<ScoreStaffId, MutableMap<ScoreItemLocation, PlaybackSlot>>()
        val trailingRestTicksByStaff = linkedMapOf<ScoreStaffId, MutableList<Pair<RationalTicks, ScoreItemLocation?>>>()
        val sustainedByStaff = staffIds.associateWith<ScoreStaffId, DynamicMark?> { null }.toMutableMap()
        val techniqueByStaff = staffIds.associateWith { Articulation.NORMAL }.toMutableMap()
        val globalIdxByStaff = staffIds.associateWith { 0 }.toMutableMap()
        val measureStartTicks = ArrayList<RationalTicks>(maxMeasureCount)
        val measureEndTicks = ArrayList<RationalTicks>(maxMeasureCount)
        val measureEffectiveBpm = ArrayList<Double>(maxMeasureCount)
        val measureNsPerTick = ArrayList<Double>(maxMeasureCount)

        for (mIdx in 0 until maxMeasureCount) {
            if (mIdx > 0) {
                scoreData.instruments.firstNotNullOfOrNull { it.measures.getOrNull(mIdx)?.timeSignature }
                    ?.let { effectiveTime = it }
                scoreData.instruments.firstNotNullOfOrNull { it.measures.getOrNull(mIdx)?.tempo }
                    ?.let { effectiveTempo = it }
            }
            val rawEffBpm = effectiveTempo.quarterBpm * speedFactor
            val effBpm = if (rawEffBpm.isFinite()) rawEffBpm.coerceAtLeast(1.0) else PianoRollTiming.DEFAULT_TEMPO
            measureEffectiveBpm.add(effBpm)
            measureNsPerTick.add(PianoRollTiming.nanosPerTick(effBpm))
            val measureCapacityTicks = RationalTicks.of(effectiveTime.measureCapacityTicks.coerceAtLeast(0))
            val measureStartTick = tickCursor
            var maxStaffEndTick = measureStartTick

            for (staff in staffIds) {
                val staffMeasures = scoreData.staffMeasures(staff)
                val measure = staffMeasures.getOrNull(mIdx)
                val staffSlots = slotsByStaff.getOrPut(staff) { mutableListOf() }
                val staffLookup = slotLookupByStaff.getOrPut(staff) { mutableMapOf() }
                val staffOut = outputForInstrument(staff.instrumentIdx)
                var staffCursor = measureStartTick
                var sustainedDyn = sustainedByStaff[staff]
                var activeTech = techniqueByStaff[staff] ?: Articulation.NORMAL

                val items = measure?.items.orEmpty()
                for ((slotIdx, item) in items.withIndex()) {
                    val (attackDyn, nextSustained) = ScoreEditing.resolvePlaybackDynamicStep(
                        measure?.dynamics?.get(slotIdx),
                        sustainedDyn,
                    )
                    sustainedDyn = nextSustained
                    measure?.techniques?.get(slotIdx)?.let { tech ->
                        activeTech = tech.mark.targetArticulation
                    }
                    val effectiveArt = ScoreEditing.resolveItemArticulation(item, activeTech)
                    val gIdx = (globalIdxByStaff[staff] ?: 0)
                    globalIdxByStaff[staff] = gIdx + 1
                    val itemTicks = item.exactTicks()
                    val loc = ScoreItemLocation(mIdx, slotIdx, staff = staff)
                    val slot = PlaybackSlot(
                        staff = staff,
                        targetOutput = staffOut,
                        loc = loc,
                        itemIdx = gIdx,
                        item = item,
                        onsetTick = staffCursor,
                        endTick = staffCursor + itemTicks,
                        attackDyn = attackDyn,
                        articulation = effectiveArt,
                    )
                    staffSlots.add(slot)
                    staffLookup[loc] = slot
                    staffCursor += itemTicks
                }

                if (measure != null) {
                    for ((k, dyn) in measure.dynamics.entries.sortedBy { it.key }) {
                        if (k >= items.size) {
                            sustainedDyn = ScoreEditing.resolvePlaybackDynamicStep(dyn, sustainedDyn).second
                        }
                    }
                    for ((k, tech) in measure.techniques.entries.sortedBy { it.key }) {
                        if (k >= items.size) {
                            activeTech = tech.mark.targetArticulation
                        }
                    }
                }
                sustainedByStaff[staff] = sustainedDyn
                techniqueByStaff[staff] = activeTech

                val staffTicks = staffCursor - measureStartTick
                if (staffTicks < measureCapacityTicks && items.isNotEmpty()) {
                    trailingRestTicksByStaff.getOrPut(staff) { mutableListOf() }
                        .add(staffCursor to null)
                } else if (items.isEmpty()) {
                    trailingRestTicksByStaff.getOrPut(staff) { mutableListOf() }
                        .add(measureStartTick to null)
                }
                if (staffCursor > maxStaffEndTick) {
                    maxStaffEndTick = staffCursor
                }
            }
            measureStartTicks.add(measureStartTick)
            tickCursor = maxOf(measureStartTick + measureCapacityTicks, maxStaffEndTick)
            measureEndTicks.add(tickCursor)
        }

        val totalScoreEndTick = tickCursor
        val loopRange = effectiveLoopRange(maxMeasureCount)
        val loopStartTick = measureStartTicks.getOrElse(loopRange.first) { RationalTicks.ZERO }
        val loopEndTick = measureEndTicks.getOrElse(loopRange.last) { totalScoreEndTick }

        var resolvedStartTick = cycleStartTick
        if (loopMode && skipAtOrBeforeTick == null &&
            (resolvedStartTick >= totalScoreEndTick ||
                (snapOutsideLoopToLoopStart && (resolvedStartTick < loopStartTick || resolvedStartTick >= loopEndTick)))
        ) {
            resolvedStartTick = loopStartTick
        }
        val cycleEndTick = if (loopMode && resolvedStartTick < loopEndTick) {
            loopEndTick.coerceAtMost(totalScoreEndTick)
        } else {
            totalScoreEndTick
        }
        val originD = originTickDouble ?: resolvedStartTick.toDoubleTicks()
        val cycleEndD = cycleEndTick.toDoubleTicks()
        if (cycleEndD - originD <= 0.0) {
            return false
        }

        val startMeasureIdx = measureIndexAtOrBeforeTickDouble(originD, measureStartTicks, measureEndTicks)
        playbackCycleStartTime = cycleOriginTime
        playbackCycleStartTick = resolvedStartTick
        playbackCycleStartTickDouble = originD
        playbackCycleEndTick = cycleEndTick
        playbackTotalScoreEndTick = totalScoreEndTick
        playbackMeasureStartTicks = measureStartTicks
        playbackMeasureEndTicks = measureEndTicks
        playbackMeasureNsPerTick = measureNsPerTick
        playbackMeasureEffectiveBpm = measureEffectiveBpm
        playbackNsPerTick = measureNsPerTick.getOrElse(startMeasureIdx) {
            PianoRollTiming.nanosPerTick(PianoRollTiming.DEFAULT_TEMPO)
        }

        val cycleDurationNs = tickRangeToNanos(
            fromTick = originD,
            toTick = cycleEndD,
            startTicks = measureStartTicks,
            endTicks = measureEndTicks,
            nsPerTickByMeasure = measureNsPerTick,
        )
        val cycleEndTime = if (loopMode) {
            cycleOriginTime + ScoreTime(cycleDurationNs.coerceAtLeast(1L))
        } else {
            cycleOriginTime + ScoreTime(cycleDurationNs) + ScoreTime(1L)
        }

        // Emit tempo on the bottom "tempo" output jack before notes at the same timestamp.
        if (skipAtOrBeforeTick == null) {
            val startBpm = measureEffectiveBpm.getOrElse(startMeasureIdx) { effectiveQuarterBpmAtMeasure(0) }
            scheduledEvents.add(engine.schedule(cycleOriginTime) {
                lastSentTempoBpm = startBpm
                tempo.send(Message.FloatValue(cycleOriginTime, startBpm))
            })
        }
        for (mIdx in 1 until maxMeasureCount) {
            val mStart = measureStartTicks[mIdx]
            if (mStart <= resolvedStartTick || mStart >= cycleEndTick) continue
            val mStartD = mStart.toDoubleTicks()
            if (skipAtOrBeforeTick != null && mStartD <= skipAtOrBeforeTick) continue
            val prevBpm = measureEffectiveBpm[mIdx - 1]
            val nextBpm = measureEffectiveBpm[mIdx]
            if (nextBpm != prevBpm) {
                val relNs = tickRangeToNanos(originD, mStartD, measureStartTicks, measureEndTicks, measureNsPerTick)
                val mStartTime = cycleOriginTime + ScoreTime(relNs)
                scheduledEvents.add(engine.schedule(mStartTime) {
                    lastSentTempoBpm = nextBpm
                    tempo.send(Message.FloatValue(mStartTime, nextBpm))
                })
            }
        }

        var anyItemScheduled = false

        // Emit bottom instrument voices before top instrument voices at equal timestamps.
        for (staff in staffIds.asReversed()) {
            val staffMeasures = scoreData.staffMeasures(staff)
            val staffSlots = slotsByStaff[staff].orEmpty()
            val slotByLoc = slotLookupByStaff[staff].orEmpty()
            val continuedPitchesByLoc = HashMap<ScoreItemLocation, MutableSet<Int>>()
            var hasActiveHighlightForStaff = false

            if (skipAtOrBeforeTick != null) {
                for (slot in staffSlots) {
                    if (slot.onsetTick < resolvedStartTick || slot.onsetTick >= cycleEndTick) continue
                    if (slot.onsetTick.toDoubleTicks() > skipAtOrBeforeTick) break
                    val continuedMidis = continuedPitchesByLoc[slot.loc].orEmpty()
                    for (spelled in slot.item.soundingPitches()) {
                        val targetMidi = spelled.midiPitch
                        if (targetMidi in continuedMidis) continue
                        var curLoc = slot.loc
                        while (ScoreEditing.hasActiveTieForPitch(staffMeasures, curLoc.measureIdx, curLoc.itemIdx, targetMidi)) {
                            val nextBase = ScoreEditing.nextItemLocation(staffMeasures, curLoc.measureIdx, curLoc.itemIdx) ?: break
                            val nextLoc = nextBase.copy(staff = staff)
                            val nextSlot = slotByLoc[nextLoc] ?: break
                            if (nextSlot.onsetTick >= cycleEndTick) break
                            continuedPitchesByLoc.getOrPut(nextLoc) { mutableSetOf() }.add(targetMidi)
                            curLoc = nextLoc
                        }
                    }
                }
            }

            for (slot in staffSlots) {
                if (slot.onsetTick < resolvedStartTick || slot.onsetTick >= cycleEndTick) continue
                if (skipAtOrBeforeTick != null && slot.onsetTick.toDoubleTicks() <= skipAtOrBeforeTick) continue
                anyItemScheduled = true
                hasActiveHighlightForStaff = true
                val item = slot.item
                val onsetD = slot.onsetTick.toDoubleTicks()
                val relOnsetNs = tickRangeToNanos(originD, onsetD, measureStartTicks, measureEndTicks, measureNsPerTick)
                val onTime = cycleOriginTime + ScoreTime(relOnsetNs)
                val continuedMidis = continuedPitchesByLoc[slot.loc].orEmpty()
                val attackPitches = item.soundingPitches().filter { it.midiPitch !in continuedMidis }

                val effectiveAmp = if (slot.attackDyn != null) {
                    ((item.noteAmplitude() / ScoreEditing.DEFAULT_NOTE_AMPLITUDE) * slot.attackDyn.amplitude).coerceIn(0.0, 1.0)
                } else {
                    item.noteAmplitude()
                }

                data class PitchAttackSpec(
                    val midiPitch: Double,
                    val tag: Int,
                    val token: Long,
                    val soundingDurSec: Double,
                    val soundingOffTime: ScoreTime,
                )

                val attackSpecs = attackPitches.map { spelled ->
                    val targetMidi = spelled.midiPitch
                    var endSlot = slot
                    var curLoc = slot.loc
                    while (ScoreEditing.hasActiveTieForPitch(staffMeasures, curLoc.measureIdx, curLoc.itemIdx, targetMidi)) {
                        val nextBase = ScoreEditing.nextItemLocation(staffMeasures, curLoc.measureIdx, curLoc.itemIdx) ?: break
                        val nextLoc = nextBase.copy(staff = staff)
                        val nextSlot = slotByLoc[nextLoc] ?: break
                        if (nextSlot.onsetTick >= cycleEndTick) break
                        continuedPitchesByLoc.getOrPut(nextLoc) { mutableSetOf() }.add(targetMidi)
                        endSlot = nextSlot
                        curLoc = nextLoc
                    }
                    val clampedEndTick = minOf(endSlot.endTick, cycleEndTick)
                    val clampedEndD = clampedEndTick.toDoubleTicks()
                    val sustainNs = tickRangeToNanos(onsetD, clampedEndD, measureStartTicks, measureEndTicks, measureNsPerTick)
                    val sustainDurSec = sustainNs / 1_000_000_000.0
                    val isDetachedEnd = endSlot.articulation == Articulation.STACCATO ||
                        endSlot.articulation == Articulation.STACCATISSIMO
                    val soundingDurSec = if (isDetachedEnd) {
                        val endSlotOnsetD = endSlot.onsetTick.toDoubleTicks()
                        val leadSec = tickRangeToNanos(onsetD, endSlotOnsetD, measureStartTicks, measureEndTicks, measureNsPerTick) / 1_000_000_000.0
                        val lastNoteFullSec = tickRangeToNanos(endSlotOnsetD, clampedEndD, measureStartTicks, measureEndTicks, measureNsPerTick) / 1_000_000_000.0
                        val staccatoTailSec = minOf(lastNoteFullSec * STACCATO_DURATION_FRACTION, MAX_STACCATO_SECONDS)
                            .coerceAtLeast(minOf(MIN_STACCATO_SECONDS, lastNoteFullSec))
                        minOf(sustainDurSec, leadSec + staccatoTailSec)
                    } else {
                        sustainDurSec
                    }
                    val soundingDurNs = (soundingDurSec * 1_000_000_000.0).let {
                        if (it.isFinite() && it > 0.0) it.roundToLong() else 0L
                    }
                    val rawOffTime = onTime + ScoreTime(soundingDurNs)
                    val soundingOffTime = if (rawOffTime > cycleEndTime) cycleEndTime else rawOffTime
                    PitchAttackSpec(
                        midiPitch = targetMidi.toDouble(),
                        tag = targetMidi,
                        token = nextSoundingNoteToken++,
                        soundingDurSec = soundingDurSec,
                        soundingOffTime = soundingOffTime,
                    )
                }

                val targetOutput = slot.targetOutput
                scheduledEvents.add(engine.schedule(onTime) {
                    activeItemsByStaff = activeItemsByStaff + (staff to slot.itemIdx)
                    if (staff == ScoreStaffId(0, 0)) {
                        activeItemIndex = slot.itemIdx
                    }
                    val mutedByReplacePunch = isRealTimeRecording &&
                        recordMode == ScoreRecordMode.REPLACE &&
                        (staff.instrumentIdx to slot.loc.measureIdx) in punchedReplaceMeasures
                    if (!mutedByReplacePunch && isInstrumentAudible(staff.instrumentIdx)) {
                        val activeMap = soundingNotesByOutput.getOrPut(targetOutput) { mutableMapOf() }
                        for (spec in attackSpecs) {
                            targetOutput.send(
                                Message.VoiceMessage(
                                    time = onTime,
                                    opcode = Message.VoiceOpcode.NOTE,
                                    tag = spec.tag,
                                    value = spec.midiPitch,
                                    extra = effectiveAmp,
                                    duration = spec.soundingDurSec,
                                    articulation = slot.articulation,
                                )
                            )
                            activeMap[spec.tag] = SoundingNote(spec.midiPitch, spec.token)
                            var fired = false
                            var cleanupEvent: ScheduledEvent? = null
                            cleanupEvent = engine.schedule(spec.soundingOffTime) {
                                fired = true
                                cleanupEvent?.let { noteOffCleanupEvents.remove(it) }
                                val currentMap = soundingNotesByOutput[targetOutput]
                                if (currentMap?.get(spec.tag)?.token == spec.token) {
                                    currentMap.remove(spec.tag)
                                }
                            }
                            if (!fired) {
                                noteOffCleanupEvents.add(cleanupEvent)
                            }
                        }
                    }
                })
            }

            if (hasActiveHighlightForStaff) {
                for ((restTick, _) in trailingRestTicksByStaff[staff].orEmpty()) {
                    if (restTick >= resolvedStartTick && restTick < cycleEndTick) {
                        if (skipAtOrBeforeTick != null && restTick.toDoubleTicks() <= skipAtOrBeforeTick) continue
                        val hasPreviousPlayedNote = staffSlots.any {
                            it.onsetTick >= resolvedStartTick && it.onsetTick < cycleEndTick && it.endTick <= restTick
                        }
                        if (hasPreviousPlayedNote) {
                            val relRestNs = tickRangeToNanos(originD, restTick.toDoubleTicks(), measureStartTicks, measureEndTicks, measureNsPerTick)
                            val restStartTime = cycleOriginTime + ScoreTime(relRestNs)
                            scheduledEvents.add(engine.schedule(restStartTime) {
                                activeItemsByStaff = activeItemsByStaff - staff
                                if (staff == ScoreStaffId(0, 0)) {
                                    activeItemIndex = null
                                }
                            })
                        }
                    }
                }
            }
        }

        if (!anyItemScheduled && allowEmptyCursorAbort) {
            return false
        }

        // Schedule deferred per-measure barline commits when real-time recording is active
        if (isRealTimeRecording) {
            for (mIdx in 0 until maxMeasureCount) {
                val mStart = measureStartTicks[mIdx]
                val mEnd = measureEndTicks[mIdx]
                if (mEnd <= resolvedStartTick || mStart >= cycleEndTick) continue
                val startTickClamped = maxOf(mStart, resolvedStartTick)
                if (skipAtOrBeforeTick == null || startTickClamped.toDoubleTicks() > skipAtOrBeforeTick) {
                    val relStartNs = tickRangeToNanos(originD, startTickClamped.toDoubleTicks(), measureStartTicks, measureEndTicks, measureNsPerTick)
                    val mStartTime = cycleOriginTime + ScoreTime(relStartNs)
                    scheduledEvents.add(engine.schedule(mStartTime) {
                        if (isRealTimeRecording) {
                            activeRecordingMeasureIdx =
                                if (isMeasureLockedInLoop(mIdx, maxMeasureCount)) null else mIdx
                        }
                    })
                }
                if (mEnd < cycleEndTick && (skipAtOrBeforeTick == null || mEnd.toDoubleTicks() > skipAtOrBeforeTick)) {
                    val relEndNs = tickRangeToNanos(originD, mEnd.toDoubleTicks(), measureStartTicks, measureEndTicks, measureNsPerTick)
                    val mEndTime = cycleOriginTime + ScoreTime(relEndNs)
                    scheduledEvents.add(engine.schedule(mEndTime) {
                        if (isRealTimeRecording) {
                            commitRecordedMeasure(mIdx)
                        }
                    })
                }
            }
        }

        scheduledEvents.add(engine.schedule(cycleEndTime) {
            if (isRealTimeRecording) {
                val lastMIdx = (0 until maxMeasureCount).lastOrNull { mIdx ->
                    measureStartTicks[mIdx] < cycleEndTick && measureEndTicks[mIdx] >= cycleEndTick
                }
                if (lastMIdx != null) {
                    commitRecordedMeasure(lastMIdx)
                }
            }
            if (loopMode) {
                val nextRange = effectiveLoopRange(scoreData.maxMeasureCount())
                val nextStartTick = measureStartTickForIndex(nextRange.first)
                startPlayback(cycleEndTime, explicitStartTick = nextStartTick, keepRealTimeRecording = isRealTimeRecording)
            } else if (cycleEndTick < totalScoreEndTick) {
                startPlayback(cycleEndTime, explicitStartTick = cycleEndTick, keepRealTimeRecording = isRealTimeRecording)
            } else {
                if (isRealTimeRecording) {
                    flushAllRecordedNotes(cycleEndTime)
                    isRealTimeRecording = false
                    activeRecordingMeasureIdx = null
                }
                activeItemsByStaff = emptyMap()
                activeItemIndex = null
                isPlaying = false
                scheduledEvents.clear()
            }
        })
        return true
    }

    private fun measureIndexAtOrBeforeTickDouble(
        tick: Double,
        startTicks: List<RationalTicks>,
        endTicks: List<RationalTicks>,
    ): Int {
        if (startTicks.isEmpty()) return 0
        for (i in startTicks.indices) {
            if (tick < endTicks[i].toDoubleTicks()) return i
        }
        return startTicks.lastIndex
    }

    private fun tickRangeToNanos(
        fromTick: Double,
        toTick: Double,
        startTicks: List<RationalTicks>,
        endTicks: List<RationalTicks>,
        nsPerTickByMeasure: List<Double>,
    ): Long {
        if (toTick <= fromTick || startTicks.isEmpty()) return 0L
        var totalNs = 0.0
        for (i in startTicks.indices) {
            val mStart = startTicks[i].toDoubleTicks()
            val mEnd = endTicks[i].toDoubleTicks()
            if (mEnd <= fromTick) continue
            if (mStart >= toTick) break
            val overlap = minOf(toTick, mEnd) - maxOf(fromTick, mStart)
            if (overlap > 0.0) {
                totalNs += overlap * nsPerTickByMeasure[i]
            }
        }
        val lastEnd = endTicks.last().toDoubleTicks()
        if (toTick > lastEnd) {
            val tailStart = maxOf(fromTick, lastEnd)
            totalNs += (toTick - tailStart) * nsPerTickByMeasure.last()
        }
        return if (totalNs.isFinite()) totalNs.roundToLong().coerceAtLeast(0L) else 0L
    }

    private fun elapsedNanosToTick(
        elapsedNs: Double,
        fromTick: Double,
        startTicks: List<RationalTicks>,
        endTicks: List<RationalTicks>,
        nsPerTickByMeasure: List<Double>,
    ): Double {
        if (startTicks.isEmpty()) return fromTick
        if (elapsedNs < 0.0) {
            val firstIdx = measureIndexAtOrBeforeTickDouble(fromTick, startTicks, endTicks)
            return (fromTick + elapsedNs / nsPerTickByMeasure[firstIdx]).coerceAtLeast(0.0)
        }
        var remainingNs = elapsedNs
        var cursor = fromTick
        for (i in startTicks.indices) {
            val mStart = startTicks[i].toDoubleTicks()
            val mEnd = endTicks[i].toDoubleTicks()
            if (mEnd <= cursor) continue
            val segStart = maxOf(cursor, mStart)
            val segTicks = mEnd - segStart
            if (segTicks <= 0.0) continue
            val nsPerTick = nsPerTickByMeasure[i]
            val segNs = segTicks * nsPerTick
            if (remainingNs <= segNs) {
                return segStart + remainingNs / nsPerTick
            }
            remainingNs -= segNs
            cursor = mEnd
        }
        return cursor + remainingNs / nsPerTickByMeasure.last()
    }

    private fun measureStartTickForIndex(measureIdx: Int): RationalTicks {
        val count = scoreData.maxMeasureCount()
        if (measureIdx <= 0 || count <= 0) return RationalTicks.ZERO
        var effectiveTime = scoreData.instruments.firstOrNull()?.measures?.firstOrNull()?.timeSignature
            ?: scoreData.timeSignature
        val staffIds = scoreData.allStaffIds()
        var tickCursor = RationalTicks.ZERO
        val targetIdx = measureIdx.coerceAtMost(count - 1)
        for (mIdx in 0 until targetIdx) {
            if (mIdx > 0) {
                scoreData.instruments.firstNotNullOfOrNull { it.measures.getOrNull(mIdx)?.timeSignature }
                    ?.let { effectiveTime = it }
            }
            val measureCapacityTicks = RationalTicks.of(effectiveTime.measureCapacityTicks.coerceAtLeast(0))
            val measureStartTick = tickCursor
            var maxStaffEndTick = measureStartTick
            for (staff in staffIds) {
                val measure = scoreData.staffMeasures(staff).getOrNull(mIdx)
                var staffCursor = measureStartTick
                measure?.items.orEmpty().forEach { staffCursor += it.exactTicks() }
                if (staffCursor > maxStaffEndTick) maxStaffEndTick = staffCursor
            }
            tickCursor = maxOf(measureStartTick + measureCapacityTicks, maxStaffEndTick)
        }
        return tickCursor
    }

    private fun stopPlayback(now: ScoreTime, keepRealTimeRecording: Boolean = false) {
        if (isRealTimeRecording && !keepRealTimeRecording) {
            flushAllRecordedNotes(now)
            punchedReplaceMeasures.clear()
            isRealTimeRecording = false
            activeRecordingMeasureIdx = null
        }
        scheduledEvents.forEach { it.cancel() }
        scheduledEvents.clear()
        noteOffCleanupEvents.forEach { it.cancel() }
        noteOffCleanupEvents.clear()
        val orderedOutputs = outputs.asReversed().filter { it in soundingNotesByOutput } +
            soundingNotesByOutput.keys.filter { it !in outputs }
        for (outJack in orderedOutputs) {
            val activeNotes = soundingNotesByOutput[outJack] ?: continue
            for ((tag, sounding) in activeNotes) {
                outJack.send(
                    Message.VoiceMessage(
                        time = now,
                        opcode = Message.VoiceOpcode.NOTE_OFF,
                        tag = tag,
                        value = sounding.pitch,
                        extra = 0.0,
                    )
                )
            }
            activeNotes.clear()
        }
        soundingNotesByOutput.clear()
        activeItemsByStaff = emptyMap()
        activeItemIndex = null
        isPlaying = false
    }

    override fun onDetached() {
        stopPlayback(ScoreClock.now())
    }

    override fun teardown() {
        stopPlayback(ScoreClock.now())
        monitoredNoteTagsByInstrument.clear()
        super.teardown()
    }

    companion object {
        const val DEFAULT_SPEED = 1.0
        const val MIN_SPEED = 0.1
        const val MAX_SPEED = 4.0
        const val DEFAULT_LOOP_END_MEASURE = 3
        const val OUTPUT_LATENCY_FRACTION = 0.75
        const val MIN_LATENCY_MS = -100.0
        const val MAX_LATENCY_MS = 250.0
        const val PREVIEW_TAG = -2
        const val PREVIEW_DURATION_MS = 250L
        const val STACCATO_PREVIEW_DURATION_MS = 60L
        const val PREVIEW_AMPLITUDE = ScoreEditing.DEFAULT_NOTE_AMPLITUDE
        const val STACCATO_DURATION_FRACTION = 0.35
        const val MAX_STACCATO_SECONDS = 0.08
        const val MIN_STACCATO_SECONDS = 0.015
    }
}

private class ToggleRealTimeRecordCommand(
    private val module: ScoreModule,
    private val now: ScoreTime,
    private val enable: Boolean,
) : SyntonaCommand {
    override val isUndoable = false

    override fun execute() {
        if (enable) {
            module.startRealTimeRecording(now)
        } else {
            module.stopRealTimeRecording(now)
        }
    }

    override fun undo() {}
}

private class PlayScoreFromCursorCommand(
    private val module: ScoreModule,
    private val now: ScoreTime,
) : SyntonaCommand {
    override val isUndoable = false

    override fun execute() {
        module.startPlaybackFromCursor(now)
    }

    override fun undo() {}
}

private class PreviewScoreNoteCommand(
    private val output: VoiceOutputJack,
    private val pitch: Double,
    private val durationMs: Long,
    private val articulation: Articulation = Articulation.NORMAL,
) : SyntonaCommand {
    override val isUndoable = false

    override fun execute() {
        val now = ScoreClock.now()
        output.send(
            Message.VoiceMessage(
                time = now,
                opcode = Message.VoiceOpcode.NOTE_OFF,
                tag = ScoreModule.PREVIEW_TAG,
                value = pitch,
                extra = ScoreModule.PREVIEW_AMPLITUDE,
            )
        )
        output.send(
            Message.VoiceMessage(
                time = now,
                opcode = Message.VoiceOpcode.NOTE,
                tag = ScoreModule.PREVIEW_TAG,
                value = pitch,
                extra = ScoreModule.PREVIEW_AMPLITUDE,
                duration = durationMs * 0.001,
                articulation = articulation,
            )
        )
    }

    override fun undo() {}
}

private class SilenceInaudibleScoreInstrumentsCommand(
    private val module: ScoreModule,
    private val now: ScoreTime,
) : SyntonaCommand {
    override val isUndoable = false

    override fun execute() {
        module.silenceInaudibleInstruments(now)
    }

    override fun undo() {}
}
