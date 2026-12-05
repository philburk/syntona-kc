package com.syntona

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class UrlNavigationJvmTest {

    @Test
    fun buildBrowserCommandUsesEndOfOptionsOnMacAndRejectsUnsafeUrls() {
        assertContentEquals(
            arrayOf("open", "--", "https://softsynth.com/syntona"),
            buildBrowserCommand("https://softsynth.com/syntona", "Mac OS X")
        )
        assertContentEquals(
            arrayOf("xdg-open", "https://softsynth.com/syntona"),
            buildBrowserCommand("  https://softsynth.com/syntona  ", "Linux")
        )
        assertContentEquals(
            arrayOf("rundll32", "url.dll,FileProtocolHandler", "https://softsynth.com/syntona"),
            buildBrowserCommand("https://softsynth.com/syntona", "Windows 11")
        )

        assertNull(buildBrowserCommand("file:///etc/passwd", "Mac OS X"))
        assertNull(buildBrowserCommand("javascript:alert(1)", "Mac OS X"))
        assertNull(buildBrowserCommand("-a Calculator", "Mac OS X"))
        assertNull(buildBrowserCommand("https://", "Mac OS X"))
        assertNull(buildBrowserCommand("https://example.com/with space", "Mac OS X"))
        assertNull(buildBrowserCommand("https://example.com/\u0007bell", "Mac OS X"))
        assertNull(buildBrowserCommand("https://example.com/\u007Fdel", "Mac OS X"))
    }
}
