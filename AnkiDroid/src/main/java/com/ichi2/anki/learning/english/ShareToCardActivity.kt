// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.english

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.ichi2.anki.CommonString
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.learning.LearningFeature
import com.ichi2.anki.learning.LearningSettings
import timber.log.Timber

/**
 * 'English card' in the share menu of other apps (option 'Create cards from other apps'): opens
 * the shared text in [AddEnglishWordFragment], or in the [ReaderFragment] if it is long and the
 * reader is enabled.
 *
 * This activity is disabled in the manifest, and enabled with its option by
 * [com.ichi2.anki.learning.LearningComponents].
 */
class ShareToCardActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text =
            intent
                ?.takeIf { it.action == Intent.ACTION_SEND }
                ?.getCharSequenceExtra(Intent.EXTRA_TEXT)
                ?.toString()
                ?.trim()
                .orEmpty()
        val settings = LearningSettings.from(this)
        when {
            !settings.isEnabled(LearningFeature.SHARE_TO_CARD) -> Timber.w("share to card is disabled")
            text.isEmpty() -> showThemedToast(this, getString(CommonString.learning_share_empty), true)
            else -> startActivity(intentFor(text, settings))
        }
        finish()
    }

    private fun intentFor(
        text: String,
        settings: LearningSettings,
    ): Intent =
        if (settings.isEnabled(LearningFeature.READER) && TextSelection.words(text).size > READER_MIN_WORDS) {
            ReaderFragment.getIntent(this, text)
        } else {
            AddEnglishWordFragment.getIntent(this, text)
        }

    companion object {
        /** Texts with more words are opened in the reader */
        const val READER_MIN_WORDS = 30
    }
}
