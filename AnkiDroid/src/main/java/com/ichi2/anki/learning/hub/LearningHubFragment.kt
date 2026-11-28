// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.hub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ichi2.anki.CommonString
import com.ichi2.anki.learning.LearningSettings
import com.ichi2.anki.learning.ui.LearningComposeFragment
import com.ichi2.anki.learning.ui.LearningScaffold
import com.ichi2.anki.preferences.LearningToolsSettingsFragment
import com.ichi2.anki.preferences.PreferencesActivity

/** Lists the screens of the enabled learning tools */
class LearningHubFragment : LearningComposeFragment() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val tools =
            remember {
                val settings = LearningSettings.from(context)
                LearningTools.ALL.filter { tool -> tool.features.any { settings.isEnabled(it) } }
            }
        LearningScaffold(title = stringResource(CommonString.learning_tools_title), onNavigateUp = ::navigateUp) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding =
                    androidx.compose.foundation.layout
                        .PaddingValues(16.dp),
            ) {
                if (tools.isEmpty()) {
                    item {
                        Text(stringResource(CommonString.learning_hub_empty), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                items(tools) { tool ->
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { context.startActivity(tool.intent(context)) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(stringResource(tool.title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(tool.summary), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                item {
                    TextButton(onClick = {
                        context.startActivity(PreferencesActivity.getIntent(context, LearningToolsSettingsFragment::class))
                    }) {
                        Text(stringResource(CommonString.learning_hub_settings))
                    }
                }
            }
        }
    }
}
