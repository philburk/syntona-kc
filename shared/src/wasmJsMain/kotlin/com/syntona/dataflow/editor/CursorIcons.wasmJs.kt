package com.syntona.dataflow.editor

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.fromKeyword
import com.syntona.dataflow.score.NoteDuration

@OptIn(ExperimentalComposeUiApi::class)
actual fun resizeCornerCursor(): PointerIcon = PointerIcon.fromKeyword("se-resize")

@OptIn(ExperimentalComposeUiApi::class)
actual fun resizeHorizontalCursor(): PointerIcon = PointerIcon.fromKeyword("ew-resize")

@OptIn(ExperimentalComposeUiApi::class)
actual fun moveCursor(): PointerIcon = PointerIcon.fromKeyword("move")

@OptIn(ExperimentalComposeUiApi::class)
actual fun crosshairCursor(): PointerIcon = PointerIcon.fromKeyword("crosshair")

private data class WasmCursorKey(
    val duration: NoteDuration,
    val isRest: Boolean,
    val isDotted: Boolean,
    val isDarkMode: Boolean,
    val tupletText: String? = null,
)

private val wasmScoreCursorCache = mutableMapOf<WasmCursorKey, PointerIcon>()

@OptIn(ExperimentalComposeUiApi::class)
actual fun scoreSymbolCursor(
    duration: NoteDuration,
    isRest: Boolean,
    isDotted: Boolean,
    isDarkMode: Boolean,
    tupletText: String?,
): PointerIcon {
    val key = WasmCursorKey(duration, isRest, isDotted, isDarkMode, tupletText)
    wasmScoreCursorCache[key]?.let { return it }
    val fg = if (isDarkMode) "#F8FAFC" else "#111827"
    val halo = if (isDarkMode) "#0F172A" else "#FFFFFF"
    val tupletFg = if (isDarkMode) "#FF9800" else "#E65100"
    val body = svgSymbolBody(duration, isRest, isDotted, fg, halo) +
        if (!tupletText.isNullOrEmpty()) {
            val fs = if (tupletText.length >= 3) 9 else 11
            val escaped = escapeSvgXmlText(tupletText)
            "<text x='30' y='11' text-anchor='end' font-family='serif' font-weight='bold' font-style='italic' font-size='$fs' stroke='$halo' stroke-width='2.4' paint-order='stroke' fill='$tupletFg'>$escaped</text>"
        } else {
            ""
        }
    val svg = "<svg xmlns='http://www.w3.org/2000/svg' width='32' height='32' viewBox='0 0 32 32'>$body</svg>"
    val encoded = encodeSvgForCssDataUri(svg)
    val (hotX, hotY) = if (isRest) 16 to 16 else 10 to 23
    val icon = PointerIcon.fromKeyword("url(\"data:image/svg+xml,$encoded\") $hotX $hotY, crosshair")
    wasmScoreCursorCache[key] = icon
    return icon
}

