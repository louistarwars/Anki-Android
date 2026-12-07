// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.ichi2.anki.R
import com.ichi2.anki.common.preferences.sharedPrefs

/**
 * The settings of the Notion bridge. The token isn't here: see [NotionTokenStore].
 */
data class NotionBridgeSettings(
    val notetypesDataSource: String,
    val decksDataSource: String,
    val inboxDataSource: String,
    val autoSync: Boolean,
    val addViaClaudeTag: Boolean,
) {
    companion object {
        // the databases of the page 'Anki ↔ Claude', to find their data sources again (see NOTION_BRIDGE.md)
        const val NOTETYPES_DATABASE = "42f0635c-b169-8118-8814-f78cfc9c0cfa"
        const val DECKS_DATABASE = "42f0635c-b169-81d4-acf0-d9779357b5d4"
        const val INBOX_DATABASE = "42f0635c-b169-8166-b5d3-dcec99533aa6"

        const val NOTETYPES_DATA_SOURCE = "42f0635c-b169-813a-98e2-000bb55b35d4"
        const val DECKS_DATA_SOURCE = "42f0635c-b169-812f-8c73-000bcf308a45"
        const val INBOX_DATA_SOURCE = "42f0635c-b169-8195-91e7-000b38b3ba2b"

        fun load(context: Context): NotionBridgeSettings {
            val prefs = context.sharedPrefs()

            fun string(
                key: Int,
                default: String,
            ) = prefs.getString(context.getString(key), null)?.trim()?.takeIf { it.isNotEmpty() } ?: default
            return NotionBridgeSettings(
                notetypesDataSource = string(R.string.notion_bridge_notetypes_source_key, NOTETYPES_DATA_SOURCE),
                decksDataSource = string(R.string.notion_bridge_decks_source_key, DECKS_DATA_SOURCE),
                inboxDataSource = string(R.string.notion_bridge_inbox_source_key, INBOX_DATA_SOURCE),
                autoSync = prefs.getBoolean(context.getString(R.string.notion_bridge_auto_sync_key), true),
                addViaClaudeTag = prefs.getBoolean(context.getString(R.string.notion_bridge_via_claude_key), true),
            )
        }
    }
}

/**
 * What the last cycle did, shown in the settings.
 * @param lastRunAt when the last cycle ended, in milliseconds
 */
data class NotionBridgeState(
    val lastRunAt: Long?,
    val imported: Int,
    val errors: Int,
    val technicalError: String?,
    val technicalErrorAt: Long?,
) {
    companion object {
        private const val PREFS_FILE = "notion_bridge_state"
        private const val PREF_LAST_RUN = "lastRunAt"
        private const val PREF_IMPORTED = "imported"
        private const val PREF_ERRORS = "errors"
        private const val PREF_TECHNICAL_ERROR = "technicalError"
        private const val PREF_TECHNICAL_ERROR_AT = "technicalErrorAt"

        private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

        fun load(context: Context): NotionBridgeState {
            val prefs = prefs(context)
            return NotionBridgeState(
                lastRunAt = prefs.getLong(PREF_LAST_RUN, 0).takeIf { it > 0 },
                imported = prefs.getInt(PREF_IMPORTED, 0),
                errors = prefs.getInt(PREF_ERRORS, 0),
                technicalError = prefs.getString(PREF_TECHNICAL_ERROR, null),
                technicalErrorAt = prefs.getLong(PREF_TECHNICAL_ERROR_AT, 0).takeIf { it > 0 },
            )
        }

        fun save(
            context: Context,
            at: Long,
            imported: Int,
            errors: Int,
            technicalError: String?,
        ) {
            prefs(context).edit {
                putLong(PREF_LAST_RUN, at)
                putInt(PREF_IMPORTED, imported)
                putInt(PREF_ERRORS, errors)
                if (technicalError != null) {
                    putString(PREF_TECHNICAL_ERROR, technicalError)
                    putLong(PREF_TECHNICAL_ERROR_AT, at)
                }
            }
        }
    }
}
