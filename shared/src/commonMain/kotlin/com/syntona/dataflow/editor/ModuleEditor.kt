package com.syntona.dataflow.editor

import com.syntona.ui.DropdownArrow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.key.onKeyEvent
import com.syntona.dataflow.model.AudioInputJack
import com.syntona.dataflow.model.CommandJack
import com.syntona.dataflow.model.InputJack
import com.syntona.dataflow.model.AutoDisableVoiceMode
import com.syntona.dataflow.model.autoDisableVoiceMode
import com.syntona.dataflow.model.supportsAutoDisableVoice
import com.syntona.dataflow.model.Message
import com.syntona.dataflow.model.Module
import com.syntona.dataflow.modules.AudioInputModule
import com.syntona.dataflow.modules.GridPatternModule
import com.syntona.dataflow.modules.EnvSegModule
import com.syntona.dataflow.modules.GridOutputMode
import com.syntona.dataflow.modules.InputModule
import com.syntona.dataflow.modules.LinkModule
import com.syntona.dataflow.modules.PolyPatchModule
import com.syntona.dataflow.modules.UnitGeneratorModule
import com.syntona.dataflow.modules.KeyMatchModule
import com.syntona.dataflow.modules.KeyNotesModule
import com.syntona.dataflow.modules.MidiInModule
import com.syntona.dataflow.modules.MidiOutModule
import com.syntona.dataflow.modules.PackVoiceModule
import com.syntona.dataflow.modules.PianoRollModule
import com.syntona.dataflow.engine.SyntonaCommand
import kotlin.math.roundToInt
import com.syntona.core.midi.MidiDeviceService
import com.syntona.core.midi.compoundName
import com.softsynth.midibridge.MidiDirection
import com.syntona.dataflow.editor.FileState

private val HEADER_COLOR = Color(0xFFCC6666)
private val PANEL_COLOR = Color(0xFFF0F0F0)
private val BORDER_COLOR = Color(0xFFAAAAAA)
private val LABEL_COLOR = Color(0xFF444444)
private const val MIN_MAX_EPSILON = 0.01

@Composable
fun ModuleNameEditor(
    module: Module,
    modifier: Modifier = Modifier,
    textColor: Color = Color.LightGray,
    borderColor: Color = Color.Gray,
    onNameChanged: ((String) -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Text("Name:", fontSize = 12.sp, color = textColor)
        var nicknameText by remember(module) { mutableStateOf(module.name) }
        Box(
            modifier = Modifier
                .weight(1f)
                .border(1.dp, borderColor, RoundedCornerShape(4.dp))
                .background(Color.White)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            androidx.compose.foundation.text.BasicTextField(
                value = nicknameText,
                onValueChange = { input ->
                    val filtered = com.syntona.dataflow.model.cleanKotlinIdentifier(input)
                    nicknameText = filtered
                    if (filtered.isNotEmpty()) {
                        module.name = filtered
                        FileState.markDirty()
                        onNameChanged?.invoke(filtered)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp)
            )
        }
    }
}

/**
 * Floating editor panel for a [Module]. Shows an editable row for each [InputJack]:
 * Min / Value / Max number fields and a fader that sweeps the full Min–Max range.
 *
 * Rendered as an overlay inside [GraphEditor]; clicking outside (the backdrop) dismisses it.
 */
@Composable
fun ModuleEditor(
    module: Module,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    graphState: GraphState? = null
) {
    Box(
        modifier = modifier
            // Wide enough for the whole jack row: three labelled number fields plus the Kick?
            // or Add? checkbox.
            .width(600.dp)
            .background(PANEL_COLOR, RoundedCornerShape(8.dp))
            .border(1.dp, BORDER_COLOR, RoundedCornerShape(8.dp))
            .onKeyEvent { true }
    ) {
        Column {
            // Header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HEADER_COLOR, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(module.name, color = Color.White, fontSize = 14.sp)
            }

            Column(
                modifier = Modifier
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModuleNameEditor(
                    module = module,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    textColor = LABEL_COLOR,
                    borderColor = BORDER_COLOR
                )

                if (module.supportsAutoDisableVoice) {
                    androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)
                    AutoDisableVoiceEditor(module)
                }

                androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)

                if (module is LinkModule) {
                    LinkModuleEditor(module)
                } else if (module is KeyMatchModule) {
                    KeyMatchModuleEditor(module)
                } else if (module is KeyNotesModule) {
                    KeyNotesModuleEditor(module)
                } else if (module is PackVoiceModule) {
                    PackVoiceModuleEditor(module)
                } else if (module is PianoRollModule) {
                    PianoRollModuleEditor(module)
                } else if (module is MidiInModule) {
                    MidiInModuleEditor(module)
                } else if (module is MidiOutModule) {
                    MidiOutModuleEditor(module)
                } else if (module is GridPatternModule) {
                    GridPatternModuleEditor(module, graphState)
                } else if (module is InputModule) {
                    module.patchJack?.takeIf { it.isModuleEditorVisible }?.let { jack ->
                        JackEditorRow(jack)
                    }
                } else if (module is AudioInputModule) {
                    module.patchJack?.takeIf { it.isModuleEditorVisible }?.let { jack ->
                        JackEditorRow(jack)
                    }
                } else {
                    module.inputs.filter { it.isModuleEditorVisible }.forEach { jack ->
                        JackEditorRow(jack)
                    }
                }
            }
        }
    }
}

