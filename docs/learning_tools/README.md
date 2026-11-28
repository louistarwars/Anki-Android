# French & English learning tools

> Fork feature: not part of upstream AnkiDroid.

Tools to learn quotes and ideas (French literature, philosophy, essays) and English. Every tool is an
option of *Settings › French & English* (`LearningToolsSettingsFragment`), **disabled by default**. The
screens are listed in *Deck list › menu › French & English* (`LearningHubFragment`) while their option is
enabled.

Code: `AnkiDroid/src/main/java/com/ichi2/anki/learning/`. Options: `LearningSettings` / `LearningFeature`.
Strings: `common/android/src/main/res/values{,-fr}/22-learning-tools.xml`.

## Note types and starter decks

Enabling an option adds its note types (`notetypes/LearningNoteTypes.kt`), recognised by a marker in their
CSS (`/* ankidroid-learning:<id> */`), so they can be renamed. Nothing is added twice.

| Option | Note types | Starter deck (*Add … to start with*) |
|---|---|---|
| Quote note type | Citation (quote, author, work, date, movement, themes, idea, context): 4 cards | 25 quotes, `Français::Citations` |
| Ideas map | Idée (idea → quotes) | — |
| Essay training | Sujet de dissertation | 5 subjects, `Français::Dissertation` |
| English vocabulary | Vocabulaire anglais (EN → FR, FR → EN typed) | — |
| Traps for French speakers | Faux ami, Verbe à particule, Grammaire anglaise (cloze) | 30 false friends, 30 phrasal verbs, 20 grammar notes, `Anglais::…` |

Starter content: `assets/learning/*.json` (`StarterPacks.kt`), tagged `ankidroid_starter::…`.

## Card behaviours

Template classes are added to `<body>` (`LearningCardClasses`, used by the study screen and the
notifications), and the note type scripts react to them (`LearningTemplateScripts.kt`):

- **Progressive masking**: `ad-mask-25/50/75/100`, more words hidden as the interval grows (< 1 d, < 7 d,
  < 21 d, beyond). The same words are hidden each time (seeded by the text); the answer shows the quote.
- **First letters**: `ad-first-letters`, each word reduced to its first letter.
- **Recitation**: `ad-recite`, *Recite* button: the quote is said aloud and compared word by word
  (AnkiDroid JS API speech recognition).
- **Pronunciation**: `ad-pronounce`, the English word is said and compared.

## Answer comparison

**Tolerant typing** (`compare/TolerantComparison.kt`): words aligned with the expected answer, small typos
accepted (1 letter for 4+ letters, 2 for 8+), accents optional (*Ignore accents*), UK/US spellings
(`EnglishSpelling.kt`), accepted variants from a `Variantes`/`Variants` field (separated by `;` or `|`).
Shows a score and a suggested grade. Used by `{{type:…}}`, the notification reply and the hands-free review.

## Screens

| Option | Screen | What it does |
|---|---|---|
| Ideas map | `ideas/IdeasFragment` | Themes → ideas → quotes. *Update the cards* creates the Idea notes (`Français::Idées`). |
| Essay training | `ideas/DissertationFragment` | A subject, write a plan, compare with the expected plan and the quotes of the theme, grade. |
| English reader | `english/ReaderFragment` | Paste or share a text; words of the cards in colour, coverage; tap a word to add it with its sentence. |
| Create cards from other apps | `english/ShareToCardActivity` → `AddEnglishWordFragment` | *English card* in the share menu; long texts open in the reader. Disabled in the manifest, enabled by `LearningComponents`. |
| Online dictionary | `english/EnglishDictionary` | dictionaryapi.dev: definitions, phonetics, example, audio (saved in the media). Only the word is sent. |
| Hands-free review | `handsfree/HandsFreeFragment` | Question read aloud (FR/EN voice per line), spoken answer compared, answer read, grade by voice: *encore / difficile / bien / facile* (or English). *Répète*, *je ne sais pas*, *stop*. Screen kept on. |
| Exam mode | `exam/ExamFragment` | Countdown, cards seen/to learn, new cards/day needed (last days kept for revision), optional daily adjustment of the preset (`ExamPlanWorker`), filtered deck *Revision before the exam*. |
| Progress dashboard | `dashboard/DashboardFragment` | Reviews today and over 14 days, daily goal, streaks, mastery per author/work/theme/movement, English words acquired and estimated CEFR vocabulary level. |

## Notifications

With *Settings › Card notifications*: inline **reply** (typed answer compared), decks per time of day or in
rotation, short cards only, **quote of the day** (`DAILY_QUOTE` trigger). See
[card notifications](../card_notifications/README.md).

## Widget

*Home screen widget*: a quote or an English word of the day (`widget/DailyItemWidgetProvider`), the same all
day (seeded by the date).

## Limits

- The CEFR level is an indication from vocabulary size only.
- Speech recognition and text to speech depend on the device (Google services or other engine installed,
  French/English voices downloaded). Without recognition, the hands-free review reads the cards and the
  buttons grade them.
- The exam adjustment changes the deck **preset**, which may be shared with other decks.
- The online dictionary only knows English headwords (no expressions longer than a phrasal verb).
