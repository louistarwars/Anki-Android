// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import com.ichi2.anki.R
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.libanki.DeckId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How the card is drawn in the notification */
enum class CardNotificationStyle(
    val prefValue: String,
) {
    /** The card is drawn with its note type template and CSS, as in the study screen */
    CARD_DESIGN("card"),

    /** Only the text of the card is shown */
    PLAIN_TEXT("text"),
    ;

    companion object {
        fun fromPrefValue(value: String?) = entries.firstOrNull { it.prefValue == value } ?: CARD_DESIGN
    }
}

/** How the deck of a card notification is chosen */
enum class DeckMode(
    val prefValue: String,
) {
    /** [CardNotificationSettings.deckId] */
    SINGLE("single"),

    /** [CardNotificationSettings.rotationDecks], in turn */
    ROTATION("rotation"),

    /** [CardNotificationSettings.morningDeckId], [CardNotificationSettings.afternoonDeckId], [CardNotificationSettings.eveningDeckId] */
    TIME_OF_DAY("time_of_day"),
    ;

    companion object {
        fun fromPrefValue(value: String?) = entries.firstOrNull { it.prefValue == value } ?: SINGLE
    }
}

/**
 * User settings of the 'card notifications' feature: AnkiDroid regularly shows the next due card in
 * a notification, and the card may be graded from the notification.
 *
 * @see CardNotificationWorker
 */
data class CardNotificationSettings(
    val enabled: Boolean,
    /** The deck the cards come from. `null`: the deck currently selected in AnkiDroid */
    val deckId: DeckId?,
    val interval: Duration,
    /** `null` if disabled */
    val quietHours: QuietHours?,
    /** `null` if there is no limit */
    val maxPerDay: Int?,
    val style: CardNotificationStyle,
    /** Whether the next due card replaces a card graded from the notification */
    val showNextCardAfterGrading: Boolean,
    /** Whether the answer can be typed in the notification */
    val replyEnabled: Boolean = false,
    val deckMode: DeckMode = DeckMode.SINGLE,
    val rotationDecks: List<DeckId> = emptyList(),
    /** `null`: [deckId] */
    val morningDeckId: DeckId? = null,
    val afternoonDeckId: DeckId? = null,
    val eveningDeckId: DeckId? = null,
    /** If set, cards whose question and answer are longer than this number of characters are skipped */
    val maxLength: Int? = null,
    /** Whether a quote is sent every day at [dailyQuoteHour] */
    val dailyQuote: Boolean = false,
    val dailyQuoteHour: Int = 8,
) {
    companion object {
        val ALLOWED_INTERVALS = listOf(30.minutes, 60.minutes, 120.minutes, 240.minutes)
        val DEFAULT_INTERVAL = 60.minutes

        fun load(context: Context): CardNotificationSettings = from(context.sharedPrefs()) { context.getString(it) }

        @VisibleForTesting
        fun from(
            prefs: SharedPreferences,
            key: (Int) -> String,
        ): CardNotificationSettings {
            fun string(
                keyRes: Int,
                default: String,
            ) = prefs.getString(key(keyRes), default) ?: default

            fun int(
                keyRes: Int,
                default: Int,
            ) = string(keyRes, default.toString()).toIntOrNull() ?: default

            fun deck(keyRes: Int): DeckId? = string(keyRes, "0").toLongOrNull()?.takeIf { it != 0L }

            val interval =
                int(R.string.card_notifications_interval_key, DEFAULT_INTERVAL.inWholeMinutes.toInt())
                    .minutes
                    .takeIf { it in ALLOWED_INTERVALS } ?: DEFAULT_INTERVAL
            val quietHours =
                if (prefs.getBoolean(key(R.string.card_notifications_quiet_hours_key), true)) {
                    QuietHours(
                        startHour = int(R.string.card_notifications_quiet_start_key, 22).coerceIn(0, 23),
                        endHour = int(R.string.card_notifications_quiet_end_key, 8).coerceIn(0, 23),
                    )
                } else {
                    null
                }
            return CardNotificationSettings(
                enabled = prefs.getBoolean(key(R.string.card_notifications_enabled_key), false),
                deckId =
                    string(R.string.card_notifications_deck_key, "0")
                        .toLongOrNull()
                        ?.takeIf { it != 0L },
                interval = interval,
                quietHours = quietHours,
                maxPerDay = int(R.string.card_notifications_max_per_day_key, 20).takeIf { it > 0 },
                style = CardNotificationStyle.fromPrefValue(prefs.getString(key(R.string.card_notifications_style_key), null)),
                showNextCardAfterGrading = prefs.getBoolean(key(R.string.card_notifications_continue_key), true),
                replyEnabled = prefs.getBoolean(key(R.string.card_notifications_reply_key), false),
                deckMode = DeckMode.fromPrefValue(prefs.getString(key(R.string.card_notifications_deck_mode_key), null)),
                rotationDecks =
                    prefs
                        .getStringSet(key(R.string.card_notifications_rotation_decks_key), emptySet())
                        .orEmpty()
                        .mapNotNull { it.toLongOrNull() }
                        .filter { it != 0L }
                        .sorted(),
                morningDeckId = deck(R.string.card_notifications_morning_deck_key),
                afternoonDeckId = deck(R.string.card_notifications_afternoon_deck_key),
                eveningDeckId = deck(R.string.card_notifications_evening_deck_key),
                maxLength =
                    if (prefs.getBoolean(key(R.string.card_notifications_short_only_key), false)) {
                        int(R.string.card_notifications_max_length_key, 150)
                    } else {
                        null
                    },
                dailyQuote = prefs.getBoolean(key(R.string.card_notifications_daily_quote_key), false),
                dailyQuoteHour = int(R.string.card_notifications_daily_quote_hour_key, 8).coerceIn(0, 23),
            )
        }
    }
}
