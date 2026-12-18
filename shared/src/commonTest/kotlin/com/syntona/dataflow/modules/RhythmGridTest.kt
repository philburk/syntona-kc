package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.syntona.core.model.ScoreTime
import com.syntona.dataflow.editor.ChangeGridPatternRowModeCommand
import com.syntona.dataflow.editor.ChangeRhythmTrackModeCommand
import com.syntona.dataflow.editor.CopyPasteService
import com.syntona.dataflow.editor.GridPatternCellEdit
import com.syntona.dataflow.editor.EditGridPatternCellsCommand
import com.syntona.dataflow.editor.EditRhythmTrackCellsCommand
import com.syntona.dataflow.editor.GraphSerializer
import com.syntona.dataflow.editor.GraphState
import com.syntona.dataflow.editor.RhythmTrackCellEdit
import com.syntona.dataflow.engine.DataFlowEngine
import com.syntona.dataflow.engine.ScheduledEvent
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.OutputJack
import com.syntona.dataflow.model.VoiceInputJack
import com.syntona.dataflow.model.VoiceOutputJack
import com.syntona.dataflow.registry.ModuleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RhythmGridTest {

    private class SpyModule(private val log: MutableList<Pair<String, Message>>) : Module("spy") {
        val scalarIn = InputJack("in", this)
        val voiceIn = VoiceInputJack("vIn", this)
        val customInputs = mutableMapOf<String, InputJack>()

        fun namedScalar(name: String): InputJack = customInputs.getOrPut(name) {
            object : InputJack(name, this) {
                override fun receive(msg: Message) {
                    log.add(name to msg)
                }
            }
        }

        fun namedVoice(name: String): VoiceInputJack = (customInputs.getOrPut(name) {
            VoiceInputJack(name, this)
        }) as VoiceInputJack

        override fun onMessageReceived(jack: InputJack, msg: Message) {
            log.add(jack.name to msg)
            super.onMessageReceived(jack, msg)
        }

        override fun execute(triggerMessage: Message) {}
    }

    private class TestEngine : DataFlowEngine(CoroutineScope(EmptyCoroutineContext)) {
        private val events = mutableListOf<Pair<ScoreTime, ScheduledEvent>>()

        override fun schedule(time: ScoreTime, action: () -> Unit): ScheduledEvent {
            return ScheduledEvent(action).also { events.add(time to it) }
        }

        fun fireUntil(time: ScoreTime) {
            while (true) {
                val next = events
                    .filter { !it.second.isCancelled && it.first.nanoseconds <= time.nanoseconds }
                    .minByOrNull { it.first.nanoseconds } ?: break
                events.remove(next)
                next.second.fire()
            }
        }
    }

    private fun ScoreTime.plusSeconds(seconds: Double) =
        this + ScoreTime((seconds * 1_000_000_000.0).toLong())

    @Test
    fun testAllFourGridOutputModesAndPitchNames() {
        assertEquals("C4", midiPitchToNoteName(60.0))
        assertEquals("C2", midiPitchToNoteName(36.0))
        assertEquals("F#4", midiPitchToNoteName(66.0))

        var nextTag = 100

        // 1. RHYTHM: fixed pitch, variable velocity
        val rhythmCfg = GridRowConfig(initialOutputMode = GridOutputMode.RHYTHM, initialDefaultPitch = 38.0)
        val rCell = rhythmCfg.withNormalizedValue(rhythmCfg.defaultCell(true), 1.0f)
        val rMsg = rhythmCfg.buildMessage(ScoreTime.Zero, rCell, 0.05) { nextTag++ } as Message.VoiceMessage
        assertEquals(Message.VoiceOpcode.NOTE, rMsg.opcode)
        assertEquals(38.0, rMsg.value)
        assertEquals(1.0, rMsg.extra, 1e-6)
        assertEquals(0.05, rMsg.duration, 1e-6)

        // 2. MELODY: fixed velocity, semitone-quantized pitch
        val melodyCfg = GridRowConfig(
            initialOutputMode = GridOutputMode.MELODY,
            initialMinPitch = 48.0,
            initialMaxPitch = 60.0,
            initialDefaultVelocity = 0.7
        )
        val mCell = melodyCfg.withNormalizedValue(melodyCfg.defaultCell(true), 0.5f)
        assertEquals(54.0, mCell.pitch)
        assertEquals("F#3", melodyCfg.formatCellShort(mCell))
        val mMsg = melodyCfg.buildMessage(ScoreTime.Zero, mCell, 0.1) { nextTag++ } as Message.VoiceMessage
        assertEquals(Message.VoiceOpcode.NOTE, mMsg.opcode)
        assertEquals(54.0, mMsg.value)
        assertEquals(0.7, mMsg.extra, 1e-6)

        // 3. CONTROL: CC message
        val ccCfg = GridRowConfig(initialOutputMode = GridOutputMode.CONTROL, initialCcNumber = 74)
        val cCell = ccCfg.withNormalizedValue(ccCfg.defaultCell(true), 0.75f)
        val cMsg = ccCfg.buildMessage(ScoreTime.Zero, cCell, 0.1) { nextTag++ } as Message.VoiceMessage
        assertEquals(Message.VoiceOpcode.CONTROL_CHANGE, cMsg.opcode)
        assertEquals(-1, cMsg.tag)
        assertEquals(74.0, cMsg.extra)
        assertEquals(0.75, cMsg.value, 1e-6)

        // 4. RAW_VALUE: linear, integer, exponential
        val rawCfg = GridRowConfig(
            initialOutputMode = GridOutputMode.RAW_VALUE,
            initialMinValue = 10.0,
            initialMaxValue = 100.0,
            initialIsInteger = true
        )
        val vCell = rawCfg.withNormalizedValue(rawCfg.defaultCell(true), 0.5f)
        assertEquals(55.0, vCell.rawValue)
        val vMsg = rawCfg.buildMessage(ScoreTime.Zero, vCell, 0.1) { nextTag++ } as Message.FloatValue
        assertEquals(55.0, vMsg.value)

        val expCfg = GridRowConfig(
            initialOutputMode = GridOutputMode.RAW_VALUE,
            initialMinValue = 100.0,
            initialMaxValue = 10000.0,
            initialIsExponential = true
        )
        val expMid = expCfg.withNormalizedValue(expCfg.defaultCell(true), 0.5f)
        assertEquals(1000.0, expMid.rawValue, 1.0)
        assertEquals(0.5f, expCfg.normalizedValue(expMid), 0.01f)
    }

    @Test
    fun testRegistryEntriesForGridPatternModules() {
        val names = listOf("grid4x8", "grid4x16", "grid4x32", "grid8x16")
        for (name in names) {
            val creator = ModuleRegistry.findCreator("music.compose.$name")
            assertNotNull(creator, "Missing registry entry for $name")
            val mod = creator() as GridPatternModule
            assertEquals(name, mod.type)
            assertNotNull(ModuleRegistry.getDescription(name))
        }
        assertEquals("grid4x8", ModuleRegistry.resolveLegacyModuleName("drum4x8"))
        assertEquals("grid4x16", ModuleRegistry.resolveLegacyModuleName("drum4x16"))
        assertEquals("grid4x32", ModuleRegistry.resolveLegacyModuleName("drum4x32"))
        assertEquals("grid8x16", ModuleRegistry.resolveLegacyModuleName("drum8x16"))
    }

    @Test
    fun testGridPatternModuleModuloBottomToTopAndPatterns() {
        val grid = Grid4x16Module()
        val log = mutableListOf<Pair<String, Message>>()
        val spy = SpyModule(log)
        for (r in 0 until grid.rows) {
            grid.rowOutputs[r].connect(spy.namedScalar("out$r"))
        }

        // Enable rows 0, 2, 3 at column 0 in Pattern A, and row 1 at column 1
        grid.setCell(0, 0, grid.getCell(0, 0, 0).copy(enabled = true, rawValue = 10.0), 0)
        grid.setCell(2, 0, grid.getCell(2, 0, 0).copy(enabled = true, rawValue = 20.0), 0)
        grid.setCell(3, 0, grid.getCell(3, 0, 0).copy(enabled = true, rawValue = 30.0), 0)
        grid.setCell(1, 1, grid.getCell(1, 1, 0).copy(enabled = true, rawValue = 40.0), 0)

        // Pattern B: row 1 at column 0
        grid.setCell(1, 0, grid.getCell(1, 0, 1).copy(enabled = true, rawValue = 99.0), 1)

        // Kick index 16 -> wraps modulo 16 to column 0; simultaneous rows must fire bottom-to-top
        grid.indexIn.receive(Message.FloatValue(ScoreTime.Zero, 16.0))
        assertEquals(0, grid.activeColumn)
        assertEquals(listOf("out3", "out2", "out0"), log.map { it.first })
        assertEquals(listOf(30.0, 20.0, 10.0), log.map { (it.second as Message.FloatValue).value })

        // Receiving on patternIn while activeColumn >= 0 and quantize=true queues Pattern B without firing
        log.clear()
        grid.patternIn.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
        assertEquals(0, grid.activePatternIndex)
        assertEquals(1, grid.queuedPatternIndex)
        assertTrue(log.isEmpty())

        // Index 1 fires Pattern A col 1; Pattern B stays queued until col 0
        grid.indexIn.receive(Message.FloatValue(ScoreTime.Zero, 1.0))
        assertEquals(1, grid.activeColumn)
        assertEquals(0, grid.activePatternIndex)
        assertEquals(listOf("out1" to 40.0), log.map { it.first to (it.second as Message.FloatValue).value })

        // Index 0 switches to Pattern B and fires col 0
        log.clear()
        grid.indexIn.receive(Message.FloatValue(ScoreTime.Zero, 0.0))
        assertEquals(1, grid.activePatternIndex)
        assertNull(grid.queuedPatternIndex)
        assertEquals(listOf("out1" to 99.0), log.map { it.first to (it.second as Message.FloatValue).value })
    }

    @Test
    fun testGridPatternJackSwapRangeAdoptionAndUndo() {
        val gs = GraphState()
        val grid = Grid4x8Module()
        val targetMod = BeatClockModule()
        gs.addModule(grid, Offset(10f, 10f))
        gs.addModule(targetMod, Offset(300f, 10f))

        // Connect row 1 (RAW_VALUE) to targetMod.tempo (min=20, max=300)
        gs.connect(grid.rowOutputs[1], targetMod.tempo)
        assertEquals(20.0, grid.rowConfigs[1].minValue)
        assertEquals(300.0, grid.rowConfigs[1].maxValue)
        assertEquals(1, gs.connections.size)

        // Switch row 1 from RAW_VALUE to RHYTHM -> swaps to VoiceOutputJack and disconnects wire
        val cmd = ChangeGridPatternRowModeCommand(grid, 1, gs, GridOutputMode.RHYTHM)
        cmd.execute()
        assertIs<VoiceOutputJack>(grid.rowOutputs[1])
        assertEquals("out1", grid.rowOutputs[1].name)
        assertEquals(1, grid.outputs.indexOf(grid.rowOutputs[1])) // Preserves row slot order
        assertEquals(0, gs.connections.size)

        // Switching MIDI -> MIDI keeps VoiceOutputJack and connections
        val midiIn = MidiOutModule()
        gs.addModule(midiIn, Offset(300f, 150f))
        gs.connect(grid.rowOutputs[1], midiIn.input)
        assertEquals(1, gs.connections.size)
        val cmdMidiToCc = ChangeGridPatternRowModeCommand(grid, 1, gs, GridOutputMode.CONTROL)
        cmdMidiToCc.execute()
        assertIs<VoiceOutputJack>(grid.rowOutputs[1])
        assertEquals(1, gs.connections.size)

        // Undo CC -> RHYTHM then RHYTHM -> RAW_VALUE restores original OutputJack and wire
        cmdMidiToCc.undo()
        assertEquals(GridOutputMode.RHYTHM, grid.rowConfigs[1].outputMode)
        gs.disconnect(grid.rowOutputs[1], midiIn.input)
        cmd.undo()
        assertEquals(GridOutputMode.RAW_VALUE, grid.rowConfigs[1].outputMode)
        assertFalse(grid.rowOutputs[1] is VoiceOutputJack)
        assertEquals(1, gs.connections.size)
        assertEquals(targetMod.tempo, gs.connections.first().input)
    }

    @Test
    fun testRhythmTrackSchedulingDivisionsAndLiveEdit() {
        val beatLine = BeatLineModule()
        beatLine.tempo.setValue(120.0) // 2 beats/sec -> 0.5 sec per beat
        beatLine.loopMode = false
        beatLine.maxTime = 4.0

        val engine = TestEngine()
        beatLine.setEngine(engine)

        val track = beatLine.addTrack(TrackType.RHYTHM) as RhythmTrack
        track.division = GridDivision.BEAT_3 // Triplets: 3 steps per beat = 80 ticks/step
        track.rowConfig.defaultPitch = 42.0

        val log = mutableListOf<Pair<String, Message>>()
        val spy = SpyModule(log)
        track.outputJack.connect(spy.namedVoice("midi"))

        val sec = track.addSection(0.0, 2.0, repeats = 2)!!
        val data = sec.data as RhythmSectionData
        // Enable step 0 (beat 0.0) and step 1 (beat 1/3)
        data.setCell(0 * track.division.ticksPerStep, GridCell(enabled = true, velocity = 0.8))
        data.setCell(1 * track.division.ticksPerStep, GridCell(enabled = true, velocity = 0.4))

        // Switch to beat/2 and back: ticks are preserved losslessly!
        track.division = GridDivision.BEAT_2
        assertTrue(data.cellsByTick.containsKey(80))
        track.division = GridDivision.BEAT_3

        val t0 = ScoreTime(1_000_000_000L)
        beatLine.startPlayback(t0, 0.0)

        // Advance to just past 1.5 seconds (3 beats at 120 BPM):
        // Beat 0 (0.0s), Beat 1/3 (1/6s = 0.1667s), Repeat 1 Beat 2.0 (1.0s), Repeat 1 Beat 2+1/3 (1.1667s)
        engine.fireUntil(t0.plusSeconds(1.5))

        assertEquals(4, log.size)
        val first = log[0].second as Message.VoiceMessage
        val second = log[1].second as Message.VoiceMessage
        assertEquals(Message.VoiceOpcode.NOTE, first.opcode)
        assertEquals(42.0, first.value)
        assertEquals(0.8, first.extra, 1e-6)
        assertEquals(0.4, second.extra, 1e-6)
        // Verify active step tracking updated
        assertEquals(sec.id, track.activeSectionId)
        assertEquals(1, track.activeRepeatIndex)
        assertEquals(1, track.activeStepIndex)

        // Mute blocks future notes
        log.clear()
        track.isMuted = true
        beatLine.startPlayback(t0, 0.0)
        engine.fireUntil(t0.plusSeconds(1.5))
        assertTrue(log.isEmpty())

        beatLine.stopPlayback(t0.plusSeconds(2.0))
        assertEquals(-1, track.activeSectionId)
        assertEquals(-1, track.activeStepIndex)
    }

    @Test
    fun testRhythmTrackModeSwapAndUndo() {
        val gs = GraphState()
        val beatLine = BeatLineModule()
        val osc = BeatClockModule()
        gs.addModule(beatLine, Offset(0f, 0f))
        gs.addModule(osc, Offset(400f, 0f))

        val track = beatLine.addTrack(TrackType.RHYTHM) as RhythmTrack
        assertIs<VoiceOutputJack>(track.outputJack)

        val midiOut = MidiOutModule()
        gs.addModule(midiOut, Offset(400f, 150f))
        gs.connect(track.outputJack, midiOut.input)
        assertEquals(1, gs.connections.size)

        // Switch to RAW_VALUE -> disconnects MIDI wire and creates OutputJack, adopts tempo range
        val toRaw = ChangeRhythmTrackModeCommand(track, gs, GridOutputMode.RAW_VALUE)
        toRaw.execute()
        assertFalse(track.outputJack is VoiceOutputJack)
        assertEquals(0, gs.connections.size)

        gs.connect(track.outputJack, osc.tempo)
        assertEquals(20.0, track.rowConfig.minValue)
        assertEquals(300.0, track.rowConfig.maxValue)

        // Undo restores VoiceOutputJack and original MIDI connection
        gs.disconnect(track.outputJack, osc.tempo)
        toRaw.undo()
        assertIs<VoiceOutputJack>(track.outputJack)
        assertEquals(1, gs.connections.size)
        assertEquals(midiOut.input, gs.connections.first().input)
    }

    @Test
    fun testGridCommandsAndSerializationRoundTrip() {
        val gs = GraphState()
        val drum = Grid4x32Module()
        val beatLine = BeatLineModule()
        val midiOut = MidiOutModule()
        val clock = BeatClockModule()

        gs.addModule(drum, Offset(20f, 30f))
        gs.addModule(beatLine, Offset(20f, 300f))
        gs.addModule(midiOut, Offset(500f, 30f))
        gs.addModule(clock, Offset(500f, 300f))

        // Configure drum row 0 as MELODY (MIDI), row 1 as RAW_VALUE
        drum.rowConfigs[0].label = "Bass"
        drum.setRowOutputMode(0, GridOutputMode.MELODY, gs)
        drum.rowConfigs[0].minPitch = 36.0
        drum.rowConfigs[0].maxPitch = 48.0
        drum.quantizePatternSwitch = false

        val editDrum = EditGridPatternCellsCommand(
            module = drum,
            patternIndex = 2,
            edits = listOf(
                GridPatternCellEdit(0, 5, drum.getCell(0, 5, 2), GridCell(enabled = true, pitch = 43.0)),
                GridPatternCellEdit(1, 3, drum.getCell(1, 3, 2), GridCell(enabled = true, rawValue = 220.0))
            )
        )
        editDrum.execute()
        drum.selectPattern(2, immediate = true)
        drum.setEditPattern(1)

        gs.connect(drum.rowOutputs[0], midiOut.input)
        gs.connect(drum.rowOutputs[1], clock.tempo)

        // Configure BeatLine RhythmTrack in CONTROL mode
        val rTrack = beatLine.addTrack(TrackType.RHYTHM, "FilterCC") as RhythmTrack
        rTrack.division = GridDivision.BEAT_6
        rTrack.setOutputMode(GridOutputMode.CONTROL, gs)
        rTrack.rowConfig.ccNumber = 74
        val sec = rTrack.addSection(1.0, 2.0, repeats = 2, name = "Sweep")!!
        EditRhythmTrackCellsCommand(
            track = rTrack,
            section = sec,
            edits = listOf(RhythmTrackCellEdit(40, null, GridCell(enabled = true, ccValue = 0.62)))
        ).execute()
        gs.connect(rTrack.outputJack, midiOut.input)

        val json = GraphSerializer.serialize(gs, gs.modules, writeAudioFiles = false)

        val gs2 = GraphState()
        GraphSerializer.deserialize(gs2, json)

        val drum2 = gs2.modules.filterIsInstance<Grid4x32Module>().single()
        assertEquals(2, drum2.activePatternIndex)
        assertEquals(1, drum2.editPatternIndex)
        assertEquals(1, drum2.displayedPatternIndex)
        assertFalse(drum2.isFollowingPlayPattern)
        assertFalse(drum2.quantizePatternSwitch)
        assertEquals("Bass", drum2.rowConfigs[0].label)
        assertEquals(GridOutputMode.MELODY, drum2.rowConfigs[0].outputMode)
        assertIs<VoiceOutputJack>(drum2.rowOutputs[0])
        assertFalse(drum2.rowOutputs[1] is VoiceOutputJack)
        assertTrue(drum2.getCell(0, 5, 2).enabled)
        assertEquals(43.0, drum2.getCell(0, 5, 2).pitch)
        assertEquals(220.0, drum2.getCell(1, 3, 2).rawValue)

        val bl2 = gs2.modules.filterIsInstance<BeatLineModule>().single()
        val rTrack2 = bl2.tracks.filterIsInstance<RhythmTrack>().single()
        assertEquals("FilterCC", rTrack2.name)
        assertEquals(GridDivision.BEAT_6, rTrack2.division)
        assertEquals(GridOutputMode.CONTROL, rTrack2.rowConfig.outputMode)
        assertEquals(74, rTrack2.rowConfig.ccNumber)
        assertIs<VoiceOutputJack>(rTrack2.outputJack)
        val sec2 = rTrack2.sections.single()
        val cell2 = (sec2.data as RhythmSectionData).cellsByTick[40]!!
        assertTrue(cell2.enabled)
        assertEquals(0.62, cell2.ccValue, 1e-6)

        // All 3 connections (VoiceOutputJack -> MidiOut, OutputJack -> BeatClock, RhythmTrack VoiceOutputJack -> MidiOut) survived
        assertEquals(3, gs2.connections.size)

        // Copy-paste round trip
        CopyPasteService.clear()
        CopyPasteService.copy(gs2, listOf(drum2))
        CopyPasteService.paste(gs2)
        assertEquals(2, gs2.modules.filterIsInstance<Grid4x32Module>().size)
        CopyPasteService.clear()
    }

    @Test
    fun testGridPatternEditPatternAndFollowPlayMode() {
        val grid = Grid4x8Module()
        assertTrue(grid.isFollowingPlayPattern)
        assertNull(grid.editPatternIndex)
        assertEquals(0, grid.displayedPatternIndex)

        // Follow-Play mode: switching active pattern updates displayedPatternIndex
        grid.selectPattern(1, immediate = true)
        assertEquals(1, grid.activePatternIndex)
        assertEquals(1, grid.displayedPatternIndex)

        // Lock editing to pattern C (index 2) while pattern B (index 1) plays and switches to A (index 0)
        grid.setEditPattern(2)
        assertFalse(grid.isFollowingPlayPattern)
        assertEquals(2, grid.displayedPatternIndex)

        val log = mutableListOf<Pair<String, Message>>()
        val spy = SpyModule(log)
        grid.rowOutputs[0].connect(spy.namedScalar("out0"))

        grid.setCell(0, 0, grid.getCell(0, 0, 1).copy(enabled = true, rawValue = 11.0), 1)
        grid.setCell(0, 0, grid.getCell(0, 0, 0).copy(enabled = true, rawValue = 22.0), 0)
        // Edit pattern C while B is playing
        grid.setCell(0, 0, grid.getCell(0, 0, 2).copy(enabled = true, rawValue = 33.0), grid.displayedPatternIndex)

        grid.indexIn.receive(Message.FloatValue(ScoreTime.Zero, 0.0))
        assertEquals(11.0, (log.last().second as Message.FloatValue).value)
        assertEquals(2, grid.displayedPatternIndex) // Still showing pattern C for editing

        // Queue Play switch to A on step 0; Edit stays locked to C
        grid.selectPattern(0)
        assertEquals(0, grid.queuedPatternIndex)
        grid.indexIn.receive(Message.FloatValue(ScoreTime.Zero, 0.0))
        assertEquals(0, grid.activePatternIndex)
        assertEquals(22.0, (log.last().second as Message.FloatValue).value)
        assertEquals(2, grid.displayedPatternIndex)

        // Return to Follow-Play mode ("Play" button)
        grid.setEditPattern(null)
        assertTrue(grid.isFollowingPlayPattern)
        assertEquals(0, grid.displayedPatternIndex)
    }

    @Test
    fun testRhythmTrackStepCountSnappingAcrossDivisions() {
        val beatLine = BeatLineModule()
        val track = beatLine.addTrack(TrackType.RHYTHM) as RhythmTrack
        val sec = track.addSection(0.0, 4.0)!!

        for (div in GridDivision.entries) {
            track.division = div
            for (steps in 1..(div.stepsPerBeat * 4)) {
                val dur = steps.toDouble() / div.stepsPerBeat.toDouble()
                track.resizeSection(sec, dur)
                assertEquals(steps, track.stepCountFor(sec), "Division ${div.label} dur=$dur")
            }
        }
    }
}
