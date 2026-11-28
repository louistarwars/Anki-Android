// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.IdRes
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.app.RemoteInput
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CommonString
import com.ichi2.anki.IntentHandler
import com.ichi2.anki.NotificationChannel
import com.ichi2.anki.R
import com.ichi2.anki.common.permissions.canPostNotifications
import com.ichi2.anki.learning.DailyItem
import com.ichi2.anki.libanki.CardId
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.notifications.NotificationId
import com.ichi2.themes.Themes
import timber.log.Timber
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import com.ichi2.anki.common.android.R as CommonR

/**
 * Builds and posts the card notification.
 *
 * The notification is decorated by the system (app name, time, expand arrow). Collapsed, it shows
 * the deck name and the text of the card. Expanded, it shows the card as drawn by
 * [CardBitmapRenderer], with buttons styled like the ones of the study screen: 'Show answer', then
 * Again / Hard / Good / Easy with their intervals. 4 buttons can't be notification actions (at most
 * 3 are shown), so they are part of the custom layout.
 */
object CardNotificationPresenter {
    @VisibleForTesting
    const val NOTIFICATION_TAG = "com.ichi2.anki.card_notification"
    private const val EXTRA_NOTIFIED_CARD_ID = "com.ichi2.anki.cardnotifications.NOTIFIED_CARD_ID"

    /** The maximum height of the card bitmap */
    private const val MAX_CARD_HEIGHT_DP = 240

    /** Space used by the system around the content of an expanded notification */
    private const val HORIZONTAL_INSETS_DP = 56
    private const val CARD_CORNER_RADIUS_DP = 10

    /** How long a message (for example 'Good · back in 10m') stays visible */
    val MESSAGE_TIMEOUT = 6.seconds

    // request codes of the pending intents: one per button
    private const val REQUEST_SHOW_ANSWER = 1
    private const val REQUEST_OPEN = 2
    private const val REQUEST_DISMISS = 3
    private const val REQUEST_REPLY = 4
    private const val REQUEST_DAILY_QUOTE = 5
    private const val REQUEST_ANSWER_BASE = 10

    private const val DAILY_QUOTE_TAG = "com.ichi2.anki.daily_quote"

    private val ratings = listOf(Rating.AGAIN, Rating.HARD, Rating.GOOD, Rating.EASY)

    /** The size of the bitmap of a card for the current screen */
    fun renderRequest(
        context: Context,
        html: String,
        scrollToAnswer: Boolean,
    ): CardBitmapRenderer.Request {
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        // notifications are mostly seen in portrait: use the smallest screen dimension
        val screenWidthPx = min(metrics.widthPixels, metrics.heightPixels)
        val widthPx = (screenWidthPx - HORIZONTAL_INSETS_DP * density).roundToInt().coerceAtLeast((200 * density).roundToInt())
        return CardBitmapRenderer.Request(
            html = html,
            widthPx = widthPx,
            maxHeightPx = (MAX_CARD_HEIGHT_DP * density).roundToInt(),
            backgroundColor = themeColors(context).cardBackground,
            scrollToAnswer = scrollToAnswer,
            cornerRadiusPx = CARD_CORNER_RADIUS_DP * density,
        )
    }

    /**
     * Shows the question of a card
     * @param alert whether to make a sound/vibrate (a new card), or update silently
     */
    fun showQuestion(
        context: Context,
        state: CardNotificationState,
        bitmap: Bitmap?,
        style: CardNotificationStyle,
        alert: Boolean,
        replyEnabled: Boolean = false,
    ) {
        val colors = themeColors(context)
        val views = RemoteViews(context.packageName, R.layout.view_card_notification_question)
        views.setCardContent(context, bitmap, state.questionText, state.hasRichContent, style)
        views.tintButton(R.id.card_notification_show_answer_background, R.id.card_notification_show_answer_label, colors.showAnswer)
        views.setOnClickPendingIntent(
            R.id.card_notification_show_answer,
            broadcast(context, CardNotificationActionReceiver.ACTION_SHOW_ANSWER, REQUEST_SHOW_ANSWER, state),
        )
        views.setContentDescription(R.id.card_notification_show_answer, context.getString(CommonString.show_answer))

        val builder =
            baseBuilder(context, state, alert)
                .setContentText(collapsedText(context, state.questionText, state.hasRichContent))
                .setCustomBigContentView(views)
        if (replyEnabled) builder.addAction(replyAction(context, state))
        post(context, builder, state.card.cardId)
    }

