// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.exam

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.learning.LearningClock
import com.ichi2.anki.learning.LearningFeature
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.exam.ExamPlanner.applyExamPlan
import com.ichi2.anki.learning.exam.ExamPlanner.examPlan
import com.ichi2.anki.worker.UniqueWorkNames
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Once a day, sets the 'New cards/day' option of the exam deck to the number the exam plan requires
 * (option 'Adjust new cards per day').
 */
class ExamPlanWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val settings = LearningSettings.from(applicationContext)
        if (!settings.isExamAdjustmentEnabled) return Result.success()
        val deckId = settings.examDeckId ?: return Result.success()
        val examDate = settings.examDate ?: return Result.success()
        return try {
            withCol { examPlan(deckId, examDate, LearningClock.today())?.let { applyExamPlan(it) } }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "could not apply the exam plan")
            Result.retry()
        }
    }
}

private val LearningSettings.isExamAdjustmentEnabled: Boolean
    get() = isEnabled(LearningFeature.EXAM_MODE) && adjustNewCardsForExam && examDeckId != null && examDate != null

object ExamPlanScheduler {
    /** Schedules [ExamPlanWorker] daily, starting now, or cancels it if the option is disabled */
    fun applySettings(context: Context) {
        val workManager = WorkManager.getInstance(context)
        if (LearningSettings.from(context).isExamAdjustmentEnabled) {
            Timber.i("scheduling the exam plan")
            val request = PeriodicWorkRequestBuilder<ExamPlanWorker>(1, TimeUnit.DAYS).build()
            workManager.enqueueUniquePeriodicWork(
                UniqueWorkNames.LEARNING_EXAM_PLAN,
                ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
                request,
            )
        } else {
            workManager.cancelUniqueWork(UniqueWorkNames.LEARNING_EXAM_PLAN)
        }
    }
}
