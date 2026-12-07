// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import anki.collection.OpChangesWithCount
import anki.notes.NoteFieldsCheckResponse
import anki.search.SearchNodeKt.dupe
import anki.search.searchNode
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.libanki.NoteTypeId
import com.ichi2.anki.observability.undoableOp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.ankiweb.rsdroid.BackendException
import timber.log.Timber

/** The collection is used by a long operation (a sync, for example): the cycle stops, and will be run again */
class CollectionBusyException : Exception("collection busy")

/**
 * The names of the options of 'Statut', as written in Notion (see [InboxImporter.statusNames])
 */
data class StatusNames(
    val toImport: String = TO_IMPORT,
    val imported: String = IMPORTED,
    val error: String = ERROR,
) {
    companion object {
        const val TO_IMPORT = "À importer"
        const val IMPORTED = "Importé"
        const val ERROR = "Erreur"
    }
}

/** What the import of the inbox did */
data class InboxResult(
    var imported: Int = 0,
    var errors: Int = 0,
    /** A technical error which stopped a line, but not the cycle */
    var lastTechnicalError: String? = null,
)

/** A line of the inbox which can't be imported: [message] is written in 'Erreur', in French */
class InboxLineException(
    override val message: String,
) : Exception(message)

/**
 * Step 3 of the cycle: imports the pages 'À importer' of the inbox, oldest first. A line in error never
 * stops the others; a network error stops the cycle (the next one continues, without duplicates thanks to
 * the [ImportRegistry]).
 */