private fun svgSymbolBody(
    duration: NoteDuration,
    isRest: Boolean,
    isDotted: Boolean,
    fg: String,
    halo: String,
): String {
    if (!isRest) {
        val sb = StringBuilder()
        val head = if (duration == NoteDuration.WHOLE) {
            "<ellipse cx='10' cy='23' rx='5.5' ry='3.5' fill='none' stroke-width='2.2'/>"
        } else if (duration == NoteDuration.HALF) {
            "<ellipse cx='10' cy='23' rx='4.8' ry='3.3' transform='rotate(-20 10 23)' fill='none' stroke-width='2'/>"
        } else {
            "<ellipse cx='10' cy='23' rx='4.8' ry='3.3' transform='rotate(-20 10 23)'/>"
        }
        val stemTop = if (duration.flagCount >= 3) 4 else 5
        val stem = if (duration.hasStem) {
            "<line x1='14' y1='22' x2='14' y2='$stemTop' stroke-width='1.8' stroke-linecap='round'/>"
        } else {
            ""
        }
        val flags = buildString {
            for (i in 0 until duration.flagCount) {
                val fy = stemTop + i * 4
                append("<path d='M14,$fy C19,${fy + 1.5} 20.5,${fy + 5.5} 17.5,${fy + 8.5}' fill='none' stroke-width='1.8' stroke-linecap='round'/>")
            }
        }
        val dot = if (isDotted) "<circle cx='19.5' cy='22.5' r='2'/>" else ""
        sb.append("<g stroke='$halo' fill='$halo' stroke-width='3.8'>$head$stem$flags$dot</g>")
        sb.append("<g stroke='$fg' fill='$fg'>$head$stem$flags$dot</g>")
        return sb.toString()
    } else {
        val inner = buildString {
            append(
                when (duration) {
                    NoteDuration.WHOLE ->
                        "<line x1='7' y1='13' x2='25' y2='13' stroke-width='1.5'/><rect x='11' y='13' width='10' height='4'/>"
                    NoteDuration.HALF ->
                        "<line x1='7' y1='18' x2='25' y2='18' stroke-width='1.5'/><rect x='11' y='14' width='10' height='4'/>"
                    NoteDuration.QUARTER ->
                        "<path d='M13,6 L18,12 L13.5,16.5 L18.5,22 C14.5,21.5 12.5,24.5 16.5,27' fill='none' stroke-width='2.3' stroke-linecap='round' stroke-linejoin='round'/>"
                    NoteDuration.EIGHTH, NoteDuration.SIXTEENTH, NoteDuration.THIRTY_SECOND -> buildString {
                        val count = duration.flagCount
                        val startY = if (count >= 3) 6 else 8
                        append("<line x1='18.5' y1='$startY' x2='13.5' y2='25' stroke-width='1.8' stroke-linecap='round'/>")
                        for (i in 0 until count) {
                            val by = startY + i * 4.5
                            val bx = 18.5 - i * 1.1
                            append("<path d='M$bx,$by C${bx - 4},${by + 2} ${bx - 6},${by + 1} ${bx - 6.5},${by - 0.5}' fill='none' stroke-width='1.8' stroke-linecap='round'/>")
                            append("<circle cx='${bx - 7.5}' cy='$by' r='2.1'/>")
                        }
                    }
                }
            )
            if (isDotted) {
                val (dotX, dotY) = when (duration) {
                    NoteDuration.WHOLE, NoteDuration.HALF -> 23.8 to 15.5
                    NoteDuration.QUARTER -> 22.5 to 15.0
                    else -> 22.5 to 14.5
                }
                append("<circle cx='$dotX' cy='$dotY' r='2'/>")
            }
        }
        return "<g stroke='$halo' fill='$halo' stroke-width='3.8'>$inner</g><g stroke='$fg' fill='$fg'>$inner</g>"
    }
}

private data class WasmDynamicCursorKey(
    val label: String,
    val isDarkMode: Boolean,
)

private val wasmDynamicCursorCache = mutableMapOf<WasmDynamicCursorKey, PointerIcon>()

