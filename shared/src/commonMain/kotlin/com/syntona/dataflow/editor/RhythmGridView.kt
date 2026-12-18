package com.syntona.dataflow.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.syntona.dataflow.engine.SyntonaCommand
import com.syntona.dataflow.modules.GridPatternModule
import com.syntona.dataflow.modules.GridCell
import com.syntona.dataflow.modules.GridDivision
import com.syntona.dataflow.modules.GridOutputMode
import com.syntona.dataflow.modules.GridRowConfig
import com.syntona.dataflow.modules.RhythmSectionData
import com.syntona.dataflow.modules.RhythmTrack
import com.syntona.dataflow.modules.TrackSection
import com.syntona.dataflow.modules.formatGridNumber
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun modeAccentColor(mode: GridOutputMode): Color = when (mode) {
    GridOutputMode.RHYTHM -> Color(0xFFFB8C00)
    GridOutputMode.MELODY -> Color(0xFF29B6F6)
    GridOutputMode.CONTROL -> Color(0xFFAB47BC)
    GridOutputMode.RAW_VALUE -> Color(0xFF26A69A)
}

/**
 * Vertically and horizontally centered text for compact buttons, pills, and badges,
 * trimming Material3's default extra line padding so text is never clipped at the bottom.
 */
@Composable
internal fun CenteredBadgeText(
    text: String,
    fontSize: TextUnit,
    color: Color,
    fontWeight: FontWeight = FontWeight.Bold,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        color = color,
        maxLines = 1,
        softWrap = false,
        style = TextStyle(
            fontSize = fontSize,
            lineHeight = fontSize,
            fontWeight = fontWeight,
            textAlign = TextAlign.Center,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.Both
            )
        ),
        modifier = modifier
    )
}

private data class GridDragTooltip(
    val text: String,
    val centerXPx: Float,
    val topYPx: Float
)

data class GridPaintEdit(
    val row: Int,
    val col: Int,
    val oldCell: GridCell,
    val newCell: GridCell
)

/**
 * Shared single-Canvas rhythm/step grid widget used by both [GridPatternModuleNode] and
 * BeatLine [RhythmTrack] sections.
 *
 * Gesture model:
 * - Tap (release within 5.dp) toggles cell ON/OFF while preserving its edited value.
 * - Vertical drag (>5.dp) auto-enables if OFF and adjusts the active mode's value with a floating readout.
 * - Horizontal drag (>6.dp) sweeps ON/OFF across columns in the starting row.
 */
