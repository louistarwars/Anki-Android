// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.ichi2.anki.worker.UniqueWorkNames
import timber.log.Timber
import java.util.concurrent.TimeUnit

/** Schedules [CardNotificationWorker] according to the [CardNotificationSettings] */
object CardNotificationScheduler {
    /**
     * Applies the current settings: (re)schedules the periodic notifications, or cancels them and
     * removes the notification if the feature is disabled.
     */
    fun applySettings(context: Context) {
        val settings = CardNotificationSettings.load(context)
        if (settings.enabled) {
            schedule(context, settings, ExistingPeriodicWorkPolicy.UPDATE)
        } else {
            Timber.i("cancelling card notifications")
            WorkManager.getInstance(context).run {
                cancelUniqueWork(UniqueWorkNames.CARD_NOTIFICATIONS)
                cancelUniqueWork(UniqueWorkNames.CARD_NOTIFICATIONS_NOW)
            }
            CardNotificationPresenter.cancel(context)
            CardBitmapCache(context).keepOnly(null)
        }
    }

    /**
     * Schedules the periodic notifications if they are enabled and not scheduled.
     * Called on app start: work may be cancelled, for example when switching profiles.
     */
    fun ensureScheduled(context: Context) {
        val settings = CardNotificationSettings.load(context)
        if (settings.enabled) schedule(context, settings, ExistingPeriodicWorkPolicy.KEEP)
    }

    /** Shows the next card as soon as possible */
    fun showCardNow(
        context: Context,
        trigger: CardNotificationWorker.Trigger = CardNotificationWorker.Trigger.MANUAL,
        message: String? = null,
    ) {
        val request =
            OneTimeWorkRequestBuilder<CardNotificationWorker>()
                .setInputData(CardNotificationWorker.inputData(trigger, message))
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(UniqueWorkNames.CARD_NOTIFICATIONS_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    private fun schedule(
        context: Context,
        settings: CardNotificationSettings,
        policy: ExistingPeriodicWorkPolicy,
    ) {
        Timber.i("scheduling card notifications every %s (%s)", settings.interval, policy)
        val request =
            PeriodicWorkRequestBuilder<CardNotificationWorker>(settings.interval.inWholeMinutes, TimeUnit.MINUTES)
                // the first card comes after one interval, not when enabling the feature
                .setInitialDelay(settings.interval.inWholeMinutes, TimeUnit.MINUTES)
                .setInputData(CardNotificationWorker.inputData(CardNotificationWorker.Trigger.PERIODIC))
                .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(UniqueWorkNames.CARD_NOTIFICATIONS, policy, request)
    }
}
