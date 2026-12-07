// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.preferences

import android.content.SharedPreferences
import android.text.InputType
import android.text.format.DateUtils
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceDataStore
import com.ichi2.anki.CommonPlurals
import com.ichi2.anki.CommonString
import com.ichi2.anki.R
import com.ichi2.anki.common.permissions.canPostNotifications
import com.ichi2.anki.notionbridge.NotionBridge
import com.ichi2.anki.notionbridge.NotionBridgeScheduler
import com.ichi2.anki.notionbridge.NotionBridgeState
import com.ichi2.anki.notionbridge.NotionBridgeTrigger
import com.ichi2.anki.notionbridge.NotionTokenStore
import com.ichi2.anki.notionbridge.message
import com.ichi2.anki.snackbar.showSnackbar
import com.ichi2.utils.Permissions.attemptToEnableNotifications
import kotlinx.coroutines.launch
import timber.log.Timber

/** Settings of the Notion bridge: see NOTION_BRIDGE.md */
class NotionBridgeSettingsFragment : SettingsFragment() {
    override val preferenceResource: Int
        get() = R.xml.preferences_notion_bridge
    override val analyticsScreenNameConstant: String
        get() = "prefs.notionBridge"

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val tokenStore by lazy { NotionTokenStore(requireContext()) }

    /** Preferences which change the periodic cycle */
    private val schedulingKeys by lazy {
        setOf(getString(R.string.notion_bridge_auto_sync_key))
    }

    override fun initSubscreen() {
        requirePreference<EditTextPreference>(R.string.notion_bridge_token_key).apply {
            // the token goes to the encrypted store, and is never shown again
            preferenceDataStore =
                object : PreferenceDataStore() {
                    override fun getString(
                        key: String?,
                        defValue: String?,
                    ): String = ""

                    override fun putString(
                        key: String?,
                        value: String?,
                    ) {
                        val token = value?.trim().orEmpty()
                        try {
                            if (token.isEmpty()) tokenStore.clear() else tokenStore.set(token)
                        } catch (e: Exception) {
                            Timber.w("the token couldn't be saved: %s", e.javaClass.simpleName)
                            showSnackbar(CommonString.notion_bridge_token_not_saved)
                            return
                        }
                        NotionBridgeScheduler.applySettings(requireContext())
                        updateTokenSummary()
                        if (token.isNotEmpty() && !canPostNotifications(requireContext())) {
                            attemptToEnableNotifications(notificationPermissionLauncher)
                        }
                    }
                }
            setOnBindEditTextListener { editText ->
                editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                editText.setText("")
            }
        }
        updateTokenSummary()

        requirePreference<Preference>(R.string.notion_bridge_sync_now_key).setOnPreferenceClickListener {
            syncNow()
            true
        }
        updateLastCycle()
    }

    private fun updateTokenSummary() {
        requirePreference<EditTextPreference>(R.string.notion_bridge_token_key).summary =
            getString(if (tokenStore.isConfigured) CommonString.notion_bridge_token_set else CommonString.notion_bridge_token_unset)
    }

    private fun syncNow() {
        showSnackbar(CommonString.notion_bridge_running)
        val context = requireContext().applicationContext
        lifecycleScope.launch {
            val result = NotionBridge.runOnce(context, NotionBridgeTrigger.MANUAL)
            if (!isAdded) return@launch
            showSnackbar(result.message(requireContext()))
            updateLastCycle()
        }
    }

    /** Date, notes imported and errors of the last cycle, and the last technical error */
    private fun updateLastCycle() {
        val state = NotionBridgeState.load(requireContext())
        val lastRun = state.lastRunAt
        val summary =
            if (lastRun == null) {
                getString(CommonString.notion_bridge_last_cycle_never)
            } else {
                getString(
                    CommonString.notion_bridge_last_cycle_summary,
                    formatDate(lastRun),
                    resources.getQuantityString(CommonPlurals.notion_bridge_notes_imported, state.imported, state.imported),
                    resources.getQuantityString(CommonPlurals.notion_bridge_errors, state.errors, state.errors),
                )
            }
        val error =
            state.technicalError
                ?.let { message ->
                    "\n" + getString(CommonString.notion_bridge_last_technical_error, formatDate(state.technicalErrorAt ?: 0), message)
                }.orEmpty()
        requirePreference<Preference>(R.string.notion_bridge_last_cycle_key).summary = summary + error
    }

    private fun formatDate(millis: Long): String =
        DateUtils.formatDateTime(requireContext(), millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences,
        key: String?,
    ) {
        super.onSharedPreferenceChanged(sharedPreferences, key)
        if (key in schedulingKeys) NotionBridgeScheduler.applySettings(requireContext())
    }
}
