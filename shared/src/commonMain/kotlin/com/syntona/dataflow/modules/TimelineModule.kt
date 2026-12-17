package com.syntona.dataflow.modules

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.syntona.core.model.ScoreClock
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.EngineAware
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AudioOutputJack
import com.syntona.dataflow.model.CommandJack
import com.syntona.dataflow.model.CommandOutputJack
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.OutputJack
import com.syntona.dataflow.model.VoiceInputJack
import com.syntona.dataflow.model.VoiceOutputJack

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

class TimelineTrigger(
    val id: Int,
    initialTime: Double,
    val outputJack: CommandOutputJack
) {
    var time by mutableStateOf(initialTime)
}

open class TimelineModule(name: String = "timeline") : Module(name), EngineAware {
    val start = addCommandInput("start")
    val stop = addCommandInput("stop")
    val rewind = addCommandInput("rewind")

    var triggers by mutableStateOf<List<TimelineTrigger>>(emptyList())
        private set
    var tracks by mutableStateOf<List<TimelineTrack>>(emptyList())
        private set

    internal fun addTrackForTest(track: TimelineTrack) {
        tracks = tracks + track
    }

    var width by mutableStateOf(320.0)
    var maxTime by mutableStateOf(60.0)
    var loopStart by mutableStateOf(0.0)
    var loopEnd by mutableStateOf(5.0)
    var loopMode by mutableStateOf(true)
    var zoom by mutableStateOf(1.0f)
    var seekTime by mutableStateOf(0.0)

    private val _isPlaying = mutableStateOf(false)
    private val _isPlayingFlow = MutableStateFlow(false)
    val isPlayingFlow: StateFlow<Boolean> get() = _isPlayingFlow
    var isPlaying: Boolean
        get() = _isPlaying.value
        private set(value) {
            _isPlaying.value = value
            _isPlayingFlow.value = value
        }
    var playbackStartPos by mutableStateOf(0.0)
        private set
    var playbackStartTimeNs by mutableStateOf(0L)
        private set

    var isRecording by mutableStateOf(false)
        private set

    open fun unitsToSeconds(units: Double): Double = units
    open fun secondsToUnits(seconds: Double): Double = seconds
    open fun getTempoBpm(): Double = 120.0

    fun unitsToTicks(units: Double): Int {
        val ticksPerUnit = if (this is BeatLineModule) {
            PianoRollTiming.TPB.toDouble()
        } else {
            (getTempoBpm() / 60.0) * PianoRollTiming.TPB
        }
        return (units * ticksPerUnit).roundToInt()
    }

    fun ticksToUnits(ticks: Int): Double {
        val ticksPerUnit = if (this is BeatLineModule) {
            PianoRollTiming.TPB.toDouble()
        } else {
            (getTempoBpm() / 60.0) * PianoRollTiming.TPB
        }
        return ticks.toDouble() / ticksPerUnit
    }

    private var engine: DataFlowEngine? = null
    fun getEngine(): DataFlowEngine? = engine

    private val scheduledEvents = mutableListOf<ScheduledEvent>()
    /** End of the cycle that is playing, in units. Tracks rescheduled mid-cycle schedule up to here. */
    private var currentCycleEnd = 0.0
    private var nextTriggerId = 0
    private var nextTrackId = 1

    override fun setEngine(engine: DataFlowEngine) {
        this.engine = engine
        tracks.toList().forEach { it.setEngine(engine) }
    }

    override fun onDetached() {
        stopRecording(ScoreClock.now())
        stopPlayback(ScoreClock.now())
        tracks.toList().forEach { it.onDetached() }
    }

    override fun onReattached() {
        tracks.toList().forEach { it.onReattached() }
    }

    override fun teardown() {
        stopRecording(ScoreClock.now())
        stopPlayback(ScoreClock.now())
        tracks.toList().forEach { it.teardown() }
        super.teardown()
    }

    fun addTrack(type: TrackType, customName: String? = null): TimelineTrack {
        val id = nextTrackId++
        val trackName = customName?.takeIf { it.isNotBlank() } ?: "${type.displayName} $id"
        val track = when (type) {
            TrackType.PATCH -> PatchTrack(id, trackName, this)
            TrackType.MESSAGE -> MessageTrack(id, trackName, this)
            TrackType.MIDI -> MidiTrack(id, trackName, this)
            TrackType.AUDIO -> AudioTrack(id, trackName, this)
            TrackType.RHYTHM -> RhythmTrack(id, trackName, this)
        }
        engine?.let { track.setEngine(it) }
        tracks = tracks + track
        return track
    }

