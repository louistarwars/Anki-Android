# Card notifications

> Fork feature: not part of upstream AnkiDroid.

AnkiDroid regularly shows the next due card in a notification. The card is drawn as in the study
screen; the answer can be revealed and the card graded (Again / Hard / Good / Easy) from the
notification, without opening the app.

Settings: *Settings › Card notifications* (`CardNotificationsSettingsFragment`). Disabled by default.

## Flow

```
WorkManager (periodic)            CardNotificationWorker
  quiet hours, daily maximum,  ─▶   CardNotifier.showNextCard()
  app not in the foreground          ├─ withCol { queueStateForDeck() }      next card, as the study screen
                                     ├─ CardNotificationContent.build()      HTML of both sides + plain text
                                     ├─ CardBitmapRenderer (main thread)     HTML ─▶ bitmap, both sides
                                     ├─ CardBitmapCache                      back of the card, for 'Show answer'
                                     └─ CardNotificationPresenter            RemoteViews notification

'Show answer'  ─▶ CardNotificationActionReceiver ─▶ CardNotifier.showAnswer()   cached back + intervals
'Good'         ─▶ CardNotificationActionReceiver ─▶ CardNotifier.grade()        review, then next card
```

| Class | Role |
|---|---|
| `CardNotificationSettings` | Reads the preferences |
| `CardNotificationScheduler` | Schedules the periodic `CardNotificationWorker` (WorkManager: Doze friendly, no service) |
| `CardNotificationWorker` | Applies quiet hours, the daily maximum, skips while AnkiDroid is open |
| `NotificationCardPicker` | `queueStateForDeck()`: the next card of a deck. `answerNotifiedCard()`: records a review |
| `CardNotificationContent` | Card HTML (study screen pipeline) and plain text |
| `CardBitmapRenderer` | Draws the HTML to a bitmap with an off-screen `WebView` |
| `CardNotificationPresenter` | Builds the notification (custom layout, theme colors) |
| `CardNotificationActionReceiver` | Handles the buttons of the notification |
| `CardNotifier` | Ties the above together |

## Choosing the card

The card is the top of the study queue built by the backend (`Scheduler.currentQueueState()`), exactly
as the study screen would show it: learning cards, review order, new card limits, burying siblings...
No card is due: no notification.

The backend only builds the queue of the *selected* deck. For another deck, `queueStateForDeck()`
selects it, reads the queue, then **undoes** the selection, inside one `withCol` block:

* selecting a deck is an undoable operation which bumps the collection modification time
  (see `DeckTreeDueCountsTest`);
* undoing it restores the selected deck, the undo history of the user and the modification time;
* a no-op selection then clears the 'Select deck' step from the redo stack.

`NotificationCardPickerTest` checks that the undo label, the redo stack, the selected deck and `col.mod`
are unchanged.

## Grading

`answerNotifiedCard()` uses the scheduler of the study screen: `getSchedulingStates()` (computed when the
button is pressed), `Scheduler.buildAnswer()`, `Scheduler.answerCard()`. The review is undoable in the app.
Subscribers of `ChangeManager` (deck list counts...) are notified.

A card is identified by its id, modification time and number of reviews (`NotifiedCard`). If it changed
since the notification was posted (reviewed in the app, pressed twice, suspended, deleted), it is not
graded and the notification says so.

The time taken is the time spent on the answer side of the notification, capped by the deck option
'maximum answer seconds'. The time spent reading the question can't be measured.

## Drawing the card

A notification can only contain `RemoteViews`: no `WebView`. The card is drawn to a bitmap:

1. `CardNotificationContent` produces the HTML of the study screen (`AndroidCardRenderContext`,
   `card_template.html`): note type CSS, fonts, card zoom, night mode classes, MathJax, type-in fields.
   Differences: the card isn't vertically centered and audio buttons are hidden.
2. `CardBitmapRenderer` loads it in a `WebView` which is never attached to a window, with the base URL
   and the media handler (`ViewerResourceHandler`) of the study screen, then calls the `onPageFinished()`
   hook of `card.js` (MathJax, image resizing).
3. It waits until images, fonts and MathJax are ready, measures the content, and draws the `WebView` to a
   `Canvas`. Tall cards are laid out wider then scaled down (down to 75%), then cropped; the back of the
   card is cropped around `<hr id=answer>`, as the study screen scrolls to the answer. Cropped edges fade.
4. If the bitmap is blank (nothing was drawn), the notification falls back to the text of the card.

Both sides are drawn when the notification is posted: 'Show answer' only loads the cached bitmap.

## Notification layout

`view_card_notification_question.xml` / `view_card_notification_answer.xml`: the card bitmap above
buttons styled like the study screen (theme colors resolved from the current AnkiDroid theme). The 4
answer buttons are part of the layout: a notification only shows 3 actions. The card image is weighted:
if the system limits the height of the notification, the image shrinks and the buttons stay visible.

Collapsed, the notification shows the deck name and the card as plain text. On the lock screen, the
public version hides the card (`VISIBILITY_PRIVATE`).

## Known limitations

* Sounds, videos and card JavaScript which needs the AnkiDroid JS API aren't available in a picture.
* Custom scheduling (`cardStateCustomizer`) isn't applied when grading from a notification.
* The off-screen `WebView` capture depends on the WebView implementation of the device. If it fails,
  the card is shown as text.
