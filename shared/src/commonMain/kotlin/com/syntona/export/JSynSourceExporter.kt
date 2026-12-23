package com.syntona.export

import com.softsynth.ksyn.unitgen.EnvelopeAttackDecay
import com.softsynth.ksyn.unitgen.EnvelopeDAHDSR
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.AudioOutputJack
import com.syntona.dataflow.model.supportsAutoDisableVoice
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.model.OutputJack
import com.syntona.dataflow.modules.AudioInputModule
import com.syntona.dataflow.modules.AudioOutputModule
import com.syntona.dataflow.modules.AudioOutput2Module
import com.syntona.dataflow.modules.EnvSegModule
import com.syntona.dataflow.modules.FaderModule
import com.syntona.dataflow.modules.InputModule
import com.syntona.dataflow.modules.KnobModule
import com.syntona.dataflow.modules.MonoPatchModule
import com.syntona.dataflow.modules.PatchModule
import com.syntona.dataflow.modules.PitchToFrequencyModule
import com.syntona.dataflow.modules.UnitGeneratorModule
import com.syntona.dataflow.modules.VoicePatchModule
import com.syntona.dataflow.modules.XyPadModule

/**
 * Generates compile-ready Java source code for JSyn from a Syntona PatchModule or VoicePatchModule.
 */
object JSynSourceExporter {

    private data class UnitInfo(
        val varName: String,
        val className: String,
        val constructorArgs: String = "",
        val module: Module
    )

    /** KSyn unit generators that have no equivalent in JSyn. Add new KSyn-only units here. */
    private val KSYN_ONLY_UNITS = setOf(
        "SchmittTrigger", "ScopeProbe", "SampleScrubber", "SineGrains", "SampleGrains", "DelayGrains", "BowedString"
    )

    /**
     * Returns the class names of unit generators in [patch] that are only in KSyn,
     * so the exported JSyn code will not compile.
     */
    fun findKSynOnlyUnits(patch: PatchModule): List<String> {
        val units = patch.graphState.modules.filterIsInstance<UnitGeneratorModule>()
            .mapNotNull { it.unit::class.simpleName }
            .filter { it in KSYN_ONLY_UNITS }
            .toMutableList()
        if (patch !is VoicePatchModule) {
            val hasPitchToFrequency = patch.graphState.modules.any {
                it is PitchToFrequencyModule ||
                    (it is UnitGeneratorModule && it.unit is com.softsynth.ksyn.unitgen.PitchToFrequency)
            }
            if (hasPitchToFrequency) {
                units.add("PitchToFrequency")
            }
        }
        return units.distinct()
    }

