// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import com.ichi2.anki.R
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.libanki.DeckId
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * The 'French & English' learning tools: quotes and ideas for French literature, and English.
 *
 * Each tool is an option of 'Settings › French & English', disabled by default.
 */
enum class LearningFeature(
    @StringRes val keyRes: Int,
) {
    QUOTE_NOTE_TYPE(R.string.learning_quote_note_type_key),
    PROGRESSIVE_MASKING(R.string.learning_progressive_key),
    FIRST_LETTERS(R.string.learning_first_letters_key),
    RECITATION(R.string.learning_recitation_key),
    IDEAS_NETWORK(R.string.learning_ideas_key),
    DISSERTATION(R.string.learning_dissertation_key),
    ENGLISH_NOTE_TYPE(R.string.learning_english_note_type_key),
    ENGLISH_TRAPS(R.string.learning_english_traps_key),
    PRONUNCIATION(R.string.learning_pronunciation_key),
    SHARE_TO_CARD(R.string.learning_share_to_card_key),
    DICTIONARY(R.string.learning_dictionary_key),
    READER(R.string.learning_reader_key),
    TOLERANT_TYPING(R.string.learning_tolerant_typing_key),
    HANDS_FREE(R.string.learning_hands_free_key),
    WIDGET(R.string.learning_widget_key),
    EXAM_MODE(R.string.learning_exam_key),
    DASHBOARD(R.string.learning_dashboard_key),
}

/** Reads the options of the learning tools */
class LearningSettings(
    private val prefs: SharedPreferences,
    private val key: (Int) -> String,
) {
    fun isEnabled(feature: LearningFeature): Boolean = prefs.getBoolean(key(feature.keyRes), false)

    /** Whether the forgiving comparison ignores accents (`é` = `e`) */
    val ignoreAccents: Boolean get() = prefs.getBoolean(key(R.string.learning_ignore_accents_key), true)

    /** The date of the exam, if set */
    val examDate: LocalDate?
        get() =
            prefs.getString(key(R.string.learning_exam_date_key), null)?.let {
                try {
                    LocalDate.parse(it)
                } catch (e: DateTimeParseException) {
                    null
                }
            }

    /** The deck to learn before the exam. `null`: not chosen */
    val examDeckId: DeckId?
        get() = prefs.getString(key(R.string.learning_exam_deck_key), null)?.toLongOrNull()?.takeIf { it != 0L }

    val adjustNewCardsForExam: Boolean get() = prefs.getBoolean(key(R.string.learning_exam_adjust_key), false)

    /** Reviews per day. `null`: no goal */
    val dailyGoal: Int?
        get() = prefs.getString(key(R.string.learning_daily_goal_key), "0")?.toIntOrNull()?.takeIf { it > 0 }

    companion object {
        fun from(context: Context) = LearningSettings(context.sharedPrefs()) { context.getString(it) }
    }
}
