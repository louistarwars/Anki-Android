// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.ui

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.Fragment
import com.ichi2.anki.R
import com.ichi2.anki.preferences.LearningToolsSettingsFragment
import com.ichi2.anki.preferences.PreferencesActivity
import com.ichi2.compose.theme.AnkiDroidTheme
import androidx.appcompat.R as AppCompatR

/**
 * A screen of the learning tools: an app bar with [title] and a back arrow, above [content].
 * [content] receives the padding of the app bar (and of the keyboard).
 *
 * The screens are shown in a [com.ichi2.anki.SingleFragmentActivity], which already applies the
 * insets of the system bars: only the keyboard is handled here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearningScaffold(
    title: String,
    onNavigateUp: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    snackbarHostState: SnackbarHostState? = null,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        snackbarHost = { snackbarHostState?.let { SnackbarHost(it) } },
        contentWindowInsets = WindowInsets.ime.exclude(WindowInsets.navigationBars),
        bottomBar = bottomBar,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                windowInsets = WindowInsets(0),
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(
                            painter = painterResource(R.drawable.ic_baseline_arrow_back_24),
                            contentDescription = stringResource(AppCompatR.string.abc_action_bar_up_description),
                        )
                    }
                },
                actions = actions,
            )
        },
        content = content,
    )
}

/** A fragment showing a Compose screen of the learning tools, in [AnkiDroidTheme] */
abstract class LearningComposeFragment : Fragment() {
    @Composable
    abstract fun Content()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            // not ComposeView.Content(): this fragment's content
            setContent { AnkiDroidTheme { this@LearningComposeFragment.Content() } }
        }

    protected fun navigateUp() = requireActivity().onBackPressedDispatcher.onBackPressed()
}

/** Opens the settings of the learning tools */
fun openLearningSettings(context: Context) =
    context.startActivity(PreferencesActivity.getIntent(context, LearningToolsSettingsFragment::class))