    fun addTrackDirect(
        id: Int,
        type: TrackType,
        name: String,
        inJackName: String? = null,
        outJackName: String? = null,
        initialGridMode: GridOutputMode = GridOutputMode.RHYTHM
    ): TimelineTrack {
        val track = when (type) {
            TrackType.PATCH -> PatchTrack(id, name, this)
            TrackType.MESSAGE -> MessageTrack(id, name, this, inJackName, outJackName)
            TrackType.MIDI -> MidiTrack(id, name, this, inJackName, outJackName)
            TrackType.AUDIO -> AudioTrack(id, name, this, inJackName, outJackName)
            TrackType.RHYTHM -> RhythmTrack(id, name, this, outJackName, initialGridMode)
        }
        engine?.let { track.setEngine(it) }
        tracks = tracks + track
        if (id >= nextTrackId) {
            nextTrackId = id + 1
        }
        return track
    }

    fun removeTrack(track: TimelineTrack) {
        track.dispose()
        tracks = tracks.filterNot { it === track }
    }

    fun clearTracks() {
        tracks.forEach { it.dispose() }
        tracks = emptyList()
        nextTrackId = 1
    }

    internal fun createTrackInput(name: String): InputJack = addInput(name)
    internal fun createTrackOutput(name: String): OutputJack = addOutput(name)
    internal fun createTrackVoiceInput(name: String): VoiceInputJack = addVoiceInput(name)
    internal fun createTrackVoiceOutput(name: String): VoiceOutputJack = addVoiceOutput(name)
    internal fun createTrackAudioInput(name: String, port: com.softsynth.ksyn.ports.UnitInputPort): AudioInputJack = addAudioInput(name, port)
    internal fun createTrackAudioOutput(name: String, port: com.softsynth.ksyn.ports.UnitOutputPort, partIndex: Int = 0): AudioOutputJack = addAudioOutput(name, port, partIndex)

    internal fun deleteTrackInput(jack: InputJack) {
        removeInput(jack)
        parentPatch?.graphState?.let { gs ->
            val toDisconnect = gs.connections.filter { conn -> conn.input == jack }
            toDisconnect.forEach { conn -> gs.disconnect(conn.output, conn.input) }
            if (gs.engine == null) {
                gs.jackOffsets.remove(jack)
                gs.jackBounds.remove(jack)
                gs.jackMarkerCenters.remove(jack)
            }
        }
    }

    /** Reschedules [track] from the playhead so an edit to its sections is heard during playback. */
    internal fun onTrackSectionsChanged(track: TimelineTrack) {
        if (!isPlaying) return
        val e = engine ?: return
        val now = ScoreClock.now()
        track.onSectionsChanged(now, getCurrentTime(now), currentCycleEnd, e)
    }

    /** Solo on one track changes the audibility of every track, so notify them all. */
    internal fun onTrackAudibilityChanged() {
        tracks.toList().forEach { it.onAudibilityChanged() }
    }

