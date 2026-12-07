// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.notionbridge.Catalog.deckEntries
import com.ichi2.anki.notionbridge.Catalog.noteCountsPerDeck
import com.ichi2.anki.notionbridge.Catalog.notetypeEntries
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CatalogTest : RobolectricTest() {
    @Test
    fun `the usual note type has the most notes, ties in alphabetical order`() {
        val names = mapOf(1L to "Citation", 2L to "Basic", 3L to "Faux ami")
        assertEquals("Citation", Catalog.usualNotetype(mapOf(1L to 5, 2L to 3), names))
        assertEquals("Basic", Catalog.usualNotetype(mapOf(1L to 4, 2L to 4, 3L to 1), names))
        assertEquals("", Catalog.usualNotetype(emptyMap(), names))
        assertEquals("", Catalog.usualNotetype(mapOf(9L to 3), names), "unknown note type")
    }

    @Test
    fun `only the notes directly in a deck are counted, including those in a filtered deck`() {
        val parent = addDeck("Langues")
        val child = addDeck("Langues::Anglais")
        val basic = col.notetypes.byName("Basic")!!
        repeat(2) { i ->
            col.addNote(col.newNote(basic).apply { setField(0, "parent $i") }, parent)
        }
        val reversed = col.notetypes.byName("Basic (and reversed card)")!!
        col.addNote(col.newNote(reversed).apply { setField(0, "child") }, child)
        // a filtered deck takes the cards of the child deck
        addDynamicDeck("Filtré", search = "deck:\"Langues::Anglais\"")

        val counts = col.noteCountsPerDeck()
        assertEquals(mapOf(basic.id to 2), counts[parent])
        assertEquals(mapOf(reversed.id to 1), counts[child], "one note with two cards")

        val entries = col.deckEntries().associateBy { it.name }
        assertFalse("Filtré" in entries, "filtered decks are not published")
        assertEquals("Basic (and reversed card)", entries.getValue("Langues::Anglais").usualNotetype)
        assertEquals(2, entries.getValue("Langues").noteCount)
    }

    @Test
    fun `the fingerprint follows the published body`() {
        val basic = col.notetypes.byName("Basic")!!
        val entry = col.notetypeEntries().single { it.id == basic.id }
        assertEquals(entry.fingerprint, Catalog.fingerprint(entry.body))
        assertEquals(64, entry.fingerprint.length)

        basic.css += "\n.card { color: red; }"
        col.notetypes.save(basic)
        val changedCss = col.notetypeEntries().single { it.id == basic.id }
        assertNotEquals(entry.fingerprint, changedCss.fingerprint)

        addNoteUsingNoteTypeName("Basic", "a new example", "back")
        val newExample = col.notetypeEntries().single { it.id == basic.id }
        assertNotEquals(changedCss.fingerprint, newExample.fingerprint, "the examples are part of the body")
        assertTrue(newExample.body.any { it.type == "code" && it.text.contains("a new example") })
    }

    @Test
    fun `examples are the three newest notes`() {
        val basic = col.notetypes.byName("Basic")!!
        (1..4).forEach { addNoteUsingNoteTypeName("Basic", "note $it", "back $it") }
        val examples = with(Catalog) { col.examples(basic) }
        assertEquals(3, examples.size)
        val text = examples.toString()
        assertTrue(text.indexOf("note 4") < text.indexOf("note 3") && "note 1" !in text, text)
        assertTrue("\"paquet\":\"Default\"" in text && "\"champs\":{\"Front\":\"note 4\",\"Back\":\"back 4\"}" in text, text)
    }
}
