package com.syntona.dataflow.modules

import androidx.compose.ui.geometry.Offset
import com.softsynth.ksyn.unitgen.BowedString
import com.syntona.dataflow.model.AutoDisableVoiceMode
import com.syntona.dataflow.model.autoDisableVoiceMode
import com.syntona.dataflow.registry.ModuleRegistry
import com.syntona.export.JSynSourceExporter
import com.syntona.export.KSynSourceExporter
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Tests the ksyn.models.bowedString module wrapping KSyn's [BowedString] unit generator. */
class BowedStringModuleTest {

    private fun createBowedString(): UnitGeneratorModule =
        assertIs(assertNotNull(ModuleRegistry.findCreator("ksyn.models.bowedString")).invoke())

    @Test
    fun bowedStringIsRegisteredInKsynModelsWithFactoriesAndDescription() {
        assertEquals("ksyn.models.bowedString", ModuleRegistry.getBundlePath("bowedString"))
        assertNotNull(ModuleRegistry.moduleDescriptions["bowedString"])
        assertNotNull(ModuleRegistry.ksynFactories["bowedString"])
        assertNotNull(ModuleRegistry.ksynClassFactories[BowedString::class])

        val module = createBowedString()
        assertIs<BowedString>(module.unit)
    }

    @Test
    fun bowedStringExposesExpectedJacks() {
        val module = createBowedString()
        assertEquals(
            listOf(
                "in",
                "frequency",
                "bowVelocity",
                "bowPressure",
                "bowPosition",
                "fingerDamping",
                "decay",
                "brightness",
            ),
            module.inputs.map { it.name },
        )
        assertEquals(listOf("out"), module.outputs.map { it.name })
    }

    @Test
    fun bowedStringGeneratesAudioAndWorksInPolyPatch() {
        fun driveAndMeasurePeak(bowed: BowedString): Float {
            // Units created by UnitGeneratorModule are attached to SynthKSyn.synth, which is
            // stopped in unit tests; write directly into the block buffers so generate() sees them.
            bowed.bowVelocity.getValues().fill(0.5f)
            bowed.bowPressure.getValues().fill(0.5f)
            var peak = 0.0f
            repeat(500) {
                bowed.generate()
                for (value in bowed.output.getValues()) peak = maxOf(peak, abs(value))
            }
            return peak
        }

        val unit = createBowedString().unit as BowedString
        val peak = driveAndMeasurePeak(unit)
        assertTrue(peak > 1e-4f, "Expected non-zero bowed string output, got peak=$peak")

        val polyPatch = PolyPatchModule()
        polyPatch.initializeVoices(2)
        val template = createBowedString()
        polyPatch.graphState.addModule(template, Offset.Zero)
        assertEquals(2, polyPatch.voices.size)
        for (voice in polyPatch.voices) {
            val voiceBowed = assertIs<UnitGeneratorModule>(voice.templateToVoiceMap[template]).unit as BowedString
            val voicePeak = driveAndMeasurePeak(voiceBowed)
            assertTrue(voicePeak > 1e-4f, "Expected non-zero voice bowed string output, got peak=$voicePeak")
        }
    }

    @Test
    fun sourceExportersHandleBowedString() {
        val polyPatch = PolyPatchModule("BowedStringTestPatch")
        val module = createBowedString()
        polyPatch.graphState.addModule(module, Offset.Zero)
        val output = polyPatch.graphState.modules.filterIsInstance<AudioOutputModule>().first()
        polyPatch.graphState.connect(module.outputs.first { it.name == "out" }, output.inputs.first { it.name == "in" })
        module.autoDisableVoiceMode = AutoDisableVoiceMode.YES

        val ksynOnly = JSynSourceExporter.findKSynOnlyUnits(polyPatch)
        assertTrue("BowedString" in ksynOnly, "Expected BowedString in ksynOnly units, got $ksynOnly")

        val ksynCode = KSynSourceExporter.export(polyPatch, "BowedStringTestPatch")
        assertTrue(ksynCode.contains("BowedString"), ksynCode)
        assertTrue(ksynCode.contains("bowedString.setupAutoDisable(this)"), ksynCode)
    }
}