    internal fun deleteTrackOutput(jack: OutputJack) {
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

    /**
     * Replaces [oldJack] with [newJack] in place in [outputs], disconnecting any existing wires
     * from [oldJack] and cleaning up stale UI layout maps.
     */
    internal fun replaceTrackOutput(oldJack: OutputJack, newJack: OutputJack, explicitGs: GraphState? = null) {
        val oldIndex = outputs.indexOf(oldJack)
        removeOutput(oldJack)
        val gs = explicitGs ?: parentPatch?.graphState
        gs?.let { state ->
            val toDisconnect = state.connections.filter { conn -> conn.output === oldJack }
            toDisconnect.forEach { conn -> state.disconnect(conn.output, conn.input) }
            if (state.engine == null) {
                state.jackOffsets.remove(oldJack)
                state.jackBounds.remove(oldJack)
                state.jackMarkerCenters.remove(oldJack)
            }
        }
        val desiredOrder = outputs.toMutableList()
        addCustomOutput(newJack)
        if (oldIndex >= 0 && oldIndex <= desiredOrder.size) {
            desiredOrder.add(oldIndex, newJack)
        } else {
            desiredOrder.add(newJack)
        }
        reorderOutputs(desiredOrder)
    }

    fun getCurrentTime(now: ScoreTime = ScoreClock.now()): Double {
        if (!isPlaying) return seekTime
        val nowNs = if (now.nanoseconds <= 0L && playbackStartTimeNs > 1_000_000_000L) {
            ScoreClock.now().nanoseconds
        } else {
            now.nanoseconds
        }
        val elapsedNs = nowNs - playbackStartTimeNs
        val elapsedSec = if (elapsedNs > 0) elapsedNs / 1_000_000_000.0 else 0.0
        val elapsedUnits = secondsToUnits(elapsedSec)
        val rawPos = playbackStartPos + elapsedUnits
        return if (loopMode && loopEnd > loopStart && playbackStartPos < loopEnd) {
            val loopLen = loopEnd - loopStart
            if (rawPos >= loopStart) {
                loopStart + ((rawPos - loopStart) % loopLen)
            } else {
                rawPos.coerceIn(0.0, maxTime)
            }
        } else {
            rawPos.coerceIn(0.0, maxTime)
        }
    }

    fun startRecording(now: ScoreTime) {
        if (!isPlaying) {
            startPlayback(now, seekTime)
        }
        isRecording = true
        val pos = getCurrentTime(now)
        tracks.toList().filter { it.isRecordArmed }.forEach { it.onRecordStart(now, pos) }
    }

    fun stopRecording(now: ScoreTime) {
        if (isRecording) {
            isRecording = false
            val pos = getCurrentTime(now)
            tracks.toList().forEach { it.onRecordStop(now, pos) }
        }
    }

    override fun onMessageReceived(jack: InputJack, msg: Message) {
        tracks.toList().forEach { track ->
            if (track.inputJack === jack) {
                track.onMessageReceived(jack, msg)
            }
        }
        super.onMessageReceived(jack, msg)
    }

    override fun execute(triggerMessage: Message) {
        when {
            start.isKicked -> {
                val e = engine ?: return
                e.post(object : SyntonaCommand {
                    override val isUndoable = false
                    override fun execute() {
                        startPlayback(triggerMessage.time, seekTime)
                    }
                    override fun undo() {}
                })
            }
            stop.isKicked -> {
                val e = engine ?: return
                e.post(object : SyntonaCommand {
                    override val isUndoable = false
                    override fun execute() {
                        if (isRecording) {
                            stopRecording(triggerMessage.time)
                        }
                        stopPlayback(triggerMessage.time)
                    }
                    override fun undo() {}
                })
            }
            rewind.isKicked -> {
                val e = engine ?: return
                e.post(object : SyntonaCommand {
                    override val isUndoable = false
                    override fun execute() {
                        seekTo(0.0)
                    }
                    override fun undo() {}
                })
            }
        }
    }

    fun startPlayback(now: ScoreTime, startPosUnits: Double) {
        if (isPlaying) stopPlayback(now)
        val e = engine ?: return

        val startPos = startPosUnits.coerceIn(0.0, maxTime)
        val cycleEnd = if (loopMode) {
            if (startPos < loopEnd) loopEnd.coerceAtMost(maxTime) else maxTime
        } else {
            maxTime
        }
        val cycleDurationUnits = cycleEnd - startPos

        if (cycleDurationUnits <= 0.0) {
            isPlaying = false
            return
        }

        playbackStartPos = startPos
        playbackStartTimeNs = now.nanoseconds
        currentCycleEnd = cycleEnd
        isPlaying = true

        // Schedule all triggers in the range [startPos, cycleEnd)
        triggers.toList().forEach { trigger ->
            if (trigger.time >= startPos && trigger.time < cycleEnd) {
                val delayUnits = trigger.time - startPos
                val delaySeconds = unitsToSeconds(delayUnits)
                val fireTime = now + ScoreTime((delaySeconds * 1_000_000_000.0).toLong())
                val event = e.schedule(fireTime) {
                    trigger.outputJack.send(Message.FloatValue(fireTime, 0.0))
                }
                scheduledEvents.add(event)
            }
        }

        // Schedule track playback events
        tracks.toList().forEach { track ->
            track.onPlaybackStart(now, startPos, cycleEnd, e)
        }

        // Schedule cycle end event
        val cycleDurationSeconds = unitsToSeconds(cycleDurationUnits)
        val cycleEndTime = now + ScoreTime((cycleDurationSeconds * 1_000_000_000.0).toLong())
        val cycleEndEvent = e.schedule(cycleEndTime) {
            if (loopMode) {
                startPlayback(cycleEndTime, loopStart)
            } else {
                stopPlayback(cycleEndTime)
            }
        }
        scheduledEvents.add(cycleEndEvent)
    }

    fun stopPlayback(now: ScoreTime) {
        if (isRecording) {
            stopRecording(now)
        }
        if (isPlaying) {
            seekTime = getCurrentTime(now)
        }
        scheduledEvents.forEach { it.cancel() }
        scheduledEvents.clear()
        isPlaying = false
        tracks.toList().forEach { it.onPlaybackStop() }
    }

    fun requestPlayToggle() {
        val e = engine ?: return
        val jack = if (isPlaying) stop else start
        e.post(com.syntona.dataflow.engine.KickJackCommand(jack, ScoreClock.now()))
    }

    fun requestRecordToggle() {
        runOnEngine {
            val now = ScoreClock.now()
            if (isRecording) {
                stopRecording(now)
            } else {
                startRecording(now)
            }
        }
    }

    /**
     * Runs [action] on the engine thread, which owns track state during playback and recording.
     * Use this for UI edits to tracks, sections and section data. Runs [action] directly if there is no engine.
     */
    fun runOnEngine(action: () -> Unit) {
        val e = engine
        if (e != null) {
            e.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() = action()
                override fun undo() {}
            })
        } else {
            action()
        }
    }

    fun seekTo(timeSeconds: Double) {
        val e = engine ?: return
        val coerced = timeSeconds.coerceIn(0.0, maxTime)
        e.post(object : SyntonaCommand {
            override val isUndoable = false
            override fun execute() {
                seekTime = coerced
                if (isPlaying) {
                    startPlayback(ScoreClock.now(), coerced)
                }
            }
            override fun undo() {}
        })
    }

    fun addTrigger(time: Double): TimelineTrigger {
        val trigger = createDetachedTrigger(time)
        attachTrigger(trigger)
        return trigger
    }

    /** Adds a trigger at the current time cursor position (playhead while playing, [seekTime] while stopped). */
    fun addTriggerAtCurrentTime(now: ScoreTime = ScoreClock.now()): TimelineTrigger {
        return addTrigger(getCurrentTime(now).coerceIn(0.0, maxTime))
    }

    /** Allocates a [TimelineTrigger] and its jack without publishing to [_outputs] or [triggers] yet. */
    fun createDetachedTrigger(time: Double): TimelineTrigger {
        val id = nextTriggerId++
        val jack = CommandOutputJack("t$id", this)
        return TimelineTrigger(id, time, jack)
    }

    /** Publishes [trigger] onto this module's outputs and [triggers] list on the engine thread. */
    fun attachTrigger(trigger: TimelineTrigger) {
        if (!outputs.contains(trigger.outputJack)) {
            addCustomOutput(trigger.outputJack)
        }
        if (!triggers.contains(trigger)) {
            triggers = triggers + trigger
        }
        if (trigger.id >= nextTriggerId) {
            nextTriggerId = trigger.id + 1
        }
    }

    fun addTriggerDirect(id: Int, time: Double, jackName: String): TimelineTrigger {
        val jack = addCommandOutput(jackName)
        val trigger = TimelineTrigger(id, time, jack)
        triggers = triggers + trigger
        if (id >= nextTriggerId) {
            nextTriggerId = id + 1
        }
        return trigger
    }

    fun removeTrigger(trigger: TimelineTrigger) {
        triggers = triggers.filterNot { it === trigger }
        val jack = trigger.outputJack
        removeOutput(jack)
        parentPatch?.graphState?.let { gs ->
            val toDisconnect = gs.connections.filter { it.output == jack }
            toDisconnect.forEach { gs.disconnect(it.output, it.input) }
        }
    }

    fun clearTriggers() {
        triggers.forEach { removeTrigger(it) }
        triggers = emptyList()
        nextTriggerId = 0
    }
}