@OptIn(ExperimentalComposeUiApi::class)
actual fun scoreDynamicCursor(
    label: String,
    isDarkMode: Boolean,
): PointerIcon {
    val key = WasmDynamicCursorKey(label, isDarkMode)
    wasmDynamicCursorCache[key]?.let { return it }

    val width = 36
    val height = 28
    val hotX = width / 2
    val hotY = height / 2
    val ink = if (isDarkMode) "#F8FAFC" else "#111827"
    val halo = if (isDarkMode) "#0F172A" else "#FFFFFF"
    val fontSize = when {
        label.length >= 4 -> 12
        label.length == 3 -> 14
        else -> 16
    }
    val escapedLabel = escapeSvgXmlText(label)
    val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="$width" height="$height" viewBox="0 0 $width $height"><text x="$hotX" y="19" text-anchor="middle" font-family="Georgia,serif" font-style="italic" font-weight="bold" font-size="$fontSize" fill="$ink" stroke="$halo" stroke-width="2.5" paint-order="stroke">$escapedLabel</text></svg>"""
    val encoded = encodeSvgForCssDataUri(svg)
    val icon = PointerIcon.fromKeyword("url(\"data:image/svg+xml,$encoded\") $hotX $hotY, crosshair")
    wasmDynamicCursorCache[key] = icon
    return icon
}

private val wasmBeamCursorCache = mutableMapOf<Boolean, PointerIcon>()

@OptIn(ExperimentalComposeUiApi::class)
actual fun scoreBeamCursor(isDarkMode: Boolean): PointerIcon {
    wasmBeamCursorCache[isDarkMode]?.let { return it }
    val fg = if (isDarkMode) "#F8FAFC" else "#111827"
    val halo = if (isDarkMode) "#0F172A" else "#FFFFFF"
    val inner = "<ellipse cx='9' cy='23' rx='4.2' ry='2.9' transform='rotate(-20 9 23)'/>" +
        "<ellipse cx='21' cy='21' rx='4.2' ry='2.9' transform='rotate(-20 21 21)'/>" +
        "<line x1='12.5' y1='22' x2='12.5' y2='8' stroke-width='1.8'/>" +
        "<line x1='24.5' y1='20' x2='24.5' y2='6' stroke-width='1.8'/>" +
        "<polygon points='11.6,6.5 25.4,4.5 25.4,8.0 11.6,10.0'/>"
    val svg = "<svg xmlns='http://www.w3.org/2000/svg' width='32' height='32' viewBox='0 0 32 32'>" +
        "<g stroke='$halo' fill='$halo' stroke-width='3.2'>$inner</g>" +
        "<g stroke='$fg' fill='$fg'>$inner</g></svg>"
    val encoded = encodeSvgForCssDataUri(svg)
    val icon = PointerIcon.fromKeyword("url(\"data:image/svg+xml,$encoded\") 9 23, crosshair")
    wasmBeamCursorCache[isDarkMode] = icon
    return icon
}

private val wasmTieCursorCache = mutableMapOf<Boolean, PointerIcon>()

@OptIn(ExperimentalComposeUiApi::class)
actual fun scoreTieCursor(isDarkMode: Boolean): PointerIcon {
    wasmTieCursorCache[isDarkMode]?.let { return it }
    val fg = if (isDarkMode) "#F8FAFC" else "#111827"
    val halo = if (isDarkMode) "#0F172A" else "#FFFFFF"
    val inner = "<ellipse cx='9' cy='16' rx='4.0' ry='2.8' transform='rotate(-20 9 16)'/>" +
        "<ellipse cx='22' cy='16' rx='4.0' ry='2.8' transform='rotate(-20 22 16)'/>" +
        "<path d='M 9 20.5 C 12.5 27 18.5 27 22 20.5' fill='none' stroke-width='2.2' stroke-linecap='round'/>"
    val svg = "<svg xmlns='http://www.w3.org/2000/svg' width='32' height='32' viewBox='0 0 32 32'>" +
        "<g stroke='$halo' fill='$halo' stroke-width='3.2'>$inner</g>" +
        "<g stroke='$fg' fill='$fg'>$inner</g></svg>"
    val encoded = encodeSvgForCssDataUri(svg)
    val icon = PointerIcon.fromKeyword("url(\"data:image/svg+xml,$encoded\") 9 16, crosshair")
    wasmTieCursorCache[isDarkMode] = icon
    return icon
}

private var wasmRepeatCursor: PointerIcon? = null
private var wasmSectionResizeCursor: PointerIcon? = null

@OptIn(ExperimentalComposeUiApi::class)
actual fun repeatCursor(): PointerIcon {
    wasmRepeatCursor?.let { return it }
    val inner = "<path d='M15,9 A7,7 0 1,1 8.4,18.2' fill='none' stroke-width='2.2' stroke-linecap='round'/>" +
        "<polygon points='21,9 14.5,4.8 14.5,13.2'/>"
    val svg = "<svg xmlns='http://www.w3.org/2000/svg' width='32' height='32' viewBox='0 0 32 32'>" +
        "<g stroke='#0F172A' fill='#0F172A' stroke-width='3.6'>$inner</g>" +
        "<g stroke='#F8FAFC' fill='#F8FAFC'>$inner</g></svg>"
    val encoded = encodeSvgForCssDataUri(svg)
    val icon = PointerIcon.fromKeyword("url(\"data:image/svg+xml,$encoded\") 16 16, ew-resize")
    wasmRepeatCursor = icon
    return icon
}

@OptIn(ExperimentalComposeUiApi::class)
actual fun sectionResizeCursor(): PointerIcon {
    wasmSectionResizeCursor?.let { return it }
    val inner = "<line x1='23' y1='7' x2='23' y2='25' stroke-width='2.2' stroke-linecap='round'/>" +
        "<line x1='6' y1='16' x2='15' y2='16' stroke-width='2.2' stroke-linecap='round'/>" +
        "<polygon points='20.5,16 13,10.5 13,21.5'/>"
    val svg = "<svg xmlns='http://www.w3.org/2000/svg' width='32' height='32' viewBox='0 0 32 32'>" +
        "<g stroke='#0F172A' fill='#0F172A' stroke-width='3.6'>$inner</g>" +
        "<g stroke='#F8FAFC' fill='#F8FAFC'>$inner</g></svg>"
    val encoded = encodeSvgForCssDataUri(svg)
    val icon = PointerIcon.fromKeyword("url(\"data:image/svg+xml,$encoded\") 16 16, ew-resize")
    wasmSectionResizeCursor = icon
    return icon
}
