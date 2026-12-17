package com.syntona.dataflow.editor

import com.syntona.dataflow.score.NoteDuration
import kotlin.test.Test
import kotlin.test.assertNotNull

class CursorIconsJvmTest {

    @Test
    fun scoreCursorsNeverThrowAndHandleLargeVariety() {
        for (duration in NoteDuration.entries) {
            assertNotNull(scoreSymbolCursor(duration, isRest = false, isDotted = false, isDarkMode = true, tupletText = null))
            assertNotNull(scoreSymbolCursor(duration, isRest = true, isDotted = true, isDarkMode = false, tupletText = "3:2"))
        }
        assertNotNull(scoreBeamCursor(isDarkMode = true))
        assertNotNull(scoreBeamCursor(isDarkMode = false))
        assertNotNull(scoreTieCursor(isDarkMode = true))
        assertNotNull(scoreTieCursor(isDarkMode = false))
        assertNotNull(repeatCursor())
        assertNotNull(sectionResizeCursor())

        // Exceed cache capacity (128) to exercise bounded eviction without throwing
        for (i in 0 until 160) {
            assertNotNull(scoreDynamicCursor("d$i", isDarkMode = i % 2 == 0))
        }
    }
}
