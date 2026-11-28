// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.PendingIntentCompat
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.IntentHandler
import com.ichi2.anki.R
import com.ichi2.anki.common.coroutines.applicationScope
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.learning.DailyItem
import com.ichi2.anki.learning.DailyItems.dailyItem
import com.ichi2.anki.learning.LearningFeature
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.widget.getAppWidgetManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

/**
 * Home screen widget: a quote or an English word of the day, from the learning note types.
 *
 * The widget is always available in the launcher (enabling a widget provider at runtime isn't
 * reliable, see #15747). While the option is disabled, it says how to enable it.
 */
class DailyItemWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pendingResult = goAsync()
        applicationScope.launch {
            try {
                withTimeoutOrNull(8.seconds) { update(context, appWidgetManager, appWidgetIds) }
            } catch (e: Exception) {
                Timber.w(e, "could not update the daily item widget")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        /** Updates all the widgets, for example when the option changes */
        fun updateAll(context: Context) {
            val manager = getAppWidgetManager(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, DailyItemWidgetProvider::class.java))
            if (ids.isEmpty()) return
            applicationScope.launch {
                try {
                    update(context, manager, ids)
                } catch (e: Exception) {
                    Timber.w(e, "could not update the daily item widget")
                }
            }
        }

        private suspend fun update(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
        ) {
            val enabled = LearningSettings.from(context).isEnabled(LearningFeature.WIDGET)
            val item =
                if (enabled) {
                    val today = LocalDate.ofInstant(Instant.ofEpochMilli(TimeManager.time.intTimeMS()), ZoneId.systemDefault())
                    withCol { dailyItem(today) }
                } else {
                    null
                }
            val views = RemoteViews(context.packageName, R.layout.widget_daily_item)
            when {
                !enabled -> {
                    views.setTextViewText(R.id.widget_daily_item_label, context.getString(CommonString.learning_tools_title))
                    views.setTextViewText(R.id.widget_daily_item_text, context.getString(CommonString.learning_widget_disabled))
                    views.setViewVisibility(R.id.widget_daily_item_detail, View.GONE)
                }
                item == null -> {
                    views.setTextViewText(R.id.widget_daily_item_label, context.getString(CommonString.learning_tools_title))
                    views.setTextViewText(R.id.widget_daily_item_text, context.getString(CommonString.learning_widget_empty))
                    views.setViewVisibility(R.id.widget_daily_item_detail, View.GONE)
                }
                else -> {
                    val label =
                        when (item.kind) {
                            DailyItem.Kind.QUOTE -> CommonString.learning_quote_of_the_day
                            DailyItem.Kind.WORD -> CommonString.learning_word_of_the_day
                        }
                    views.setTextViewText(R.id.widget_daily_item_label, context.getString(label))
                    views.setTextViewText(R.id.widget_daily_item_text, item.text)
                    views.setTextViewText(R.id.widget_daily_item_detail, item.detail)
                    views.setViewVisibility(R.id.widget_daily_item_detail, if (item.detail.isEmpty()) View.GONE else View.VISIBLE)
                }
            }
            val open = Intent(context, IntentHandler::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            views.setOnClickPendingIntent(
                R.id.widget_daily_item_root,
                PendingIntentCompat.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT, false),
            )
            manager.updateAppWidget(ids, views)
        }
    }
}
