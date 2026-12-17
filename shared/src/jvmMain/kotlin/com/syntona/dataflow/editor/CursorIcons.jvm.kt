package com.syntona.dataflow.editor

import androidx.compose.ui.input.pointer.PointerIcon
import com.syntona.dataflow.score.NoteDuration
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Graphics2D
import java.awt.Point
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.geom.Ellipse2D
import java.awt.geom.GeneralPath
import java.awt.image.BufferedImage

actual fun resizeCornerCursor(): PointerIcon = PointerIcon(Cursor(Cursor.SE_RESIZE_CURSOR))

actual fun resizeHorizontalCursor(): PointerIcon = PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR))

actual fun moveCursor(): PointerIcon = PointerIcon(Cursor(Cursor.MOVE_CURSOR))

actual fun crosshairCursor(): PointerIcon = PointerIcon(Cursor(Cursor.CROSSHAIR_CURSOR))

private data class CursorCacheKey(
    val duration: NoteDuration,
    val isRest: Boolean,
    val isDotted: Boolean,
    val isDarkMode: Boolean,
    val tupletText: String? = null,
)

private const val MAX_CURSOR_CACHE_SIZE = 128

private fun <K, V> boundedCursorCache(): MutableMap<K, V> = object : LinkedHashMap<K, V>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > MAX_CURSOR_CACHE_SIZE
}

private val scoreCursorCache = boundedCursorCache<CursorCacheKey, PointerIcon>()

actual fun scoreSymbolCursor(
    duration: NoteDuration,
    isRest: Boolean,
    isDotted: Boolean,
    isDarkMode: Boolean,
    tupletText: String?,
): PointerIcon {
    val key = CursorCacheKey(duration, isRest, isDotted, isDarkMode, tupletText)
    synchronized(scoreCursorCache) {
        scoreCursorCache[key]?.let { return it }
    }
    val created = try {
        buildJvmScoreCursor(duration, isRest, isDotted, isDarkMode, tupletText)
    } catch (_: Throwable) {
        crosshairCursor()
    }
    synchronized(scoreCursorCache) {
        scoreCursorCache[key] = created
    }
    return created
}

private fun buildJvmScoreCursor(
    duration: NoteDuration,
    isRest: Boolean,
    isDotted: Boolean,
    isDarkMode: Boolean,
    tupletText: String?,
): PointerIcon {
    val toolkit = Toolkit.getDefaultToolkit()
    val size = 32
    val best = toolkit.getBestCursorSize(size, size)
    val w = best.width.coerceAtLeast(size)
    val h = best.height.coerceAtLeast(size)
    val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)

        val fg = if (isDarkMode) Color(0xF8, 0xFA, 0xFC) else Color(0x11, 0x18, 0x27)
        val halo = if (isDarkMode) Color(0x0F, 0x17, 0x2A, 210) else Color(0xFF, 0xFF, 0xFF, 225)
        val tupletFg = if (isDarkMode) Color(0xFF, 0x98, 0x00) else Color(0xE6, 0x51, 0x00)

        // Draw a subtle contrasting halo first, then crisp foreground
        drawCursorSymbol(g, duration, isRest, isDotted, halo, haloExpand = 2.2f)
        drawCursorSymbol(g, duration, isRest, isDotted, fg, haloExpand = 0f)
        if (!tupletText.isNullOrEmpty()) {
            drawCursorTupletBadge(g, tupletText, tupletFg, halo)
        }
    } finally {
        g.dispose()
    }

    val (rawHotX, rawHotY) = if (isRest) 16 to 16 else 10 to 23
    val hotSpot = Point(rawHotX.coerceIn(0, w - 1), rawHotY.coerceIn(0, h - 1))
    val awtCursor = toolkit.createCustomCursor(
        image,
        hotSpot,
        "score_${duration.name}_${if (isRest) "rest" else "note"}${if (isDotted) "_dotted" else ""}${tupletText?.let { "_t$it" }.orEmpty()}",
    )
    return PointerIcon(awtCursor)
}

private fun drawCursorTupletBadge(
    g: Graphics2D,
    label: String,
    fg: Color,
    halo: Color,
) {
    val fontSize = if (label.length >= 3) 9 else 11
    g.font = java.awt.Font("Serif", java.awt.Font.BOLD or java.awt.Font.ITALIC, fontSize)
    val fm = g.fontMetrics
    val x = (30 - fm.stringWidth(label)).coerceAtLeast(15)
    val y = 11
    g.color = halo
    for (dx in -1..1) {
        for (dy in -1..1) {
            if (dx != 0 || dy != 0) {
                g.drawString(label, x + dx, y + dy)
            }
        }
    }
    g.color = fg
    g.drawString(label, x, y)
}

