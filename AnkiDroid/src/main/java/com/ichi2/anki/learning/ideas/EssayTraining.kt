// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.ideas

import com.ichi2.anki.cardnotifications.CardNotificationContent
import com.ichi2.anki.cardnotifications.NotifiedCard
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.findLearningNoteType
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.NoteId

/**
 * An essay subject to train on: a note of the 'Sujet de dissertation' note type.
 *
 * @param card the card of the subject, to grade the training. `null` if the note has no card
 */
data class EssaySubject(
    val noteId: NoteId,
    val card: NotifiedCard?,
    val subject: String,
    val themes: List<String>,
    val problem: String,
    val plan: String,
    val usefulQuotes: String,
)

/**
 * What the learner's plan covers
 *
 * @param suggestedQuotes quotes of the collection sharing a theme with the subject
 * @param mentionedAuthors authors of [suggestedQuotes] named in the plan
 * @param otherAuthors authors of [suggestedQuotes] not named in the plan
 */
data class EssayFeedback(
    val suggestedQuotes: List<QuoteRef>,
    val mentionedAuthors: List<String>,
    val otherAuthors: List<String>,
)

object EssayTraining {
    /**
     * The next subject: a subject whose card is due first, else any subject not in [seen].
     * @return `null` if the collection has no subject
     */
    fun Collection.nextEssaySubject(seen: Set<NoteId>): EssaySubject? {
        val notetype = findLearningNoteType(LearningNoteTypes.ESSAY_SUBJECT) ?: return null
        val due = findCards("mid:${notetype.id} is:due").map { getCard(it) }.firstOrNull { it.nid !in seen }
        val noteId =
            due?.nid
                ?: findNotes("mid:${notetype.id}").filter { it !in seen }.randomOrNull()
                ?: findNotes("mid:${notetype.id}").randomOrNull()
                ?: return null
        val note = getNote(noteId)
        val card = due ?: note.cards(this).firstOrNull()

        fun field(name: String) = if (name in note.keys()) note.getItem(name) else ""
        return EssaySubject(
            noteId = noteId,
            card = card?.let { NotifiedCard.from(it) },
            subject = CardNotificationContent.htmlToPlainText(field("Sujet")),
            themes = IdeasNetwork.splitThemes(field("Thème")),
            problem = CardNotificationContent.htmlToPlainText(field("Problématique")),
            plan = CardNotificationContent.htmlToPlainText(field("Plan")),
            usefulQuotes = CardNotificationContent.htmlToPlainText(field("Citations utiles")),
        )
    }

    /** Compares the [plan] written by the learner with the quotes of the subject's themes */
    fun feedback(
        plan: String,
        subject: EssaySubject,
        quotes: List<QuoteRef>,
    ): EssayFeedback {
        val suggested = IdeasNetwork.quotesForThemes(quotes, subject.themes).take(MAX_SUGGESTED_QUOTES)
        val planKey = IdeasNetwork.key(plan)
        val authors = suggested.map { it.author }.filter { it.isNotEmpty() }.distinct()
        val (mentioned, others) = authors.partition { author -> isMentioned(author, planKey) }
        return EssayFeedback(suggested, mentioned, others)
    }

    /** Whether the plan names [author]: their full name, or their last name */
    private fun isMentioned(
        author: String,
        planKey: String,
    ): Boolean {
        val words = planKey.split(' ').toSet()
        val name = IdeasNetwork.key(author)
        val lastName = name.split(' ').last()
        return planKey.contains(name) || (lastName.length >= 3 && lastName in words)
    }

    private const val MAX_SUGGESTED_QUOTES = 6
}
