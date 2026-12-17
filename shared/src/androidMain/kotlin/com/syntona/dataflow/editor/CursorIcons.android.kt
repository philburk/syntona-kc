package com.syntona.dataflow.editor

import androidx.compose.ui.input.pointer.PointerIcon
import com.syntona.dataflow.score.NoteDuration
import android.view.PointerIcon as AndroidPointerIcon

actual fun resizeCornerCursor(): PointerIcon = PointerIcon(AndroidPointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW)

actual fun resizeHorizontalCursor(): PointerIcon = PointerIcon(AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)

actual fun moveCursor(): PointerIcon = PointerIcon(AndroidPointerIcon.TYPE_ALL_SCROLL)

actual fun crosshairCursor(): PointerIcon = PointerIcon.Crosshair

actual fun repeatCursor(): PointerIcon = PointerIcon(AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)

actual fun sectionResizeCursor(): PointerIcon = PointerIcon(AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW)

actual fun scoreSymbolCursor(
    duration: NoteDuration,
    isRest: Boolean,
    isDotted: Boolean,
    isDarkMode: Boolean,
    tupletText: String?,
): PointerIcon = PointerIcon.Crosshair

actual fun scoreDynamicCursor(
    label: String,
    isDarkMode: Boolean,
): PointerIcon = PointerIcon.Crosshair

actual fun scoreBeamCursor(
    isDarkMode: Boolean,
): PointerIcon = PointerIcon.Crosshair

actual fun scoreTieCursor(
    isDarkMode: Boolean,
): PointerIcon = PointerIcon.Crosshair
