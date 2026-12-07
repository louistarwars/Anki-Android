// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotionModelsTest {
    private val smile = "😀" // 😀, two UTF-16 units

    @Test
    fun `texts are split in segments of at most 1900 units`() {
        assertEquals(listOf(1899), NotionModels.splitText("a".repeat(1899)).map { it.length })
        assertEquals(listOf(1900), NotionModels.splitText("a".repeat(1900)).map { it.length })
        assertEquals(listOf(1900, 1), NotionModels.splitText("a".repeat(1901)).map { it.length })
        assertEquals(listOf(1900, 1900, 1200), NotionModels.splitText("a".repeat(5000)).map { it.length })
        assertEquals(emptyList(), NotionModels.splitText(""))
    }

    @Test
    fun `an emoji at the boundary is never cut`() {
        // the emoji would take units 1899 and 1900
        val text = "a".repeat(1899) + smile + "b"
        val segments = NotionModels.splitText(text)
        assertEquals(listOf(1899, 3), segments.map { it.length })
        assertEquals(smile + "b", segments[1])
        assertEquals(text, segments.joinToString(""))
        // the emoji ends exactly at the boundary
        assertEquals(listOf(1900, 1), NotionModels.splitText("a".repeat(1898) + smile + "b").map { it.length })
    }

    @Test
    fun `every segment of a long text with emojis is valid`() {
        val text = (1..3000).joinToString("") { if (it % 3 == 0) smile else "é" }
        val segments = NotionModels.splitText(text)
        assertEquals(text, segments.joinToString(""))
        for (segment in segments) {
            assertTrue(segment.length <= 1900)
            assertTrue(!Character.isLowSurrogate(segment.first()) && !Character.isHighSurrogate(segment.last()))
        }
    }

    @Test
    fun `rich text keeps the whole text, read back by plainText`() {
        val text = "x".repeat(4500)
        val richText = NotionModels.richText(text)
        assertEquals(3, richText.size)
        assertEquals(text, NotionModels.plainText(richText))
    }

    @Test
    fun `a code block beyond 100 segments is truncated with a marker`() {
        val block = NotionModels.code("y".repeat(1900 * 101), "css")
        val segments = block.getValue("code").jsonObject.getValue("rich_text") as JsonArray
        assertEquals(100, segments.size)
        assertEquals(NotionModels.TRUNCATED_MARKER, NotionModels.plainText(JsonArray(listOf(segments.last()))))
        assertEquals("css", (block.getValue("code").jsonObject.getValue("language")).toString().trim('"'))
    }

    @Test
    fun `property values are read back`() {
        assertEquals("Français::Citations", NotionModels.plainText(NotionModels.title("Français::Citations")))
        assertEquals(true, NotionModels.checkbox(NotionModels.checkbox(true)))
        assertEquals(12.0, NotionModels.number(NotionModels.number(12)))
        assertEquals("Importé", NotionModels.selectName(NotionModels.select("Importé")))
    }
}