    fun export(patch: PatchModule, rawClassName: String, packageName: String = "com.jsyn.instruments"): String {
        val className = SourceExporter.sanitizeClassName(rawClassName)
        val isPoly = patch is VoicePatchModule // a polyPatch or monoPatch is exported as a voice

        val unitMap = mutableMapOf<UnitGeneratorModule, UnitInfo>()
        val usedVarNames = if (isPoly) mutableSetOf("frequency", "amplitude") else mutableSetOf()
        val isSink = SourceExporter.findSinkInput(patch) != null
        if (isSink) usedVarNames.add(SourceExporter.SINK_INPUT_VAR)

        // Check if PitchToFrequency is present (either as PitchToFrequencyModule or UnitGeneratorModule)
        val p2fModules = patch.graphState.modules.filter {
            it is PitchToFrequencyModule || (it is UnitGeneratorModule && it.unit is com.softsynth.ksyn.unitgen.PitchToFrequency)
        }

        for (module in patch.graphState.modules) {
            if (module is UnitGeneratorModule) {
                // JSyn instruments use frequency directly (poly voices) and JSyn has no PitchToFrequency unit.
                if (module.unit is com.softsynth.ksyn.unitgen.PitchToFrequency) {
                    continue
                }
                val baseVar = SourceExporter.sanitizeIdentifier(module.name)
                val uniqueVar = SourceExporter.makeUniqueVar(baseVar, usedVarNames)
                usedVarNames.add(uniqueVar)

                val (unitClassName, constructorArgs) = resolveJSynClassAndArgs(module)
                unitMap[module] = UnitInfo(uniqueVar, unitClassName, constructorArgs, module)
            }
        }

        // EnvSegModules
        val envSegModules = patch.graphState.modules.filterIsInstance<EnvSegModule>()
        val envSegMap = mutableMapOf<EnvSegModule, SourceExporter.EnvSegInfo>()
        val envSegUnitInfos = mutableMapOf<EnvSegModule, UnitInfo>()
        for (module in envSegModules) {
            val baseVar = SourceExporter.sanitizeIdentifier(module.name)
            val readerVar = SourceExporter.makeUniqueVar(baseVar, usedVarNames)
            usedVarNames.add(readerVar)

            val baseEnvVar = "${readerVar}Envelope"
            val envVar = SourceExporter.makeUniqueVar(baseEnvVar, usedVarNames)
            usedVarNames.add(envVar)

            val envInfo = SourceExporter.EnvSegInfo(readerVar, envVar, module)
            envSegMap[module] = envInfo
            envSegUnitInfos[module] = UnitInfo(readerVar, "VariableRateMonoReader", "", module)
        }

        val voiceInputs = if (isPoly) {
            patch.graphState.modules.filterIsInstance<InputModule>().associateBy { it.name.lowercase() }
        } else {
            emptyMap()
        }

        val audioOutputs = patch.graphState.modules.filterIsInstance<AudioOutputModule>()
        val audioOutputs2 = patch.graphState.modules.filterIsInstance<AudioOutput2Module>()
        val isStereoPatch = audioOutputs2.isNotEmpty()

        val customInputs = SourceExporter.resolveCustomAudioInputs(
            patch = patch,
            isPoly = isPoly,
            usedVarNames = usedVarNames,
            resolveTarget = { mod, jack -> resolveInputEndpoint(mod, jack, unitMap, envSegMap) }
        )

        val audioOutputVarMap = if (!isPoly) {
            audioOutputs.associateWith { outputMod ->
                SourceExporter.makeUniqueVar(SourceExporter.sanitizeIdentifier(outputMod.name), usedVarNames)
                    .also { usedVarNames.add(it) }
            }
        } else {
            emptyMap()
        }
        val stereoOutputVar = if (!isPoly && isStereoPatch) {
            SourceExporter.makeUniqueVar("output", usedVarNames).also { usedVarNames.add(it) }
        } else {
            null
        }
        val twoInDualOutVar = if (isStereoPatch) {
            SourceExporter.makeUniqueVar("twoInDualOut", usedVarNames).also { usedVarNames.add(it) }
        } else {
            null
        }

        val outputSources = SourceExporter.resolveOutputSources(patch, audioOutputs, usedVarNames) { mod, jack ->
            resolveOutputEndpoint(mod, jack, unitMap, envSegMap)
        }
        val outputMixes = outputSources.values.filter { it.mixVarName != null }

        /** The port an output module's signal comes from: its mix, its single source, or null. */
        fun outputAccessor(outputModule: AudioOutputModule?): String? {
            val sources = outputSources[outputModule] ?: return null
            return sources.mixVarName?.let { "$it.output" } ?: sources.sources.firstOrNull()?.let { jsynAccessor(it) }
        }

        // A JSyn voice takes frequency directly, so its frequency port drives whatever the
        // PitchToFrequency modules drove in the patch. Frequency and amplitude may each fan out
        // to several units through a PassThrough.
        val allConnections = patch.graphState.connections
        val ampInputMod = voiceInputs["amplitude"]
        val frequencyFanOut = if (isPoly) {
            val fromP2f = allConnections.filter { it.output.module in p2fModules }
            val pitchInputMod = voiceInputs["pitch"]
            val freqConns = fromP2f.ifEmpty { allConnections.filter { it.output.module === pitchInputMod } }
            SourceExporter.resolveVoicePortFanOut(freqConns, "frequency", usedVarNames) { mod, jack ->
                resolveInputEndpoint(mod, jack, unitMap, envSegMap)
            }
        } else null
        val amplitudeFanOut = if (isPoly) {
            val ampConns = allConnections.filter { it.output.module === ampInputMod }
            val ampRange = ampInputMod?.takeIf { it.hasValue }?.let { Triple(it.defaultMin, it.defaultValue, it.defaultMax) }
            SourceExporter.resolveVoicePortFanOut(ampConns, "amplitude", usedVarNames, ampRange) { mod, jack ->
                resolveInputEndpoint(mod, jack, unitMap, envSegMap)
            }
        } else null
        // Paired with the port variable each one feeds.
        val voiceFanOuts = listOfNotNull(
            frequencyFanOut?.let { "frequency" to it },
            amplitudeFanOut?.let { "amplitude" to it }
        )

        val sb = StringBuilder()

        // Package and imports
        sb.appendLine("package $packageName;")
        sb.appendLine()
        if (envSegMap.isNotEmpty()) {
            sb.appendLine("import com.jsyn.data.SegmentedEnvelope;")
        }
        sb.appendLine("import com.jsyn.ports.UnitInputPort;")
        sb.appendLine("import com.jsyn.ports.UnitOutputPort;")
        sb.appendLine("import com.jsyn.unitgen.*;")
        if (isPoly) {
            sb.appendLine("import com.jsyn.util.VoiceDescription;")
            sb.appendLine("import com.softsynth.shared.time.TimeStamp;")
        }
        sb.appendLine()

        sb.appendLine("/**")
        sb.appendLine(" * Exported from Syntona patch: ${SourceExporter.escapeDocComment(patch.name)}")
        sb.appendLine(" *")
        val commentLines = SourceExporter.formatPatchComments(patch)
        if (commentLines.isNotEmpty()) {
            commentLines.forEach { sb.appendLine(it) }
            sb.appendLine(" *")
        }
        sb.appendLine(" * This code was exported from Syntona. Rather then editing this file, you may want to")
        sb.appendLine(" * modify the Syntona patch and then re-export this source code.")
        if (patch is MonoPatchModule) {
            sb.appendLine(" *")
            sb.appendLine(" * This was a monoPatch, which returns to a held note when a newer note is released.")
            sb.appendLine(" * JSyn cannot do that. If you play one of these using a VoiceAllocator then")
            sb.appendLine(" * releasing the newer note will stop the sound.")
        }
        sb.appendLine(" */")

        val inheritance = when {
            isSink -> "extends Circuit implements UnitVoice, UnitSink"
            isPoly -> "extends Circuit implements UnitVoice"
            else -> "extends Circuit"
        }
        sb.appendLine("public class $className $inheritance {")

        // Static envelope data definitions
        for (info in envSegMap.values) {
            val env = info.module.envelope
            sb.appendLine("    private static final SegmentedEnvelope ${info.envelopeVarName};")
            sb.appendLine()
            sb.appendLine("    static {")
            sb.appendLine("        double[] ${info.envelopeVarName}Data = {")
            sb.appendLine(SourceExporter.formatEnvelopeData(env, indent = "            "))
            sb.appendLine("        };")
            sb.appendLine("        ${info.envelopeVarName} = new SegmentedEnvelope(${info.envelopeVarName}Data);")
            sb.appendLine("        ${info.envelopeVarName}.setSustainBegin(${env.sustainBegin});")
            sb.appendLine("        ${info.envelopeVarName}.setSustainEnd(${env.sustainEnd});")
            sb.appendLine("        ${info.envelopeVarName}.setReleaseBegin(${env.releaseBegin});")
            sb.appendLine("        ${info.envelopeVarName}.setReleaseEnd(${env.releaseEnd});")
            sb.appendLine("    }")
            sb.appendLine()
        }

        // Fields
        for ((_, info) in unitMap) {
            sb.appendLine("    private ${info.className} ${info.varName};")
        }
        for ((_, info) in envSegMap) {
            sb.appendLine("    private VariableRateMonoReader ${info.readerVarName};")
        }
        for (info in customInputs) {
            if (info.passThroughVarName != null) {
                sb.appendLine("    private PassThrough ${info.passThroughVarName};")
            }
        }
        for ((_, fanOut) in voiceFanOuts) {
            if (fanOut.passThroughVarName != null) {
                sb.appendLine("    private PassThrough ${fanOut.passThroughVarName};")
            }
        }
        for (mix in outputMixes) {
            sb.appendLine("    private PassThrough ${mix.mixVarName};")
        }
        if (twoInDualOutVar != null) {
            sb.appendLine("    private TwoInDualOut $twoInDualOutVar;")
        }
        sb.appendLine()

        // Ports
        if (isPoly) {
            sb.appendLine("    public UnitInputPort frequency;")
            sb.appendLine("    public UnitInputPort amplitude;")
        }
        for (info in customInputs) {
            sb.appendLine("    public UnitInputPort ${info.varName};")
        }
        if (!isPoly) {
            for (outputMod in audioOutputs) {
                val propName = audioOutputVarMap.getValue(outputMod)
                sb.appendLine("    public UnitOutputPort $propName;")
            }
            if (stereoOutputVar != null) {
                sb.appendLine("    public UnitOutputPort $stereoOutputVar;")
            }
        }
        sb.appendLine()

        // Constructor
        sb.appendLine("    public $className() {")

        // Instantiate and add subunits
        for ((_, info) in unitMap) {
            val args = if (info.constructorArgs.isNotEmpty()) info.constructorArgs else ""
            sb.appendLine("        add(${info.varName} = new ${info.className}($args));")
        }
        for ((_, info) in envSegMap) {
            sb.appendLine("        add(${info.readerVarName} = new VariableRateMonoReader());")
        }
        for (info in customInputs) {
            if (info.passThroughVarName != null) {
                sb.appendLine("        add(${info.passThroughVarName} = new PassThrough());")
            }
        }
        for ((_, fanOut) in voiceFanOuts) {
            if (fanOut.passThroughVarName != null) {
                sb.appendLine("        add(${fanOut.passThroughVarName} = new PassThrough());")
            }
        }
        for (mix in outputMixes) {
            sb.appendLine("        add(${mix.mixVarName} = new PassThrough());")
        }
        if (twoInDualOutVar != null) {
            sb.appendLine("        add($twoInDualOutVar = new TwoInDualOut());")
        }
        sb.appendLine()

        val envelopes = unitMap.values.filter {
            it.className == "EnvelopeDAHDSR" || it.className == "EnvelopeAttackDecay"
        }
        val exportedModules = buildMap<Module, UnitInfo> { putAll(unitMap); putAll(envSegUnitInfos) }
        val mainAmpEnv = SourceExporter.findMainAmpEnvelope(
            patch, exportedModules.filterKeys { SourceExporter.isEnvelopeModule(it) }, { it.varName }
        )

        val connections = allConnections
        val firstOsc = unitMap.values.firstOrNull { it.className.contains("Oscillator") }
        // Source for the frequency port: a PassThrough, the single unit port it drives,
        // or else the first oscillator's frequency.
        val frequencyTarget = frequencyFanOut?.let { fanOut ->
            fanOut.passThroughVarName?.let { "$it.input" }
                ?: fanOut.targets.firstOrNull()?.let { jsynAccessor(it) }
                ?: firstOsc?.let { "${it.varName}.frequency" }
        }

        // Wiring connections
        sb.appendLine("        // Wire connections")
        if (!isPoly && p2fModules.isNotEmpty()) {
            sb.appendLine("        // Note: PitchToFrequency is not available in JSyn and was omitted.")
        }
        for (conn in connections) {
            val outMod = conn.output.module
            val inMod = conn.input.module

            // Skip ignored modules
            if (outMod is KnobModule || outMod is FaderModule || outMod is XyPadModule || inMod is KnobModule || inMod is FaderModule || inMod is XyPadModule) {
                continue
            }

            // Skip connections to/from PitchToFrequency (bypassed in poly, omitted in non-poly)
            if (outMod in p2fModules || inMod in p2fModules) {
                continue
            }

            val source = resolveOutputEndpoint(outMod, conn.output, unitMap, envSegMap)
            val dest = resolveInputEndpoint(inMod, conn.input, unitMap, envSegMap)

            if (source != null && dest != null) {
                if (source.partIndex == 0 && dest.partIndex == 0) {
                    sb.appendLine("        ${source.varName}.${source.portName}.connect(${dest.varName}.${dest.portName});")
                } else {
                    sb.appendLine("        ${source.varName}.${source.portName}.connect(${source.partIndex}, ${dest.varName}.${dest.portName}, ${dest.partIndex});")
                }
            }
        }
        // Several sources into one output are summed, as they are in Syntona.
        for (mix in outputMixes) {
            for (source in mix.sources) {
                if (source.partIndex == 0) {
                    sb.appendLine("        ${source.varName}.${source.portName}.connect(${mix.mixVarName}.input);")
                } else {
                    sb.appendLine("        ${source.varName}.${source.portName}.connect(${source.partIndex}, ${mix.mixVarName}.input, 0);")
                }
            }
        }
        val passThroughWiring = customInputs.map { it.passThroughVarName to it.targets } +
            voiceFanOuts.map { (_, fanOut) -> fanOut.passThroughVarName to fanOut.targets }
        for ((passThroughVarName, targets) in passThroughWiring) {
            if (passThroughVarName != null) {
                for (target in targets) {
                    if (target.partIndex == 0) {
                        sb.appendLine("        $passThroughVarName.output.connect(${target.varName}.${target.portName});")
                    } else {
                        sb.appendLine("        $passThroughVarName.output.connect(0, ${target.varName}.${target.portName}, ${target.partIndex});")
                    }
                }
            }
        }
        if (twoInDualOutVar != null) {
            val output2Mod = audioOutputs2.first()
            val in0Conns = connections.filter { it.input.module === output2Mod && it.input.name == "in0" }
            for (conn in in0Conns) {
                val source = resolveOutputEndpoint(conn.output.module, conn.output, unitMap, envSegMap)
                if (source != null) {
                    if (source.partIndex == 0) {
                        sb.appendLine("        ${source.varName}.${source.portName}.connect($twoInDualOutVar.inputA);")
                    } else {
                        sb.appendLine("        ${source.varName}.${source.portName}.connect(${source.partIndex}, $twoInDualOutVar.inputA, 0);")
                    }
                }
            }
            val in1Conns = connections.filter { it.input.module === output2Mod && it.input.name == "in1" }
            for (conn in in1Conns) {
                val source = resolveOutputEndpoint(conn.output.module, conn.output, unitMap, envSegMap)
                if (source != null) {
                    if (source.partIndex == 0) {
                        sb.appendLine("        ${source.varName}.${source.portName}.connect($twoInDualOutVar.inputB);")
                    } else {
                        sb.appendLine("        ${source.varName}.${source.portName}.connect(${source.partIndex}, $twoInDualOutVar.inputB, 0);")
                    }
                }
            }
        }
        sb.appendLine()

        // Expose ports
        if (isPoly) {
            val amplTarget = amplitudeFanOut?.passThroughVarName?.let { "$it.input" }
                ?: amplitudeFanOut?.targets?.firstOrNull()?.let { jsynAccessor(it) }
                ?: firstOsc?.let { "${it.varName}.amplitude" }
                ?: mainAmpEnv?.let { "${it.varName}.amplitude" }

            if (amplTarget != null) {
                sb.appendLine("        addPort(amplitude = $amplTarget, \"Amplitude\");")
            } else {
                sb.appendLine("        addPort(amplitude = new UnitInputPort(\"Amplitude\"));")
            }

            if (frequencyTarget != null) {
                sb.appendLine("        addPort(frequency = $frequencyTarget, \"Frequency\");")
            } else {
                sb.appendLine("        addPort(frequency = new UnitInputPort(\"Frequency\"));")
            }
            sb.appendLine()

            for (info in customInputs) {
                val portLabel = SourceExporter.escapeStringLiteral(info.portName, isKotlin = false)
                if (info.passThroughVarName != null) {
                    sb.appendLine("        addPort(${info.varName} = ${info.passThroughVarName}.input, \"$portLabel\");")
                } else if (info.targets.size == 1) {
                    val target = info.targets[0]
                    val accessor = if (target.partIndex == 0) "${target.varName}.${target.portName}" else "${target.varName}.${target.portName}.getPart(${target.partIndex})"
                    sb.appendLine("        addPort(${info.varName} = $accessor, \"$portLabel\");")
                } else {
                    sb.appendLine("        addPort(${info.varName} = new UnitInputPort(\"$portLabel\"), \"$portLabel\");")
                }
            }
            if (customInputs.isNotEmpty()) {
                sb.appendLine()
            }
        } else {
            for (info in customInputs) {
                val portLabel = SourceExporter.escapeStringLiteral(info.portName, isKotlin = false)
                if (info.passThroughVarName != null) {
                    sb.appendLine("        addPort(${info.varName} = ${info.passThroughVarName}.input, \"$portLabel\");")
                } else if (info.targets.size == 1) {
                    val target = info.targets[0]
                    val accessor = if (target.partIndex == 0) "${target.varName}.${target.portName}" else "${target.varName}.${target.portName}.getPart(${target.partIndex})"
                    sb.appendLine("        addPort(${info.varName} = $accessor, \"$portLabel\");")
                } else {
                    sb.appendLine("        addPort(${info.varName} = new UnitInputPort(\"$portLabel\"), \"$portLabel\");")
                }
            }
            for (outputMod in audioOutputs) {
                val propName = audioOutputVarMap.getValue(outputMod)
                val outLabel = SourceExporter.escapeStringLiteral(outputMod.name, isKotlin = false)
                val accessor = outputAccessor(outputMod)
                if (accessor != null) {
                    sb.appendLine("        $propName = $accessor;")
                } else {
                    sb.appendLine("        $propName = new UnitOutputPort(\"$outLabel\");")
                }
                sb.appendLine("        addPort($propName, \"$outLabel\");")
            }
            if (stereoOutputVar != null && twoInDualOutVar != null) {
                sb.appendLine("        $stereoOutputVar = $twoInDualOutVar.output;")
                sb.appendLine("        addPort($stereoOutputVar, \"$stereoOutputVar\");")
            }
            sb.appendLine()
        }

        // Export envelopes. A voice only exposes the ports defined by its input modules.
        if (!isPoly) {
            val usedPrefixes = mutableSetOf<String>()
            for (env in envelopes) {
                val basePrefix = if (env.varName.contains("amp", ignoreCase = true)) "Amp" else "Env"
                val prefix = SourceExporter.makeUniqueVar(basePrefix, usedPrefixes).also { usedPrefixes.add(it) }
                sb.appendLine("        ${env.varName}.export(this, \"$prefix\");")
            }
            sb.appendLine()
        }

        // Delay lines and grain farms output silence until allocated. A delay's allocate() also
        // resets its delay port's maximum, so this has to come before the port limits below.
        val allocations = unitMap.mapNotNull { (module, info) -> SourceExporter.allocationFor(module)?.let { info to it } }
        if (allocations.isNotEmpty()) {
            sb.appendLine("        // Allocate memory")
            for ((info, amount) in allocations) {
                sb.appendLine("        ${info.varName}.allocate($amount);")
            }
            sb.appendLine()
        }

        // Port setup
        sb.appendLine("        // Port limits and default values")
        for ((module, info) in unitMap) {
            for (jack in module.inputs) {
                if (jack is AudioInputJack) {
                    val portName = SourceExporter.resolveJackPortName(jack).first
                    val partIndex = jack.partIndex

                    val minStr = SourceExporter.formatDouble(jack.min)
                    val valStr = SourceExporter.formatDouble(jack.getValue())
                    val maxStr = SourceExporter.formatDouble(jack.max)

                    if (partIndex == 0) {
                        sb.appendLine("        ${info.varName}.$portName.setup($minStr, $valStr, $maxStr);")
                        if (jack.isValueAdded) {
                            sb.appendLine("        ${info.varName}.$portName.setValueAdded(true);")
                        }
                    } else {
                        sb.appendLine("        ${info.varName}.$portName.set($partIndex, $valStr);")
                    }
                }
            }
        }
        for ((module, info) in envSegMap) {
            val minRate = SourceExporter.formatDouble(module.speed.min)
            val valRate = SourceExporter.formatDouble(module.speed.getValue())
            val maxRate = SourceExporter.formatDouble(module.speed.max)
            sb.appendLine("        ${info.readerVarName}.rate.setup($minRate, $valRate, $maxRate);")

            val minAmp = SourceExporter.formatDouble(module.amplitude.min)
            val valAmp = SourceExporter.formatDouble(module.amplitude.getValue())
            val maxAmp = SourceExporter.formatDouble(module.amplitude.max)
            sb.appendLine("        ${info.readerVarName}.amplitude.setup($minAmp, $valAmp, $maxAmp);")
        }
        // Settings chosen from a menu rather than a jack, so the port loop above misses them.
        for ((module, info) in unitMap) {
            if (module is com.syntona.dataflow.modules.ChebyshevOscModule) {
                sb.appendLine("        ${info.varName}.setOrder(${module.order});")
            }
        }
        // Custom input ports use the range of their input module.
        for (info in customInputs) {
            val (min, value, max) = info.defaultRange ?: continue
            sb.appendLine("        ${info.varName}.setup(${SourceExporter.formatDouble(min)}, ${SourceExporter.formatDouble(value)}, ${SourceExporter.formatDouble(max)});")
        }
        // A PassThrough input has no range of its own, so give it one.
        for ((portVar, fanOut) in voiceFanOuts) {
            val (min, value, max) = fanOut.range ?: continue
            sb.appendLine("        $portVar.setup(${SourceExporter.formatDouble(min)}, ${SourceExporter.formatDouble(value)}, ${SourceExporter.formatDouble(max)});")
        }
        sb.appendLine()

        // Auto disable
        // Chosen the same way a polyPatch chooses at run time, and as the KSyn export does.
        // JSyn implements SupportsAutoDisable on the same units as KSyn: envelopes, data readers
        // and comb filters, including the string resonators.
        val autoDisableEnv = SourceExporter.findMainAmpEnvelope(
            patch, exportedModules.filterKeys { it.supportsAutoDisableVoice }, { it.varName }
        )

        if (autoDisableEnv != null) {
            sb.appendLine("        // Turn off circuit when envelope completes to save CPU")
            sb.appendLine("        ${autoDisableEnv.varName}.setupAutoDisable(this);")
            sb.appendLine()
        }

        if (isPoly) {
            sb.appendLine("        usePreset(0);")
        }
        sb.appendLine("    }")
        sb.appendLine()

        // UnitVoice methods
        if (isPoly) {
            val offInputMod = voiceInputs["off"]
            val offUnitTargets = if (offInputMod != null) {
                connections.filter { it.output.module === offInputMod }
                    .mapNotNull { resolveInputEndpoint(it.input.module, it.input, unitMap, envSegMap) }
                    .filter { it.portName != "rate" && it.portName != "amplitude" }
                    .distinctBy { "${it.varName}.${it.portName}[${it.partIndex}]" }
            } else emptyList()

            val offEnvSegTargets = if (offInputMod != null) {
                connections.filter { it.output.module === offInputMod && it.input.module is EnvSegModule }
                    .mapNotNull { envSegMap[it.input.module] }
                    .distinctBy { it.readerVarName }
            } else emptyList()

            sb.appendLine("    @Override")
            sb.appendLine("    public void noteOff(TimeStamp timeStamp) {")
            var hasOff = false
            for (target in offUnitTargets) {
                val envInfo = envSegMap.values.firstOrNull { it.readerVarName == target.varName }
                if (envInfo != null) {
                    sb.appendLine("        ${envInfo.readerVarName}.dataQueue.queueOff(${envInfo.envelopeVarName}, false, timeStamp);")
                    hasOff = true
                } else {
                    val accessor = if (target.partIndex == 0) "${target.varName}.${target.portName}" else "${target.varName}.${target.portName}.getPart(${target.partIndex})"
                    sb.appendLine("        $accessor.${target.gateMethod("off")}(timeStamp);")
                    hasOff = true
                }
            }
            for (target in offEnvSegTargets) {
                if (offUnitTargets.none { it.varName == target.readerVarName }) {
                    sb.appendLine("        ${target.readerVarName}.dataQueue.queueOff(${target.envelopeVarName}, false, timeStamp);")
                    hasOff = true
                }
            }
            if (!hasOff) {
                if (mainAmpEnv != null) {
                    val envInfo = envSegMap.values.firstOrNull { it.readerVarName == mainAmpEnv.varName }
                    if (envInfo != null) {
                        sb.appendLine("        ${envInfo.readerVarName}.dataQueue.queueOff(${envInfo.envelopeVarName}, false, timeStamp);")
                    } else {
                        sb.appendLine("        ${mainAmpEnv.varName}.input.off(timeStamp);")
                    }
                } else if (envSegMap.isNotEmpty()) {
                    for (target in envSegMap.values) {
                        sb.appendLine("        ${target.readerVarName}.dataQueue.queueOff(${target.envelopeVarName}, false, timeStamp);")
                    }
                }
            }
            sb.appendLine("    }")
            sb.appendLine()

            val onInputMod = voiceInputs["on"]
            val onUnitTargets = if (onInputMod != null) {
                connections.filter { it.output.module === onInputMod }
                    .mapNotNull { resolveInputEndpoint(it.input.module, it.input, unitMap, envSegMap) }
                    .filter { it.portName != "rate" && it.portName != "amplitude" }
                    .distinctBy { "${it.varName}.${it.portName}[${it.partIndex}]" }
            } else emptyList()

            val onEnvSegTargets = if (onInputMod != null) {
                connections.filter { it.output.module === onInputMod && it.input.module is EnvSegModule }
                    .mapNotNull { envSegMap[it.input.module] }
                    .distinctBy { it.readerVarName }
            } else emptyList()

            sb.appendLine("    @Override")
            sb.appendLine("    public void noteOn(double freq, double ampl, TimeStamp timeStamp) {")
            sb.appendLine("        frequency.set(freq, timeStamp);")
            sb.appendLine("        amplitude.set(ampl, timeStamp);")

            var hasOn = false
            for (target in onUnitTargets) {
                val envInfo = envSegMap.values.firstOrNull { it.readerVarName == target.varName }
                if (envInfo != null) {
                    sb.appendLine("        ${envInfo.readerVarName}.dataQueue.queueOn(${envInfo.envelopeVarName}, timeStamp);")
                    hasOn = true
                } else {
                    val accessor = if (target.partIndex == 0) "${target.varName}.${target.portName}" else "${target.varName}.${target.portName}.getPart(${target.partIndex})"
                    sb.appendLine("        $accessor.${target.gateMethod("on")}(timeStamp);")
                    hasOn = true
                }
            }
            for (target in onEnvSegTargets) {
                if (onUnitTargets.none { it.varName == target.readerVarName }) {
                    sb.appendLine("        ${target.readerVarName}.dataQueue.queueOn(${target.envelopeVarName}, timeStamp);")
                    hasOn = true
                }
            }
            if (!hasOn) {
                if (mainAmpEnv != null) {
                    val envInfo = envSegMap.values.firstOrNull { it.readerVarName == mainAmpEnv.varName }
                    if (envInfo != null) {
                        sb.appendLine("        ${envInfo.readerVarName}.dataQueue.queueOn(${envInfo.envelopeVarName}, timeStamp);")
                    } else {
                        sb.appendLine("        ${mainAmpEnv.varName}.input.on(timeStamp);")
                    }
                } else if (envSegMap.isNotEmpty()) {
                    for (target in envSegMap.values) {
                        sb.appendLine("        ${target.readerVarName}.dataQueue.queueOn(${target.envelopeVarName}, timeStamp);")
                    }
                }
            }
            sb.appendLine("    }")
            sb.appendLine()

            sb.appendLine("    @Override")
            sb.appendLine("    public UnitOutputPort getOutput() {")
            if (twoInDualOutVar != null) {
                sb.appendLine("        return $twoInDualOutVar.output;")
            } else {
                val outAccessor = outputAccessor(audioOutputs.firstOrNull())
                if (outAccessor != null) {
                    sb.appendLine("        return $outAccessor;")
                } else if (mainAmpEnv != null) {
                    sb.appendLine("        return ${mainAmpEnv.varName}.output;")
                } else {
                    if (firstOsc != null) {
                        sb.appendLine("        return ${firstOsc.varName}.output;")
                    } else {
                        sb.appendLine("        return new UnitOutputPort(\"output\");")
                    }
                }
            }
            sb.appendLine("    }")
            sb.appendLine()

            if (isSink) {
                sb.appendLine("    @Override")
                sb.appendLine("    public UnitInputPort getInput() {")
                sb.appendLine("        return ${SourceExporter.SINK_INPUT_VAR};")
                sb.appendLine("    }")
                sb.appendLine()
            }

            sb.appendLine("    @Override")
            sb.appendLine("    public void usePreset(int presetIndex) {")
            sb.appendLine("    }")
            sb.appendLine()

            // Preset names and VoiceDescription
            sb.appendLine("    public static final String[] presetNames = {")
            sb.appendLine("        \"Default\"")
            sb.appendLine("    };")
            sb.appendLine()
            sb.appendLine("    public static class MyVoiceDescription extends VoiceDescription {")
            sb.appendLine("        String[] tags = { \"electronic\", \"syntona\" };")
            sb.appendLine()
            sb.appendLine("        public MyVoiceDescription() {")
            sb.appendLine("            super(\"$className\", presetNames);")
            sb.appendLine("        }")
            sb.appendLine()
            sb.appendLine("        @Override")
            sb.appendLine("        public UnitVoice createUnitVoice() {")
            sb.appendLine("            return new $className();")
            sb.appendLine("        }")
            sb.appendLine()
            sb.appendLine("        @Override")
            sb.appendLine("        public String[] getTags(int presetIndex) {")
            sb.appendLine("            return tags;")
            sb.appendLine("        }")
            sb.appendLine()
            sb.appendLine("        @Override")
            sb.appendLine("        public String getVoiceClassName() {")
            sb.appendLine("            return $className.class.getName();")
            sb.appendLine("        }")
            sb.appendLine("    }")
            sb.appendLine()
            sb.appendLine("    public static VoiceDescription getVoiceDescription() {")
            sb.appendLine("        return new MyVoiceDescription();")
            sb.appendLine("    }")
        }

        sb.appendLine("}")
        return sb.toString()
    }

