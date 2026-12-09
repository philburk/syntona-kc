package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.syntona.core.audio.writeWavFile
import com.syntona.dataflow.editor.GraphSerializer
import com.syntona.dataflow.editor.GraphState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SampleAndRecorderWavJvmTest {

    @Test
    fun testRelativeWavPathSerializationAndDeserialization() {
        val testDir = File("build/test_relative_patch_dir")
        val samplesDir = File(testDir, "samples")
        samplesDir.mkdirs()

        val wavFile = File(samplesDir, "snare.wav")
        val samples = FloatArray(4410) { 0.7f }
        writeWavFile(wavFile.absolutePath, samples, 44100, numChannels = 1)

        val sntnFile = File(testDir, "drumkit.sntn")

        val graph = GraphState()
        val sampleModule = FloatSampleModule()
        sampleModule.loadWavFile(wavFile.absolutePath)
        assertEquals("snare.wav", sampleModule.fileName)
        graph.addModule(sampleModule, Offset.Zero)

        val playerModule = SamplePlayerModule()
        playerModule.loadWavFile(wavFile.absolutePath)
        assertEquals("snare.wav", playerModule.fileName)
        graph.addModule(playerModule, Offset.Zero)

        // Serialize relative to sntnFile
        val json = GraphSerializer.serialize(graph, graph.modules, basePath = sntnFile.absolutePath)
        assertTrue(json.contains("\"filePath\": \"samples/snare.wav\"") || json.contains("\"filePath\":\"samples/snare.wav\""), "filePath should be relative in JSON: $json")

        // Simulate moving the entire folder to movedDir
        val movedDir = File("build/moved_relative_patch_dir")
        if (movedDir.exists()) movedDir.deleteRecursively()
        testDir.copyRecursively(movedDir)

        val movedSntnFile = File(movedDir, "drumkit.sntn")

        val loadedGraph = GraphState()
        val deserialized = GraphSerializer.deserialize(loadedGraph, json, basePath = movedSntnFile.absolutePath)
        assertEquals(2, deserialized.size)

        val loadedSample = deserialized[0] as FloatSampleModule
        val loadedPlayer = deserialized[1] as SamplePlayerModule

        assertEquals(4410, loadedSample.sample.numFrames, "Sample should load audio from moved directory")
        assertEquals(4410, loadedPlayer.sample.numFrames, "Player should load audio from moved directory")

        sampleModule.teardown()
        playerModule.teardown()
        loadedSample.teardown()
        loadedPlayer.teardown()
        testDir.deleteRecursively()
        movedDir.deleteRecursively()
    }

    @Test
    fun testWavOutsidePatchDirectoryRemainsAbsolute() {
        val outsideDir = File("build/test_outside_dir")
        outsideDir.mkdirs()
        val outsideWav = File(outsideDir, "global_kick.wav")
        val samples = FloatArray(4410) { 0.3f }
        writeWavFile(outsideWav.absolutePath, samples, 44100, numChannels = 1)

        val patchDir = File("build/test_patch_inside_dir")
        patchDir.mkdirs()
        val sntnFile = File(patchDir, "main.sntn")

        val graph = GraphState()
        val sampleModule = FloatSampleModule()
        sampleModule.loadWavFile(outsideWav.absolutePath)
        graph.addModule(sampleModule, Offset.Zero)

        val json = GraphSerializer.serialize(graph, graph.modules, basePath = sntnFile.absolutePath)
        val expectedPath = outsideWav.absolutePath.replace('\\', '/')
        assertTrue(json.contains(expectedPath), "Outside WAV should remain absolute: $json")
        assertFalse(json.contains(".."), "Should not use ../ to relativize outside files")

        sampleModule.teardown()
        outsideDir.deleteRecursively()
        patchDir.deleteRecursively()
    }
}
