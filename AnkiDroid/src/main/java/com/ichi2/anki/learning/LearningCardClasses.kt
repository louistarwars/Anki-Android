// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import com.ichi2.anki.libanki.Card

/**
 * CSS classes added to the `<body>` of a card, so the templates of the learning note types know
 * which options are enabled. On Anki desktop, the classes are absent: the cards still work, without
 * the options.
 *
 * - `ad-progressive` + `ad-mask-25|50|75|100`: share of the words hidden when reciting a quote
 * - `ad-first-letters`: hidden words show their first letter
 * - `ad-recite`: microphone button to recite a quote
 * - `ad-pronounce`: listen to an English word and say it
 */
object LearningCardClasses {
    fun forCard(
        settings: LearningSettings,
        card: Card,
    ): String =
        buildList {
            if (settings.isEnabled(LearningFeature.PROGRESSIVE_MASKING)) {
                add("ad-progressive")
                add("ad-mask-${maskPercent(card.ivl)}")
            }
            if (settings.isEnabled(LearningFeature.FIRST_LETTERS)) add("ad-first-letters")
            if (settings.isEnabled(LearningFeature.RECITATION)) add("ad-recite")
            if (settings.isEnabled(LearningFeature.PRONUNCIATION)) add("ad-pronounce")
        }.joinToString(" ")

    /**
     * The share of words hidden for a card with this interval: the better the card is known, the more
     * of the quote is hidden.
     *
     * @param intervalDays the current interval of the card. 0 for new and learning cards
     */
    fun maskPercent(intervalDays: Int): Int =
        when {
            intervalDays < 1 -> 25
            intervalDays < 7 -> 50
            intervalDays < 21 -> 75
            else -> 100
        }
}
