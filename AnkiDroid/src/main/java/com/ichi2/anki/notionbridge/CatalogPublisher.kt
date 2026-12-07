// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.NoteTypeId
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import timber.log.Timber
import java.time.Duration
import java.time.Instant

/** Names of the Notion properties: they are a contract with Claude, see NOTION_BRIDGE.md */
object NotionProperties {
    // Types de notes Anki
    const val NOTETYPE_NAME = "Nom"
    const val NOTETYPE_ID = "Notetype ID"
    const val FIELDS = "Champs"
    const val CLOZE = "Cloze"
    const val NOTE_COUNT = "Nb notes"
    const val FINGERPRINT = "Empreinte"
    const val LAST_SYNC = "Dernière synchro"
    const val ARCHIVED = "Archivé"

    // Paquets Anki
    const val DECK_NAME = "Nom complet"
    const val DECK_ID = "Deck ID"
    const val USUAL_NOTETYPE = "Type de note habituel"

    // Boîte Anki
    const val INBOX_DECK = "Paquet"
    const val INBOX_NEW_DECK = "Nouveau paquet"
    const val INBOX_NOTETYPE = "Type de note"
    const val INBOX_FIELDS = "Champs"
    const val INBOX_TAGS = "Tags"
    const val INBOX_STATUS = "Statut"
    const val INBOX_ERROR = "Erreur"
    const val INBOX_NOTE_ID = "Note ID"

    const val FIELDS_SEPARATOR = " | "
}

/** What a publication changed in Notion, for the logs */
data class PublishStats(
    var created: Int = 0,
    var updated: Int = 0,
    var bodiesRewritten: Int = 0,
    var archived: Int = 0,
)

/**
 * Steps 1 and 2 of the cycle: publishes the note types and the decks of the collection in their data
 * sources. Only what changed is written; nothing is deleted (pages of removed items are 'Archivé').
 */