/**
 * A labelled checkbox for one of a jack's boolean flags, sized so it cannot be squeezed.
 *
 * The label and box travel together in their own Row with wrapping switched off. Left loose in
 * the parent Row, a Text with no width is the first thing Compose shrinks when the line runs
 * long, and "Add?" ends up rendered one letter per line on top of the checkbox.
 */
@Composable
private fun JackFlagCheckbox(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    textColor: Color = LABEL_COLOR
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            label,
            fontSize = 11.sp,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun JackEditorRow(
    jack: InputJack,
    backgroundColor: Color = PANEL_COLOR,
    textColor: Color = LABEL_COLOR,
    borderColor: Color = BORDER_COLOR
) {
    if (!jack.isModuleEditorVisible) return
    var currentValue by remember(jack) { mutableStateOf(jack.getValue()) }
    LaunchedEffect(jack, jack.getValue()) {
        currentValue = jack.getValue()
    }

    // FieldSet-style box: border with a legend overlapping the top edge.
    // The outer Box has no top padding so the legend Text sits at y=0 and
    // straddles the border, which is offset 8 dp down by the Column's own padding.
    Box(modifier = Modifier.fillMaxWidth()) {
        // Border and content
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .border(1.dp, borderColor, RoundedCornerShape(4.dp))
                .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Min / Value / Max row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Min:", fontSize = 11.sp, color = textColor, modifier = Modifier.width(28.dp))
                NumberField(
                    value = jack.min,
                    onCommit = { newMin ->
                        val finalMin = if (jack.isInteger) kotlin.math.round(newMin) else newMin
                        jack.min = finalMin
                        if (jack.max < finalMin + MIN_MAX_EPSILON) {
                            jack.max = finalMin + MIN_MAX_EPSILON
                        }
                        val clamped = jack.getValue().coerceIn(jack.min, jack.max)
                        if (jack.getValue() != clamped) {
                            jack.setValue(clamped)
                            currentValue = clamped
                        }
                    },
                    modifier = Modifier.width(80.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Value:", fontSize = 11.sp, color = textColor, modifier = Modifier.width(36.dp))
                NumberField(
                    value = currentValue,
                    onCommit = { newValue ->
                        val low = minOf(jack.min, jack.max)
                        val high = maxOf(jack.min, jack.max)
                        val rounded = if (jack.isInteger) kotlin.math.round(newValue) else newValue
                        val clamped = rounded.coerceIn(low, high)
                        jack.setValue(clamped)
                        currentValue = clamped
                    },
                    modifier = Modifier.width(80.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Max:", fontSize = 11.sp, color = textColor, modifier = Modifier.width(28.dp))
                NumberField(
                    value = jack.max,
                    onCommit = { newMax ->
                        val finalMax = if (jack.isInteger) kotlin.math.round(newMax) else newMax
                        jack.max = finalMax
                        if (jack.min > finalMax - MIN_MAX_EPSILON) {
                            jack.min = finalMax - MIN_MAX_EPSILON
                        }
                        val clamped = jack.getValue().coerceIn(jack.min, jack.max)
                        if (jack.getValue() != clamped) {
                            jack.setValue(clamped)
                            currentValue = clamped
                        }
                    },
                    modifier = Modifier.width(80.dp)
                )

                if (jack !is AudioInputJack) {
                    if (jack.isNodeVisible) {
                        Spacer(modifier = Modifier.width(4.dp))
                        var isKickable by remember(jack) { mutableStateOf(jack.isKickable) }
                        JackFlagCheckbox(
                            label = "Kick?",
                            checked = isKickable,
                            onCheckedChange = {
                                isKickable = it
                                jack.isKickable = it
                                FileState.markDirty()
                            },
                            textColor = textColor
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    var isInteger by remember(jack) { mutableStateOf(jack.isInteger) }
                    JackFlagCheckbox(
                        label = "Int?",
                        checked = isInteger,
                        onCheckedChange = {
                            isInteger = it
                            jack.isInteger = it
                            if (it) {
                                val rounded = kotlin.math.round(jack.getValue())
                                jack.setValue(rounded)
                                currentValue = rounded
                            }
                            FileState.markDirty()
                        },
                        textColor = textColor
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    var isExponential by remember(jack) { mutableStateOf(jack.isExponential) }
                    JackFlagCheckbox(
                        label = "Exp?",
                        checked = isExponential,
                        onCheckedChange = {
                            isExponential = it
                            jack.isExponential = it
                            FileState.markDirty()
                        },
                        textColor = textColor
                    )
                }

                if (jack is AudioInputJack) {
                    Spacer(modifier = Modifier.width(4.dp))
                    var isValueAdded by remember(jack) { mutableStateOf(jack.isValueAdded) }
                    JackFlagCheckbox(
                        label = "Add?",
                        checked = isValueAdded,
                        onCheckedChange = {
                            isValueAdded = it
                            jack.isValueAdded = it
                            FileState.markDirty()
                        },
                        textColor = textColor
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    var isInteger by remember(jack) { mutableStateOf(jack.isInteger) }
                    JackFlagCheckbox(
                        label = "Int?",
                        checked = isInteger,
                        onCheckedChange = {
                            isInteger = it
                            jack.isInteger = it
                            if (it) {
                                val rounded = kotlin.math.round(jack.getValue())
                                jack.setValue(rounded)
                                currentValue = rounded
                            }
                            FileState.markDirty()
                        },
                        textColor = textColor
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    var isExponential by remember(jack) { mutableStateOf(jack.isExponential) }
                    JackFlagCheckbox(
                        label = "Exp?",
                        checked = isExponential,
                        onCheckedChange = {
                            isExponential = it
                            jack.isExponential = it
                            FileState.markDirty()
                        },
                        textColor = textColor
                    )
                }
            }

            // Fader
            val range = jack.max - jack.min
            val interactionSource = remember { MutableInteractionSource() }
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                Slider(
                    value = if (range != 0.0) {
                        com.syntona.dataflow.model.ExponentialTaper.valueToFraction(
                            currentValue,
                            jack.min,
                            jack.max,
                            jack.isExponential
                        ).toFloat().coerceIn(0f, 1f)
                    } else 0f,
                    onValueChange = { fraction ->
                        val raw = com.syntona.dataflow.model.ExponentialTaper.fractionToValue(
                            fraction.toDouble(),
                            jack.min,
                            jack.max,
                            jack.isExponential
                        )
                        val newValue = if (jack.isInteger) kotlin.math.round(raw) else raw
                        currentValue = newValue
                        jack.setValue(newValue)
                    },
                    steps = if (jack.isInteger && range in 1.0..128.0) (range - 1).toInt() else 0,
                    modifier = Modifier.fillMaxWidth(),
                    interactionSource = interactionSource,
                    thumb = {
                        SliderDefaults.Thumb(
                            interactionSource = interactionSource,
                            thumbSize = DpSize(10.dp, 10.dp)
                        )
                    }
                )
            }
        }

        // Legend overlapping top border
        Text(
            text = jack.name,
            fontSize = 11.sp,
            color = textColor,
            modifier = Modifier
                .offset(y = -2.dp)
                .padding(start = 6.dp)
                .background(backgroundColor)
                .padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun LinkModuleEditor(module: LinkModule) {
    var filePathText by remember(module) { mutableStateOf(module.filePath) }
    var buttonTextVal by remember(module) { mutableStateOf(module.buttonText) }
    var expanded by remember { mutableStateOf(false) }
    val files by produceState<List<String>>(emptyList()) {
        value = com.syntona.SharedResources.getFilesIndex()
            .filter { it.endsWith(".json") || it.endsWith(com.syntona.SYNTONA_FILE_SUFFIX) }
            .sorted()
    }

    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Button Text
        Column {
            Text("Button Text:", fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = buttonTextVal,
                    onValueChange = {
                        buttonTextVal = it
                        module.buttonText = it
                        FileState.markDirty()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp)
                )
            }
        }

        // File Path
        Column {
            Text("File Path:", fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                        .background(Color.White)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    androidx.compose.foundation.text.BasicTextField(
                        value = filePathText,
                        onValueChange = {
                            filePathText = it
                            module.filePath = it
                            FileState.markDirty()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp)
                    )
                }

// Dropdown trigger
                Box {
                    androidx.compose.material3.IconButton(
                        onClick = { expanded = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        DropdownArrow(color = Color.Gray, size = 8.dp)
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        modifier = Modifier.widthIn(min = 380.dp, max = 520.dp).heightIn(max = 400.dp)
                    ) {
                        files.forEach { path ->
                            CompactDropdownMenuItem(
                                text = { Text(path, fontSize = 12.sp, maxLines = 1) },
                                onClick = {
                                    filePathText = path
                                    module.filePath = path
                                    FileState.markDirty()
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Device picker shared by midiIn and midiOut.
 *
 * Opening the bridge is what makes the browser ask for MIDI permission, so it is deferred to the
 * moment this editor appears rather than done at startup. "None" is offered first so a patch can
 * be detached from a device without deleting the module.
 */
@Composable
private fun MidiDeviceEditor(
    label: String,
    direction: MidiDirection,
    selected: String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { MidiDeviceService.open() }
    val devices = MidiDeviceService.endpointsFor(direction)
    val error = MidiDeviceService.errorMessage

    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, fontSize = 12.sp, color = LABEL_COLOR)
        Box {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .clickable { expanded = true }
            ) {
                Text(if (selected.isEmpty()) "None" else selected, fontSize = 13.sp)
            }
            androidx.compose.material3.DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                CompactDropdownMenuItem(
                    text = { Text("None", fontSize = 12.sp) },
                    onClick = {
                        onSelect("")
                        FileState.markDirty()
                        expanded = false
                    }
                )
                devices.forEach { endpoint ->
                    val compound = endpoint.compoundName()
                    CompactDropdownMenuItem(
                        text = {
                            Text(compound, fontSize = 12.sp)
                        },
                        onClick = {
                            onSelect(compound)
                            FileState.markDirty()
                            expanded = false
                        }
                    )
                }
            }
        }
        if (error != null) {
            Text(error, fontSize = 11.sp, color = HEADER_COLOR)
        } else if (devices.isEmpty()) {
            Text("No MIDI devices found.", fontSize = 11.sp, color = LABEL_COLOR)
        }
    }
}

@Composable
private fun PackVoiceModuleEditor(module: PackVoiceModule) {
    var expanded by remember { mutableStateOf(false) }
    var opcode by remember(module) { mutableStateOf(module.opcode) }

    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column {
            Text("Opcode:", fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Box {
                Box(
                    modifier = Modifier
                        .width(180.dp)
                        .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                        .background(Color.White)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .clickable { expanded = true }
                ) {
                    Text(opcode.name, fontSize = 13.sp)
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    Message.VoiceOpcode.entries.forEach { candidate ->
                        CompactDropdownMenuItem(
                            text = { Text(candidate.name, fontSize = 12.sp) },
                            onClick = {
                                module.opcode = candidate
                                opcode = candidate
                                FileState.markDirty()
                                expanded = false
                            }
                        )
                    }
                }
            }
        }

        androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)

        module.inputs.filter { it !== module.opcodeIn && it.isModuleEditorVisible }.forEach { jack ->
            JackEditorRow(jack)
        }
    }
}

@Composable
private fun PianoRollModuleEditor(module: PianoRollModule) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column {
            Text("Note Output Mode:", fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Box {
                Box(
                    modifier = Modifier
                        .width(180.dp)
                        .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                        .background(Color.White)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .clickable { expanded = true }
                ) {
                    val label = if (module.noteOutputMode == PianoRollModule.NoteOutputMode.NOTE) {
                        "NOTE (with duration)"
                    } else {
                        "NOTE_ON / NOTE_OFF"
                    }
                    Text(label, fontSize = 13.sp)
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    val options = listOf(
                        PianoRollModule.NoteOutputMode.NOTE to "NOTE (with duration)",
                        PianoRollModule.NoteOutputMode.NOTE_ON_OFF to "NOTE_ON / NOTE_OFF",
                    )
                    options.forEach { (candidate, label) ->
                        CompactDropdownMenuItem(
                            text = { Text(label, fontSize = 12.sp) },
                            onClick = {
                                module.noteOutputMode = candidate
                                FileState.markDirty()
                                expanded = false
                            }
                        )
                    }
                }
            }
        }

        androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)

        module.inputs.filter { it.isModuleEditorVisible }.forEach { jack ->
            JackEditorRow(jack)
        }
    }
}

@Composable
private fun KeyMatchModuleEditor(module: KeyMatchModule) {
    var keyCharText by remember(module) { mutableStateOf(module.keyChar.toString()) }

    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column {
            Text("Character to Match:", fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .width(60.dp)
                    .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = keyCharText,
                    onValueChange = {
                        val newText = it.take(1).uppercase()
                        keyCharText = newText
                        module.keyChar = if (newText.isNotEmpty()) newText[0] else ' '
                        FileState.markDirty()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp)
                )
            }
        }
    }
}

@Composable
private fun KeyNotesModuleEditor(module: KeyNotesModule) {
    var row1Text by remember(module) { mutableStateOf(module.row1Keys) }
    var row2Text by remember(module) { mutableStateOf(module.row2Keys) }
    var row3Text by remember(module) { mutableStateOf(module.row3Keys) }
    var row4Text by remember(module) { mutableStateOf(module.row4Keys) }

    @Composable
    fun RowKeyField(label: String, value: String, onValueChange: (String) -> Unit) {
        Column {
            Text(label, fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp)
                )
            }
        }
    }

    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RowKeyField("Row 1 Keys (highest):", row1Text) {
            row1Text = it
            module.row1Keys = it
            FileState.markDirty()
        }
        RowKeyField("Row 2 Keys:", row2Text) {
            row2Text = it
            module.row2Keys = it
            FileState.markDirty()
        }
        RowKeyField("Row 3 Keys:", row3Text) {
            row3Text = it
            module.row3Keys = it
            FileState.markDirty()
        }
        RowKeyField("Row 4 Keys (lowest):", row4Text) {
            row4Text = it
            module.row4Keys = it
            FileState.markDirty()
        }

        androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)

        module.inputs.filter { it.isModuleEditorVisible }.forEach { jack ->
            JackEditorRow(jack)
        }
    }
}

@Composable
private fun MidiInModuleEditor(module: MidiInModule) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MidiDeviceEditor(
            label = "Source Device:",
            direction = MidiDirection.SOURCE,
            selected = module.deviceName,
            onSelect = { module.selectDevice(it) }
        )
        androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)
        Column {
            Text("MIDI Channel:", fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .width(180.dp)
                    .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .clickable { expanded = true }
            ) {
                val label = if (module.channelFilter == -1) "ALL" else "Channel ${module.channelFilter}"
                Text(label, fontSize = 13.sp)
            }
            androidx.compose.material3.DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                val options = listOf(-1) + (1..16).toList()
                options.forEach { ch ->
                    val optLabel = if (ch == -1) "ALL" else "Channel $ch"
                    CompactDropdownMenuItem(
                        text = { Text(optLabel, fontSize = 12.sp) },
                        onClick = {
                            module.selectChannelFilter(ch)
                            FileState.markDirty()
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MidiOutModuleEditor(module: MidiOutModule) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MidiDeviceEditor(
            label = "Destination Device:",
            direction = MidiDirection.DESTINATION,
            selected = module.deviceName,
            onSelect = { module.selectDevice(it) }
        )
        androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)
        Column {
            Text("MIDI Channel:", fontSize = 12.sp, color = LABEL_COLOR)
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .width(180.dp)
                    .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .clickable { expanded = true }
            ) {
                Text("Channel ${module.channel}", fontSize = 13.sp)
            }
            androidx.compose.material3.DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                (1..16).forEach { ch ->
                    CompactDropdownMenuItem(
                        text = { Text("Channel $ch", fontSize = 12.sp) },
                        onClick = {
                            module.selectChannel(ch)
                            FileState.markDirty()
                            expanded = false
                        }
                    )
                }
            }
        }
        androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)
        module.inputs.filter { it !== module.channelIn && it.isModuleEditorVisible }.forEach { jack ->
            JackEditorRow(jack)
        }
    }
}

/**
 * Lets the user choose whether a module switches its polyPatch voice off when it finishes.
 * Shown for any module whose KSyn unit implements SupportsAutoDisable.
 */
@Composable
internal fun AutoDisableVoiceEditor(
    module: Module,
    textColor: Color = LABEL_COLOR
) {
    var selectedMode by remember(module) { mutableStateOf(module.autoDisableVoiceMode ?: AutoDisableVoiceMode.NO) }

    fun select(mode: AutoDisableVoiceMode) {
        selectedMode = mode
        module.autoDisableVoiceMode = mode
        (module.parentPatch as? PolyPatchModule)?.syncAutoDisableVoice(module, mode)
        FileState.markDirty()
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Text(
            "Disable Voice When This Module is Done:",
            fontSize = 12.sp,
            color = textColor,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
        )
        listOf(AutoDisableVoiceMode.YES, AutoDisableVoiceMode.NO).forEach { mode ->
            val label = when (mode) {
                AutoDisableVoiceMode.AUTO -> "Auto"
                AutoDisableVoiceMode.YES -> "Yes"
                AutoDisableVoiceMode.NO -> "No"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.clickable { select(mode) }
            ) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    RadioButton(
                        selected = (selectedMode == mode),
                        onClick = { select(mode) },
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(label, fontSize = 12.sp, color = textColor)
            }
        }
    }
}

@Composable
private fun GridPatternModuleEditor(module: GridPatternModule, graphState: GraphState?) {
    val gs = graphState ?: module.parentPatch?.graphState
    val engine = gs?.engine

    fun postCommand(cmd: SyntonaCommand) {
        if (engine != null) engine.post(cmd) else cmd.execute()
        FileState.markDirty()
    }

    fun runOnEngine(action: () -> Unit) {
        if (engine != null) {
            engine.post(object : SyntonaCommand {
                override val isUndoable = false
                override fun execute() = action()
                override fun undo() {}
            })
        } else {
            action()
        }
        FileState.markDirty()
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Pattern controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    Checkbox(
                        checked = module.quantizePatternSwitch,
                        onCheckedChange = { checked -> runOnEngine { module.quantizePatternSwitch = checked } },
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text("Switch on step zero", fontSize = 12.sp, color = LABEL_COLOR)
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val targetPat = module.displayedPatternIndex
                val targetLabel = GridPatternModule.PATTERN_LABELS[targetPat]
                Text("Copy $targetLabel ->", fontSize = 11.sp, color = LABEL_COLOR)
                for (p in 0 until GridPatternModule.NUM_PATTERNS) {
                    if (p != targetPat) {
                        Box(
                            modifier = Modifier
                                .background(Color.White, RoundedCornerShape(3.dp))
                                .border(1.dp, BORDER_COLOR, RoundedCornerShape(3.dp))
                                .clickable { runOnEngine { module.copyPattern(targetPat, p) } }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CenteredBadgeText(
                                text = GridPatternModule.PATTERN_LABELS[p],
                                fontSize = 11.sp,
                                color = Color.Black,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .background(Color(0xFFFFEBEE), RoundedCornerShape(3.dp))
                        .border(1.dp, Color(0xFFE57373), RoundedCornerShape(3.dp))
                        .clickable { runOnEngine { module.clearPattern(targetPat) } }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CenteredBadgeText(
                        text = "Clear $targetLabel",
                        fontSize = 11.sp,
                        color = Color(0xFFC62828),
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                    )
                }
            }
        }

        // Bulk mode setter
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Set all rows:", fontSize = 11.sp, color = LABEL_COLOR)
            GridOutputMode.entries.forEach { mode ->
                Box(
                    modifier = Modifier
                        .background(modeAccentColor(mode).copy(alpha = 0.16f), RoundedCornerShape(3.dp))
                        .border(1.dp, modeAccentColor(mode), RoundedCornerShape(3.dp))
                        .clickable {
                            for (r in 0 until module.rows) {
                                if (module.rowConfigs[r].outputMode != mode) {
                                    postCommand(ChangeGridPatternRowModeCommand(module, r, gs, mode))
                                }
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CenteredBadgeText(
                        text = mode.displayName,
                        fontSize = 10.sp,
                        color = Color.Black,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                    )
                }
            }
        }

        androidx.compose.material3.HorizontalDivider(color = BORDER_COLOR, thickness = 1.dp)

        // Per-row configuration
        for (r in 0 until module.rows) {
            val cfg = module.rowConfigs[r]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White, RoundedCornerShape(4.dp))
                    .border(1.dp, BORDER_COLOR, RoundedCornerShape(4.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("out$r", fontSize = 11.sp, color = LABEL_COLOR, modifier = Modifier.width(34.dp))
                    Box(
                        modifier = Modifier
                            .width(90.dp)
                            .border(1.dp, BORDER_COLOR, RoundedCornerShape(3.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        androidx.compose.foundation.text.BasicTextField(
                            value = cfg.label,
                            onValueChange = {
                                cfg.label = it
                                FileState.markDirty()
                            },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Color.Black)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        GridOutputMode.entries.forEach { mode ->
                            val selected = cfg.outputMode == mode
                            Box(
                                modifier = Modifier
                                    .size(width = 20.dp, height = 18.dp)
                                    .background(
                                        if (selected) modeAccentColor(mode) else Color(0xFFEEEEEE),
                                        RoundedCornerShape(3.dp)
                                    )
                                    .clickable {
                                        if (cfg.outputMode != mode) {
                                            postCommand(ChangeGridPatternRowModeCommand(module, r, gs, mode))
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CenteredBadgeText(
                                    text = mode.shortTag,
                                    fontSize = 10.sp,
                                    color = if (selected) Color.White else Color.Black
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (cfg.outputMode) {
                        GridOutputMode.RHYTHM -> {
                            Text("Pitch:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.defaultPitch,
                                onCommit = { v ->
                                    cfg.defaultPitch = v.roundToInt().toDouble().coerceIn(0.0, 127.0)
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(64.dp)
                            )
                            Text("Dur (ms):", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.noteDurationMs,
                                onCommit = { v ->
                                    cfg.noteDurationMs = v.coerceIn(1.0, 5000.0)
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(64.dp)
                            )
                        }
                        GridOutputMode.MELODY -> {
                            Text("Min P:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.minPitch,
                                onCommit = { v ->
                                    cfg.minPitch = v.roundToInt().toDouble().coerceIn(0.0, 127.0)
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(56.dp)
                            )
                            Text("Max P:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.maxPitch,
                                onCommit = { v ->
                                    cfg.maxPitch = v.roundToInt().toDouble().coerceIn(0.0, 127.0)
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(56.dp)
                            )
                            Text("Vel:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.defaultVelocity,
                                onCommit = { v ->
                                    cfg.defaultVelocity = v.coerceIn(0.05, 1.0)
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(52.dp)
                            )
                            Text("Dur:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.noteDurationMs,
                                onCommit = { v ->
                                    cfg.noteDurationMs = v.coerceIn(1.0, 5000.0)
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(56.dp)
                            )
                        }
                        GridOutputMode.CONTROL -> {
                            Text("CC #:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.ccNumber.toDouble(),
                                onCommit = { v ->
                                    cfg.ccNumber = v.roundToInt().coerceIn(0, 127)
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(64.dp)
                            )
                        }
                        GridOutputMode.RAW_VALUE -> {
                            Text("Min:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.minValue,
                                onCommit = { v ->
                                    cfg.minValue = v
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(72.dp)
                            )
                            Text("Max:", fontSize = 11.sp, color = LABEL_COLOR)
                            NumberField(
                                value = cfg.maxValue,
                                onCommit = { v ->
                                    cfg.maxValue = v
                                    FileState.markDirty()
                                },
                                modifier = Modifier.width(72.dp)
                            )
                            JackFlagCheckbox(
                                label = "Int",
                                checked = cfg.isInteger,
                                onCheckedChange = {
                                    cfg.isInteger = it
                                    FileState.markDirty()
                                }
                            )
                            JackFlagCheckbox(
                                label = "Exp",
                                checked = cfg.isExponential,
                                onCheckedChange = {
                                    cfg.isExponential = it
                                    FileState.markDirty()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