    /** 'Reply': the answer is typed in the notification, then corrected word by word */
    private fun replyAction(
        context: Context,
        state: CardNotificationState,
    ): NotificationCompat.Action {
        val intent =
            Intent(context, CardNotificationActionReceiver::class.java)
                .setAction(CardNotificationActionReceiver.ACTION_REPLY)
                .also { state.writeTo(it) }
        // mutable: the system adds the typed text to the intent
        val pendingIntent = PendingIntentCompat.getBroadcast(context, REQUEST_REPLY, intent, PendingIntent.FLAG_UPDATE_CURRENT, true)!!
        val remoteInput =
            RemoteInput
                .Builder(CardNotificationActionReceiver.KEY_REPLY)
                .setLabel(context.getString(CommonString.card_notifications_reply_hint))
                .build()
        return NotificationCompat.Action
            .Builder(R.drawable.ic_star_notify, context.getString(CommonString.card_notifications_reply_action), pendingIntent)
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()
    }

    /** Shows the quote of the day, to read */
    @SuppressLint("MissingPermission") // checked by canPostNotifications
    fun showDailyQuote(
        context: Context,
        item: DailyItem,
    ) {
        if (!canPostNotifications(context)) return
        val text = if (item.detail.isEmpty()) item.text else "${item.text}\n— ${item.detail}"
        val open = Intent(context, IntentHandler::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val builder =
            NotificationCompat
                .Builder(context, NotificationChannel.CARD_NOTIFICATIONS.id)
                .setSmallIcon(R.drawable.ic_star_notify)
                .setColor(context.getColor(CommonR.color.material_light_blue_700))
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setContentTitle(context.getString(CommonString.learning_quote_of_the_day))
                .setContentText(item.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(
                    PendingIntentCompat.getActivity(context, REQUEST_DAILY_QUOTE, open, PendingIntent.FLAG_UPDATE_CURRENT, false),
                ).setAutoCancel(true)
        try {
            NotificationManagerCompat.from(context).notify(DAILY_QUOTE_TAG, NotificationId.DAILY_QUOTE, builder.build())
        } catch (e: SecurityException) {
            Timber.w(e, "notification permission revoked")
        }
    }

    /** Shows the answer of a card, with the 4 answer buttons */
    fun showAnswer(
        context: Context,
        state: CardNotificationState,
        bitmap: Bitmap?,
        style: CardNotificationStyle,
        feedback: String? = null,
    ) {
        val colors = themeColors(context)
        val views = RemoteViews(context.packageName, R.layout.view_card_notification_answer)
        views.setCardContent(context, bitmap, state.answerText, state.hasRichContent, style)
        if (feedback != null) {
            views.setTextViewText(R.id.card_notification_feedback, feedback)
            views.setViewVisibility(R.id.card_notification_feedback, View.VISIBLE)
        }

        val buttons =
            listOf(
                AnswerButton(
                    R.id.card_notification_ease1,
                    R.id.card_notification_ease1_background,
                    R.id.card_notification_ease1_time,
                    R.id.card_notification_ease1_label,
                ),
                AnswerButton(
                    R.id.card_notification_ease2,
                    R.id.card_notification_ease2_background,
                    R.id.card_notification_ease2_time,
                    R.id.card_notification_ease2_label,
                ),
                AnswerButton(
                    R.id.card_notification_ease3,
                    R.id.card_notification_ease3_background,
                    R.id.card_notification_ease3_time,
                    R.id.card_notification_ease3_label,
                ),
                AnswerButton(
                    R.id.card_notification_ease4,
                    R.id.card_notification_ease4_background,
                    R.id.card_notification_ease4_time,
                    R.id.card_notification_ease4_label,
                ),
            )
        buttons.forEachIndexed { index, button ->
            val rating = ratings[index]
            val label = context.getString(rating.labelRes())
            val time = state.answerButtonLabels.getOrNull(index).orEmpty()
            views.setTextViewText(button.label, label)
            views.setTextViewText(button.time, time)
            views.tintButton(button.background, button.label, colors.answerButtons[index])
            views.setTextColor(button.time, colors.answerButtons[index].text)
            views.setContentDescription(button.root, if (time.isEmpty()) label else "$label, $time")
            views.setOnClickPendingIntent(
                button.root,
                broadcast(context, CardNotificationActionReceiver.ACTION_ANSWER, REQUEST_ANSWER_BASE + index, state) {
                    putExtra(CardNotificationActionReceiver.EXTRA_RATING, rating.number)
                },
            )
        }

        val builder =
            baseBuilder(context, state, alert = false)
                .setContentText(collapsedText(context, state.answerText, state.hasRichContent))
                .setCustomBigContentView(views)
        post(context, builder, state.card.cardId)
    }

    /**
     * Replaces the card notification with a short message, for example 'Good · back in 10m'.
     * @param timeout dismisses the message after this duration. `null`: the message stays
     */
    fun showMessage(
        context: Context,
        title: String,
        text: String,
        studyDeckId: DeckId?,
        timeout: Duration? = MESSAGE_TIMEOUT,
    ) {
        val builder =
            NotificationCompat
                .Builder(context, NotificationChannel.CARD_NOTIFICATIONS.id)
                .setSmallIcon(R.drawable.ic_star_notify)
                .setColor(context.getColor(CommonR.color.material_light_blue_700))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openIntent(context, studyDeckId))
                .setAutoCancel(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
        if (timeout != null) builder.setTimeoutAfter(timeout.inWholeMilliseconds)
        post(context, builder, cardId = null)
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, NotificationId.CARD_NOTIFICATION)
    }

    /** The id of the card currently displayed by a card notification, if any */
    fun displayedCardId(context: Context): CardId? =
        try {
            NotificationManagerCompat
                .from(context)
                .activeNotifications
                .firstOrNull { it.tag == NOTIFICATION_TAG && it.id == NotificationId.CARD_NOTIFICATION }
                ?.notification
                ?.extras
                ?.getLong(EXTRA_NOTIFIED_CARD_ID, 0L)
                ?.takeIf { it != 0L }
        } catch (e: Exception) {
            Timber.w(e, "could not read active notifications")
            null
        }

    private fun baseBuilder(
        context: Context,
        state: CardNotificationState,
        alert: Boolean,
    ): NotificationCompat.Builder {
        val publicVersion =
            NotificationCompat
                .Builder(context, NotificationChannel.CARD_NOTIFICATIONS.id)
                .setSmallIcon(R.drawable.ic_star_notify)
                .setColor(context.getColor(CommonR.color.material_light_blue_700))
                .setContentTitle(context.getString(CommonString.card_notifications_public_title))
                .build()
        return NotificationCompat
            .Builder(context, NotificationChannel.CARD_NOTIFICATIONS.id)
            .setSmallIcon(R.drawable.ic_star_notify)
            .setColor(context.getColor(CommonR.color.material_light_blue_700))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentTitle(state.deckName)
            .setTicker(state.deckName)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setContentIntent(openIntent(context, state.studyDeckId))
            .setDeleteIntent(broadcast(context, CardNotificationActionReceiver.ACTION_DISMISS, REQUEST_DISMISS, state))
            .setAutoCancel(true)
            .setSilent(!alert)
            .setOnlyAlertOnce(!alert)
            .setShowWhen(true)
            .setWhen(state.questionShownAt)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addExtras(Bundle().apply { putLong(EXTRA_NOTIFIED_CARD_ID, state.card.cardId) })
    }

    @SuppressLint("MissingPermission") // checked by canPostNotifications
    private fun post(
        context: Context,
        builder: NotificationCompat.Builder,
        cardId: CardId?,
    ) {
        if (!canPostNotifications(context)) {
            Timber.i("card notification not posted: notifications are disabled")
            return
        }
        Timber.i("posting card notification for card %s", cardId)
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_TAG, NotificationId.CARD_NOTIFICATION, builder.build())
        } catch (e: SecurityException) {
            Timber.w(e, "notification permission revoked")
        }
    }

    /** Shows the drawn card, or its text if it could not be drawn */
    private fun RemoteViews.setCardContent(
        context: Context,
        bitmap: Bitmap?,
        text: String,
        hasRichContent: Boolean,
        style: CardNotificationStyle,
    ) {
        if (bitmap != null) {
            setImageViewBitmap(R.id.card_notification_image, bitmap)
            setContentDescription(R.id.card_notification_image, text)
            setViewVisibility(R.id.card_notification_image, View.VISIBLE)
            setViewVisibility(R.id.card_notification_text, View.GONE)
            setViewVisibility(R.id.card_notification_hint, View.GONE)
            return
        }
        setTextViewText(R.id.card_notification_text, text)
        setViewVisibility(R.id.card_notification_text, View.VISIBLE)
        setViewVisibility(R.id.card_notification_image, View.GONE)
        val hint =
            when {
                style == CardNotificationStyle.CARD_DESIGN -> CommonString.card_notifications_render_failed_hint
                hasRichContent -> CommonString.card_notifications_rich_content_hint
                else -> null
            }
        if (hint != null) {
            setTextViewText(R.id.card_notification_hint, context.getString(hint))
            setViewVisibility(R.id.card_notification_hint, View.VISIBLE)
        } else {
            setViewVisibility(R.id.card_notification_hint, View.GONE)
        }
    }

    private fun collapsedText(
        context: Context,
        text: String,
        hasRichContent: Boolean,
    ): String = text.ifBlank { if (hasRichContent) context.getString(CommonString.card_notifications_media_hint) else "" }

    private fun RemoteViews.tintButton(
        @IdRes background: Int,
        @IdRes label: Int,
        colors: ButtonColors,
    ) {
        // ImageView.setColorFilter keeps the rounded corners of the background shape
        setInt(background, "setColorFilter", colors.background)
        setTextColor(label, colors.text)
    }

    private fun broadcast(
        context: Context,
        action: String,
        requestCode: Int,
        state: CardNotificationState,
        extras: Intent.() -> Unit = {},
    ): PendingIntent {
        val intent =
            Intent(context, CardNotificationActionReceiver::class.java)
                .setAction(action)
                .also { state.writeTo(it) }
                .apply(extras)
        return PendingIntentCompat.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)!!
    }

    /** Opens the study screen of [deckId] */
    private fun openIntent(
        context: Context,
        deckId: DeckId?,
    ): PendingIntent {
        val intent =
            if (deckId != null && deckId != 0L) {
                IntentHandler.getReviewDeckIntent(context, deckId)
            } else {
                Intent(context, IntentHandler::class.java)
            }
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        return PendingIntentCompat.getActivity(context, REQUEST_OPEN, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)!!
    }

    private fun Rating.labelRes() =
        when (this) {
            Rating.AGAIN -> CommonString.ease_button_again
            Rating.HARD -> CommonString.ease_button_hard
            Rating.GOOD -> CommonString.ease_button_good
            Rating.EASY, Rating.UNRECOGNIZED -> CommonString.ease_button_easy
        }

    fun ratingLabel(
        context: Context,
        rating: Rating,
    ): String = context.getString(rating.labelRes())

    private data class AnswerButton(
        @IdRes val root: Int,
        @IdRes val background: Int,
        @IdRes val time: Int,
        @IdRes val label: Int,
    )

    data class ButtonColors(
        @ColorInt val background: Int,
        @ColorInt val text: Int,
    )

    /** Colors of the current AnkiDroid theme, as used by the study screen */
    class ThemeColors(
        @ColorInt val cardBackground: Int,
        val showAnswer: ButtonColors,
        /** Again, Hard, Good, Easy */
        val answerButtons: List<ButtonColors>,
    )

    fun themeColors(context: Context): ThemeColors {
        val themed = ContextThemeWrapper(context, Themes.currentTheme.styleResId)

        @ColorInt
        fun color(
            @AttrRes attr: Int,
            @ColorInt default: Int,
        ): Int {
            val value = TypedValue()
            if (!themed.theme.resolveAttribute(attr, value, true)) return default
            return when {
                value.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT -> value.data
                value.resourceId != 0 ->
                    try {
                        themed.getColor(value.resourceId)
                    } catch (e: Exception) {
                        default
                    }
                else -> default
            }
        }

        val white = 0xFFFFFFFF.toInt()
        return ThemeColors(
            cardBackground = color(android.R.attr.colorBackground, white),
            showAnswer =
                ButtonColors(
                    color(CommonR.attr.showAnswerButtonBackground, context.getColor(CommonR.color.material_blue_700)),
                    color(CommonR.attr.showAnswerTextColor, white),
                ),
            answerButtons =
                listOf(
                    ButtonColors(
                        color(CommonR.attr.againButtonBackground, context.getColor(CommonR.color.material_red_700)),
                        color(CommonR.attr.againButtonTextColor, white),
                    ),
                    ButtonColors(
                        color(CommonR.attr.hardButtonBackground, context.getColor(CommonR.color.material_blue_grey_700)),
                        color(CommonR.attr.hardButtonTextColor, white),
                    ),
                    ButtonColors(
                        color(CommonR.attr.goodButtonBackground, context.getColor(CommonR.color.material_green_500)),
                        color(CommonR.attr.goodButtonTextColor, white),
                    ),
                    ButtonColors(
                        color(CommonR.attr.easyButtonBackground, context.getColor(CommonR.color.material_light_blue_500)),
                        color(CommonR.attr.easyButtonTextColor, white),
                    ),
                ),
        )
    }
}
