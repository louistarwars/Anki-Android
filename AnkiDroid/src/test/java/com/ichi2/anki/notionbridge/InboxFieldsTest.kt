// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class InboxFieldsTest {
    private val quote = listOf("Citation", "Auteur", "Œuvre", "Date", "Mouvement", "Thèmes", "Idée", "Contexte")

    private fun valid(
        json: String,
        fields: List<String> = quote,
        isCloze: Boolean = false,
    ) = assertIs<InboxFieldsResult.Valid>(InboxFields.parse(json, fields, isCloze)).values

    private fun invalid(
        json: String,
        fields: List<String> = quote,
        isCloze: Boolean = false,
    ) = assertIs<InboxFieldsResult.Invalid>(InboxFields.parse(json, fields, isCloze)).message

    @Test
    fun `fields are read in the order of the note type, absent ones are empty`() {
        val values = valid("""{"Auteur": "Albert Camus", "Citation": "Il faut imaginer Sisyphe heureux."}""")
        assertEquals(listOf("Il faut imaginer Sisyphe heureux.", "Albert Camus", "", "", "", "", "", ""), values)
    }

    @Test
    fun `values are inserted as they are, only trimmed`() {
        val values =
            valid(
                """{"Citation": "  <b>L'homme</b> est \"condamné\" à être libre \\(x^2\\) 🙂  ", "Œuvre": "L’existentialisme est un humanisme", "Thèmes": "liberté, été"}""",
            )
        assertEquals("<b>L'homme</b> est \"condamné\" à être libre \\(x^2\\) 🙂", values[0])
        assertEquals("L’existentialisme est un humanisme", values[2])
        assertEquals("liberté, été", values[5])
    }

    @Test
    fun `field names match whatever the Unicode normalisation`() {
        val decomposed = "Thèmes" // 'Thèmes' with a combining accent
        assertEquals("absurde", valid("""{"Citation": "c", "$decomposed": "absurde"}""")[5])
    }

    @Test
    fun `invalid JSON is refused`() {
        assertTrue(invalid("""{"Citation": "c",""").startsWith("JSON invalide"))
        assertTrue(invalid("""{Citation: "c"}""").startsWith("JSON invalide"))
        assertTrue(invalid("not json at all").startsWith("JSON invalide"))
    }

    @Test
    fun `only an object of strings is accepted`() {
        assertTrue(invalid("""["Citation"]""").contains("objet JSON"))
        assertTrue(invalid("""{"Citation": "c", "Date": 1942}""").contains("« Date »"))
        assertTrue(invalid("""{"Citation": {"a": "b"}}""").contains("chaîne"))
        assertTrue(invalid("").contains("vide"))
    }

    @Test
    fun `an unknown field is refused, with the list of valid fields`() {
        val message = invalid("""{"Citation": "c", "Auteure": "x", "Livre": "y"}""")
        assertTrue(message.startsWith("Champs inconnus : « Auteure », « Livre »."), message)
        assertTrue(message.contains("Champs valides : Citation, Auteur, Œuvre, Date, Mouvement, Thèmes, Idée, Contexte."), message)
    }

    @Test
    fun `the first field can't be empty`() {
        assertEquals("Le premier champ « Citation » est vide.", invalid("""{"Citation": "   ", "Auteur": "Camus"}"""))
        assertEquals("Le premier champ « Citation » est vide.", invalid("""{"Auteur": "Camus"}"""))
    }

    @Test
    fun `a cloze needs a cloze deletion`() {
        val cloze = listOf("Texte", "Explication")
        assertTrue(invalid("""{"Texte": "No gap here"}""", cloze, isCloze = true).contains("{{c1::…}}"))
        assertEquals(
            "I've {{c1::been}} here",
            valid("""{"Texte": "I've {{c1::been}} here", "Explication": "present perfect"}""", cloze, isCloze = true)[0],
        )
        assertEquals("{{c1::x}}", valid("""{"Texte": "t", "Explication": "{{c1::x}}"}""", cloze, isCloze = true)[1])
    }
}
