package com.syntona

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UrlNavigationTest {

    private val mockFilesIndex = setOf(
        "examples/drum_rhythm.sntn",
        "tutorials/01_tour/01_sawtooth_modulation.sntn",
        "help/music/input/keyboard13.sntn",
        "lineIn.sntn"
    )

    @Test
    fun testValidPathsAccepted() {
        assertEquals(
            "examples/drum_rhythm.sntn",
            sanitizeAndValidateResourcePath("examples/drum_rhythm.sntn", mockFilesIndex)
        )
        assertEquals(
            "tutorials/01_tour/01_sawtooth_modulation.sntn",
            sanitizeAndValidateResourcePath("tutorials/01_tour/01_sawtooth_modulation.sntn", mockFilesIndex)
        )
        assertEquals(
            "help/music/input/keyboard13.sntn",
            sanitizeAndValidateResourcePath("help/music/input/keyboard13.sntn", mockFilesIndex)
        )
    }

    @Test
    fun testDirectoryTraversalRejected() {
        assertEquals(
            null,
            sanitizeAndValidateResourcePath("../../etc/passwd", mockFilesIndex)
        )
        assertEquals(
            null,
            sanitizeAndValidateResourcePath("examples/../etc/passwd", mockFilesIndex)
        )
    }

    @Test
    fun testProtocolSchemesAndAbsolutePathsRejected() {
        assertEquals(
            null,
            sanitizeAndValidateResourcePath("http://evil.com/drum.sntn", mockFilesIndex)
        )
        assertEquals(
            null,
            sanitizeAndValidateResourcePath("/examples/drum_rhythm.sntn", mockFilesIndex)
        )
        assertEquals(
            null,
            sanitizeAndValidateResourcePath("javascript:alert(1)", mockFilesIndex)
        )
    }

    @Test
    fun testUnindexedFilesRejected() {
        assertEquals(
            null,
            sanitizeAndValidateResourcePath("examples/unknown.sntn", mockFilesIndex)
        )
    }

    @Test
    fun testBase64UrlPayloadValidation() {
        assertTrue(isValidBase64UrlPayload("SGVsbG8"))
        assertTrue(isValidBase64UrlPayload("abc-_09"))

        assertFalse(isValidBase64UrlPayload(""))
        // Base64 strings cannot have length % 4 == 1
        assertFalse(isValidBase64UrlPayload("a"))
        assertFalse(isValidBase64UrlPayload("abcde"))
        // Non-base64url characters rejected
        assertFalse(isValidBase64UrlPayload("ab+c"))
        assertFalse(isValidBase64UrlPayload("ab/c"))
        assertFalse(isValidBase64UrlPayload("ab=="))
        assertFalse(isValidBase64UrlPayload("ab!c"))
        assertFalse(isValidBase64UrlPayload("ab c"))
        // Oversized payloads rejected
        assertFalse(isValidBase64UrlPayload("abcd".repeat(3), maxChars = 8))
    }

    @Test
    fun testExternalUrlValidation() {
        assertTrue(isAllowedExternalUrl("https://softsynth.com/syntona"))
        assertTrue(isAllowedExternalUrl("HTTP://example.com/path?x=1"))

        assertFalse(isAllowedExternalUrl(""))
        assertFalse(isAllowedExternalUrl("   "))
        assertFalse(isAllowedExternalUrl("javascript:alert(1)"))
        assertFalse(isAllowedExternalUrl("file:///etc/passwd"))
        assertFalse(isAllowedExternalUrl("data:text/html,<script>alert(1)</script>"))
        assertFalse(isAllowedExternalUrl("https://example.com/\nfoo"))
        assertFalse(isAllowedExternalUrl("https://"))
        assertFalse(isAllowedExternalUrl("https:///etc/passwd"))
        assertFalse(isAllowedExternalUrl("http://?q=1"))
        assertFalse(isAllowedExternalUrl("https://example.com/a b"))
        assertFalse(isAllowedExternalUrl("-a Calculator"))
        assertFalse(isAllowedExternalUrl("https://example.com/\u007F"))
    }
}
