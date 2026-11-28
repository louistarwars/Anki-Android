// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.ichi2.anki.learning.widget.DailyItemWidgetProvider
import timber.log.Timber

/**
 * Enables the Android components of the learning tools only while their option is enabled: the
 * 'English card' share target is declared disabled in the manifest. The widget is always declared
 * (see [com.ichi2.anki.learning.widget.DailyItemWidgetProvider]), and updated when the options change.
 */
object LearningComponents {
    /** Component class name → the option which enables it */
    private val components =
        mapOf(
            "com.ichi2.anki.learning.english.ShareToCardActivity" to LearningFeature.SHARE_TO_CARD,
        )

    fun apply(context: Context) {
        val settings = LearningSettings.from(context)
        for ((className, feature) in components) {
            setEnabled(context, className, settings.isEnabled(feature))
        }
        DailyItemWidgetProvider.updateAll(context)
    }

    private fun setEnabled(
        context: Context,
        className: String,
        enabled: Boolean,
    ) {
        val component = ComponentName(context, className)
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        try {
            if (context.packageManager.getComponentEnabledSetting(component) != state) {
                context.packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        } catch (e: IllegalArgumentException) {
            Timber.w(e, "component not found: %s", className)
        }
    }
}
