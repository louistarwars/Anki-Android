// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.ichi2.anki.cardviewer.SingleCardSide
import timber.log.Timber
import java.io.File
import java.io.IOException

/**
 * Keeps the drawn sides of the notified card, so 'Show answer' is instant: the back of the card is
 * drawn with the front, before the notification is posted.
 *
 * Only the files of one card are kept.
 */
class CardBitmapCache(
    context: Context,
) {
    private val directory = File(context.cacheDir, "card_notifications")

    private fun file(
        card: NotifiedCard,
        side: SingleCardSide,
    ) = File(directory, "${card.cardId}_${card.mod}_${card.reps}_${side.name.lowercase()}.png")

    fun save(
        card: NotifiedCard,
        side: SingleCardSide,
        bitmap: Bitmap,
    ) {
        try {
            directory.mkdirs()
            file(card, side).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: IOException) {
            Timber.w(e, "could not save card bitmap")
        }
    }

    fun load(
        card: NotifiedCard,
        side: SingleCardSide,
    ): Bitmap? {
        val file = file(card, side)
        if (!file.exists()) return null
        return BitmapFactory.decodeFile(file.path)
    }

    /** Deletes the bitmaps of other cards */
    fun keepOnly(card: NotifiedCard?) {
        val keep = SingleCardSide.entries.mapNotNull { side -> card?.let { file(it, side).name } }.toSet()
        directory.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }
}
