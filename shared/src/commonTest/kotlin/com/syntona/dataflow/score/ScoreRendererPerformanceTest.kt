package com.syntona.dataflow.score

import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScoreRendererPerformanceTest {

    private class RecordingTarget : ScoreDrawTarget {
        data class LineCall(val x1: Float, val y1: Float, val x2: Float, val y2: Float)
        data class BezierCall(val x0: Float, val y0: Float, val x3: Float, val y3: Float)
        data class GlyphCall(val glyph: String, val x: Float, val baselineY: Float)
        data class TextCall(val text: String, val x: Float, val baselineY: Float)

        val lines = mutableListOf<LineCall>()
        val rects = mutableListOf<Float>()
        val beziers = mutableListOf<BezierCall>()
        val glyphs = mutableListOf<GlyphCall>()
        val texts = mutableListOf<TextCall>()
        val beams = mutableListOf<Float>()
        var measureGlyphWidthCalls = 0

        override fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, strokeWidth: Float, color: Color) {
            lines.add(LineCall(x1, y1, x2, y2))
        }

        override fun fillRect(x: Float, y: Float, width: Float, height: Float, color: Color) {
            rects.add(x)
        }

        override fun drawCubicBezier(
            x0: Float,
            y0: Float,
            cx1: Float,
            cy1: Float,
            cx2: Float,
            cy2: Float,
            x3: Float,
            y3: Float,
            strokeWidth: Float,
            color: Color,
        ) {
            beziers.add(BezierCall(x0, y0, x3, y3))
        }

        override fun drawGlyph(glyph: String, x: Float, baselineY: Float, fontSizePx: Float, color: Color) {
            glyphs.add(GlyphCall(glyph, x, baselineY))
        }

        override fun drawText(
            text: String,
            x: Float,
            baselineY: Float,
            fontSizePx: Float,
            color: Color,
            italic: Boolean,
            bold: Boolean,
        ) {
            texts.add(TextCall(text, x, baselineY))
        }

        override fun measureGlyphWidth(glyph: String, fontSizePx: Float): Float {
            measureGlyphWidthCalls++
            return fontSizePx * 0.35f
        }

        override fun drawBeamSegment(x1: Float, y1: Float, x2: Float, y2: Float, heightPx: Float, color: Color) {
            beams.add(x1)
        }
    }

    private fun quarterNotes(count: Int = 4, tieLast: Boolean = false): List<ScoreItem> =
        (0 until count).map { idx ->
            ScoreItem.Note(
                pitch = SpelledPitch(NoteLetter.values()[idx % 7], 0, 4),
                duration = NoteDuration.QUARTER,
                isTiedToNext = tieLast && idx == count - 1,
            )
        }

    private fun buildScore(measureCount: Int): ScoreData {
        val score = ScoreData()
        val measures = (0 until measureCount).map { idx ->
            ScoreMeasure(
                number = idx + 1,
                items = quarterNotes(),
                dynamics = when (idx) {
                    0 -> mapOf(0 to ScoreDynamicMarking(DynamicMark.PP))
                    19 -> mapOf(0 to ScoreDynamicMarking(DynamicMark.MF))
                    measureCount - 1 -> mapOf(0 to ScoreDynamicMarking(DynamicMark.FF))
                    else -> emptyMap()
                },
                techniques = when (idx) {
                    0, 19, measureCount - 1 -> mapOf(0 to ScoreTechniqueMarking(ScoreTechniqueMark.PIZZICATO))
                    else -> emptyMap()
                },
                tempo = when (idx) {
                    0 -> ScoreTempoMarking(bpm = 77.0)
                    19 -> ScoreTempoMarking(bpm = 111.0)
                    measureCount - 1 -> ScoreTempoMarking(bpm = 155.0)
                    else -> null
                },
            )
        }
        score.replaceMeasures(measures)
        return score
    }

    @Test
    fun testRenderWithPrecomputedLayoutSkipsLayoutComputation() {
        val score = buildScore(12)
        val colors = ScoreRenderColors.forTheme(darkMode = false)

        val uncachedTarget = RecordingTarget()
        ScoreRenderer.render(
            score = score,
            target = uncachedTarget,
            staffSpacePx = 10f,
            minWidthPx = 600f,
            colors = colors,
        )
        assertTrue(uncachedTarget.measureGlyphWidthCalls > 0)

        val layout = ScoreRenderer.computeLayout(score, staffSpacePx = 10f, minWidthPx = 600f) { _, fs -> fs * 0.35f }
        val cachedTarget = RecordingTarget()
        val returnedLayout = ScoreRenderer.render(
            score = score,
            target = cachedTarget,
            staffSpacePx = 10f,
            minWidthPx = 600f,
            colors = colors,
            precomputedLayout = layout,
        )

        assertSame(layout, returnedLayout)
        assertEquals(0, cachedTarget.measureGlyphWidthCalls)
        assertEquals(uncachedTarget.glyphs, cachedTarget.glyphs)
        assertEquals(uncachedTarget.texts, cachedTarget.texts)
        assertEquals(uncachedTarget.lines, cachedTarget.lines)
    }

    @Test
    fun testVisibleMeasureRangeBinarySearch() {
        assertEquals(IntRange.EMPTY, ScoreRenderer.visibleMeasureRange(emptyList(), 0f, 500f))

        val score = buildScore(25)
        val layout = ScoreRenderer.computeLayout(score, staffSpacePx = 10f, minWidthPx = 600f) { _, fs -> fs * 0.35f }
        val measures = layout.placedMeasures

        assertEquals(0..measures.lastIndex, ScoreRenderer.visibleMeasureRange(measures, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY))
        assertEquals(IntRange.EMPTY, ScoreRenderer.visibleMeasureRange(measures, Float.NEGATIVE_INFINITY, measures[0].startX - 1f))
        assertEquals(IntRange.EMPTY, ScoreRenderer.visibleMeasureRange(measures, measures.last().barlineX + 1f, Float.POSITIVE_INFINITY))

        for ((l, r) in listOf(
            0f to measures[2].barlineX,
            measures[5].startX to measures[9].barlineX,
            measures[18].barlineX to measures[24].barlineX,
        )) {
            val expectedIndices = measures.indices.filter { i ->
                val left = if (i == 0) measures[0].startX else measures[i - 1].barlineX
                measures[i].barlineX >= l && left <= r
            }
            val expectedRange = if (expectedIndices.isEmpty()) IntRange.EMPTY else expectedIndices.first()..expectedIndices.last()
            assertEquals(expectedRange, ScoreRenderer.visibleMeasureRange(measures, l, r))
        }
    }

    @Test
    fun testViewportCullingSkipsOffscreenMeasuresAndKeepsVisibleOnes() {
        val score = buildScore(40)
        val colors = ScoreRenderColors.forTheme(darkMode = false)
        val sp = 10f
        val layout = ScoreRenderer.computeLayout(score, staffSpacePx = sp, minWidthPx = 600f) { _, fs -> fs * 0.35f }

        val fullTarget = RecordingTarget()
        ScoreRenderer.render(
            score = score,
            target = fullTarget,
            staffSpacePx = sp,
            minWidthPx = 600f,
            colors = colors,
            precomputedLayout = layout,
        )

        val pm20 = layout.placedMeasures[19]
        val vpLeft = pm20.startX
        val vpRight = pm20.barlineX
        val cullMargin = max(sp * 12f, 120f)
        val cullLeft = vpLeft - cullMargin
        val cullRight = vpRight + cullMargin

        val culledTarget = RecordingTarget()
        ScoreRenderer.render(
            score = score,
            target = culledTarget,
            staffSpacePx = sp,
            minWidthPx = 600f,
            colors = colors,
            precomputedLayout = layout,
            viewportLeftPx = vpLeft,
            viewportRightPx = vpRight,
        )

        assertTrue(
            culledTarget.glyphs.size < fullTarget.glyphs.size / 3,
            "Expected viewport culling to drop >2/3 of glyphs, got ${culledTarget.glyphs.size} vs ${fullTarget.glyphs.size}",
        )
        val drawnTexts = culledTarget.texts.map { it.text }.toSet()
        assertTrue("20" in drawnTexts, "Measure 20 number should be drawn: $drawnTexts")
        assertTrue(" = 111" in drawnTexts, "Measure 20 tempo should be drawn: $drawnTexts")
        assertFalse("2" in drawnTexts, "Off-screen measure 2 number should be culled")
        assertFalse("40" in drawnTexts, "Off-screen measure 40 number should be culled")
        assertFalse(" = 77" in drawnTexts, "Off-screen measure 1 tempo should be culled")
        assertFalse(" = 155" in drawnTexts, "Off-screen measure 40 tempo should be culled")
        assertFalse("Synth" in drawnTexts, "Off-screen left instrument header should be culled")

        val staffLineYs = (0..4).map { layout.staves.first().yForStep(it * 2) }.toSet()
        val staffLines = culledTarget.lines.filter { it.y1 == it.y2 && it.y1 in staffLineYs && (it.x2 - it.x1) > 100f }
        assertEquals(5, staffLines.size, "Expected 5 visible staff lines")
        for (line in staffLines) {
            assertEquals(cullLeft, line.x1, 0.5f)
            assertEquals(cullRight, line.x2, 0.5f)
        }
    }

    @Test
    fun testViewportCullingPreservesCrossBarlineTieEnteringFromLeft() {
        val c4Note = ScoreItem.Note(SpelledPitch(NoteLetter.C, 0, 4), NoteDuration.QUARTER)
        val tiedC4 = c4Note.copy(isTiedToNext = true)
        val score = ScoreData()
        val measures = listOf(
            ScoreMeasure(1, quarterNotes()),
            ScoreMeasure(2, listOf(c4Note, c4Note, c4Note, tiedC4)),
            ScoreMeasure(
                number = 3,
                items = listOf(c4Note, c4Note, c4Note),
                keySignature = KeySignature.E_MAJOR,
                timeSignature = TimeSignature.THREE_FOUR,
            ),
            ScoreMeasure(4, quarterNotes()),
        )
        score.replaceMeasures(measures)
        val sp = 10f
        val layout = ScoreRenderer.computeLayout(score, staffSpacePx = sp, minWidthPx = 600f) { _, fs -> fs * 0.35f }
        val pm2 = layout.placedMeasures[1]
        val pm3 = layout.placedMeasures[2]
        val cullMargin = max(sp * 12f, 120f)
        // Put cullLeft right past measure 2's barline so measure 2 itself is excluded from measureRange,
        // while measure 3's first note (shifted right by E major key + 3/4 time changes) stays >= cullLeft.
        val vpLeft = pm2.barlineX + cullMargin + 5f
        val vpRight = vpLeft + 400f
        val cullLeft = vpLeft - cullMargin
        val visibleRange = ScoreRenderer.visibleMeasureRange(layout.placedMeasures, cullLeft, vpRight + cullMargin)
        assertEquals(2, visibleRange.first, "Measure 2 (index 1) should be left of cullLeft")
        assertTrue(pm3.items.first().x > cullLeft, "Expected measure 3 first note to sit right of cullLeft")

        val target = RecordingTarget()
        ScoreRenderer.render(
            score = score,
            target = target,
            staffSpacePx = sp,
            minWidthPx = 600f,
            colors = ScoreRenderColors.forTheme(darkMode = false),
            precomputedLayout = layout,
            viewportLeftPx = vpLeft,
            viewportRightPx = vpRight,
        )

        assertEquals(1, target.beziers.size, "Cross-barline tie entering from culled measure should still be drawn")
    }
}