class CatalogPublisher(
    private val client: NotionClient,
    private val now: () -> Instant = Instant::now,
) {
    /** A page of the catalog, with the Anki ID it stands for */
    private class CatalogPage(
        val page: NotionPage,
        val ankiId: Long,
    )

    /**
     * Publishes the note types.
     * @return Notion page ID → note type ID, for every page of a note type (duplicates included)
     */
    suspend fun publishNotetypes(
        dataSourceId: String,
        entries: List<NotetypeEntry>,
    ): Pair<Map<String, NoteTypeId>, PublishStats> =
        publish(
            dataSourceId = dataSourceId,
            idProperty = NotionProperties.NOTETYPE_ID,
            entries = entries,
            entryId = { it.id },
            properties = { entry ->
                buildJsonObject {
                    put(NotionProperties.NOTETYPE_NAME, NotionModels.title(entry.name))
                    put(NotionProperties.NOTETYPE_ID, NotionModels.text(entry.id.toString()))
                    put(NotionProperties.FIELDS, NotionModels.text(entry.fields.joinToString(NotionProperties.FIELDS_SEPARATOR)))
                    put(NotionProperties.CLOZE, NotionModels.checkbox(entry.isCloze))
                    put(NotionProperties.NOTE_COUNT, NotionModels.number(entry.noteCount))
                    put(NotionProperties.FINGERPRINT, NotionModels.text(entry.fingerprint))
                    put(NotionProperties.ARCHIVED, NotionModels.checkbox(false))
                }
            },
            body = { entry -> entry.body.map { it.toJson() } },
            bodyChanged = { entry, page -> page.text(NotionProperties.FINGERPRINT) != entry.fingerprint },
        )

    /**
     * Publishes the decks.
     * @return Notion page ID → deck ID, for every page of a deck (duplicates included)
     */
    suspend fun publishDecks(
        dataSourceId: String,
        entries: List<DeckEntry>,
    ): Pair<Map<String, DeckId>, PublishStats> =
        publish(
            dataSourceId = dataSourceId,
            idProperty = NotionProperties.DECK_ID,
            entries = entries,
            entryId = { it.id },
            properties = { entry ->
                buildJsonObject {
                    put(NotionProperties.DECK_NAME, NotionModels.title(entry.name))
                    put(NotionProperties.DECK_ID, NotionModels.text(entry.id.toString()))
                    put(NotionProperties.USUAL_NOTETYPE, NotionModels.text(entry.usualNotetype))
                    put(NotionProperties.NOTE_COUNT, NotionModels.number(entry.noteCount))
                    put(NotionProperties.ARCHIVED, NotionModels.checkbox(false))
                }
            },
            body = null,
            bodyChanged = { _, _ -> false },
        )

    private suspend fun <E> publish(
        dataSourceId: String,
        idProperty: String,
        entries: List<E>,
        entryId: (E) -> Long,
        properties: (E) -> JsonObject,
        body: ((E) -> List<JsonObject>)?,
        bodyChanged: (E, NotionPage) -> Boolean,
    ): Pair<Map<String, Long>, PublishStats> {
        val stats = PublishStats()
        val pages =
            client.queryAll(dataSourceId).map { NotionPage(it) }.mapNotNull { page ->
                page
                    .text(idProperty)
                    .trim()
                    .toLongOrNull()
                    ?.let { CatalogPage(page, it) }
            }
        val mapping = pages.associate { it.page.id to it.ankiId }
        // one page per Anki ID: the oldest one; the others are archived
        val byId = mutableMapOf<Long, NotionPage>()
        for ((ankiId, group) in pages.groupBy { it.ankiId }) {
            val sorted = group.map { it.page }.sortedWith(compareBy<NotionPage> { it.createdTime }.thenBy { it.id })
            byId[ankiId] = sorted.first()
            for (duplicate in sorted.drop(1)) {
                if (!duplicate.checkbox(NotionProperties.ARCHIVED)) {
                    archive(duplicate)
                    stats.archived++
                }
            }
        }

        val published = mutableSetOf<Long>()
        for (entry in entries) {
            val id = entryId(entry)
            published += id
            val wanted = properties(entry)
            val page = byId[id]
            if (page == null) {
                val properties = JsonObject(wanted + (NotionProperties.LAST_SYNC to NotionModels.dateTime(now())))
                client.createPage(dataSourceId, properties, body?.invoke(entry).orEmpty())
                stats.created++
                continue
            }
            if (body != null && bodyChanged(entry, page)) {
                rewriteBody(page.id, body(entry))
                stats.bodiesRewritten++
            }
            val changed = changedProperties(page, wanted)
            if (changed.isNotEmpty() || isStale(page)) {
                client.updatePage(page.id, JsonObject(changed + (NotionProperties.LAST_SYNC to NotionModels.dateTime(now()))))
                stats.updated++
            }
        }

        // pages of note types or decks which no longer exist
        for ((ankiId, page) in byId) {
            if (ankiId !in published && !page.checkbox(NotionProperties.ARCHIVED)) {
                archive(page)
                stats.archived++
            }
        }
        Timber.tag(NotionClient.LOG_TAG).i("published %s: %s", idProperty, stats)
        return mapping to stats
    }

    private suspend fun archive(page: NotionPage) {
        client.updatePage(
            page.id,
            buildJsonObject {
                put(NotionProperties.ARCHIVED, NotionModels.checkbox(true))
                put(NotionProperties.LAST_SYNC, NotionModels.dateTime(now()))
            },
        )
    }

    /** Replaces the body of a page: its blocks are deleted, then the new ones appended */
    private suspend fun rewriteBody(
        pageId: String,
        blocks: List<JsonObject>,
    ) {
        for (block in client.listChildren(pageId)) {
            client.deleteBlock(block.id())
        }
        client.appendChildren(pageId, blocks)
    }

    /** Whether 'Dernière synchro' is missing or older than [STALE_AFTER] */
    private fun isStale(page: NotionPage): Boolean {
        val last = page.date(NotionProperties.LAST_SYNC) ?: return true
        return Duration.between(last, now()) > STALE_AFTER
    }

    companion object {
        val STALE_AFTER: Duration = Duration.ofHours(24)

        /** The properties of [wanted] whose value differs on [page] */
        fun changedProperties(
            page: NotionPage,
            wanted: JsonObject,
        ): Map<String, JsonObject> =
            wanted
                .mapValues { it.value as JsonObject }
                .filter { (name, value) -> !sameValue(page.property(name), value) }

        private fun sameValue(
            current: JsonObject?,
            wanted: JsonObject,
        ): Boolean =
            when {
                "title" in wanted || "rich_text" in wanted -> NotionModels.plainText(current) == NotionModels.plainText(wanted)
                "checkbox" in wanted -> NotionModels.checkbox(current) == NotionModels.checkbox(wanted)
                "number" in wanted -> NotionModels.number(current) == NotionModels.number(wanted)
                else -> false
            }
    }
}
