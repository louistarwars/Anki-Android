// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.ideas

import androidx.core.text.htmlEncode
import com.ichi2.anki.backend.stripHTML
import com.ichi2.anki.learning.compare.TolerantComparison
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.findLearningNoteType
import com.ichi2.anki.learning.notetypes.installLearningNoteType
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.NoteId
import timber.log.Timber

/** A note of the Quote note type, as text */
data class QuoteRef(
    val noteId: NoteId,
    val quote: String,
    val author: String,
    val work: String,
    val themes: List<String>,
    val idea: String,
) {
    /** 'Author, Work' */
    val source: String get() = listOf(author, work).filter { it.isNotEmpty() }.joinToString(", ")
}

/** An idea and the quotes which illustrate it */
data class IdeaGroup(
    val idea: String,
    val themes: List<String>,
    val quotes: List<QuoteRef>,
)

/** A theme, its ideas, and its quotes without an idea */
data class ThemeGroup(
    val theme: String,
    val ideas: List<IdeaGroup>,
    val quotesWithoutIdea: List<QuoteRef>,
)

/** Result of [syncIdeaNotes] */
data class IdeaSyncResult(
    val added: Int,
    val updated: Int,
)

/**
 * The network of ideas: the Quote notes linked by their 'Idée' and 'Thèmes' fields.
 *
 * Two quotes with the same idea (ignoring case, accents and punctuation) belong to the same idea.
 * Themes are separated by commas.
 */
object IdeasNetwork {
    /** The key comparing ideas and themes: lowercase, without accents nor punctuation */
    fun key(text: String): String =
        text
            .split(Regex("\\s+"))
            .map { TolerantComparison.normalize(it) }
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    fun splitThemes(field: String): List<String> =
        stripHTML(field)
            .split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** All the quotes of the collection */
    fun Collection.quoteRefs(): List<QuoteRef> {
        val notetype = findLearningNoteType(LearningNoteTypes.QUOTE) ?: return emptyList()
        return findNotes("mid:${notetype.id}").map { id ->
            val note = getNote(id)

            fun field(name: String) = if (name in note.keys()) stripHTML(note.getItem(name)).trim() else ""
            QuoteRef(
                noteId = id,
                quote = field("Citation"),
                author = field("Auteur"),
                work = field("Œuvre"),
                themes = splitThemes(if ("Thèmes" in note.keys()) note.getItem("Thèmes") else ""),
                idea = field("Idée"),
            )
        }
    }

    /** Groups [quotes] by idea */
    fun ideaGroups(quotes: List<QuoteRef>): List<IdeaGroup> =
        quotes
            .filter { it.idea.isNotEmpty() }
            .groupBy { key(it.idea) }
            .values
            .map { group ->
                IdeaGroup(
                    idea = group.first().idea,
                    themes = group.flatMap { it.themes }.distinctBy { key(it) },
                    quotes = group,
                )
            }.sortedBy { key(it.idea) }

    /** Groups [quotes] by theme, then by idea. A quote with several themes is in each theme */
    fun themeGroups(quotes: List<QuoteRef>): List<ThemeGroup> {
        val themes = quotes.flatMap { it.themes }.distinctBy { key(it) }.sortedBy { key(it) }
        val byTheme =
            themes.map { theme ->
                val ofTheme = quotes.filter { quote -> quote.themes.any { key(it) == key(theme) } }
                ThemeGroup(theme, ideaGroups(ofTheme), ofTheme.filter { it.idea.isEmpty() })
            }
        val withoutTheme = quotes.filter { it.themes.isEmpty() }
        return if (withoutTheme.isEmpty()) {
            byTheme
        } else {
            byTheme +
                ThemeGroup("", ideaGroups(withoutTheme), withoutTheme.filter { it.idea.isEmpty() })
        }
    }

    /** Quotes sharing a theme with [themes], most shared themes first */
    fun quotesForThemes(
        quotes: List<QuoteRef>,
        themes: List<String>,
    ): List<QuoteRef> {
        val wanted = themes.map { key(it) }.toSet()
        return quotes
            .map { quote -> quote to quote.themes.count { key(it) in wanted } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /** The 'Citations' field of an Idea note: the quotes as an HTML list */
    fun citationsHtml(quotes: List<QuoteRef>): String =
        buildString {
            append("<ul class=\"citations\">")
            for (quote in quotes) {
                append("<li>").append(quote.quote.htmlEncode())
                if (quote.source.isNotEmpty()) append(" — <i>").append(quote.source.htmlEncode()).append("</i>")
                append("</li>")
            }
            append("</ul>")
        }

    /**
     * Creates or updates an Idea note for each idea of the quotes: the cards ask for quotes which
     * illustrate the idea. Idea notes are never deleted: they may have notes of their own.
     */
    fun Collection.syncIdeaNotes(deckName: String = IDEAS_DECK): IdeaSyncResult {
        val (ideaType, _) = installLearningNoteType(LearningNoteTypes.IDEA)
        val existing =
            findNotes("mid:${ideaType.id}")
                .map { getNote(it) }
                .associateBy { key(stripHTML(it.getItem("Idée"))) }
        val deckId = decks.id(deckName)
        var added = 0
        val toUpdate = ArrayList<com.ichi2.anki.libanki.Note>()
        for (group in ideaGroups(quoteRefs())) {
            val citations = citationsHtml(group.quotes)
            val themes = group.themes.joinToString(", ")
            val note = existing[key(group.idea)]
            if (note == null) {
                val newNote = newNote(ideaType)
                newNote.setItem("Idée", group.idea.htmlEncode())
                newNote.setItem("Thème", themes.htmlEncode())
                newNote.setItem("Citations", citations)
                newNote.addTag(IDEAS_TAG)
                addNote(newNote, deckId)
                added++
            } else if (note.getItem("Citations") != citations || note.getItem("Thème") != themes.htmlEncode()) {
                note.setItem("Citations", citations)
                note.setItem("Thème", themes.htmlEncode())
                toUpdate += note
            }
        }
        if (toUpdate.isNotEmpty()) updateNotes(toUpdate).also { Timber.i("idea notes updated: %d", toUpdate.size) }
        return IdeaSyncResult(added, toUpdate.size)
    }

    const val IDEAS_DECK = "Français::Idées"
    private const val IDEAS_TAG = "ankidroid_idees"
}
