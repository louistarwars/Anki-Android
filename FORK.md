# louistarwars/Anki-Android

Personal fork of [AnkiDroid](https://github.com/ankidroid/Anki-Android) (branch `feat/card-notifications`).
It is not intended to be merged upstream. Extra features:

- **Card notifications**: AnkiDroid regularly sends the next due card as a notification, drawn as in the
  study screen. Reveal the answer, reply, and grade it (Again / Hard / Good / Easy) without opening the app.
  See [docs/card_notifications](docs/card_notifications/README.md).
- **French & English learning tools**: quotes and ideas for French literature and essays, English
  vocabulary, reader, dictionary, hands-free review, exam mode, progress dashboard. Every tool is an option,
  disabled by default: *Settings › French & English*. See [docs/learning_tools](docs/learning_tools/README.md).

## Install

1. Download `AnkiDroid-card-notifications-arm64-v8a.apk` from the
   [latest release](https://github.com/louistarwars/Anki-Android/releases/latest).
2. Open it and allow your browser to install apps.
3. The app is installed **next to** the official AnkiDroid (package `com.ichi2.anki.debug`, red icon),
   with its own collection: log in to AnkiWeb and sync.
4. *Settings › Card notifications* › *Send me cards as notifications*. *Send a card now* to try it.
5. *Settings › French & English*: enable the tools you want, then *Deck list › menu › French & English*.

Updates: install a newer APK over the previous one. Data is kept.

## Builds

`.github/workflows/fork_card_notifications_apk.yml` builds the debug APK on every push to
`feat/card-notifications` (or manually: *Actions › 📦 Fork: card notifications APK › Run workflow*)
and publishes it as a release. Actions must be enabled on the fork (*Actions* tab).
