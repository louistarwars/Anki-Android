// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.preferences

import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.NotificationChannel
import com.ichi2.anki.R
import com.ichi2.anki.cardnotifications.CardNotificationScheduler
import com.ichi2.anki.cardnotifications.DeckMode
import com.ichi2.anki.common.permissions.canPostNotifications
import com.ichi2.anki.launchCatchingTask
import com.ichi2.anki.snackbar.showSnackbar
import com.ichi2.utils.Permissions.attemptToEnableNotifications
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Settings of 'card notifications': the next due card is regularly shown in a notification, and
 * can be graded from it.
 *
 * @see com.ichi2.anki.cardnotifications.CardNotificationWorker
 */
class CardNotificationsSettingsFragment : SettingsFragment() {
    override val preferenceResource: Int
        get() = R.xml.preferences_card_notifications
    override val analyticsScreenNameConstant: String
        get() = "prefs.cardNotifications"

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (!isGranted) showSnackbar(CommonString.card_notifications_permission_required)
        }

    /** Preferences which change when cards are sent */
    private val schedulingKeys by lazy {
        setOf(
            getString(R.string.card_notifications_enabled_key),
            getString(R.string.card_notifications_interval_key),
            getString(R.string.card_notifications_daily_quote_key),
            getString(R.string.card_notifications_daily_quote_hour_key),
        )
    }

    override fun initSubscreen() {
        requirePreference<SwitchPreferenceCompat>(R.string.card_notifications_enabled_key).setOnPreferenceChangeListener { _, newValue ->
            if (newValue == true && !canPostNotifications(requireContext())) {
                attemptToEnableNotifications(notificationPermissionLauncher)
            }
            true
        }

        setupDeckPreference()
        setupQuietHoursPreferences()

        requirePreference<ListPreference>(R.string.card_notifications_interval_key).summaryProvider =
            Preference.SummaryProvider<ListPreference> { preference ->
                "${preference.entry}\n${getString(CommonString.card_notifications_interval_note)}"
            }

        requirePreference<Preference>(R.string.card_notifications_test_key).setOnPreferenceClickListener {
            if (!canPostNotifications(requireContext())) {
                attemptToEnableNotifications(notificationPermissionLauncher)
            } else {
                CardNotificationScheduler.showCardNow(requireContext())
                showSnackbar(CommonString.card_notifications_card_sent)
            }
            true
        }

        requirePreference<Preference>(R.string.card_notifications_channel_settings_key).apply {
            isVisible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            setOnPreferenceClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val intent =
                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, NotificationChannel.CARD_NOTIFICATIONS.id)
                    startActivity(intent)
                }
                true
            }
        }
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences,
        key: String?,
    ) {
        super.onSharedPreferenceChanged(sharedPreferences, key)
        if (key in schedulingKeys) {
            CardNotificationScheduler.applySettings(requireContext())
        }
    }

    /** Lists the decks of the collection in the deck preferences */
    private fun setupDeckPreference() {
        val deckPreference = requirePreference<ListPreference>(R.string.card_notifications_deck_key)
        val slotPreferences =
            listOf(
                R.string.card_notifications_morning_deck_key,
                R.string.card_notifications_afternoon_deck_key,
                R.string.card_notifications_evening_deck_key,
            ).map { requirePreference<ListPreference>(it) }
        val rotationPreference = requirePreference<MultiSelectListPreference>(R.string.card_notifications_rotation_decks_key)
        val modePreference = requirePreference<ListPreference>(R.string.card_notifications_deck_mode_key)

        val currentDeck = getString(CommonString.card_notifications_current_deck)
        val sameDeck = getString(CommonString.card_notifications_same_deck)
        deckPreference.entries = arrayOf(currentDeck)
        deckPreference.entryValues = arrayOf(CURRENT_DECK_VALUE)
        for (preference in slotPreferences) {
            preference.entries = arrayOf(sameDeck)
            preference.entryValues = arrayOf(CURRENT_DECK_VALUE)
        }
        rotationPreference.entries = emptyArray()
        rotationPreference.entryValues = emptyArray()

        fun updateDeckModeVisibility(mode: String?) {
            val deckMode = DeckMode.fromPrefValue(mode)
            rotationPreference.isVisible = deckMode == DeckMode.ROTATION
            slotPreferences.forEach { it.isVisible = deckMode == DeckMode.TIME_OF_DAY }
        }
        updateDeckModeVisibility(modePreference.value)
        modePreference.setOnPreferenceChangeListener { _, newValue ->
            updateDeckModeVisibility(newValue as String)
            true
        }

        launchCatchingTask {
            val decks = withCol { decks.allNamesAndIds(skipEmptyDefault = true) }
            if (!isAdded) return@launchCatchingTask
            val names = decks.map { it.name }
            val ids = decks.map { it.id.toString() }
            deckPreference.entries = arrayOf(currentDeck) + names
            deckPreference.entryValues = arrayOf(CURRENT_DECK_VALUE) + ids
            // a deleted deck falls back to the current deck
            if (deckPreference.value !in deckPreference.entryValues.map { it.toString() }) {
                deckPreference.value = CURRENT_DECK_VALUE
            }
            for (preference in slotPreferences) {
                preference.entries = arrayOf(sameDeck) + names
                preference.entryValues = arrayOf(CURRENT_DECK_VALUE) + ids
                if (preference.value !in preference.entryValues.map { it.toString() }) {
                    preference.value = CURRENT_DECK_VALUE
                }
            }
            rotationPreference.entries = names.toTypedArray()
            rotationPreference.entryValues = ids.toTypedArray()
            rotationPreference.values = rotationPreference.values.filter { it in ids }.toSet()
        }
    }

    /** The hours of quiet hours, formatted as the locale shows times: '22:00' or '10:00 PM' */
    private fun setupQuietHoursPreferences() {
        val formatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        val hours = (0..23).toList()
        val labels = hours.map { LocalTime.of(it, 0).format(formatter) }.toTypedArray<CharSequence>()
        val values = hours.map { it.toString() }.toTypedArray<CharSequence>()
        val start = requirePreference<ListPreference>(R.string.card_notifications_quiet_start_key)
        val end = requirePreference<ListPreference>(R.string.card_notifications_quiet_end_key)
        val dailyQuoteHour = requirePreference<ListPreference>(R.string.card_notifications_daily_quote_hour_key)
        for (preference in listOf(start, end, dailyQuoteHour)) {
            preference.entries = labels
            preference.entryValues = values
        }

        val quietHours = requirePreference<SwitchPreferenceCompat>(R.string.card_notifications_quiet_hours_key)

        fun updateSummary(
            startValue: String? = start.value,
            endValue: String? = end.value,
        ) {
            val startHour = startValue?.toIntOrNull() ?: return
            val endHour = endValue?.toIntOrNull() ?: return
            quietHours.summary =
                getString(
                    CommonString.card_notifications_quiet_hours_summary,
                    labels[startHour],
                    labels[endHour],
                )
        }
        updateSummary()
        start.setOnPreferenceChangeListener { _, newValue ->
            updateSummary(startValue = newValue as String)
            true
        }
        end.setOnPreferenceChangeListener { _, newValue ->
            updateSummary(endValue = newValue as String)
            true
        }
    }

    companion object {
        /** Value of 'Currently selected deck', see [com.ichi2.anki.cardnotifications.CardNotificationSettings.deckId] */
        private const val CURRENT_DECK_VALUE = "0"
    }
}