    private fun jsynAccessor(target: SourceExporter.PortEndpoint): String =
        if (target.partIndex == 0) "${target.varName}.${target.portName}"
        else "${target.varName}.${target.portName}.getPart(${target.partIndex})"

    private fun resolveOutputEndpoint(
        module: Module,
        outputJack: OutputJack,
        unitMap: Map<UnitGeneratorModule, UnitInfo>,
        envSegMap: Map<EnvSegModule, SourceExporter.EnvSegInfo> = emptyMap()
    ): SourceExporter.PortEndpoint? {
        if (module is UnitGeneratorModule) {
            val info = unitMap[module] ?: return null
            val (portName, partIndex) = SourceExporter.resolveOutputJackPortName(outputJack)
            return SourceExporter.PortEndpoint(info.varName, portName, partIndex)
        }
        if (module is EnvSegModule) {
            val info = envSegMap[module] ?: return null
            val (portName, partIndex) = SourceExporter.resolveOutputJackPortName(outputJack)
            return SourceExporter.PortEndpoint(info.readerVarName, portName, partIndex)
        }
        return null
    }

    private fun resolveInputEndpoint(
        module: Module,
        inputJack: InputJack,
        unitMap: Map<UnitGeneratorModule, UnitInfo>,
        envSegMap: Map<EnvSegModule, SourceExporter.EnvSegInfo> = emptyMap()
    ): SourceExporter.PortEndpoint? {
        if (module is UnitGeneratorModule) {
            val info = unitMap[module] ?: return null
            return SourceExporter.resolveUnitInputEndpoint(module, inputJack, info.varName)
        }
        if (module is EnvSegModule) {
            val info = envSegMap[module] ?: return null
            val (portName, partIndex) = SourceExporter.resolveJackPortName(inputJack)
            return SourceExporter.PortEndpoint(info.readerVarName, portName, partIndex)
        }
        return null
    }

    private fun resolveJSynClassAndArgs(module: UnitGeneratorModule): Pair<String, String> {
        val unit = module.unit
        val simpleName = unit::class.simpleName ?: "UnitGenerator"
        return when (unit) {
            is com.softsynth.ksyn.unitgen.MixerStereoRamped -> {
                val numInputs = unit.input.numParts
                Pair("MixerStereoRamped", "$numInputs")
            }
            is com.softsynth.ksyn.unitgen.MixerMonoRamped -> {
                val numInputs = unit.input.numParts
                Pair("MixerMonoRamped", "$numInputs")
            }
            else -> Pair(simpleName, "")
        }
    }
}