private fun drawCursorSymbol(
    g: Graphics2D,
    duration: NoteDuration,
    isRest: Boolean,
    isDotted: Boolean,
    color: Color,
    haloExpand: Float,
) {
    g.color = color
    if (!isRest) {
        val cx = 10.0
        val cy = 23.0
        val headW = if (duration == NoteDuration.WHOLE) 11.0 else 9.5
        val headH = 6.8
        val savedTransform = g.transform
        g.translate(cx, cy)
        if (duration != NoteDuration.WHOLE) {
            g.rotate(Math.toRadians(-20.0))
        }
        val oval = Ellipse2D.Double(-headW / 2.0, -headH / 2.0, headW, headH)
        if (duration == NoteDuration.WHOLE || duration == NoteDuration.HALF) {
            g.stroke = BasicStroke(1.8f + haloExpand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(oval)
        } else {
            g.fill(oval)
            if (haloExpand > 0f) {
                g.stroke = BasicStroke(haloExpand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(oval)
            }
        }
        g.transform = savedTransform

        if (duration.hasStem) {
            val stemX = (cx + headW / 2.0 - 0.8).toFloat()
            val stemBottom = (cy - 1.0).toFloat()
            val stemTop = if (duration.flagCount >= 3) 3.5f else 5.0f
            g.stroke = BasicStroke(1.7f + haloExpand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.drawLine(stemX.toInt(), stemBottom.toInt(), stemX.toInt(), stemTop.toInt())
            val flagStroke = BasicStroke(1.8f + haloExpand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.stroke = flagStroke
            for (i in 0 until duration.flagCount) {
                val fy = stemTop + i * 4.2f
                val flag = GeneralPath().apply {
                    moveTo(stemX, fy)
                    curveTo(stemX + 5f, fy + 1.5f, stemX + 6.5f, fy + 5.5f, stemX + 3.5f, fy + 8.5f)
                }
                g.draw(flag)
            }
        }
    } else {
        when (duration) {
            NoteDuration.WHOLE, NoteDuration.HALF -> {
                g.stroke = BasicStroke(1.2f + haloExpand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                val lineY = if (duration == NoteDuration.WHOLE) 13 else 18
                g.drawLine(7, lineY, 25, lineY)
                val rectY = if (duration == NoteDuration.WHOLE) 13 else 14
                val pad = (haloExpand / 2f).toInt()
                g.fillRect(11 - pad, rectY - pad, 10 + pad * 2, 4 + pad * 2)
            }
            NoteDuration.QUARTER -> {
                val path = GeneralPath().apply {
                    moveTo(13f, 6f)
                    lineTo(18f, 12f)
                    lineTo(13.5f, 16.5f)
                    lineTo(18.5f, 22f)
                    curveTo(14.5f, 21.5f, 12.5f, 24.5f, 16.5f, 27f)
                }
                g.stroke = BasicStroke(2.2f + haloExpand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(path)
            }
            NoteDuration.EIGHTH, NoteDuration.SIXTEENTH, NoteDuration.THIRTY_SECOND -> {
                val count = duration.flagCount
                val startY = if (count >= 3) 6f else 8f
                val stepY = 4.5f
                val topX = 18.5f
                val bottomX = 13.5f
                val bottomY = 25f
                g.stroke = BasicStroke(1.8f + haloExpand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawLine(topX.toInt(), startY.toInt(), bottomX.toInt(), bottomY.toInt())
                for (i in 0 until count) {
                    val by = startY + i * stepY
                    val bx = topX - (i * 1.1f)
                    val arm = GeneralPath().apply {
                        moveTo(bx, by)
                        curveTo(bx - 4f, by + 2f, bx - 6f, by + 1f, bx - 6.5f, by - 0.5f)
                    }
                    g.draw(arm)
                    val r = 2.1 + haloExpand * 0.45
                    g.fill(Ellipse2D.Double(bx - 7.5 - r, by - r, r * 2, r * 2))
                }
            }
        }
    }
    if (isDotted) {
        val (dotX, dotY) = when {
            !isRest -> 19.5 to 22.5
            duration == NoteDuration.WHOLE || duration == NoteDuration.HALF -> 23.8 to 15.5
            duration == NoteDuration.QUARTER -> 22.5 to 15.0
            else -> 22.5 to 14.5
        }
        val r = 2.0 + haloExpand * 0.45
        g.fill(Ellipse2D.Double(dotX - r, dotY - r, r * 2, r * 2))
    }
}

private data class DynamicCursorCacheKey(
    val label: String,
    val isDarkMode: Boolean,
)

private val dynamicCursorCache = boundedCursorCache<DynamicCursorCacheKey, PointerIcon>()

actual fun scoreDynamicCursor(
    label: String,
    isDarkMode: Boolean,
): PointerIcon {
    val key = DynamicCursorCacheKey(label, isDarkMode)
    synchronized(dynamicCursorCache) {
        dynamicCursorCache[key]?.let { return it }
    }

    val created = try {
        val toolkit = Toolkit.getDefaultToolkit()
        val best = toolkit.getBestCursorSize(36, 28)
        val width = best.width.coerceAtLeast(36)
        val height = best.height.coerceAtLeast(28)
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            val fontSize = when {
                label.length >= 4 -> 12
                label.length == 3 -> 14
                else -> 16
            }
            g.font = java.awt.Font("Serif", java.awt.Font.BOLD or java.awt.Font.ITALIC, fontSize)
            val fm = g.fontMetrics
            val textW = fm.stringWidth(label)
            val textX = ((width - textW) * 0.5f).toInt().coerceAtLeast(2)
            val textY = ((height - fm.height) * 0.5f + fm.ascent).toInt()
            val haloColor = if (isDarkMode) Color(15, 23, 42, 235) else Color(255, 255, 255, 235)
            val inkColor = if (isDarkMode) Color(248, 250, 252, 255) else Color(17, 24, 39, 255)
            g.color = haloColor
            for (dx in -1..1) {
                for (dy in -1..1) {
                    if (dx != 0 || dy != 0) {
                        g.drawString(label, textX + dx, textY + dy)
                    }
                }
            }
            g.color = inkColor
            g.drawString(label, textX, textY)
        } finally {
            g.dispose()
        }
        val hotSpot = Point((width / 2).coerceIn(0, width - 1), (height / 2).coerceIn(0, height - 1))
        val cursor = toolkit.createCustomCursor(img, hotSpot, "score-dynamic-$label")
        PointerIcon(cursor)
    } catch (_: Throwable) {
        crosshairCursor()
    }
    synchronized(dynamicCursorCache) {
        dynamicCursorCache[key] = created
    }
    return created
}

private val beamCursorCache = mutableMapOf<Boolean, PointerIcon>()

actual fun scoreBeamCursor(isDarkMode: Boolean): PointerIcon {
    beamCursorCache[isDarkMode]?.let { return it }
    val created = try {
        val toolkit = Toolkit.getDefaultToolkit()
        val size = 32
        val best = toolkit.getBestCursorSize(size, size)
        val w = best.width.coerceAtLeast(size)
        val h = best.height.coerceAtLeast(size)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val fg = if (isDarkMode) Color(0xF8, 0xFA, 0xFC) else Color(0x11, 0x18, 0x27)
            val halo = if (isDarkMode) Color(0x0F, 0x17, 0x2A, 220) else Color(0xFF, 0xFF, 0xFF, 235)
            fun paintBeamedPair(color: Color, expand: Float) {
                g.color = color
                val saved = g.transform
                for ((cx, cy) in listOf(9.0 to 23.0, 21.0 to 21.0)) {
                    g.translate(cx, cy)
                    g.rotate(-0.35)
                    val rx = 7.6 + expand * 1.4
                    val ry = 5.4 + expand * 1.4
                    g.fill(Ellipse2D.Double(-rx * 0.5, -ry * 0.5, rx, ry))
                    g.transform = saved
                }
                g.stroke = BasicStroke(1.8f + expand * 1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawLine(12, 22, 12, 8)
                g.drawLine(24, 20, 24, 6)
                g.stroke = BasicStroke(3.4f + expand * 1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER)
                g.drawLine(12, 8, 24, 6)
            }
            paintBeamedPair(halo, 1.5f)
            paintBeamedPair(fg, 0f)
        } finally {
            g.dispose()
        }
        val hotSpot = Point(9.coerceIn(0, w - 1), 23.coerceIn(0, h - 1))
        PointerIcon(toolkit.createCustomCursor(img, hotSpot, "score-beam-${if (isDarkMode) "dark" else "light"}"))
    } catch (_: Throwable) {
        crosshairCursor()
    }
    beamCursorCache[isDarkMode] = created
    return created
}

private val tieCursorCache = mutableMapOf<Boolean, PointerIcon>()

actual fun scoreTieCursor(isDarkMode: Boolean): PointerIcon {
    tieCursorCache[isDarkMode]?.let { return it }
    val created = try {
        val toolkit = Toolkit.getDefaultToolkit()
        val size = 32
        val best = toolkit.getBestCursorSize(size, size)
        val w = best.width.coerceAtLeast(size)
        val h = best.height.coerceAtLeast(size)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val fg = if (isDarkMode) Color(0xF8, 0xFA, 0xFC) else Color(0x11, 0x18, 0x27)
            val halo = if (isDarkMode) Color(0x0F, 0x17, 0x2A, 220) else Color(0xFF, 0xFF, 0xFF, 235)
            fun paintTiePair(color: Color, expand: Float) {
                g.color = color
                val saved = g.transform
                for ((cx, cy) in listOf(9.0 to 16.0, 22.0 to 16.0)) {
                    g.translate(cx, cy)
                    g.rotate(-0.35)
                    val rx = 7.4 + expand * 1.4
                    val ry = 5.2 + expand * 1.4
                    g.fill(Ellipse2D.Double(-rx * 0.5, -ry * 0.5, rx, ry))
                    g.transform = saved
                }
                val arc = GeneralPath().apply {
                    moveTo(9.0, 20.5)
                    curveTo(12.5, 27.0, 18.5, 27.0, 22.0, 20.5)
                }
                g.stroke = BasicStroke(2.2f + expand * 1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(arc)
            }
            paintTiePair(halo, 1.5f)
            paintTiePair(fg, 0f)
        } finally {
            g.dispose()
        }
        val hotSpot = Point(9.coerceIn(0, w - 1), 16.coerceIn(0, h - 1))
        PointerIcon(toolkit.createCustomCursor(img, hotSpot, "score-tie-${if (isDarkMode) "dark" else "light"}"))
    } catch (_: Throwable) {
        crosshairCursor()
    }
    tieCursorCache[isDarkMode] = created
    return created
}

private var cachedRepeatCursor: PointerIcon? = null
private var cachedSectionResizeCursor: PointerIcon? = null

private fun buildSimpleCustomCursor(cacheName: String, draw: (Graphics2D, Color, Float) -> Unit): PointerIcon {
    return try {
        val toolkit = Toolkit.getDefaultToolkit()
        val size = 32
        val best = toolkit.getBestCursorSize(size, size)
        val w = best.width.coerceAtLeast(size)
        val h = best.height.coerceAtLeast(size)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val halo = Color(0x0F, 0x17, 0x2A, 230)
            val fg = Color(0xF8, 0xFA, 0xFC)
            draw(g, halo, 2.2f)
            draw(g, fg, 0f)
        } finally {
            g.dispose()
        }
        val hotSpot = Point(16.coerceIn(0, w - 1), 16.coerceIn(0, h - 1))
        PointerIcon(toolkit.createCustomCursor(img, hotSpot, cacheName))
    } catch (_: Throwable) {
        resizeHorizontalCursor()
    }
}

actual fun repeatCursor(): PointerIcon {
    cachedRepeatCursor?.let { return it }
    val created = buildSimpleCustomCursor("timeline-repeat") { g, color, expand ->
        g.color = color
        g.stroke = BasicStroke(2.2f + expand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val arc = java.awt.geom.Arc2D.Double(8.0, 9.0, 14.0, 14.0, 90.0, -255.0, java.awt.geom.Arc2D.OPEN)
        g.draw(arc)
        val arrow = GeneralPath().apply {
            moveTo(21.0 + expand * 0.5, 9.0)
            lineTo(14.5 - expand * 0.3, 4.8 - expand * 0.5)
            lineTo(14.5 - expand * 0.3, 13.2 + expand * 0.5)
            closePath()
        }
        g.fill(arrow)
    }
    cachedRepeatCursor = created
    return created
}

actual fun sectionResizeCursor(): PointerIcon {
    cachedSectionResizeCursor?.let { return it }
    val created = buildSimpleCustomCursor("timeline-section-resize") { g, color, expand ->
        g.color = color
        g.stroke = BasicStroke(2.2f + expand, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.drawLine(23, 7, 23, 25)
        g.drawLine(6, 16, 15, 16)
        val arrow = GeneralPath().apply {
            moveTo(20.5 + expand * 0.4, 16.0)
            lineTo(13.0 - expand * 0.4, 10.5 - expand * 0.5)
            lineTo(13.0 - expand * 0.4, 21.5 + expand * 0.5)
            closePath()
        }
        g.fill(arrow)
    }
    cachedSectionResizeCursor = created
    return created
}
