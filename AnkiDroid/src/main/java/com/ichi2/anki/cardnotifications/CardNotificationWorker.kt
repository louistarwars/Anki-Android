// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ichi2.anki.CommonString
import com.ichi2.anki.common.time.TimeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Posts the next due card in a notification.
 *
 * Runs periodically (see [CardNotificationScheduler]). WorkManager respects Doze and battery
 * optimizations: no service runs between two notifications.
 */
class CardNotificationWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    /** Why a card is shown */
    enum class Trigger {
        /** The regular schedule: respects quiet hours, the daily maximum, and isn't shown while the app is open */
        PERIODIC,

        /** 'Send a card now', in the settings */
        MANUAL,

        /** A card was graded from the notification, and drawing the next one took too long */
        AFTER_GRADING,

        /** The quote of the day: see [CardNotificationSettings.dailyQuote] */
        DAILY_QUOTE,
        ;

        companion object {
            fun from(value: String?) = entries.firstOrNull { it.name == value } ?: PERIODIC
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        val trigger = Trigger.from(inputData.getString(KEY_TRIGGER))
        val settings = CardNotificationSettings.load(context)
        Timber.i("CardNotificationWorker: %s", trigger)
        if (trigger == Trigger.DAILY_QUOTE) {
            if (settings.dailyQuote) {
                try {
                    CardNotifier.showDailyQuote(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "could not show the quote of the day")
                }
            }
            return Result.success()
        }
        if (!settings.enabled) {
            Timber.i("card notifications are disabled")
            return Result.success()
        }

        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(TimeManager.time.intTimeMS()), ZoneId.systemDefault())
        val counter = DailyNotificationCounter(stateStore(context))
        if (trigger == Trigger.PERIODIC) {
            if (settings.quietHours?.contains(now.toLocalTime()) == true) {
                Timber.i("card notification skipped: quiet hours")
                return Result.success()
            }
            if (counter.isLimitReached(now.toLocalDate(), settings.maxPerDay)) {
                Timber.i("card notification skipped: daily maximum reached")
                return Result.success()
            }
            if (isAppInForeground()) {
                Timber.i("card notification skipped: AnkiDroid is open")
                return Result.success()
            }
        }

        try {
            val result =
                when (trigger) {
                    Trigger.AFTER_GRADING ->
                        CardNotifier.showNextCardOrFinish(context, settings, inputData.getString(KEY_MESSAGE), settings.deckId)
                    else -> CardNotifier.showNextCard(context, settings, alert = true, skipIfDisplayed = trigger == Trigger.PERIODIC)
                }
            when {
                trigger == Trigger.PERIODIC && result == CardNotifier.ShowResult.SHOWN -> counter.increment(now.toLocalDate())
                trigger == Trigger.MANUAL && result == CardNotifier.ShowResult.NOTHING_DUE ->
                    CardNotificationPresenter.showMessage(
                        context,
                        context.getString(CommonString.card_notifications_title),
                        context.getString(CommonString.card_notifications_nothing_due),
                        settings.deckId,
                    )
                else -> {}
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // for example: the collection is not accessible. The next run will try again
            Timber.w(e, "could not show a card notification")
        }
        return Result.success()
    }

    private suspend fun isAppInForeground(): Boolean =
        withContext(Dispatchers.Main) {
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)
        }

    companion object {
        const val KEY_TRIGGER = "trigger"
        const val KEY_MESSAGE = "message"

        fun inputData(
            trigger: Trigger,
            message: String? = null,
        ) = workDataOf(KEY_TRIGGER to trigger.name, KEY_MESSAGE to message)

        /** Internal state of the feature, kept out of the preferences of the user */
        fun stateStore(context: Context) = context.getSharedPreferences("card_notifications_state", Context.MODE_PRIVATE)
    }
}
