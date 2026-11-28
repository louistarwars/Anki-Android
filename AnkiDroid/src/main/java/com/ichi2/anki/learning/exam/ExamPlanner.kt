// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.exam

import anki.decks.Deck.Filtered.SearchTerm.Order
import anki.decks.DeckKt.FilteredKt.searchTerm
import anki.search.searchNode
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import timber.log.Timber
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.max

/** The cards of the exam deck (and its subdecks), suspended cards excluded */
data class ExamCounts(
    val newCards: Int,
    val learnedCards: Int,
    val matureCards: Int,
    /** Cards which will be due before the exam (overdue cards included) */
    val dueBeforeExam: Int,
)

/**
 * How to learn the new cards of a deck before the exam: they are spread over the days before the
 * exam, except the last ones, kept for revision.
 *
 * @param newPerDay the 'New cards/day' option of the deck preset
 */
data class ExamPlan(
    val deckId: DeckId,
    val deckName: String,
    val examDate: LocalDate,
    val today: LocalDate,
    val counts: ExamCounts,
    val newPerDay: Int,
) {
    /** 0 on the day of the exam, negative after it */
    val daysLeft: Int = ChronoUnit.DAYS.between(today, examDate).toInt()
    val isPast: Boolean get() = daysLeft < 0
    val revisionDays: Int = ExamPlanner.revisionDays(daysLeft)
    val recommendedNewPerDay: Int = ExamPlanner.recommendedNewPerDay(counts.newCards, daysLeft)

    /** Whether all the new cards will be seen before the revision days */
    val isOnTrack: Boolean get() = counts.newCards == 0 || (!isPast && newPerDay >= recommendedNewPerDay)
}

object ExamPlanner {
    /** The last days before the exam, without new cards */
    fun revisionDays(daysLeft: Int): Int =
        when {
            daysLeft >= 14 -> 3
            daysLeft >= 7 -> 2
            daysLeft >= 3 -> 1
            else -> 0
        }

    /** The new cards to learn each day so that [newCards] are seen before the revision days */
    fun recommendedNewPerDay(
        newCards: Int,
        daysLeft: Int,
    ): Int {
        if (newCards <= 0) return 0
        // the cards can still be learned today, and on the day of the exam if needed
        val learningDays = max(1, daysLeft - revisionDays(daysLeft))
        return ceil(newCards.toDouble() / learningDays).toInt()
    }

    private fun Collection.deckSearch(deckName: String): String = buildSearchString(listOf(searchNode { deck = deckName }))

    /** The plan for [deckId], or `null` if it isn't a normal deck */
    fun Collection.examPlan(
        deckId: DeckId,
        examDate: LocalDate,
        today: LocalDate,
    ): ExamPlan? {
        val deck = decks.getLegacy(deckId) ?: return null
        if (deck.isFiltered) return null
        val search = deckSearch(deck.name)
        val daysLeft = max(0, ChronoUnit.DAYS.between(today, examDate).toInt())

        fun count(query: String) = findCards("$search -is:suspended $query").size
        val counts =
            ExamCounts(
                newCards = count("is:new"),
                learnedCards = count("-is:new"),
                matureCards = count("prop:ivl>=21"),
                dueBeforeExam = count("-is:new prop:due<=$daysLeft"),
            )
        return ExamPlan(
            deckId = deckId,
            deckName = deck.name,
            examDate = examDate,
            today = today,
            counts = counts,
            newPerDay = decks.configDictForDeckId(deckId).new.perDay,
        )
    }

    /**
     * Sets the 'New cards/day' option of the deck preset to the number the plan requires.
     * @return whether the option was changed
     */
    fun Collection.applyExamPlan(plan: ExamPlan): Boolean {
        if (plan.isPast || plan.counts.newCards == 0) return false
        val config = decks.configDictForDeckId(plan.deckId)
        if (config.new.perDay == plan.recommendedNewPerDay) return false
        Timber.i("exam plan: new cards per day %d → %d", config.new.perDay, plan.recommendedNewPerDay)
        config.new.perDay = plan.recommendedNewPerDay
        decks.save(config)
        return true
    }

    /**
     * Creates (or updates) a filtered deck with the cards of the exam deck due before the exam, to
     * revise them all now. The cards return to their deck when they are answered.
     *
     * @param name the name of the filtered deck
     * @return the id of the filtered deck, and its number of cards
     */
    fun Collection.createRevisionDeck(
        plan: ExamPlan,
        name: String,
    ): Pair<DeckId, Int> {
        val existing = decks.byName(name)
        val deckName = if (existing == null || existing.isFiltered) name else "$name (${plan.deckName})"
        val existingId = decks.byName(deckName)?.takeIf { it.isFiltered }?.id ?: 0L
        val days = max(0, plan.daysLeft)
        val search = "${deckSearch(plan.deckName)} -is:new -is:suspended -is:buried prop:due<=$days"
        val template = sched.getOrCreateFilteredDeck(did = existingId)
        val input =
            template
                .toBuilder()
                .setName(deckName)
                .setConfig(
                    template.config
                        .toBuilder()
                        .clearSearchTerms()
                        .addSearchTerms(
                            searchTerm {
                                this.search = search
                                limit = MAX_REVISION_CARDS
                                order = Order.DUE
                            },
                        ).setReschedule(true)
                        .build(),
                ).build()
        val deckId = sched.addOrUpdateFilteredDeck(input).id
        return deckId to findCards("did:$deckId").size
    }

    private const val MAX_REVISION_CARDS = 9999
}
