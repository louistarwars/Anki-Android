// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.preferences

import android.Manifest
import android.app.DatePickerDialog
import android.content.SharedPreferences
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.preference.ListPreference
import androidx.preference.Preference
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CommonString
import com.ichi2.anki.R
import com.ichi2.anki.SingleFragmentActivity
import com.ichi2.anki.common.permissions.hasPermission
import com.ichi2.anki.launchCatchingTask
import com.ichi2.anki.learning.LearningClock
import com.ichi2.anki.learning.LearningComponents
import com.ichi2.anki.learning.LearningFeature
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.exam.ExamPlanScheduler
import com.ichi2.anki.learning.hub.LearningHubFragment
import com.ichi2.anki.learning.notetypes.LearningNoteType
import com.ichi2.anki.learning.notetypes.LearningNoteTypes
import com.ichi2.anki.learning.notetypes.StarterPack
import com.ichi2.anki.learning.notetypes.addStarterPack
import com.ichi2.anki.learning.notetypes.installLearningNoteType
import com.ichi2.anki.snackbar.showSnackbar
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Settings of the 'French & English' learning tools. Every tool is an option, disabled by default.
 *
 * Enabling a tool which needs a note type adds the note type to the collection. Disabling a tool never
 * removes a note type: the notes and their reviews are kept.
 */
class LearningToolsSettingsFragment : SettingsFragment() {
    override val preferenceResource: Int
        get() = R.xml.preferences_learning_tools
    override val analyticsScreenNameConstant: String
        get() = "prefs.learningTools"

    /** Speech recognition (recitation, pronunciation, hands-free review) needs the microphone */
    private val microphonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (!isGranted) showSnackbar(CommonString.learning_microphone_required)
        }

    override fun initSubscreen() {
        requirePreference<Preference>(R.string.learning_open_hub_key).setOnPreferenceClickListener {
            startActivity(SingleFragmentActivity.getIntent(requireContext(), LearningHubFragment::class))
            true
        }
        requirePreference<Preference>(R.string.learning_card_notifications_link_key).setOnPreferenceClickListener {
            startActivity(PreferencesActivity.getIntent(requireContext(), CardNotificationsSettingsFragment::class))
            true
        }
        setupStarterPack(R.string.learning_quote_starter_key, StarterPack.QUOTES)
        setupStarterPack(R.string.learning_dissertation_starter_key, StarterPack.ESSAYS)
        setupStarterPack(R.string.learning_english_starter_key, StarterPack.ENGLISH)
        setupExamPreferences()
        requirePreference<ListPreference>(R.string.learning_daily_goal_key).setSummaryProvider { preference ->
            val goal = preference as ListPreference
            if (goal.value == "0") goal.entry else getString(CommonString.learning_daily_goal_summary, goal.entry)
        }
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences,
        key: String?,
    ) {
        super.onSharedPreferenceChanged(sharedPreferences, key)
        if (key in examKeys) ExamPlanScheduler.applySettings(requireContext())
        val feature = LearningFeature.entries.firstOrNull { getString(it.keyRes) == key } ?: return
        if (!sharedPreferences.getBoolean(key, false)) {
            LearningComponents.apply(requireContext())
            return
        }
        noteTypesOf(feature).takeIf { it.isNotEmpty() }?.let { installNoteTypes(it) }
        if (feature in MICROPHONE_FEATURES && !hasPermission(requireContext(), Manifest.permission.RECORD_AUDIO)) {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
        LearningComponents.apply(requireContext())
    }

    private val examKeys: List<String>
        get() =
            listOf(
                R.string.learning_exam_key,
                R.string.learning_exam_date_key,
                R.string.learning_exam_deck_key,
                R.string.learning_exam_adjust_key,
            ).map { getString(it) }

    private fun installNoteTypes(types: List<LearningNoteType>) =
        launchCatchingTask {
            val added = withCol { types.filter { installLearningNoteType(it).second }.map { it.name } }
            if (added.isNotEmpty()) {
                showSnackbar(getString(CommonString.learning_note_type_added, added.joinToString(", ")))
            }
        }

    private fun setupStarterPack(
        keyRes: Int,
        pack: StarterPack,
    ) {
        requirePreference<Preference>(keyRes).setOnPreferenceClickListener {
            launchCatchingTask {
                val result = withCol { addStarterPack(requireContext().assets, pack) }
                if (result.addedNotes == 0) {
                    showSnackbar(CommonString.learning_starter_already_added)
                } else {
                    showSnackbar(getString(CommonString.learning_starter_added, result.addedNotes, result.decks.joinToString(", ")))
                }
            }
            true
        }
    }

    private fun setupExamPreferences() {
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
        val datePreference = requirePreference<Preference>(R.string.learning_exam_date_key)

        fun updateDateSummary() {
            datePreference.summary = LearningSettings.from(requireContext()).examDate?.format(formatter)
        }
        updateDateSummary()
        datePreference.setOnPreferenceClickListener {
            val today = LearningClock.today()
            val initial = LearningSettings.from(requireContext()).examDate ?: today.plusMonths(1)
            DatePickerDialog(
                requireContext(),
                { _, year, month, day ->
                    preferenceManager.sharedPreferences?.edit {
                        putString(getString(R.string.learning_exam_date_key), LocalDate.of(year, month + 1, day).toString())
                    }
                    updateDateSummary()
                },
                initial.year,
                initial.monthValue - 1,
                initial.dayOfMonth,
            ).show()
            true
        }

        val deckPreference = requirePreference<ListPreference>(R.string.learning_exam_deck_key)
        deckPreference.entries = emptyArray()
        deckPreference.entryValues = emptyArray()
        launchCatchingTask {
            val decks = withCol { decks.allNamesAndIds(skipEmptyDefault = true, includeFiltered = false) }
            if (!isAdded) return@launchCatchingTask
            deckPreference.entries = decks.map { it.name }.toTypedArray()
            deckPreference.entryValues = decks.map { it.id.toString() }.toTypedArray()
        }
    }

    companion object {
        private val MICROPHONE_FEATURES = setOf(LearningFeature.RECITATION, LearningFeature.PRONUNCIATION, LearningFeature.HANDS_FREE)

        /** The note types a feature needs */
        fun noteTypesOf(feature: LearningFeature): List<LearningNoteType> =
            when (feature) {
                LearningFeature.QUOTE_NOTE_TYPE -> listOf(LearningNoteTypes.QUOTE)
                LearningFeature.IDEAS_NETWORK -> listOf(LearningNoteTypes.QUOTE, LearningNoteTypes.IDEA)
                LearningFeature.DISSERTATION -> listOf(LearningNoteTypes.ESSAY_SUBJECT)
                LearningFeature.ENGLISH_NOTE_TYPE -> listOf(LearningNoteTypes.ENGLISH_VOCABULARY)
                LearningFeature.ENGLISH_TRAPS ->
                    listOf(LearningNoteTypes.FALSE_FRIEND, LearningNoteTypes.PHRASAL_VERB, LearningNoteTypes.ENGLISH_GRAMMAR)
                LearningFeature.SHARE_TO_CARD, LearningFeature.READER -> listOf(LearningNoteTypes.ENGLISH_VOCABULARY)
                else -> emptyList()
            }
    }
}
