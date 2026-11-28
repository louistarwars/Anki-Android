// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.dashboard

import com.ichi2.anki.backend.stripHTML
import com.ichi2.anki.learning.LearningClock
import com.ichi2.anki.learning.ideas.IdeasNetwork
import com.ichi2.anki.learning.notetypes.LearningNoteType
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.findLearningNoteType
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.NoteId

/**
 * How well cards are known: [mature] cards have an interval of 3 weeks or more.
 * Suspended cards aren't counted.
 */
data class Mastery(
    val mature: Int = 0,
    val young: Int = 0,
    val new: Int = 0,
) {
    val total: Int get() = mature + young + new
    val percent: Int get() = if (total == 0) 0 else mature * 100 / total

    operator fun plus(other: Mastery) = Mastery(mature + other.mature, young + other.young, new + other.new)
}

data class MasteryGroup(
    val name: String,
    val mastery: Mastery,
)

/** The mastery of the quotes, per author, work, theme and literary movement */
data class QuoteMastery(
    val overall: Mastery,
    val authors: List<MasteryGroup>,
    val works: List<MasteryGroup>,
    val themes: List<MasteryGroup>,
    val movements: List<MasteryGroup>,
)

/**
 * The levels of the Common European Framework of Reference, with the approximate number of words
 * a learner knows at this level. Only an indication: a level isn't only vocabulary.
 */
enum class CefrLevel(
    val words: Int,
) {
    A1(500),
    A2(1000),
    B1(2000),
    B2(4000),
    C1(8000),
    C2(16000),
}

/**
 * The English words of the cards: a word is [acquired] when one of its cards is mature, and
 * [learning] when it has been seen.
 */
data class EnglishProgress(
    val acquired: Int,
    val learning: Int,
) {
    /** The level reached with the acquired words, `null` before A1 */
    val level: CefrLevel? get() = CefrLevel.entries.lastOrNull { acquired >= it.words }
    val nextLevel: CefrLevel? get() = CefrLevel.entries.firstOrNull { acquired < it.words }
}

/**
 * The reviews of the last days.
 * @param reviewsByDay the number of reviews, today first
 * @param streak the days in a row with reviews, up to today (or yesterday, if today has no reviews yet)
 */
data class ReviewActivity(
    val reviewsByDay: List<Int>,
    val streak: Int,
    val bestStreak: Int,
) {
    val today: Int get() = reviewsByDay.firstOrNull() ?: 0
}

object ProgressDashboard {
    private const val MATURE_INTERVAL = 21
    private const val CARD_TYPE_NEW = 0
    private const val CARD_TYPE_REVIEW = 2
    private const val QUEUE_SUSPENDED = -1
    private const val DAY_MS = 86_400_000L

    private data class NoteCards(
        val fields: Map<String, String>,
        val mastery: Mastery,
        val maxInterval: Int,
        val seen: Boolean,
    )

