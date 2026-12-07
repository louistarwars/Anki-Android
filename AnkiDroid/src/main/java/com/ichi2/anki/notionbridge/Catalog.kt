// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.libanki.NoteTypeId
import com.ichi2.anki.libanki.NotetypeJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * A block of the body of a note type page.
 * @param language for code blocks: `json`, `html` or `css`
 */
data class BodyBlock(
    val type: String,
    val text: String,
    val language: String? = null,
) {
    fun toJson(): JsonObject =
        when (type) {
            "heading_2" -> NotionModels.heading2(text)
            "heading_3" -> NotionModels.heading3(text)
            "bulleted_list_item" -> NotionModels.bullet(text)
            "code" -> NotionModels.code(text, language ?: "plain text")
            else -> error("unknown block type $type")
        }
}

/** A note type, as published in the 'Types de notes Anki' data source */
data class NotetypeEntry(
    val id: NoteTypeId,
    val name: String,
    val fields: List<String>,
    val isCloze: Boolean,
    val noteCount: Int,
    val body: List<BodyBlock>,
) {
    val fingerprint: String get() = Catalog.fingerprint(body)
}

/**
 * A deck, as published in the 'Paquets Anki' data source.
 * @param usualNotetype the note type with the most notes directly in the deck, empty without notes
 */
data class DeckEntry(
    val id: DeckId,
    val name: String,
    val noteCount: Int,
    val usualNotetype: String,
)

/** Reads the catalog of the collection: note types and decks */
object Catalog {
    const val EXAMPLE_COUNT = 3
    private val prettyJson = Json { prettyPrint = true }

    fun Collection.notetypeEntries(): List<NotetypeEntry> =
        notetypes.all().map { notetype ->
            NotetypeEntry(
                id = notetype.id,
                name = notetype.name,
                fields = notetype.fieldsNames,
                isCloze = notetype.isCloze,
                noteCount = notetypes.useCount(notetype),
                body = body(notetype, examples(notetype)),
            )
        }

    /** The [EXAMPLE_COUNT] most recent notes of [notetype], as published (newest first) */
    fun Collection.examples(notetype: NotetypeJson): JsonArray {
        val noteIds = db.queryLongList("select id from notes where mid = ? order by id desc limit $EXAMPLE_COUNT", notetype.id)
        return buildJsonArray {
            for (noteId in noteIds) {
                val note = getNote(noteId)
                add(
                    buildJsonObject {
                        put("paquet", deckNameOfNote(noteId))
                        put("tags", note.tags.joinToString(" "))
                        put(
                            "champs",
                            buildJsonObject {
                                notetype.fieldsNames.forEachIndexed { index, field -> put(field, note.fields[index]) }
                            },
                        )
                    },
                )
            }
        }
    }

    /** The full name of the deck of the first card of a note (its home deck if it is in a filtered deck) */
    private fun Collection.deckNameOfNote(noteId: NoteId): String {
        val deckId =
            db.queryLongScalar(
                "select case when odid != 0 then odid else did end from cards where nid = ? order by ord limit 1",
                noteId,
            )
        return if (deckId == 0L) "" else decks.name(deckId)
    }

    /** The body of a note type page, in the order of the contract */
    fun body(
        notetype: NotetypeJson,
        examples: JsonArray,
    ): List<BodyBlock> =
        buildList {
            add(BodyBlock("heading_2", "Champs"))
            notetype.fieldsNames.forEach { add(BodyBlock("bulleted_list_item", it)) }
            add(BodyBlock("heading_2", "Exemples"))
            add(BodyBlock("code", prettyJson.encodeToString(JsonArray.serializer(), examples), "json"))
            for (template in notetype.templates) {
                add(BodyBlock("heading_2", "Modèle : ${template.name}"))
                add(BodyBlock("heading_3", "Recto"))
                add(BodyBlock("code", template.qfmt, "html"))
                add(BodyBlock("heading_3", "Verso"))
                add(BodyBlock("code", template.afmt, "html"))
            }
            add(BodyBlock("heading_2", "CSS"))
            add(BodyBlock("code", notetype.css, "css"))
        }

    /**
     * SHA-256 (hex) of the canonical form of the published body: for each block, its type, its language
     * and its text, separated by control characters which can't be typed in a template.
     */
    fun fingerprint(body: List<BodyBlock>): String {
        val canonical =
            body.joinToString(RECORD_SEPARATOR) { block ->
                listOf(block.type, block.language.orEmpty(), block.text).joinToString(UNIT_SEPARATOR)
            }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private const val RECORD_SEPARATOR = "\u001e"
    private const val UNIT_SEPARATOR = "\u001f"

    /** Normal decks (not filtered), without 'Default' when it is empty and has no subdeck */
    fun Collection.deckEntries(): List<DeckEntry> {
        val counts = noteCountsPerDeck()
        val notetypeNames = notetypes.allNamesAndIds().associate { it.id to it.name }
        return decks.allNamesAndIds(skipEmptyDefault = true, includeFiltered = false).map { deck ->
            val perNotetype = counts[deck.id].orEmpty()
            DeckEntry(
                id = deck.id,
                name = deck.name,
                noteCount = perNotetype.values.sum(),
                usualNotetype = usualNotetype(perNotetype, notetypeNames),
            )
        }
    }

    /** Deck → note type → number of notes with a card directly in the deck (or in a filtered deck from it) */
    fun Collection.noteCountsPerDeck(): Map<DeckId, Map<NoteTypeId, Int>> {
        val counts = mutableMapOf<DeckId, MutableMap<NoteTypeId, Int>>()
        db
            .query(
                "select case when c.odid != 0 then c.odid else c.did end as d, n.mid, count(distinct n.id) " +
                    "from cards c join notes n on n.id = c.nid group by d, n.mid",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    counts.getOrPut(cursor.getLong(0)) { mutableMapOf() }[cursor.getLong(1)] = cursor.getInt(2)
                }
            }
        return counts
    }

    /**
     * The name of the note type with the most notes in [counts]; on a tie, the first name in alphabetical
     * order. Empty without notes.
     */
    fun usualNotetype(
        counts: Map<NoteTypeId, Int>,
        names: Map<NoteTypeId, String>,
    ): String =
        counts
            .filter { it.value > 0 }
            .mapNotNull { (id, count) -> names[id]?.let { it to count } }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .firstOrNull()
            ?.first
            .orEmpty()
}
