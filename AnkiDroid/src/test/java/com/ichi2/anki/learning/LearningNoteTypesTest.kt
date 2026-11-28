// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.StarterContent
import com.ichi2.anki.learning.notetypes.StarterPack
import com.ichi2.anki.learning.notetypes.addStarterPack
import com.ichi2.anki.learning.notetypes.findLearningNoteType
import com.ichi2.anki.learning.notetypes.installLearningNoteType
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class LearningNoteTypesTest : RobolectricTest() {
    @Test
    fun `note types are installed once`() {
        for (type in LearningNoteTypes.ALL) {
            assertNull(col.findLearningNoteType(type))
            val (notetype, added) = col.installLearningNoteType(type)
            assertTrue(added, type.id)
            assertEquals(type.fields, notetype.fields.map { it.name }, type.id)
            assertEquals(type.templates.map { it.name }, notetype.templates.map { it.name }, type.id)
            assertEquals(type.isCloze, notetype.isCloze, type.id)

            val (again, addedAgain) = col.installLearningNoteType(type)
            assertFalse(addedAgain, type.id)
            assertEquals(notetype.id, again.id)
        }
    }

    @Test
    fun `a renamed note type is still found`() {
        val (notetype, _) = col.installLearningNoteType(LearningNoteTypes.QUOTE)
        notetype.name = "Mes citations"
        col.notetypes.save(notetype)
        assertEquals(notetype.id, col.findLearningNoteType(LearningNoteTypes.QUOTE)?.id)
    }

    @Test
    fun `a quote generates the cards its fields allow`() {
        val (notetype, _) = col.installLearningNoteType(LearningNoteTypes.QUOTE)
        val minimal =
            col.newNote(notetype).apply {
                setItem("Citation", "Je pense, donc je suis.")
                setItem("Auteur", "Descartes")
            }
        col.addNote(minimal, 1)
        assertEquals(2, minimal.cardIds(col).size, "quote → author, recite")

        val complete =
            col.newNote(notetype).apply {
                setItem("Citation", "Je pense, donc je suis.")
                setItem("Auteur", "Descartes")
                setItem("Mouvement", "Rationalisme")
                setItem("Idée", "Le doute mène à une certitude")
            }
        col.addNote(complete, 1)
        assertEquals(4, complete.cardIds(col).size, "+ idea → quote, place in time")
    }

    @Test
    fun `starter packs are added once`() {
        val assets = targetContext.assets
        val quotes = col.addStarterPack(assets, StarterPack.QUOTES)
        assertEquals(25, quotes.addedNotes)
        assertEquals(listOf("Français::Citations"), quotes.decks)
        assertEquals(0, col.addStarterPack(assets, StarterPack.QUOTES).addedNotes, "already added")

        val english = col.addStarterPack(assets, StarterPack.ENGLISH)
        assertEquals(80, english.addedNotes)
        assertEquals(5, col.addStarterPack(assets, StarterPack.ESSAYS).addedNotes)

        val descartes = col.findNotes("Citation:*pense*").map { col.getNote(it) }.single()
        assertEquals("René Descartes", descartes.getItem("Auteur"))
        assertNotNull(col.decks.idForName("Anglais::Faux amis"))
        assertTrue(col.findCards("deck:Anglais::Grammaire").size >= 20)
    }

    @Test
    fun `starter files only use fields of their note type`() {
        for (pack in StarterPack.entries) {
            for (file in pack.assetFiles) {
                val content = StarterContent.load(targetContext.assets, file)
                val type = LearningNoteTypes.ALL.single { it.id == content.noteTypeId }
                for (note in content.notes) {
                    assertTrue(type.fields.containsAll(note.keys), "$file: ${note.keys - type.fields.toSet()}")
                    assertTrue(note.values.first().isNotBlank(), "$file: first field is required")
                }
            }
        }
    }
}
