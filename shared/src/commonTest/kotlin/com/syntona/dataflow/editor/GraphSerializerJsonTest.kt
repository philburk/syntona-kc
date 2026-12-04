package com.syntona.dataflow.editor

import androidx.compose.ui.geometry.Offset
import com.syntona.dataflow.modules.CommentModule
import com.syntona.dataflow.modules.NumberModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GraphSerializerJsonTest {

    @Test
    fun nonFiniteValuesSerializeAsValidVersionedJsonAndReloadCleanly() {
        val state = GraphState()
        val numMod = NumberModule().apply {
            valueIn.min = Double.NEGATIVE_INFINITY
            valueIn.max = Double.POSITIVE_INFINITY
            valueIn.setValue(Double.NaN)
        }
        state.addModule(numMod, Offset(Float.NaN, Float.POSITIVE_INFINITY))

        val json = GraphSerializer.serialize(
            state,
            state.modules,
            rootWindowX = Float.NaN,
            rootWindowY = Float.NEGATIVE_INFINITY,
            rootWindowWidth = 800f,
            rootWindowHeight = 500f
        )

        val root = JsonParser(json).parse() as JsonValue.Obj
        assertNotNull(root.map["version"])
        assertNotNull(root.map["versionCode"])

        val reloaded = GraphState()
        val created = GraphSerializer.deserialize(reloaded, json)
        assertEquals(1, created.size)
        val loadedNum = created.first() as NumberModule
        assertTrue(loadedNum.value.isFinite())
        assertTrue(loadedNum.valueIn.min.isFinite())
        assertTrue(loadedNum.valueIn.max.isFinite())
        assertEquals(Offset.Zero, reloaded.modulePositions[loadedNum])
    }

    @Test
    fun largeFiniteDoublesDoNotClampToLongMaxValue() {
        for (expected in listOf(1e20, -1e20, 9_007_199_254_740_992.0, -9_007_199_254_740_992.0)) {
            val encoded = JsonValue.Num(expected).stringify(0)
            val parsed = JsonParser(encoded).parse() as JsonValue.Num
            assertEquals(expected, parsed.value)
        }
        assertEquals("0", JsonValue.Num(Double.NaN).stringify(0))
        assertEquals("0", JsonValue.Num(Double.POSITIVE_INFINITY).stringify(0))
        assertEquals("0", JsonValue.Num(Double.NEGATIVE_INFINITY).stringify(0))
    }

    @Test
    fun controlCharactersAndUnicodeEscapesRoundTrip() {
        val trickyText = "bell:\b form:\u000C nul:\u0000 unit:\u001F quote:\" slash:\\ tab:\t"
        val state = GraphState()
        val comment = CommentModule().apply { text = trickyText }
        state.addModule(comment, Offset(10f, 20f))

        val json = GraphSerializer.serialize(state, state.modules)
        val reloaded = GraphState()
        val created = GraphSerializer.deserialize(reloaded, json)
        assertEquals(1, created.size)
        assertEquals(trickyText, (created.first() as CommentModule).text)
    }

    @Test
    fun jsonParserDecodesUnicodeEscapesSurrogatesAndRejectsInvalidTokens() {
        val parsed = JsonParser(
            """{"slash":"a\/b","ctrl":"\b\f","bmp":"\u00E9","clef":"\uD834\uDD1E"}"""
        ).parse() as JsonValue.Obj

        assertEquals("a/b", (parsed.map["slash"] as JsonValue.Str).value)
        assertEquals("\b\u000C", (parsed.map["ctrl"] as JsonValue.Str).value)
        assertEquals("é", (parsed.map["bmp"] as JsonValue.Str).value)
        assertEquals("\uD834\uDD1E", (parsed.map["clef"] as JsonValue.Str).value)

        assertFailsWith<IllegalArgumentException> {
            JsonParser("""{"bad":"\u123"}""").parse()
        }
        assertFailsWith<IllegalArgumentException> {
            JsonParser("""{"bad":foo}""").parse()
        }
        assertFailsWith<IllegalArgumentException> {
            JsonParser("""{"bad":nope}""").parse()
        }
    }
}
