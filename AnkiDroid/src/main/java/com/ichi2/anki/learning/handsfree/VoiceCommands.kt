// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.handsfree

import anki.scheduler.CardAnswer.Rating
import java.text.Normalizer
import java.util.Locale

/** What can be said during the hands-free review, in French or in English */
sealed interface VoiceCommand {
    data class Grade(
        val rating: Rating,
    ) : VoiceCommand

    /** Read the question again */
    data object Repeat : VoiceCommand

    /** 'I don't know': show the answer */
    data object Reveal : VoiceCommand

    data object Stop : VoiceCommand
}

object VoiceCommands {
    /** Longer utterances are answers, not commands */
    private const val MAX_WORDS = 4

    // in order: the first matching command wins ('encore une fois' is Repeat, not Again)
    private val commands: List<Pair<VoiceCommand, List<String>>> =
        listOf(
            VoiceCommand.Stop to listOf("stop", "arrete", "arreter", "arretez", "pause", "termine", "fin"),
            VoiceCommand.Repeat to listOf("encore une fois", "repete", "repeter", "repetez", "repeat", "say again", "pardon"),
            VoiceCommand.Reveal to
                listOf(
                    "je ne sais pas",
                    "je sais pas",
                    "sais pas",
                    "aucune idee",
                    "je passe",
                    "passe",
                    "reponse",
                    "i don t know",
                    "don t know",
                    "dont know",
                    "no idea",
                    "pass",
                    "skip",
                    "answer",
                ),
            VoiceCommand.Grade(Rating.EASY) to listOf("facile", "easy", "simple", "trop facile"),
            VoiceCommand.Grade(Rating.HARD) to listOf("difficile", "dur", "hard", "moyen", "difficult"),
            VoiceCommand.Grade(Rating.AGAIN) to listOf("encore", "again", "rate", "faux", "oublie", "non", "wrong", "no", "rouge"),
            VoiceCommand.Grade(Rating.GOOD) to
                listOf("bien", "bon", "good", "ok", "okay", "correct", "juste", "oui", "yes", "right", "vert"),
        )

    /** Lowercase, without accents and punctuation */
    fun normalize(text: String): String =
        Normalizer
            .normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /**
     * The command said in [utterances] (the alternatives of the speech recognizer, best first).
     * @param allowGrades whether grades are commands: not while the answer is expected, an answer may be 'bien'
     */
    fun parse(
        utterances: List<String>,
        allowGrades: Boolean,
    ): VoiceCommand? {
        for (utterance in utterances) {
            val words = normalize(utterance)
            if (words.isEmpty() || words.split(' ').size > MAX_WORDS) continue
            val padded = " $words "
            val command =
                commands
                    .filter { (command, _) -> allowGrades || command !is VoiceCommand.Grade }
                    .firstOrNull { (_, phrases) -> phrases.any { padded.contains(" $it ") } }
                    ?.first
            if (command != null) return command
        }
        return null
    }
}

/** Guesses whether a text is French or English, to read it with the right voice */
object LanguageGuess {
    private val french =
        setOf(
            "le",
            "la",
            "les",
            "un",
            "une",
            "des",
            "du",
            "de",
            "et",
            "est",
            "en",
            "que",
            "qui",
            "pas",
            "ne",
            "je",
            "il",
            "elle",
            "nous",
            "vous",
            "ils",
            "sont",
            "dans",
            "pour",
            "sur",
            "avec",
            "ce",
            "cette",
            "son",
            "sa",
            "ses",
            "mais",
            "ou",
            "au",
            "aux",
            "l",
            "d",
            "qu",
            "c",
            "n",
            "s",
            "j",
            "m",
            "t",
            "y",
            "se",
            "plus",
            "tout",
            "comme",
            "on",
        )
    private val english =
        setOf(
            "the",
            "a",
            "an",
            "of",
            "to",
            "and",
            "is",
            "are",
            "was",
            "were",
            "in",
            "that",
            "it",
            "you",
            "he",
            "she",
            "we",
            "they",
            "for",
            "on",
            "with",
            "as",
            "at",
            "by",
            "this",
            "be",
            "have",
            "has",
            "not",
            "do",
            "does",
            "but",
            "or",
            "from",
            "what",
            "which",
            "who",
            "will",
            "would",
            "can",
            "my",
            "your",
            "his",
            "her",
            "their",
            "i",
            "s",
            "t",
        )
    private val frenchLetters = Regex("[éèêàùçœâîôûëïü]", RegexOption.IGNORE_CASE)

    /** [Locale.FRENCH] or [Locale.ENGLISH], or [default] if the text gives no clue */
    fun guess(
        text: String,
        default: Locale,
    ): Locale {
        val words = VoiceCommands.normalize(text.replace('’', '\'')).split(' ').filter { it.isNotEmpty() }
        var score = words.count { it in french } - words.count { it in english }
        if (frenchLetters.containsMatchIn(text)) score += 2
        return when {
            score > 0 -> Locale.FRENCH
            score < 0 -> Locale.ENGLISH
            else -> default
        }
    }
}
