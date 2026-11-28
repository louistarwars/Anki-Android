// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CommonString
import com.ichi2.anki.common.android.AnkiBroadcastReceiver
import com.ichi2.anki.runGloballyWithTimeout
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

/** Handles the buttons of a card notification: 'Show answer' and the 4 answer buttons */
class CardNotificationActionReceiver : AnkiBroadcastReceiver() {
    override fun onReceiveBroadcast(
        context: Context,
        intent: Intent,
    ) {
        val state = CardNotificationState.readFrom(intent)
        if (state == null) {
            Timber.w("card notification action without card")
            return
        }
        Timber.i("card notification action: %s", intent.action)
        when (intent.action) {
            ACTION_SHOW_ANSWER ->
                runGloballyWithTimeout(TIMEOUT) {
                    reportingFailures(context, state) { CardNotifier.showAnswer(context, state) }
                }
            ACTION_ANSWER -> {
                val rating = Rating.forNumber(intent.getIntExtra(EXTRA_RATING, -1))
                if (rating == null || rating == Rating.UNRECOGNIZED) {
                    Timber.w("invalid rating")
                    return
                }
                runGloballyWithTimeout(TIMEOUT) {
                    reportingFailures(context, state) { CardNotifier.grade(context, state, rating) }
                }
            }
            ACTION_REPLY -> {
                val typed =
                    RemoteInput
                        .getResultsFromIntent(intent)
                        ?.getCharSequence(KEY_REPLY)
                        ?.toString()
                        .orEmpty()
                runGloballyWithTimeout(TIMEOUT) {
                    reportingFailures(context, state) { CardNotifier.reply(context, state, typed) }
                }
            }
            ACTION_DISMISS -> CardBitmapCache(context).keepOnly(null)
            else -> Timber.w("unknown action")
        }
    }

    /** If [block] fails (for example: the collection can't be opened), says so in the notification */
    private suspend fun reportingFailures(
        context: Context,
        state: CardNotificationState,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "card notification action failed")
            CardNotificationPresenter.showMessage(
                context,
                state.deckName,
                context.getString(CommonString.card_notifications_grading_failed),
                state.studyDeckId,
                timeout = null,
            )
        }
    }

    companion object {
        const val ACTION_SHOW_ANSWER = "com.ichi2.anki.cardnotifications.ACTION_SHOW_ANSWER"
        const val ACTION_ANSWER = "com.ichi2.anki.cardnotifications.ACTION_ANSWER"
        const val ACTION_DISMISS = "com.ichi2.anki.cardnotifications.ACTION_DISMISS"
        const val ACTION_REPLY = "com.ichi2.anki.cardnotifications.ACTION_REPLY"

        /** The text typed with 'Reply', in the [RemoteInput] results */
        const val KEY_REPLY = "com.ichi2.anki.cardnotifications.REPLY"

        /** [Rating.getNumber] of the pressed answer button */
        const val EXTRA_RATING = "com.ichi2.anki.cardnotifications.RATING"

        /** [runGloballyWithTimeout] allows at most 8 seconds */
        private val TIMEOUT = 8.seconds
    }
}
