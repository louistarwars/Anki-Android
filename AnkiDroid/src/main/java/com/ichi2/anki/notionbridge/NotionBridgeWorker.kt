// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.worker.UniqueWorkNames
import timber.log.Timber
import java.util.concurrent.TimeUnit

/** Runs a cycle of the Notion bridge, see [NotionBridge.runOnce] */
class NotionBridgeWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val trigger =
            inputData.getString(KEY_TRIGGER)?.let { name -> NotionBridgeTrigger.entries.firstOrNull { it.name == name } }
                ?: NotionBridgeTrigger.PERIODIC
        val result = NotionBridge.runOnce(applicationContext, trigger)
        Timber.tag(NotionClient.LOG_TAG).i("worker (%s): %s", trigger, result.javaClass.simpleName)
        // a failed cycle is tried again by the next trigger: no WorkManager backoff
        return Result.success()
    }

    companion object {
        const val KEY_TRIGGER = "trigger"
    }
}

/** Schedules [NotionBridgeWorker] */
object NotionBridgeScheduler {
    /** The minimum period of WorkManager */
    private const val PERIOD_MINUTES = 15L

    /** A cycle is run when AnkiDroid comes back to the foreground if the last one is older */
    private const val FOREGROUND_MIN_INTERVAL_MS = 2 * 60 * 1000L

    private val networkConstraint =
        Constraints
            .Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

    private fun isAutoSyncEnabled(context: Context) = NotionBridgeSettings.load(context).autoSync && NotionBridge.isConfigured(context)

    /** Applies the settings: schedules the periodic cycle, or cancels it */
    fun applySettings(context: Context) {
        val workManager = WorkManager.getInstance(context)
        if (isAutoSyncEnabled(context)) {
            schedule(workManager)
        } else {
            Timber.tag(NotionClient.LOG_TAG).i("periodic cycle cancelled")
            workManager.cancelUniqueWork(UniqueWorkNames.NOTION_BRIDGE)
        }
    }

    /** At app start: the periodic cycle may have been cancelled (a profile switch, for example) */
    fun ensureScheduled(context: Context) {
        if (isAutoSyncEnabled(context)) schedule(WorkManager.getInstance(context))
    }

    private fun schedule(workManager: WorkManager) {
        val request =
            PeriodicWorkRequestBuilder<NotionBridgeWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(networkConstraint)
                .setInputData(workDataOf(NotionBridgeWorker.KEY_TRIGGER to NotionBridgeTrigger.PERIODIC.name))
                .build()
        workManager.enqueueUniquePeriodicWork(UniqueWorkNames.NOTION_BRIDGE, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** The deck list is shown again: a cycle if the last one is older than 2 minutes */
    fun onForeground(context: Context) {
        if (!isAutoSyncEnabled(context)) return
        val lastRun = NotionBridgeState.load(context).lastRunAt ?: 0
        if (TimeManager.time.intTimeMS() - lastRun < FOREGROUND_MIN_INTERVAL_MS) return
        val request =
            OneTimeWorkRequestBuilder<NotionBridgeWorker>()
                .setConstraints(networkConstraint)
                .setInputData(workDataOf(NotionBridgeWorker.KEY_TRIGGER to NotionBridgeTrigger.FOREGROUND.name))
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork(UniqueWorkNames.NOTION_BRIDGE_NOW, ExistingWorkPolicy.KEEP, request)
    }
}