@Composable
fun RhythmGridView(
    rows: Int,
    cols: Int,
    rowConfigAt: (Int) -> GridRowConfig,
    cellAt: (Int, Int) -> GridCell,
    activeColumnProvider: () -> Int,
    beatGroupSize: Int = 4,
    interactive: Boolean = true,
    dimmed: Boolean = false,
    playheadDimmed: Boolean = false,
    reserveCornerHandles: Boolean = false,
    onGestureStart: () -> Unit = {},
    onGestureEnd: () -> Unit = {},
    onToggleCell: (row: Int, col: Int, newCell: GridCell) -> Unit = { _, _, _ -> },
    onValueDragPreview: (row: Int, col: Int, newCell: GridCell) -> Unit = { _, _, _ -> },
    onValueDragCommit: (row: Int, col: Int, initialCell: GridCell, finalCell: GridCell) -> Unit = { _, _, _, _ -> },
    onPaintSweepCommit: (edits: List<GridPaintEdit>) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (rows <= 0 || cols <= 0) return

    val density = LocalDensity.current.density
    val textMeasurer = rememberTextMeasurer()
    var dragTooltip by remember { mutableStateOf<GridDragTooltip?>(null) }

    val latestRowConfigAt by rememberUpdatedState(rowConfigAt)
    val latestCellAt by rememberUpdatedState(cellAt)
    val latestOnGestureStart by rememberUpdatedState(onGestureStart)
    val latestOnGestureEnd by rememberUpdatedState(onGestureEnd)
    val latestOnToggle by rememberUpdatedState(onToggleCell)
    val latestOnPreview by rememberUpdatedState(onValueDragPreview)
    val latestOnValueCommit by rememberUpdatedState(onValueDragCommit)
    val latestOnPaintCommit by rememberUpdatedState(onPaintSweepCommit)

    val pointerModifier = if (interactive) {
        Modifier.pointerInput(rows, cols, reserveCornerHandles) {
            val tapSlopPx = 5f * density
            val sweepSlopPx = 6f * density
            val fullDragRangePx = 120f * density
            val cornerReserveW = 14f * density
            val cornerReserveH = 15f * density

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Main)
                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)

                if (reserveCornerHandles) {
                    if (down.position.x >= w - 8f * density) {
                        return@awaitEachGesture
                    }
                }

                down.consume()
                latestOnGestureStart()
                try {
                    val cellW = w / cols.toFloat()
                    val cellH = h / rows.toFloat()
                    val startRow = (down.position.y / cellH).toInt().coerceIn(0, rows - 1)
                    val startCol = (down.position.x / cellW).toInt().coerceIn(0, cols - 1)

                    val initialCell = latestCellAt(startRow, startCol)
                    val rowCfg = latestRowConfigAt(startRow)
                    val initialNorm = rowCfg.normalizedValue(initialCell)

                    var mode = 0 // 0 = undecided, 1 = vertical value drag, 2 = horizontal paint sweep
                    var currentDraggedCell = initialCell
                    val paintedColumns = linkedMapOf<Int, Pair<GridCell, GridCell>>() // col -> (old, new)
                    val paintTargetEnabled = !initialCell.enabled
                    var lastDragY = down.position.y
                    var accumNormDelta = 0f

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull() ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }

                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y

                        if (mode == 0) {
                            if (abs(dy) > tapSlopPx && abs(dy) >= abs(dx)) {
                                mode = 1
                                lastDragY = down.position.y
                                accumNormDelta = 0f
                            } else if (abs(dx) > sweepSlopPx && abs(dx) > abs(dy)) {
                                mode = 2
                                val firstNew = initialCell.copy(enabled = paintTargetEnabled)
                                paintedColumns[startCol] = initialCell to firstNew
                                latestOnPreview(startRow, startCol, firstNew)
                            }
                        }

                        if (mode == 1) {
                            change.consume()
                            val stepDy = change.position.y - lastDragY
                            lastDragY = change.position.y
                            val sensitivity = if (event.keyboardModifiers.isShiftPressed) fullDragRangePx * 3f else fullDragRangePx
                            accumNormDelta += (-stepDy / sensitivity)
                            val targetNorm = (initialNorm + accumNormDelta).coerceIn(0f, 1f)
                            val updated = rowCfg.withNormalizedValue(initialCell, targetNorm).copy(enabled = true)
                            if (updated != currentDraggedCell) {
                                currentDraggedCell = updated
                                latestOnPreview(startRow, startCol, updated)
                            }
                            dragTooltip = GridDragTooltip(
                                text = rowCfg.formatCellTooltip(currentDraggedCell),
                                centerXPx = (startCol + 0.5f) * cellW,
                                topYPx = startRow * cellH
                            )
                        } else if (mode == 2) {
                            change.consume()
                            val hoverCol = (change.position.x / cellW).toInt().coerceIn(0, cols - 1)
                            val minC = minOf(startCol, hoverCol)
                            val maxC = maxOf(startCol, hoverCol)
                            for (c in minC..maxC) {
                                if (!paintedColumns.containsKey(c)) {
                                    val oldC = latestCellAt(startRow, c)
                                    val newC = oldC.copy(enabled = paintTargetEnabled)
                                    paintedColumns[c] = oldC to newC
                                    if (oldC != newC) {
                                        latestOnPreview(startRow, c, newC)
                                    }
                                }
                            }
                        }
                    }

                    dragTooltip = null
                    when (mode) {
                        0 -> {
                            val toggled = initialCell.copy(enabled = !initialCell.enabled)
                            latestOnToggle(startRow, startCol, toggled)
                        }
                        1 -> {
                            if (currentDraggedCell != initialCell) {
                                latestOnValueCommit(startRow, startCol, initialCell, currentDraggedCell)
                            }
                        }
                        2 -> {
                            val edits = paintedColumns.entries
                                .filter { it.value.first != it.value.second }
                                .map { GridPaintEdit(startRow, it.key, it.value.first, it.value.second) }
                            if (edits.isNotEmpty()) {
                                latestOnPaintCommit(edits)
                            }
                        }
                    }
                } finally {
                    dragTooltip = null
                    latestOnGestureEnd()
                }
            }
        }
    } else {
        Modifier
    }

    Box(modifier = modifier.then(pointerModifier)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cellW = w / cols.toFloat()
            val cellH = h / rows.toFloat()
            val padX = (cellW * 0.08f).coerceIn(1f, 3f * density)
            val padY = (cellH * 0.08f).coerceIn(1f, 2.5f * density)
            val activeCol = activeColumnProvider()
            val groupSize = beatGroupSize.coerceAtLeast(1)
            val showText = cellW >= 20f * density && cellH >= 14f * density && !dimmed
            val labelFontSize = if (cellW >= 26f * density && cellH >= 20f * density) 10.sp else 8.5.sp

            for (c in 0 until cols) {
                val x = c * cellW
                val isAltGroup = (c / groupSize) % 2 == 1
                val isBeatStart = c % groupSize == 0

                if (isAltGroup && !dimmed) {
                    drawRect(
                        color = Color.White.copy(alpha = 0.05f),
                        topLeft = Offset(x, 0f),
                        size = Size(cellW, h)
                    )
                }

                for (r in 0 until rows) {
                    val y = r * cellH
                    val cfg = rowConfigAt(r)
                    val cell = cellAt(r, c)
                    val accent = modeAccentColor(cfg.outputMode)
                    val slotLeft = x + padX
                    val slotTop = y + padY
                    val slotW = (cellW - 2f * padX).coerceAtLeast(1f)
                    val slotH = (cellH - 2f * padY).coerceAtLeast(1f)

                    if (!dimmed) {
                        val offFill = if (isAltGroup) Color(0xFF2C313A) else Color(0xFF252930)
                        val offBorder = if (isAltGroup) Color(0xFF565E6E) else Color(0xFF4B5260)
                        drawRoundRect(
                            color = offFill,
                            topLeft = Offset(slotLeft, slotTop),
                            size = Size(slotW, slotH),
                            cornerRadius = CornerRadius(2.5f * density, 2.5f * density)
                        )
                        if (!cell.enabled) {
                            drawRoundRect(
                                color = offBorder,
                                topLeft = Offset(slotLeft, slotTop),
                                size = Size(slotW, slotH),
                                cornerRadius = CornerRadius(2.5f * density, 2.5f * density),
                                style = Stroke(width = 1f * density)
                            )
                        }
                    }

                    if (cell.enabled) {
                        val norm = cfg.normalizedValue(cell).coerceIn(0f, 1f)
                        val fillAlpha = if (dimmed) 0.45f else 0.85f
                        val bgAlpha = if (dimmed) 0.15f else 0.25f

                        drawRoundRect(
                            color = accent.copy(alpha = bgAlpha),
                            topLeft = Offset(slotLeft, slotTop),
                            size = Size(slotW, slotH),
                            cornerRadius = CornerRadius(2.5f * density, 2.5f * density)
                        )

                        val minBarPx = (slotH * 0.18f).coerceAtLeast(2f)
                        val barH = (minBarPx + norm * (slotH - minBarPx)).coerceIn(2f, slotH)
                        val barTop = slotTop + (slotH - barH)
                        drawRoundRect(
                            color = accent.copy(alpha = fillAlpha),
                            topLeft = Offset(slotLeft, barTop),
                            size = Size(slotW, barH),
                            cornerRadius = CornerRadius(1.5f * density, 1.5f * density)
                        )

                        // Crisp cap line at the top of the value bar
                        drawLine(
                            color = Color.White.copy(alpha = if (dimmed) 0.45f else 0.85f),
                            start = Offset(slotLeft + 1f, barTop + 0.5f),
                            end = Offset(slotLeft + slotW - 1f, barTop + 0.5f),
                            strokeWidth = 1.2f * density
                        )

                        if (showText) {
                            val label = cfg.formatCellShort(cell)
                            val measured = textMeasurer.measure(
                                text = label,
                                style = TextStyle(
                                    color = Color.White,
                                    fontSize = labelFontSize,
                                    lineHeight = labelFontSize,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeightStyle = LineHeightStyle(
                                        alignment = LineHeightStyle.Alignment.Center,
                                        trim = LineHeightStyle.Trim.Both
                                    )
                                )
                            )
                            val tx = slotLeft + ((slotW - measured.size.width) / 2f).coerceAtLeast(1f)
                            val ty = slotTop + ((slotH - measured.size.height) / 2f).coerceAtLeast(0f)
                            if (measured.size.width <= slotW + 2f) {
                                drawText(
                                    textLayoutResult = measured,
                                    topLeft = Offset(tx, ty)
                                )
                            }
                        }
                    }

                    // Active playhead column highlight
                    if (c == activeCol && !playheadDimmed) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = if (cell.enabled) 0.45f else 0.28f),
                            topLeft = Offset(slotLeft, slotTop),
                            size = Size(slotW, slotH),
                            cornerRadius = CornerRadius(2.5f * density, 2.5f * density),
                            style = Stroke(width = 1.5f * density)
                        )
                    }
                }

                if (isBeatStart && c > 0) {
                    drawLine(
                        color = if (dimmed) Color.White.copy(alpha = 0.35f) else Color(0xFFA0AEC0),
                        start = Offset(x, 0f),
                        end = Offset(x, h),
                        strokeWidth = (if (dimmed) 1.5f else 2f) * density
                    )
                }

                if (c == activeCol) {
                    drawRect(
                        color = Color.White.copy(alpha = if (playheadDimmed) 0.28f else 0.42f),
                        topLeft = Offset(x, 0f),
                        size = Size(cellW, 2.5f * density)
                    )
                }
            }

            if (rows > 1) {
                for (r in 1 until rows) {
                    val y = r * cellH
                    drawLine(
                        color = Color.Black.copy(alpha = 0.45f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1f
                    )
                }
            }
        }

        val tip = dragTooltip
        if (tip != null) {
            Box(
                modifier = Modifier
                    .offset {
                        val xOff = (tip.centerXPx - 28f * density).roundToInt()
                        val yOff = (tip.topYPx - 22f * density).roundToInt()
                        IntOffset(xOff, yOff)
                    }
                    .background(Color(0xEE111827), RoundedCornerShape(4.dp))
                    .border(1.dp, Color(0xFF60A5FA), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = tip.text,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * Graph canvas node for standalone [GridPatternModule] (`grid4x8`, `grid4x16`, `grid4x32`, `grid8x16`).
 */
@Composable
fun GridPatternModuleNode(module: GridPatternModule, state: GraphState) {
    val colors = LocalGraphColors.current
    val isSelected = state.selectedModules.contains(module)
    val borderColor = if (isSelected) colors.moduleBorderSelected else colors.moduleBorder
    val borderWidth = if (isSelected) 2.dp else 1.dp

    val cellWidth = if (module.cols >= 32) 22.dp else 30.dp
    val rowHeight = 28.dp
    val labelColWidth = 80.dp
    val jackColWidth = 42.dp
    val gridWidth = cellWidth * module.cols
    val totalWidth = labelColWidth + gridWidth + jackColWidth + 8.dp

    fun runUndoable(cmd: SyntonaCommand) {
        val e = state.engine
        if (e != null) e.post(cmd) else cmd.execute()
        FileState.markDirty()
    }

    fun runOnEngine(action: () -> Unit) {
        val e = state.engine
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

    var pinnedPatternIndex by remember(module) { mutableStateOf<Int?>(null) }
    val shownPatternIndex = pinnedPatternIndex ?: module.displayedPatternIndex

    Surface(
        modifier = Modifier
            .modulePositionOffset(state, module)
            .width(totalWidth)
            .border(borderWidth, borderColor, RoundedCornerShape(4.dp))
            .onSizeChanged { size ->
                state.updateModuleSize(module, size.width.toFloat(), size.height.toFloat())
            },
        shape = RoundedCornerShape(4.dp),
        color = colors.moduleBackground
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ModuleHeader(
                module = module,
                state = state,
                headerColor = colors.headerSequence,
                height = 26.dp
            )

            // Control inputs on the left edge (index, pattern) and Play/Edit Pattern Bank + Switch on step zero on the right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 0.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.padding(start = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CompactJackConnector(module.indexIn, state, isLeft = true)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("index", fontSize = 11.sp, color = colors.moduleSecondaryText)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CompactJackConnector(module.patternIn, state, isLeft = true)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("pattern", fontSize = 11.sp, color = colors.moduleSecondaryText)
                    }
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Play:",
                            fontSize = 11.sp,
                            color = colors.moduleSecondaryText,
                            modifier = Modifier.width(32.dp)
                        )
                        for (p in 0 until GridPatternModule.NUM_PATTERNS) {
                            val isActive = module.activePatternIndex == p
                            val isQueued = module.queuedPatternIndex == p
                            Box(
                                modifier = Modifier
                                    .size(width = 24.dp, height = 20.dp)
                                    .background(
                                        color = when {
                                            isActive -> Color(0xFF29B6F6)
                                            isQueued -> Color(0xFF455A64)
                                            else -> Color(0xFF263238)
                                        },
                                        shape = RoundedCornerShape(3.dp)
                                    )
                                    .then(
                                        if (isQueued) Modifier.border(1.dp, Color(0xFFFFD54F), RoundedCornerShape(3.dp))
                                        else Modifier
                                    )
                                    .clickable {
                                        runOnEngine { module.selectPattern(p) }
                                        FileState.markDirty()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CenteredBadgeText(
                                    text = GridPatternModule.PATTERN_LABELS[p],
                                    fontSize = 10.sp,
                                    color = if (isActive) Color.Black else Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.clickable {
                                runOnEngine { module.quantizePatternSwitch = !module.quantizePatternSwitch }
                                FileState.markDirty()
                            }
                        ) {
                            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                                Checkbox(
                                    checked = module.quantizePatternSwitch,
                                    onCheckedChange = { checked ->
                                        runOnEngine { module.quantizePatternSwitch = checked }
                                        FileState.markDirty()
                                    },
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = "Switch on step zero",
                                fontSize = 10.5.sp,
                                color = colors.moduleText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Edit:",
                            fontSize = 11.sp,
                            color = colors.moduleSecondaryText,
                            modifier = Modifier.width(32.dp)
                        )
                        val isFollowing = module.isFollowingPlayPattern
                        for (p in 0 until GridPatternModule.NUM_PATTERNS) {
                            val isLockedEdit = module.editPatternIndex == p
                            val isFollowedShown = isFollowing && shownPatternIndex == p
                            Box(
                                modifier = Modifier
                                    .size(width = 24.dp, height = 20.dp)
                                    .background(
                                        color = when {
                                            isLockedEdit -> Color(0xFFFB8C00)
                                            else -> Color(0xFF263238)
                                        },
                                        shape = RoundedCornerShape(3.dp)
                                    )
                                    .then(
                                        if (isFollowedShown) Modifier.border(1.dp, Color(0xFF66BB6A), RoundedCornerShape(3.dp))
                                        else Modifier
                                    )
                                    .clickable {
                                        module.setEditPattern(p)
                                        FileState.markDirty()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CenteredBadgeText(
                                    text = GridPatternModule.PATTERN_LABELS[p],
                                    fontSize = 10.sp,
                                    color = if (isLockedEdit) Color.Black else Color.White
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(2.dp))
                        TooltipArea(text = "Follow the currently playing pattern") {
                            Box(
                                modifier = Modifier
                                    .size(width = 46.dp, height = 20.dp)
                                    .background(
                                        color = if (isFollowing) Color(0xFF66BB6A) else Color(0xFF263238),
                                        shape = RoundedCornerShape(3.dp)
                                    )
                                    .clickable {
                                        module.setEditPattern(null)
                                        FileState.markDirty()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CenteredBadgeText(
                                    text = "Playing",
                                    fontSize = 9.5.sp,
                                    color = if (isFollowing) Color.Black else Color.White
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.moduleDivider, thickness = 1.dp)

            // Row labels | Shared Grid Canvas | Per-row Output Jacks
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.width(labelColWidth)) {
                    for (r in 0 until module.rows) {
                        val cfg = module.rowConfigs[r]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(rowHeight)
                                .padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = cfg.label,
                                fontSize = 11.sp,
                                color = colors.moduleText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TooltipArea(text = "Mode: ${cfg.outputMode.displayName} (click to cycle)") {
                                Box(
                                    modifier = Modifier
                                        .size(width = 20.dp, height = 20.dp)
                                        .background(modeAccentColor(cfg.outputMode), RoundedCornerShape(3.dp))
                                        .clickable {
                                            runUndoable(
                                                ChangeGridPatternRowModeCommand(
                                                    module = module,
                                                    rowIndex = r,
                                                    graphState = state,
                                                    newMode = cfg.outputMode.next()
                                                )
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    CenteredBadgeText(
                                        text = cfg.outputMode.shortTag,
                                        fontSize = 10.sp,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }

                val patIdx = shownPatternIndex
                RhythmGridView(
                    rows = module.rows,
                    cols = module.cols,
                    rowConfigAt = { r -> module.rowConfigs[r] },
                    cellAt = { r, c -> module.getCell(r, c, patIdx) },
                    activeColumnProvider = { module.activeColumn },
                    beatGroupSize = 4,
                    interactive = true,
                    playheadDimmed = (patIdx != module.activePatternIndex),
                    onGestureStart = { pinnedPatternIndex = module.displayedPatternIndex },
                    onGestureEnd = { pinnedPatternIndex = null },
                    onToggleCell = { r, c, newCell ->
                        val oldCell = module.getCell(r, c, patIdx)
                        runUndoable(
                            EditGridPatternCellsCommand(
                                module = module,
                                patternIndex = patIdx,
                                edits = listOf(GridPatternCellEdit(r, c, oldCell, newCell))
                            )
                        )
                    },
                    onValueDragPreview = { r, c, newCell ->
                        module.setCell(r, c, newCell, patIdx)
                    },
                    onValueDragCommit = { r, c, initialCell, finalCell ->
                        runUndoable(
                            EditGridPatternCellsCommand(
                                module = module,
                                patternIndex = patIdx,
                                edits = listOf(GridPatternCellEdit(r, c, initialCell, finalCell))
                            )
                        )
                    },
                    onPaintSweepCommit = { edits ->
                        val cmdEdits = edits.map { e ->
                            GridPatternCellEdit(e.row, e.col, e.oldCell, e.newCell)
                        }
                        runUndoable(EditGridPatternCellsCommand(module, patIdx, cmdEdits))
                    },
                    modifier = Modifier
                        .width(gridWidth)
                        .height(rowHeight * module.rows)
                        .background(Color(0xFF111317), RoundedCornerShape(3.dp))
                        .border(0.5.dp, Color(0xFF333840), RoundedCornerShape(3.dp))
                )

                Column(
                    modifier = Modifier.width(jackColWidth),
                    horizontalAlignment = Alignment.End
                ) {
                    for (r in 0 until module.rows) {
                        val outJack = module.rowOutputs[r]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(rowHeight),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End
                        ) {
                            Text(
                                text = outJack.name,
                                fontSize = 9.sp,
                                color = colors.moduleSecondaryText,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            CompactJackConnector(outJack, state, isLeft = false)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Inline grid body rendered inside BeatLine [TrackSectionView] (both main section and dimmed repeats).
 */
@Composable
fun RhythmTrackSectionBody(
    section: TrackSection,
    track: RhythmTrack,
    state: GraphState,
    sectionWidthDp: Float,
    repeatIndex: Int = 0,
    interactive: Boolean,
    dimmed: Boolean,
    modifier: Modifier = Modifier
) {
    val data = (section.data as? RhythmSectionData) ?: if (!dimmed) {
        remember(section) { RhythmSectionData().also { section.data = it } }
    } else null
    val steps = track.stepCountFor(section)
    val ticksPerStep = track.division.ticksPerStep
    val cfg = track.rowConfig
    val gridWidthDp = ((steps.toDouble() / track.division.stepsPerBeat) * (sectionWidthDp / section.duration.toFloat())).toFloat()
    val cellWidthDp = gridWidthDp / steps.toFloat()
    val canInteract = interactive && !dimmed && cellWidthDp >= 8f

    fun postCommand(cmd: SyntonaCommand) {
        val e = state.engine
        if (e != null) e.post(cmd) else cmd.execute()
        FileState.markDirty()
    }

    RhythmGridView(
        rows = 1,
        cols = steps,
        rowConfigAt = { cfg },
        cellAt = { _, c -> data?.getCell(c * ticksPerStep, cfg) ?: cfg.defaultCell(enabled = false) },
        activeColumnProvider = {
            if (track.activeSectionId == section.id && track.activeRepeatIndex == repeatIndex) {
                track.activeStepIndex
            } else {
                -1
            }
        },
        beatGroupSize = track.division.stepsPerBeat,
        interactive = canInteract,
        dimmed = dimmed,
        reserveCornerHandles = true,
        onToggleCell = { _, c, newCell ->
            val tick = c * ticksPerStep
            val old = data?.cellsByTick?.get(tick)
            postCommand(EditRhythmTrackCellsCommand(track, section, listOf(RhythmTrackCellEdit(tick, old, newCell))))
        },
        onValueDragPreview = { _, c, newCell ->
            val tick = c * ticksPerStep
            track.timeline.runOnEngine {
                val targetData = (section.data as? RhythmSectionData) ?: RhythmSectionData().also { section.data = it }
                targetData.setCell(tick, newCell)
                track.notifyCellChanged()
            }
        },
        onValueDragCommit = { _, c, initialCell, finalCell ->
            val tick = c * ticksPerStep
            postCommand(EditRhythmTrackCellsCommand(track, section, listOf(RhythmTrackCellEdit(tick, initialCell, finalCell))))
        },
        onPaintSweepCommit = { edits ->
            val trackEdits = edits.map { e ->
                val tick = e.col * ticksPerStep
                RhythmTrackCellEdit(tick, e.oldCell, e.newCell)
            }
            postCommand(EditRhythmTrackCellsCommand(track, section, trackEdits))
        },
        modifier = modifier
    )
}

/**
 * Compact settings popup opened from a BeatLine [RhythmTrack] header gear button.
 */
@Composable
fun RhythmTrackSettingsPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    track: RhythmTrack,
    state: GraphState
) {
    val cfg = track.rowConfig
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        Column(
            modifier = Modifier
                .width(240.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Grid Division", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF37474F))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                GridDivision.entries.forEach { div ->
                    val selected = track.division == div
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (selected) Color(0xFF1976D2) else Color(0xFFE0E0E0),
                                RoundedCornerShape(3.dp)
                            )
                            .clickable {
                                track.timeline.runOnEngine {
                                    track.division = div
                                    track.notifyCellChanged()
                                }
                                FileState.markDirty()
                            }
                            .padding(vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CenteredBadgeText(
                            text = div.label.removePrefix("beat").ifEmpty { "1" },
                            fontSize = 9.sp,
                            color = if (selected) Color.White else Color.Black
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = Color(0xFFE0E0E0))

            Text("Output Mode", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF37474F))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GridOutputMode.entries.forEach { mode ->
                    val selected = cfg.outputMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) modeAccentColor(mode).copy(alpha = 0.2f) else Color(0xFFF5F5F5),
                                RoundedCornerShape(3.dp)
                            )
                            .border(
                                width = if (selected) 1.dp else 0.5.dp,
                                color = if (selected) modeAccentColor(mode) else Color(0xFFBDBDBD),
                                shape = RoundedCornerShape(3.dp)
                            )
                            .clickable {
                                val cmd = ChangeRhythmTrackModeCommand(track, state, mode)
                                val e = state.engine
                                if (e != null) e.post(cmd) else cmd.execute()
                                FileState.markDirty()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(mode.displayName, fontSize = 11.sp, color = Color.Black)
                        Text(
                            mode.shortTag,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = modeAccentColor(mode)
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = Color(0xFFE0E0E0))

            when (cfg.outputMode) {
                GridOutputMode.RHYTHM -> {
                    SettingNumberRow("Pitch:", cfg.defaultPitch, 0.0, 127.0) { v ->
                        track.timeline.runOnEngine { cfg.defaultPitch = v.roundToInt().toDouble() }
                        FileState.markDirty()
                    }
                    SettingNumberRow("Gate %:", cfg.noteGateFraction * 100.0, 5.0, 100.0) { v ->
                        track.timeline.runOnEngine { cfg.noteGateFraction = (v / 100.0).coerceIn(0.05, 1.0) }
                        FileState.markDirty()
                    }
                }
                GridOutputMode.MELODY -> {
                    SettingNumberRow("Min Pitch:", cfg.minPitch, 0.0, 127.0) { v ->
                        track.timeline.runOnEngine { cfg.minPitch = v.roundToInt().toDouble().coerceIn(0.0, 127.0) }
                        FileState.markDirty()
                    }
                    SettingNumberRow("Max Pitch:", cfg.maxPitch, 0.0, 127.0) { v ->
                        track.timeline.runOnEngine { cfg.maxPitch = v.roundToInt().toDouble().coerceIn(0.0, 127.0) }
                        FileState.markDirty()
                    }
                    SettingNumberRow("Velocity:", cfg.defaultVelocity, 0.05, 1.0) { v ->
                        track.timeline.runOnEngine { cfg.defaultVelocity = v.coerceIn(0.05, 1.0) }
                        FileState.markDirty()
                    }
                    SettingNumberRow("Gate %:", cfg.noteGateFraction * 100.0, 5.0, 100.0) { v ->
                        track.timeline.runOnEngine { cfg.noteGateFraction = (v / 100.0).coerceIn(0.05, 1.0) }
                        FileState.markDirty()
                    }
                }
                GridOutputMode.CONTROL -> {
                    SettingNumberRow("CC #:", cfg.ccNumber.toDouble(), 0.0, 127.0) { v ->
                        track.timeline.runOnEngine { cfg.ccNumber = v.roundToInt().coerceIn(0, 127) }
                        FileState.markDirty()
                    }
                }
                GridOutputMode.RAW_VALUE -> {
                    SettingNumberRow("Min:", cfg.minValue, -1e9, 1e9) { v ->
                        track.timeline.runOnEngine { cfg.minValue = v }
                        FileState.markDirty()
                    }
                    SettingNumberRow("Max:", cfg.maxValue, -1e9, 1e9) { v ->
                        track.timeline.runOnEngine { cfg.maxValue = v }
                        FileState.markDirty()
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                                Checkbox(
                                    checked = cfg.isInteger,
                                    onCheckedChange = { checked ->
                                        track.timeline.runOnEngine { cfg.isInteger = checked }
                                        FileState.markDirty()
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Int", fontSize = 11.sp, color = Color.Black)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                                Checkbox(
                                    checked = cfg.isExponential,
                                    onCheckedChange = { checked ->
                                        track.timeline.runOnEngine { cfg.isExponential = checked }
                                        FileState.markDirty()
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Exp", fontSize = 11.sp, color = Color.Black)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingNumberRow(
    label: String,
    value: Double,
    min: Double,
    max: Double,
    onCommit: (Double) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 11.sp, color = Color(0xFF444444))
        NumberField(
            value = value,
            onCommit = { v -> onCommit(v.coerceIn(min, max)) },
            modifier = Modifier.width(80.dp)
        )
    }
}

/**
 * Expanded MDI editor window for a BeatLine [RhythmTrack] section (opened on double-clicking
 * a section header or when zoomed out).
 */
@Composable
fun RhythmSectionEditor(
    section: TrackSection,
    track: RhythmTrack,
    state: GraphState,
    modifier: Modifier = Modifier
) {
    val data = (section.data as? RhythmSectionData) ?: remember(section) {
        RhythmSectionData().also { section.data = it }
    }
    val steps = track.stepCountFor(section)
    val ticksPerStep = track.division.ticksPerStep
    val cfg = track.rowConfig

    fun postCommand(cmd: SyntonaCommand) {
        val e = state.engine
        if (e != null) e.post(cmd) else cmd.execute()
        FileState.markDirty()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF1E1E1E))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${track.name} : ${section.name.ifEmpty { "Sec ${section.id + 1}" }}",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Box(
                    modifier = Modifier
                        .background(modeAccentColor(cfg.outputMode).copy(alpha = 0.25f), RoundedCornerShape(3.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${cfg.outputMode.displayName} • ${track.division.label} • $steps steps",
                        color = Color.White,
                        fontSize = 10.sp
                    )
                }
            }

            Box(
                modifier = Modifier
                    .background(Color(0xFF333333), RoundedCornerShape(3.dp))
                    .clickable {
                        val edits = (0 until steps).mapNotNull { c ->
                            val tick = c * ticksPerStep
                            val old = data.cellsByTick[tick] ?: return@mapNotNull null
                            if (!old.enabled) null
                            else RhythmTrackCellEdit(tick, old, old.copy(enabled = false))
                        }
                        if (edits.isNotEmpty()) {
                            postCommand(EditRhythmTrackCellsCommand(track, section, edits))
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text("Clear", color = Color(0xFFFF8A80), fontSize = 11.sp)
            }
        }

        RhythmGridView(
            rows = 1,
            cols = steps,
            rowConfigAt = { cfg },
            cellAt = { _, c -> data.getCell(c * ticksPerStep, cfg) },
            activeColumnProvider = {
                if (track.activeSectionId == section.id) track.activeStepIndex else -1
            },
            beatGroupSize = track.division.stepsPerBeat,
            interactive = true,
            onToggleCell = { _, c, newCell ->
                val tick = c * ticksPerStep
                val old = data.cellsByTick[tick]
                postCommand(
                    EditRhythmTrackCellsCommand(
                        track = track,
                        section = section,
                        edits = listOf(RhythmTrackCellEdit(tick, old, newCell))
                    )
                )
            },
            onValueDragPreview = { _, c, newCell ->
                val tick = c * ticksPerStep
                track.timeline.runOnEngine {
                    data.setCell(tick, newCell)
                    track.notifyCellChanged()
                }
            },
            onValueDragCommit = { _, c, initialCell, finalCell ->
                val tick = c * ticksPerStep
                postCommand(
                    EditRhythmTrackCellsCommand(
                        track = track,
                        section = section,
                        edits = listOf(RhythmTrackCellEdit(tick, initialCell, finalCell))
                    )
                )
            },
            onPaintSweepCommit = { edits ->
                val trackEdits = edits.map { e ->
                    val tick = e.col * ticksPerStep
                    RhythmTrackCellEdit(tick, e.oldCell, e.newCell)
                }
                postCommand(EditRhythmTrackCellsCommand(track, section, trackEdits))
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF141414), RoundedCornerShape(4.dp))
                .border(1.dp, Color(0xFF333333), RoundedCornerShape(4.dp))
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Tap: toggle step  •  Drag Up/Down: edit value  •  Drag Left/Right: paint steps",
                color = Color.Gray,
                fontSize = 10.sp
            )
            Text(
                text = "Dur: ${formatGridNumber(section.duration)} beats",
                color = Color.Gray,
                fontSize = 10.sp
            )
        }
    }
}
