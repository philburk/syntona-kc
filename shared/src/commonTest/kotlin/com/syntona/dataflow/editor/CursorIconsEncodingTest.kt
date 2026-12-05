package com.syntona.dataflow.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CursorIconsEncodingTest {

    @Test
    fun escapeSvgXmlTextEscapesAllXmlMetacharacters() {
        assertEquals(
            "&lt;b&gt;a &amp; &quot;b&quot; &apos;c&apos;&lt;/b&gt;",
            escapeSvgXmlText("<b>a & \"b\" 'c'</b>")
        )
    }

    @Test
    fun encodeSvgForCssDataUriPercentEncodesUnsafeCharsAndUtf8() {
        val raw = "<svg color='#112233' title=\"100% (a\\b)?&x\">mf\u00b7</svg>"
        val encoded = encodeSvgForCssDataUri(raw)

        for (forbidden in listOf("#", "<", ">", "\"", "'", "(", ")", "\\", "?", "&", " ", "\n")) {
            assertFalse(encoded.contains(forbidden), "Expected $forbidden to be percent-encoded in $encoded")
        }
        assertFalse(Regex("%(?![0-9A-F]{2})").containsMatchIn(encoded), "Raw '%' should be encoded in $encoded")
        assertTrue(encoded.contains("%23112233"))
        assertTrue(encoded.contains("100%25"))
        // U+00B7 UTF-8 bytes are C2 B7
        assertTrue(encoded.contains("%C2%B7"))
    }
}
