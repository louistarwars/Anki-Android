// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.Note
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class NotionBridgeTest : RobolectricTest() {
    private lateinit var server: MockWebServer
    private lateinit var notion: FakeNotion

    @Before
    fun startNotion() {
        notion = FakeNotion()
        server = MockWebServer()
        server.dispatcher = notion
        server.start()
        NotionBridge.tokenOverride = FakeNotion.TOKEN
        NotionBridge.clientFactory = { token -> NotionClient(token, baseUrl = server.url("/v1/"), sleep = {}) }
    }

    @After
    fun stopNotion() {
        NotionBridge.tokenOverride = null
        NotionBridge.clientFactory = null
        NotionBridge.registryFile(targetContext).delete()
        server.close()
    }

    private suspend fun runCycle(): NotionBridgeResult = NotionBridge.runOnce(targetContext, NotionBridgeTrigger.MANUAL)

    private suspend fun runDone() = assertIs<NotionBridgeResult.Done>(runCycle())

    private fun addNote(
        deckId: DeckId,
        front: String,
        back: String = "back",
        notetype: String = "Basic",
    ): Note =
        col.newNote(col.notetypes.byName(notetype)!!).apply {
            setField(0, front)
            setField(1, back)
            col.addNote(this, deckId)
        }

    private fun pageNamed(
        dataSourceId: String,
        property: String,
        name: String,
    ) = notion.pagesOf(dataSourceId).single { NotionModels.plainText(it.properties[property]) == name }

    private fun text(
        page: FakeNotion.Page,
        property: String,
    ) = NotionModels.plainText(page.properties[property])

    // catalog

    @Test
    fun `note types and decks are published, with exact names`() =
        runTest {
            val deck = addDeck("Maths MPI*::05 · Séries entières (550)")
            addNote(deck, "Rayon de convergence")
            addNote(deck, "Série géométrique")
            addNote(deck, "Cloze {{c1::here}}", notetype = "Cloze")

            runDone()

            val basic = pageNamed(FakeNotion.NOTETYPES, "Nom", "Basic")
            assertEquals(
                col.notetypes
                    .byName("Basic")!!
                    .id
                    .toString(),
                text(basic, "Notetype ID"),
            )
            assertEquals("Front | Back", text(basic, "Champs"))
            assertEquals(2.0, NotionModels.number(basic.properties["Nb notes"]))
            assertFalse(NotionModels.checkbox(basic.properties["Cloze"]))
            assertTrue(NotionModels.checkbox(pageNamed(FakeNotion.NOTETYPES, "Nom", "Cloze").properties["Cloze"]))
            assertEquals(col.notetypes.all().size, notion.pagesOf(FakeNotion.NOTETYPES).size)

            // body: fields, examples, templates, CSS
            val blocks = basic.children.map { it.string("type") to blockText(it) }
            assertEquals("heading_2" to "Champs", blocks[0])
            assertEquals(listOf("Front", "Back"), blocks.subList(1, 3).map { it.second })
            assertEquals("heading_2" to "Exemples", blocks[3])
            assertContains(blocks[4].second, "\"paquet\": \"Maths MPI*::05 · Séries entières (550)\"")
            assertTrue(blocks[4].second.indexOf("Série géométrique") < blocks[4].second.indexOf("Rayon de convergence"), "newest first")
            assertEquals("heading_2" to "Modèle : Card 1", blocks[5])
            assertEquals("heading_3" to "Recto", blocks[6])
            assertEquals("code" to "{{Front}}", blocks[7])
            assertEquals("heading_2" to "CSS", blocks[blocks.size - 2])
            assertEquals(col.notetypes.byName("Basic")!!.css, blocks.last().second)

            val decks = notion.pagesOf(FakeNotion.DECKS).map { text(it, "Nom complet") }
            assertContains(decks, "Maths MPI*::05 · Séries entières (550)")
            assertContains(decks, "Maths MPI*")
            assertFalse("Default" in decks, "empty Default deck")
            val series = pageNamed(FakeNotion.DECKS, "Nom complet", "Maths MPI*::05 · Séries entières (550)")
            assertEquals(deck.toString(), text(series, "Deck ID"))
            assertEquals(3.0, NotionModels.number(series.properties["Nb notes"]))
            assertEquals("Basic", text(series, "Type de note habituel"))
            assertEquals("", text(pageNamed(FakeNotion.DECKS, "Nom complet", "Maths MPI*"), "Type de note habituel"))
        }

    private fun blockText(block: JsonObject): String {
        val type = block.string("type")!!
        return NotionModels.plainText(block[type].asObject())
    }

    @Test
    fun `only what changed is written`() =
        runTest {
            val deck = addDeck("Philosophie")
            addNote(deck, "Sisyphe")
            runDone()
            val firstCycle = notion.requests.size

            runDone()
            val secondCycle = notion.requests.drop(firstCycle)
            assertTrue(secondCycle.none { it.method != "GET" && !it.path.endsWith("/query") }, "nothing written: $secondCycle")

            // renamed deck: same page, new name
            col.decks.rename(deck, "Philo")
            // new CSS: the body is rewritten
            val basic = col.notetypes.byName("Basic")!!
            basic.css += "\n.card { color: red; }"
            col.notetypes.save(basic)
            val before = notion.requests.size
            runDone()
            val third = notion.requests.drop(before)

            val deckPage = pageNamed(FakeNotion.DECKS, "Deck ID", deck.toString())
            assertEquals("Philo", text(deckPage, "Nom complet"))
            val deckPatch = third.single { it.method == "PATCH" && it.path == "pages/${deckPage.id}" }
            assertEquals(setOf("Nom complet", "Dernière synchro"), deckPatch.body!!["properties"]!!.asObject()!!.keys)

            val basicPage = pageNamed(FakeNotion.NOTETYPES, "Nom", "Basic")
            assertTrue(third.any { it.method == "DELETE" }, "old blocks deleted")
            assertContains(blockText(basicPage.children.last()), "color: red")
            assertEquals(Catalog.fingerprint(Catalog.body(basic, with(Catalog) { col.examples(basic) })), text(basicPage, "Empreinte"))
        }

    @Test
    fun `pages of removed decks are archived, duplicates too`() =
        runTest {
            val deck = addDeck("Temporaire")
            addNote(deck, "q")
            runDone()
            val page = pageNamed(FakeNotion.DECKS, "Deck ID", deck.toString())
            // a second page for the same deck, newer
            val duplicate =
                notion.addPage(
                    FakeNotion.DECKS,
                    mapOf(
                        "Nom complet" to NotionModels.title("Temporaire"),
                        "Deck ID" to NotionModels.text(deck.toString()),
                    ),
                )

            runDone()
            assertTrue(NotionModels.checkbox(duplicate.properties["Archivé"]))
            assertFalse(NotionModels.checkbox(page.properties["Archivé"]), "the oldest page is kept")

            col.decks.remove(listOf(deck))
            runDone()
            assertTrue(NotionModels.checkbox(page.properties["Archivé"]))
            assertEquals(
                2,
                notion.pagesOf(FakeNotion.DECKS).count {
                    it.properties["Deck ID"]?.let(NotionModels::plainText) ==
                        deck.toString()
                },
                "nothing deleted",
            )
        }

    // inbox

    private fun inboxLine(
        fields: String?,
        notetypePage: String? = null,
        deckPage: String? = null,
        newDeck: String? = null,
        tags: String = "",
        status: String = "À importer",
        children: List<JsonObject> = emptyList(),
    ): FakeNotion.Page {
        val properties =
            buildMap {
                put("Titre", NotionModels.title("line"))
                put("Type de note", if (notetypePage == null) notion.relation() else notion.relation(notetypePage))
                put("Paquet", if (deckPage == null) notion.relation() else notion.relation(deckPage))
                newDeck?.let { put("Nouveau paquet", NotionModels.text(it)) }
                fields?.let { put("Champs", NotionModels.text(it)) }
                put("Tags", NotionModels.text(tags))
                put("Statut", NotionModels.select(status))
            }
        return notion.addPage(FakeNotion.INBOX, properties, children)
    }

    private fun status(page: FakeNotion.Page) = NotionModels.selectName(page.properties["Statut"])

    @Test
    fun `the inbox is imported, each line on its own`() =
        runTest {
            val target = addDeck("Français::Citations")
            addNote(target, "Il faut imaginer Sisyphe heureux.")
            runDone()
            val basic = pageNamed(FakeNotion.NOTETYPES, "Nom", "Basic").id
            val deck = pageNamed(FakeNotion.DECKS, "Nom complet", "Français::Citations").id

            val valid =
                inboxLine(
                    """{"Front": "<b>L'homme</b> est \"condamné\" à être libre \\(x^2\\) 🙂", "Back": "Sartre"}""",
                    basic,
                    deck,
                    tags = "philo::sartre  existentialisme",
                )
            val invalidJson = inboxLine("""{"Front": "x",""", basic, deck)
            val unknownField = inboxLine("""{"Front": "x", "Verso": "y"}""", basic, deck)
            val duplicate = inboxLine("""{"Front": "Il faut imaginer Sisyphe heureux."}""", basic, deck)
            val newDeck = inboxLine("""{"Front": "Nouvelle note"}""", basic, newDeck = "Nouveau::Sous::Paquet")
            val alreadyImported = inboxLine("""{"Front": "déjà là"}""", basic, deck)
            val existingNote = addNote(target, "déjà là")
            ImportRegistry(NotionBridge.registryFile(targetContext)).record(alreadyImported.id, existingNote.id)
            val draft = inboxLine("""{"Front": "brouillon"}""", basic, deck, status = "Brouillon")
            val fromCode =
                inboxLine(
                    null,
                    basic,
                    deck,
                    children =
                        listOf(
                            NotionModels.heading2("Champs"),
                            NotionModels.code("""{"Front": "long", "Back": "${"x".repeat(3000)}"}""", "json"),
                        ),
                )
            val noType = inboxLine("""{"Front": "x"}""", deckPage = deck)
            val bothDecks = inboxLine("""{"Front": "y"}""", basic, deck, newDeck = "Autre")
            notion.rateLimitedRequests = 1
            val notesBefore = col.noteCount()
            val requestsBefore = notion.requests.size

            val result = runDone()

            assertEquals(4, result.imported)
            assertEquals(5, result.errors)
            assertEquals(notesBefore + 3, col.noteCount())

            // valid line: raw HTML, tags, via_claude
            assertEquals("Importé", status(valid))
            val note = col.getNote(text(valid, "Note ID").toLong())
            assertEquals("<b>L'homme</b> est \"condamné\" à être libre \\(x^2\\) 🙂", note.fields[0])
            assertEquals(listOf("existentialisme", "philo::sartre", "via_claude"), note.tags.sorted())
            assertEquals(target, note.cards(col).single().did)
            assertEquals("", text(valid, "Erreur"))

            assertEquals("Erreur", status(invalidJson))
            assertTrue(text(invalidJson, "Erreur").startsWith("JSON invalide"))
            assertEquals("Erreur", status(unknownField))
            assertEquals("Champ inconnu : « Verso ». Champs valides : Front, Back.", text(unknownField, "Erreur"))
            assertEquals(
                "Doublon de la note ${col.findNotes("Front:\"Il faut imaginer Sisyphe heureux.\"").single()}",
                text(duplicate, "Erreur"),
            )
            assertEquals("Type de note introuvable", text(noType, "Erreur"))
            assertTrue(text(bothDecks, "Erreur").contains("tous les deux remplis"))

            // new deck, with its hierarchy
            val created = col.decks.idForName("Nouveau::Sous::Paquet")
            assertNotNull(created)
            assertNotNull(col.decks.idForName("Nouveau::Sous"))
            assertEquals(
                created,
                col
                    .getNote(text(newDeck, "Note ID").toLong())
                    .cards(col)
                    .single()
                    .did,
            )

            // already imported: only the status is set
            assertEquals("Importé", status(alreadyImported))
            assertEquals(existingNote.id.toString(), text(alreadyImported, "Note ID"))

            // long contents from the code block
            assertEquals("Importé", status(fromCode))
            assertEquals(3000, col.getNote(text(fromCode, "Note ID").toLong()).fields[1].length)

            // drafts are not touched
            assertEquals("Brouillon", status(draft))
            assertTrue(notion.patchesOf(draft.id).isEmpty())

            // the 429 was answered by a retry
            assertEquals(notion.requests[requestsBefore], notion.requests[requestsBefore + 1])
        }

    @Test
    fun `an imported line is never imported again`() =
        runTest {
            addNote(addDeck("Cible"), "existing")
            runDone()
            val basic = pageNamed(FakeNotion.NOTETYPES, "Nom", "Basic").id
            val deck = pageNamed(FakeNotion.DECKS, "Nom complet", "Cible").id
            val line = inboxLine("""{"Front": "une fois"}""", basic, deck)
            assertEquals(1, runDone().imported)
            val count = col.noteCount()

            // the status is set back to 'À importer' by mistake
            line.properties["Statut"] = NotionModels.select("À importer")
            assertEquals(1, runDone().imported)
            assertEquals(count, col.noteCount())
            assertEquals("Importé", status(line))
        }

    @Test
    fun `a Notion error on one line doesn't stop the others`() =
        runTest {
            addNote(addDeck("Cible"), "existing")
            runDone()
            val basic = pageNamed(FakeNotion.NOTETYPES, "Nom", "Basic").id
            val deck = pageNamed(FakeNotion.DECKS, "Nom complet", "Cible").id
            val broken = inboxLine("""{"Front": "a"}""", basic, deck)
            val fine = inboxLine("""{"Front": "b"}""", basic, deck)
            notion.failingPatches += broken.id

            val first = runDone()
            assertEquals(1, first.imported)
            assertEquals(1, first.errors)
            assertNotNull(first.technicalError)
            assertEquals("Importé", status(fine))
            val count = col.noteCount()

            // the note of the broken line was recorded: its status fails again, the next line is imported
            val later = inboxLine("""{"Front": "c"}""", basic, deck)
            val second = runDone()
            assertEquals(1, second.imported)
            assertEquals("Importé", status(later))
            assertEquals(count + 1, col.noteCount())

            notion.failingPatches.clear()
            assertEquals(1, runDone().imported)
            assertEquals("Importé", status(broken))
            assertEquals(count + 1, col.noteCount(), "never imported twice")
        }

    @Test
    fun `the via_claude tag is optional`() =
        runTest {
            addNote(addDeck("Cible"), "existing")
            runDone()
            editPreferences { putBoolean(targetContext.getString(com.ichi2.anki.R.string.notion_bridge_via_claude_key), false) }
            val line =
                inboxLine(
                    """{"Front": "sans tag"}""",
                    pageNamed(FakeNotion.NOTETYPES, "Nom", "Basic").id,
                    pageNamed(FakeNotion.DECKS, "Nom complet", "Cible").id,
                    tags = "a",
                )
            runDone()
            assertEquals(listOf("a"), col.getNote(text(line, "Note ID").toLong()).tags)
        }

    // failures

    @Test
    fun `an invalid token stops the cycle`() =
        runTest {
            NotionBridge.tokenOverride = "wrong"
            val result = assertIs<NotionBridgeResult.Failed>(runCycle())
            assertEquals("Invalid or revoked Notion token", result.message)
            assertEquals(result.message, NotionBridgeState.load(targetContext).technicalError)
        }

    @Test
    fun `a data source in 404 is found again from its database`() =
        runTest {
            notion.dataSources.remove(FakeNotion.INBOX)
            val renamed = "42f0635c-b169-8195-91e7-000000000001"
            notion.dataSources += renamed
            notion.databases[NotionBridgeSettings.INBOX_DATABASE] = listOf(renamed)
            assertIs<NotionBridgeResult.Done>(runCycle())

            notion.databases.clear()
            val result = assertIs<NotionBridgeResult.Failed>(runCycle())
            assertEquals("Integration not connected to the page ‘Anki ↔ Claude’", result.message)
        }

    @Test
    fun `no cycle without a token`() =
        runTest {
            NotionBridge.tokenOverride = null
            assertEquals(NotionBridgeResult.Skipped(NotionBridgeResult.Skipped.Reason.NO_TOKEN), runCycle())
            assertTrue(notion.requests.isEmpty())
            assertNull(NotionBridgeState.load(targetContext).lastRunAt)
        }
}
