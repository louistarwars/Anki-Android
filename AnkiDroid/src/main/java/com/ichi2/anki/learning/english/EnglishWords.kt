// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.english

import android.text.TextUtils
import com.google.protobuf.kotlin.toByteString
import com.ichi2.anki.backend.stripHTML
import com.ichi2.anki.learning.compare.TolerantComparison
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.findLearningNoteType
import com.ichi2.anki.learning.notetypes.installLearningNoteType
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.NoteId

/**
 * An English word to add to the cards
 * @param context the sentence where the word was found
 * @param audio a recording of the pronunciation, and its file name
 */
data class EnglishWordDraft(
    val word: String,
    val translation: String,
    val context: String = "",
    val entry: DictionaryEntry? = null,
    val audio: Pair<String, ByteArray>? = null,
)

object EnglishWords {
    const val VOCABULARY_DECK = "Anglais::Vocabulaire"

    /** The English words already in the cards, normalized: see [normalize] */
    fun Collection.knownEnglishWords(): Set<String> =
        listOf(
            LearningNoteTypes.ENGLISH_VOCABULARY to "Anglais",
            LearningNoteTypes.FALSE_FRIEND to "Anglais",
            LearningNoteTypes.PHRASAL_VERB to "Verbe",
        ).flatMap { (type, field) ->
            val notetype = findLearningNoteType(type) ?: return@flatMap emptyList()
            findNotes("mid:${notetype.id}").map { normalize(stripHTML(getNote(it).getItem(field)).removePrefix("to ")) }
        }.toSet()

    /** How words are compared: lowercase, without punctuation */
    fun normalize(word: String): String =
        word
            .trim()
            .split(Regex("\\s+"))
            .joinToString(" ") { TolerantComparison.normalize(it, TolerantComparison.Options(ignoreAccents = false)) }
            .trim()

    /** [context] with [word] in bold */
    fun highlight(
        context: String,
        word: String,
    ): String {
        val escaped = TextUtils.htmlEncode(context)
        if (word.isBlank()) return escaped
        val pattern = Regex("(?i)\\b" + Regex.escape(TextUtils.htmlEncode(word)) + "\\b")
        return escaped.replace(pattern) { "<b>${it.value}</b>" }
    }

    /**
     * Adds an English vocabulary note: the English note type is added if needed.
     * Without a translation, the definitions are used as the French side.
     */
    fun Collection.addEnglishWord(
        draft: EnglishWordDraft,
        deckName: String = VOCABULARY_DECK,
    ): NoteId {
        val (notetype, _) = installLearningNoteType(LearningNoteTypes.ENGLISH_VOCABULARY)
        val note = newNote(notetype)
        note.setItem("Anglais", TextUtils.htmlEncode(draft.word.trim()))
        val definitions = draft.entry?.definitionsText.orEmpty()
        note.setItem("Français", TextUtils.htmlEncode(draft.translation.trim().ifEmpty { definitions }))
        draft.entry?.phonetic?.let { note.setItem("Phonétique", TextUtils.htmlEncode(it)) }
        val example = draft.context.ifBlank { draft.entry?.firstExample.orEmpty() }
        if (example.isNotBlank()) note.setItem("Exemple", highlight(example, draft.word))
        if (draft.translation.isNotBlank() && definitions.isNotEmpty()) {
            note.setItem("Notes", TextUtils.htmlEncode(definitions).replace("\n", "<br>"))
        }
        draft.audio?.let { (name, bytes) ->
            val fileName = media.writeData(name, bytes.toByteString())
            note.setItem("Audio", "[sound:$fileName]")
        }
        addNote(note, decks.id(deckName))
        return note.id
    }
}