    /** The notes of [type], with the state of their cards */
    private fun Collection.notesOf(type: LearningNoteType): List<NoteCards> {
        val notetype = findLearningNoteType(type) ?: return emptyList()
        val names = notetype.fieldsNames
        val fields = mutableMapOf<NoteId, Map<String, String>>()
        db.query("select id, flds from notes where mid = ?", notetype.id).use { cursor ->
            while (cursor.moveToNext()) {
                val values = cursor.getString(1).orEmpty().split('\u001f')
                fields[cursor.getLong(0)] =
                    names.withIndex().associate { (i, name) -> name to stripHTML(values.getOrElse(i) { "" }).trim() }
            }
        }
        val cards = mutableMapOf<NoteId, MutableList<Triple<Int, Int, Int>>>()
        db
            .query(
                "select nid, type, ivl, queue from cards where nid in (select id from notes where mid = ?)",
                notetype.id,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cards.getOrPut(cursor.getLong(0)) { mutableListOf() }.add(Triple(cursor.getInt(1), cursor.getInt(2), cursor.getInt(3)))
                }
            }
        return fields.map { (id, values) ->
            val states = cards[id].orEmpty().filter { (_, _, queue) -> queue != QUEUE_SUSPENDED }
            NoteCards(
                fields = values,
                mastery =
                    states.fold(Mastery()) { total, (cardType, interval, _) ->
                        total +
                            when {
                                cardType == CARD_TYPE_NEW -> Mastery(new = 1)
                                cardType == CARD_TYPE_REVIEW && interval >= MATURE_INTERVAL -> Mastery(mature = 1)
                                else -> Mastery(young = 1)
                            }
                    },
                maxInterval = states.filter { it.first == CARD_TYPE_REVIEW }.maxOfOrNull { it.second } ?: 0,
                seen = states.any { it.first != CARD_TYPE_NEW },
            )
        }
    }

    /** Groups the notes by [keys] (one note can be in several groups), the largest groups first */
    private fun group(
        notes: List<NoteCards>,
        keys: (NoteCards) -> List<String>,
    ): List<MasteryGroup> {
        val groups = linkedMapOf<String, Pair<String, Mastery>>()
        for (note in notes) {
            for (name in keys(note).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { IdeasNetwork.key(it) }) {
                val key = IdeasNetwork.key(name)
                val (displayName, mastery) = groups[key] ?: (name to Mastery())
                groups[key] = displayName to mastery + note.mastery
            }
        }
        return groups.values
            .map { (name, mastery) -> MasteryGroup(name, mastery) }
            .sortedWith(compareByDescending<MasteryGroup> { it.mastery.total }.thenBy { it.name })
    }

    fun Collection.quoteMastery(): QuoteMastery {
        val quotes = notesOf(LearningNoteTypes.QUOTE)
        return QuoteMastery(
            overall = quotes.fold(Mastery()) { total, note -> total + note.mastery },
            authors = group(quotes) { listOf(it.fields["Auteur"].orEmpty()) },
            works = group(quotes) { listOf(it.fields["Œuvre"].orEmpty()) },
            themes = group(quotes) { IdeasNetwork.splitThemes(it.fields["Thèmes"].orEmpty()) },
            movements = group(quotes) { listOf(it.fields["Mouvement"].orEmpty()) },
        )
    }

    fun Collection.englishProgress(): EnglishProgress {
        val words =
            listOf(LearningNoteTypes.ENGLISH_VOCABULARY, LearningNoteTypes.FALSE_FRIEND, LearningNoteTypes.PHRASAL_VERB)
                .flatMap { notesOf(it) }
        val acquired = words.count { it.maxInterval >= MATURE_INTERVAL }
        return EnglishProgress(acquired = acquired, learning = words.count { it.seen } - acquired)
    }

    /** The reviews of the last [days] days, and the streaks */
    fun Collection.reviewActivity(days: Int = 14): ReviewActivity {
        // not sched.dayCutoff: the review times and the cutoff must use the same clock
        val cutoffMs = LearningClock.nextDayStartMs(getPreferences().scheduling.rollover)
        val counts = mutableMapOf<Int, Int>()
        // manual changes (ease 0) aren't reviews
        db
            .query(
                "select (? - id - 1) / $DAY_MS as day, count() from revlog where ease > 0 and id < ? group by day",
                cutoffMs,
                cutoffMs,
            ).use {
                while (it.moveToNext()) counts[it.getInt(0)] = it.getInt(1)
            }
        val (streak, best) = streaks(counts.keys)
        return ReviewActivity(reviewsByDay = (0 until days).map { counts[it] ?: 0 }, streak = streak, bestStreak = best)
    }

    /**
     * @param daysAgo the days with reviews: 0 is today
     * @return the current streak, and the longest one
     */
    fun streaks(daysAgo: Set<Int>): Pair<Int, Int> {
        val start = if (0 in daysAgo) 0 else 1
        var current = 0
        while ((start + current) in daysAgo) current++
        var best = 0
        var run = 0
        var previous: Int? = null
        for (day in daysAgo.sorted()) {
            run = if (previous != null && day == previous + 1) run + 1 else 1
            best = maxOf(best, run)
            previous = day
        }
        return current to best
    }
}
