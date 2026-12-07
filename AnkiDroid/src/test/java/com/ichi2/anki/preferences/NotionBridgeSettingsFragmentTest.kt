// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.preferences

import androidx.preference.EditTextPreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.notionbridge.NotionTokenStore
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class NotionBridgeSettingsFragmentTest : RobolectricTest() {
    @After
    fun removeToken() = NotionTokenStore(targetContext).clear()

    private fun withSettings(block: NotionBridgeSettingsFragment.() -> Unit) {
        val intent = PreferencesActivity.getIntent(targetContext, NotionBridgeSettingsFragment::class)
        ActivityScenario.launch<PreferencesActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val preferences = activity.fragment as PreferencesFragment
                val fragment =
                    preferences.childFragmentManager.findFragmentByTag(NotionBridgeSettingsFragment::class.java.name)
                        as NotionBridgeSettingsFragment
                fragment.block()
            }
        }
    }

    @Test
    fun `the token goes to the encrypted store, never to the preferences`() {
        withSettings {
            val token = requirePreference<EditTextPreference>(R.string.notion_bridge_token_key)
            assertTrue(token.isPersistent, "else the token is never saved")
            assertNotNull(token.preferenceDataStore)

            token.text = "ntn_secret_value"

            val prefs = targetContext.sharedPrefs()
            assertFalse(prefs.contains(getString(R.string.notion_bridge_token_key)))
            assertFalse("ntn_secret_value" in prefs.all.values.map { it.toString() })
        }
    }
}