class InboxImporter(
    private val client: NotionClient,
    private val registry: ImportRegistry,
    private val addViaClaudeTag: Boolean,
) {
    /**
     * @param notetypePages Notion page → note type, from step 1
     * @param deckPages Notion page → deck, from step 2
     */
    suspend fun import(
        dataSourceId: String,
        notetypePages: Map<String, NoteTypeId>,
        deckPages: Map<String, DeckId>,
        status: StatusNames,
    ): InboxResult {
        val result = InboxResult()
        val filter =
            buildJsonObject {
                put("property", NotionProperties.INBOX_STATUS)
                put("select", buildJsonObject { put("equals", status.toImport) })
            }
        val sorts =
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("timestamp", "created_time")
                        put("direction", "ascending")
                    },
                )
            }
        val pages = client.queryAll(dataSourceId, filter, sorts).map { NotionPage(it) }
        Timber.tag(NotionClient.LOG_TAG).i("inbox: %d pages to import", pages.size)
        for (page in pages) {
            try {
                importLine(page, notetypePages, deckPages, status, result)
            } catch (e: NotionApiException) {
                if (e.isUnauthorized || e.status == 429 || e.status >= 500) throw e
                // a problem with this line only (a page deleted meanwhile, for example)
                Timber.tag(NotionClient.LOG_TAG).w("inbox: page %s: Notion %d %s", page.id, e.status, e.code)
                result.lastTechnicalError = e.message
                result.errors++
            }
        }
        return result
    }

    /** Imports one line, and sets its status in Notion */
    private suspend fun importLine(
        page: NotionPage,
        notetypePages: Map<String, NoteTypeId>,
        deckPages: Map<String, DeckId>,
        status: StatusNames,
        result: InboxResult,
    ) {
        // already imported: only its status is missing
        registry.noteIdFor(page.id)?.let { noteId ->
            markImported(page, noteId, status)
            result.imported++
            return
        }
        val noteId =
            try {
                importPage(page, notetypePages, deckPages)
            } catch (e: InboxLineException) {
                Timber.tag(NotionClient.LOG_TAG).i("inbox: page %s refused", page.id)
                markError(page, e.message, status)
                result.errors++
                return
            }
        registry.record(page.id, noteId)
        Timber.tag(NotionClient.LOG_TAG).i("inbox: page %s imported as note %d", page.id, noteId)
        markImported(page, noteId, status)
        result.imported++
    }

    private suspend fun importPage(
        page: NotionPage,
        notetypePages: Map<String, NoteTypeId>,
        deckPages: Map<String, DeckId>,
    ): NoteId {
        val notetypeId = resolveNotetype(page, notetypePages)
        val (fieldNames, isCloze) =
            withCollection {
                val notetype = notetypes.get(notetypeId) ?: throw InboxLineException(NOTETYPE_NOT_FOUND)
                notetype.fieldsNames to notetype.isCloze
            }
        val target = resolveDeck(page, deckPages)
        val values =
            when (val fields = InboxFields.parse(readFieldsJson(page), fieldNames, isCloze)) {
                is InboxFieldsResult.Invalid -> throw InboxLineException(fields.message)
                is InboxFieldsResult.Valid -> fields.values
            }
        val tags =
            page
                .text(NotionProperties.INBOX_TAGS)
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .let { if (addViaClaudeTag && VIA_CLAUDE_TAG !in it) it + VIA_CLAUDE_TAG else it }

        // Anki's duplicate check: same note type, same first field
        withCollection {
            val note = newNote(notetypes.get(notetypeId)!!)
            values.forEachIndexed { index, value -> note.setField(index, value) }
            if (note.fieldsCheck(this) == NoteFieldsCheckResponse.State.DUPLICATE) {
                val duplicate = findDuplicate(notetypeId, values.first())
                throw InboxLineException(if (duplicate != null) "Doublon de la note $duplicate" else "Doublon d'une note existante")
            }
        }

        if (CollectionManager.collectionLease != null) throw CollectionBusyException()
        var noteId: NoteId = 0
        try {
            undoableOp<OpChangesWithCount> {
                val deckId =
                    when (target) {
                        is DeckTarget.Existing -> target.deckId
                        is DeckTarget.New -> createDeck(target.name)
                    }
                val note = newNote(notetypes.get(notetypeId)!!)
                values.forEachIndexed { index, value -> note.setField(index, value) }
                note.tags = tags.toMutableList()
                addNote(note, deckId).also { noteId = note.id }
            }
        } catch (e: BackendException) {
            throw InboxLineException("Anki a refusé la note : ${e.message.orEmpty()}")
        }
        return noteId
    }

    private fun Collection.findDuplicate(
        notetypeId: NoteTypeId,
        firstField: String,
    ): NoteId? {
        val search =
            buildSearchString(
                listOf(
                    searchNode {
                        dupe =
                            dupe {
                                this.notetypeId = notetypeId
                                this.firstField = firstField
                            }
                    },
                ),
            )
        return findNotes(search).firstOrNull()
    }

    private fun Collection.createDeck(name: String): DeckId =
        try {
            decks.id(name, create = true)!!
        } catch (e: BackendException) {
            throw InboxLineException("Impossible de créer le paquet « $name » : ${e.message.orEmpty()}")
        }

    private suspend fun resolveNotetype(
        page: NotionPage,
        notetypePages: Map<String, NoteTypeId>,
    ): NoteTypeId {
        val (ids, hasMore) = page.relation(NotionProperties.INBOX_NOTETYPE)
        if (ids.size != 1 || hasMore) throw InboxLineException(NOTETYPE_NOT_FOUND)
        val notetypeId =
            notetypePages[ids.single()]
                ?: NotionPage(client.retrievePage(ids.single())).text(NotionProperties.NOTETYPE_ID).trim().toLongOrNull()
                ?: throw InboxLineException(NOTETYPE_NOT_FOUND)
        withCollection { notetypes.get(notetypeId) } ?: throw InboxLineException(NOTETYPE_NOT_FOUND)
        return notetypeId
    }

    private sealed interface DeckTarget {
        data class Existing(
            val deckId: DeckId,
        ) : DeckTarget

        data class New(
            val name: String,
        ) : DeckTarget
    }

    private suspend fun resolveDeck(
        page: NotionPage,
        deckPages: Map<String, DeckId>,
    ): DeckTarget {
        val (ids, hasMore) = page.relation(NotionProperties.INBOX_DECK)
        val newDeck = page.text(NotionProperties.INBOX_NEW_DECK).trim()
        return when {
            ids.isNotEmpty() && newDeck.isNotEmpty() ->
                throw InboxLineException("« Paquet » et « Nouveau paquet » sont tous les deux remplis : n'en garde qu'un.")
            ids.size > 1 || hasMore ->
                throw InboxLineException(
                    "« Paquet » doit contenir exactement 1 page (${if (hasMore) "plus de ${ids.size}" else ids.size} trouvées).",
                )
            ids.size == 1 -> {
                val deckId =
                    deckPages[ids.single()]
                        ?: NotionPage(client.retrievePage(ids.single())).text(NotionProperties.DECK_ID).trim().toLongOrNull()
                        ?: throw InboxLineException(DECK_NOT_FOUND)
                val usable = withCollection { decks.getLegacy(deckId)?.let { !it.isFiltered } ?: false }
                if (!usable) throw InboxLineException(DECK_NOT_FOUND)
                DeckTarget.Existing(deckId)
            }
            newDeck.isNotEmpty() -> DeckTarget.New(newDeck)
            else -> throw InboxLineException("Aucun paquet : remplis « Paquet » (une page) ou « Nouveau paquet » (un nom complet).")
        }
    }

    /** 'Champs', or the first code block of the page when it is empty (long contents) */
    private suspend fun readFieldsJson(page: NotionPage): String {
        val fromProperty = page.text(NotionProperties.INBOX_FIELDS)
        if (fromProperty.isNotBlank()) return fromProperty
        val code = client.listChildren(page.id).firstOrNull { it.string("type") == "code" } ?: return ""
        val segments = code["code"].asObject()?.get("rich_text") as? JsonArray ?: return ""
        return NotionModels.plainText(segments)
    }

    private suspend fun markImported(
        page: NotionPage,
        noteId: NoteId,
        status: StatusNames,
    ) {
        client.updatePage(
            page.id,
            buildJsonObject {
                put(NotionProperties.INBOX_STATUS, NotionModels.select(status.imported))
                put(NotionProperties.INBOX_NOTE_ID, NotionModels.text(noteId.toString()))
                put(NotionProperties.INBOX_ERROR, NotionModels.text(""))
            },
        )
    }

    private suspend fun markError(
        page: NotionPage,
        message: String,
        status: StatusNames,
    ) {
        client.updatePage(
            page.id,
            buildJsonObject {
                put(NotionProperties.INBOX_STATUS, NotionModels.select(status.error))
                put(NotionProperties.INBOX_ERROR, NotionModels.text(message.take(MAX_ERROR_LENGTH)))
            },
        )
    }

    /** Runs [block] with the collection, unless a long operation (a sync) holds it */
    private suspend fun <T> withCollection(block: Collection.() -> T): T {
        var result: Result<T>? = null
        CollectionManager.tryWithCol { result = runCatching { block() } } ?: throw CollectionBusyException()
        return result!!.getOrThrow()
    }

    companion object {
        const val VIA_CLAUDE_TAG = "via_claude"
        const val MAX_ERROR_LENGTH = 2000
        const val NOTETYPE_NOT_FOUND = "Type de note introuvable"
        const val DECK_NOT_FOUND = "Paquet introuvable : la page de « Paquet » ne correspond à aucun paquet de la collection."
    }
}
