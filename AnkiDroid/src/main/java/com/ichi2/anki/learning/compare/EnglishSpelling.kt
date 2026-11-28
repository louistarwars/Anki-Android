// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.compare

/**
 * Maps British and American spellings of a word to one form, so `color` and `colour` are equal.
 *
 * Only well-known pairs are mapped: generic rules like `-our` → `-or` would also merge unrelated
 * words (`four`, `hour`). The words are lowercase, without accents.
 */
object EnglishSpelling {
    private val ourWords =
        listOf(
            "armour",
            "behaviour",
            "candour",
            "clamour",
            "colour",
            "endeavour",
            "favour",
            "fervour",
            "flavour",
            "glamour",
            "harbour",
            "honour",
            "humour",
            "labour",
            "neighbour",
            "odour",
            "parlour",
            "rigour",
            "rumour",
            "saviour",
            "savour",
            "splendour",
            "tumour",
            "valour",
            "vapour",
            "vigour",
        )
    private val ourSuffixes = listOf("", "s", "ed", "ing", "ful", "able", "ite", "ites", "ers", "er", "hood", "hoods", "less")

    private val reWords =
        listOf("centre", "theatre", "metre", "litre", "fibre", "calibre", "sombre", "spectre", "lustre", "meagre", "sabre")

    /** Verbs which double their final 'l' in British English: travelled / traveled */
    private val doubledLWords =
        listOf(
            "cancel",
            "channel",
            "counsel",
            "dial",
            "duel",
            "equal",
            "fuel",
            "jewel",
            "label",
            "level",
            "marvel",
            "model",
            "panel",
            "pedal",
            "quarrel",
            "rival",
            "shovel",
            "signal",
            "total",
            "travel",
            "tunnel",
        )

    private val otherPairs =
        mapOf(
            "aging" to "ageing",
            "aluminum" to "aluminium",
            "analog" to "analogue",
            "catalog" to "catalogue",
            "defense" to "defence",
            "dialog" to "dialogue",
            "donut" to "doughnut",
            "encyclopedia" to "encyclopaedia",
            "enroll" to "enrol",
            "fulfill" to "fulfil",
            "gray" to "grey",
            "jewelry" to "jewellery",
            "judgment" to "judgement",
            "license" to "licence",
            "maneuver" to "manoeuvre",
            "mom" to "mum",
            "mustache" to "moustache",
            "offense" to "offence",
            "pajamas" to "pyjamas",
            "pediatric" to "paediatric",
            "plow" to "plough",
            "program" to "programme",
            "skeptic" to "sceptic",
            "skeptical" to "sceptical",
            "skillful" to "skilful",
            "tire" to "tyre",
        )

    /** American spelling → British spelling */
    private val americanToBritish: Map<String, String> =
        buildMap {
            for (word in ourWords) {
                val american = word.replace("our", "or")
                for (suffix in ourSuffixes) put(american + suffix, word + suffix)
            }
            for (word in reWords) {
                val american = word.dropLast(2) + "er"
                for (suffix in listOf("", "s")) put(american + suffix, word + suffix)
            }
            for (word in doubledLWords) {
                for (suffix in listOf("ed", "ing", "er", "ers")) put(word + suffix, word + "l" + suffix)
            }
            for ((american, british) in otherPairs) {
                put(american, british)
                put(american + "s", british + "s")
            }
        }

    /** `-ize` → `-ise`, `-yze` → `-yse`: organize/organise, analyzed/analysed, organization/organisation */
    private val izeRegex = Regex("(?<=..)iz(e|ed|es|ing|ation|ations)$")
    private val yzeRegex = Regex("(?<=..)yz(e|ed|es|ing)$")

    /** The spelling used to compare [word]: British spelling, for the words this object knows */
    fun canonical(word: String): String {
        americanToBritish[word]?.let { return it }
        return word
            .replace(izeRegex) { "is" + it.groupValues[1] }
            .replace(yzeRegex) { "ys" + it.groupValues[1] }
    }
}