/**
 * A timeline sequencer operating in musical beats with tempo control.
 */
class BeatLineModule : TimelineModule("beatLine") {
    val tempo: InputJack = addCustomInput(object : InputJack("tempo", this) {
        override fun receive(msg: Message) {
            if (isTempoLocked) {
                return
            }
            super.receive(msg)
            tracks.toList().forEach { it.onTempoChanged(msg) }
        }
    }).also {
        it.min = 20.0
        it.max = 300.0
        it.setValue(120.0)
    }

    val isTempoLocked: Boolean
        get() = tracks.any { it is AudioTrack && it.sections.isNotEmpty() }

    var lockedTempoBpm: Double? = null
        get() {
            if (isTempoLocked) {
                if (field == null) {
                    val rawTempo = tempo.getDoubleValue(120.0)
                    field = if (rawTempo.isFinite()) rawTempo.coerceAtLeast(1.0) else 120.0
                }
                return field
            } else {
                field = null
                return null
            }
        }
        private set

    init {
        maxTime = 16.0
        loopEnd = 4.0
    }

    override fun getTempoBpm(): Double {
        val rawTempo = tempo.getDoubleValue(120.0)
        return lockedTempoBpm ?: if (rawTempo.isFinite()) rawTempo.coerceAtLeast(1.0) else 120.0
    }

    override fun unitsToSeconds(units: Double): Double {
        return units * (60.0 / getTempoBpm())
    }

    override fun secondsToUnits(seconds: Double): Double {
        return seconds * (getTempoBpm() / 60.0)
    }
}

