// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import com.ichi2.anki.backend.stripHTML
import com.ichi2.anki.learning.notetypes.LearningNoteType
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.findLearningNoteType
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.Note
import com.ichi2.anki.libanki.NoteId
import java.time.LocalDate

/**
 * A quote or an English word shown 'of the day': in the widget and the daily quote notification.
 *
 * @param text the quote, or the English word
 * @param detail the author and the work, or the meaning of the word
 */
data class DailyItem(
    val kind: Kind,
    val text: String,
    val detail: String,
    val noteId: NoteId,
) {
    enum class Kind { QUOTE, WORD }
}

object DailyItems {
    /** How each note type becomes a [DailyItem]: its kind, and the fields of the text and the detail */
    private data class Source(
        val type: LearningNoteType,
        val kind: DailyItem.Kind,
        val textField: String,
        val detail: (Note) -> String,
    )

    private val sources =
        listOf(
            Source(LearningNoteTypes.QUOTE, DailyItem.Kind.QUOTE, "Citation") { note ->
                listOf(
                    note.getItem("Auteur"),
                    note.getItem("Œuvre"),
                ).map { stripHTML(it).trim() }.filter { it.isNotEmpty() }.joinToString(", ")
            },
            Source(LearningNoteTypes.ENGLISH_VOCABULARY, DailyItem.Kind.WORD, "Anglais") { stripHTML(it.getItem("Français")).trim() },
            Source(LearningNoteTypes.FALSE_FRIEND, DailyItem.Kind.WORD, "Anglais") { stripHTML(it.getItem("Vrai sens")).trim() },
            Source(LearningNoteTypes.PHRASAL_VERB, DailyItem.Kind.WORD, "Verbe") { stripHTML(it.getItem("Sens")).trim() },
        )

    /**
     * The item of [date]: the same all day, another one the next day. Alternates quotes and words if
     * both are in the collection.
     *
     * @param kinds the kinds of items to consider
     * @return `null` if the collection has no quote or word
     */
    fun Collection.dailyItem(
        date: LocalDate,
        kinds: Set<DailyItem.Kind> = DailyItem.Kind.entries.toSet(),
    ): DailyItem? {
        val candidates =
            sources
                .filter { it.kind in kinds }
                .mapNotNull { source -> findLearningNoteType(source.type)?.let { source to it.id } }
                .flatMap { (source, notetypeId) -> findNotes("mid:$notetypeId").map { source to it } }
        if (candidates.isEmpty()) return null
        val byKind = candidates.groupBy { it.first.kind }
        val day = date.toEpochDay()
        val kind = byKind.keys.sorted()[Math.floorMod(day, byKind.size.toLong()).toInt()]
        val ofKind = byKind.getValue(kind).sortedBy { it.second }
        val (source, noteId) = ofKind[Math.floorMod(mix(day), ofKind.size.toLong()).toInt()]
        val note = getNote(noteId)
        return DailyItem(kind, stripHTML(note.getItem(source.textField)).trim(), source.detail(note), noteId)
    }

    /** Spreads consecutive days over the items, so they don't come in the order they were added */
    private fun mix(day: Long): Long {
        var x = day * -0x61c8864680b583ebL
        x = x xor (x ushr 29)
        return x and Long.MAX_VALUE
    }
}
