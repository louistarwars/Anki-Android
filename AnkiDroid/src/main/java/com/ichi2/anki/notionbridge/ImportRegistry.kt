// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import com.ichi2.anki.libanki.NoteId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant

/**
 * The notes imported from the inbox: Notion page ID → note ID, in a private file. A page found here is
 * never imported again, even if updating its status in Notion failed.
 *
 * Entries are kept [RETENTION] (at least 6 months were asked).
 */
class ImportRegistry(
    private val file: File,
    private val now: () -> Instant = Instant::now,
) {
    private data class Entry(
        val noteId: NoteId,
        val importedAt: Long,
    )

    private val entries: MutableMap<String, Entry> by lazy { load() }

    fun noteIdFor(pageId: String): NoteId? = entries[key(pageId)]?.noteId

    /** Records an import, and writes the file before returning */
    fun record(
        pageId: String,
        noteId: NoteId,
    ) {
        entries[key(pageId)] = Entry(noteId, now().toEpochMilli())
        val oldest = now().minus(RETENTION).toEpochMilli()
        entries.entries.removeAll { it.value.importedAt < oldest }
        save()
    }

    private fun load(): MutableMap<String, Entry> {
        if (!file.exists()) return mutableMapOf()
        return try {
            Json
                .parseToJsonElement(file.readText())
                .jsonObject
                .mapNotNull { (pageId, value) ->
                    val obj = value as? JsonObject ?: return@mapNotNull null
                    val noteId = (obj["note"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                    val at = (obj["at"] as? JsonPrimitive)?.longOrNull ?: 0L
                    pageId to Entry(noteId, at)
                }.toMap(mutableMapOf())
        } catch (e: Exception) {
            // a damaged registry must not block the imports: duplicates are still detected by Anki
            Timber.tag(NotionClient.LOG_TAG).w(e, "unreadable import registry")
            mutableMapOf()
        }
    }

    private fun save() {
        val json =
            buildJsonObject {
                for ((pageId, entry) in entries) {
                    put(
                        pageId,
                        buildJsonObject {
                            put("note", entry.noteId)
                            put("at", entry.importedAt)
                        },
                    )
                }
            }
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.toString())
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("could not write the import registry")
        }
    }

    companion object {
        val RETENTION: Duration = Duration.ofDays(365)

        /** Notion page IDs, with or without dashes */
        fun key(pageId: String): String = pageId.replace("-", "").lowercase()
    }
}
