package com.syntona.dataflow.editor

import androidx.compose.ui.input.pointer.PointerIcon
import com.syntona.dataflow.score.NoteDuration

expect fun resizeCornerCursor(): PointerIcon

expect fun resizeHorizontalCursor(): PointerIcon

expect fun moveCursor(): PointerIcon

expect fun crosshairCursor(): PointerIcon

expect fun repeatCursor(): PointerIcon

expect fun sectionResizeCursor(): PointerIcon

expect fun scoreSymbolCursor(
    duration: NoteDuration,
    isRest: Boolean,
    isDotted: Boolean = false,
    isDarkMode: Boolean,
    tupletText: String? = null,
): PointerIcon

expect fun scoreDynamicCursor(
    label: String,
    isDarkMode: Boolean,
): PointerIcon

expect fun scoreBeamCursor(
    isDarkMode: Boolean,
): PointerIcon

expect fun scoreTieCursor(
    isDarkMode: Boolean,
): PointerIcon

/** Escapes XML special characters before interpolating text into SVG markup. */
internal fun escapeSvgXmlText(text: String): String = buildString(text.length) {
    for (ch in text) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }
}

/**
 * Percent-encodes an SVG document for safe embedding inside CSS `url("data:image/svg+xml,...")`.
 * Leaves only unreserved URL characters and safe path/punctuation separators unencoded; encodes
 * `#`, `%`, `<`, `>`, quotes, parentheses, backslashes, `?`, `&`, whitespace, and non-ASCII UTF-8 bytes.
 */
internal fun encodeSvgForCssDataUri(svg: String): String {
    val bytes = svg.encodeToByteArray()
    val hex = "0123456789ABCDEF"
    return buildString(bytes.size) {
        for (raw in bytes) {
            val b = raw.toInt() and 0xFF
            val ch = b.toChar()
            val safe = ch in 'A'..'Z' ||
                ch in 'a'..'z' ||
                ch in '0'..'9' ||
                ch == '-' || ch == '_' || ch == '.' || ch == '~' ||
                ch == ':' || ch == '/' || ch == '=' || ch == ',' || ch == ';'
            if (safe) {
                append(ch)
            } else {
                append('%')
                append(hex[b ushr 4])
                append(hex[b and 0x0F])
            }
        }
    }
}
