// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.notetypes

import com.ichi2.anki.AnkiDroidJsAPIConstants

/**
 * JavaScript of the templates of the learning note types.
 *
 * The scripts are part of the templates, so they are synced with the note types. They read the
 * options from the classes of `<body>` (see [com.ichi2.anki.learning.LearningCardClasses]): on Anki
 * desktop, the classes are absent and the cards are displayed without the options.
 *
 * Speech recognition and text to speech use the AnkiDroid JavaScript API, only available in the
 * study screen of AnkiDroid.
 */
object LearningTemplateScripts {
    private const val DEVELOPER = "github.com/louistarwars/Anki-Android"

    /**
     * `adCompare(expected, said)`: compares a quote with what was said, word by word.
     * Returns `{ score, html }`. Same principle as [com.ichi2.anki.learning.compare.TolerantComparison].
     */
    private val COMPARE =
        """
        function adRun(fn) {
          // the back of the card is parsed after this script: wait for the whole card
          if (document.readyState === "loading") { document.addEventListener("DOMContentLoaded", fn); } else { setTimeout(fn, 0); }
        }
        function adUnit(word) {
          return word.toLowerCase().replace(/œ/g, "oe").replace(/æ/g, "ae")
            .normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/[^0-9a-z]+/g, "");
        }
        function adEscape(text) {
          return text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
        }
        function adDistance(a, b) {
          var d = [];
          for (var i = 0; i <= a.length; i++) { d.push([i]); }
          for (var j = 1; j <= b.length; j++) { d[0][j] = j; }
          for (i = 1; i <= a.length; i++) {
            for (j = 1; j <= b.length; j++) {
              var cost = a.charAt(i - 1) === b.charAt(j - 1) ? 0 : 1;
              d[i][j] = Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost);
            }
          }
          return d[a.length][b.length];
        }
        function adWeight(expected, said) {
          if (expected === said) { return 1; }
          var allowed = expected.length >= 8 ? 2 : (expected.length >= 4 ? 1 : 0);
          if (allowed === 0 || Math.abs(expected.length - said.length) > allowed) { return 0; }
          return adDistance(expected, said) <= allowed ? 0.75 : 0;
        }
        function adCompare(expectedText, saidText) {
          var tokens = expectedText.trim().split(/\s+/);
          var expected = [];
          tokens.forEach(function (token, index) {
            var unit = adUnit(token);
            if (unit) { expected.push({ unit: unit, index: index }); }
          });
          var said = saidText.trim().split(/\s+/).map(adUnit).filter(function (u) { return u.length > 0; });
          var n = expected.length, m = said.length, best = [];
          for (var i = 0; i <= n; i++) { best.push(new Array(m + 1).fill(0)); }
          for (i = 1; i <= n; i++) {
            for (var j = 1; j <= m; j++) {
              var w = adWeight(expected[i - 1].unit, said[j - 1]);
              best[i][j] = Math.max(best[i - 1][j], best[i][j - 1], w > 0 ? best[i - 1][j - 1] + w : -1);
            }
          }
          var status = {};
          i = n; j = m;
          while (i > 0 && j > 0) {
            var weight = adWeight(expected[i - 1].unit, said[j - 1]);
            if (weight > 0 && best[i][j] === best[i - 1][j - 1] + weight) {
              status[expected[i - 1].index] = weight === 1 ? "ok" : "near";
              i--; j--;
            } else if (best[i][j] === best[i - 1][j]) { i--; } else { j--; }
          }
          var score = n === 0 ? 0 : best[n][m] / n;
          var html = tokens.map(function (token, index) {
            var cls = status[index] || (adUnit(token) ? "missing" : "ok");
            return '<span class="ad-' + cls + '">' + adEscape(token) + "</span>";
          }).join(" ");
          return { score: Math.max(0, Math.min(1, score)), html: html };
        }
        """.trimIndent()

    /**
     * Hides some words of the quote in `#ad-source` and shows the result in `#ad-aid`:
     * - `ad-progressive` + `ad-mask-NN`: NN% of the words are hidden, long words first
     * - `ad-first-letters`: hidden words keep their first letter. Without `ad-progressive`, all words are hidden
     */
    private val AID =
        """
        adRun(function () {
          var body = document.body;
          var aid = document.getElementById("ad-aid");
          var source = document.getElementById("ad-source");
          if (!aid || !source) { return; }
          var progressive = body.classList.contains("ad-progressive");
          var firstLetters = body.classList.contains("ad-first-letters");
          if (document.getElementById("answer") || (!progressive && !firstLetters)) { aid.style.display = "none"; return; }
          var percent = 100;
          if (progressive) {
            var mask = body.className.match(/ad-mask-(\d+)/);
            percent = mask ? parseInt(mask[1], 10) : 50;
          }
          var letter = /[0-9A-Za-zÀ-ɏ]/;
          var text = source.textContent.trim();
          var tokens = text.split(/(\s+)/);
          var words = [];
          tokens.forEach(function (token, index) { if (letter.test(token)) { words.push(index); } });
          function hash(value) {
            var h = 2166136261;
            for (var k = 0; k < value.length; k++) { h ^= value.charCodeAt(k); h = Math.imul(h, 16777619); }
            return h >>> 0;
          }
          var seed = hash(text);
          var ranked = words.slice().sort(function (a, b) {
            var shortA = tokens[a].length < 3 ? 1 : 0, shortB = tokens[b].length < 3 ? 1 : 0;
            if (shortA !== shortB) { return shortA - shortB; }
            return hash(seed + ":" + a) - hash(seed + ":" + b);
          });
          var count = Math.round(words.length * percent / 100);
          if (count === 0 && words.length > 0) { count = 1; }
          var hidden = {};
          ranked.slice(0, count).forEach(function (index) { hidden[index] = true; });
          aid.innerHTML = tokens.map(function (token, index) {
            if (!hidden[index]) { return adEscape(token); }
            var parts = token.match(/^([^0-9A-Za-zÀ-ɏ]*)(.*?)([^0-9A-Za-zÀ-ɏ]*)${'$'}/);
            var core = parts[2];
            var shown = firstLetters ? core.charAt(0) + "_".repeat(Math.max(1, core.length - 1)) : "_".repeat(Math.max(2, core.length));
            return adEscape(parts[1]) + '<span class="ad-blank">' + adEscape(shown) + "</span>" + adEscape(parts[3]);
          }).join("");
        });
        """.trimIndent()

    /**
     * Adds a microphone button to `#ad-speech` (class `ad-recite` or `ad-pronounce` required): what the
     * learner says is compared with the text of `#ad-source`. `data-lang` gives the language, and
     * `data-listen` adds a button which reads the text aloud.
     */
    private fun speech(requiredClass: String) =
        """
        adRun(function () {
          var body = document.body;
          var box = document.getElementById("ad-speech");
          var source = document.getElementById("ad-source");
          if (!box || !source) { return; }
          if (document.getElementById("answer") || !body.classList.contains("$requiredClass") || typeof AnkiDroidJS === "undefined") {
            box.style.display = "none";
            return;
          }
          var api = new AnkiDroidJS({ developer: "$DEVELOPER", version: "${AnkiDroidJsAPIConstants.CURRENT_JS_API_VERSION}" });
          var lang = box.getAttribute("data-lang") || "fr-FR";
          var text = source.textContent.trim();
          var result = document.createElement("div");
          result.className = "ad-result";
          if (box.getAttribute("data-listen")) {
            var listen = document.createElement("button");
            listen.className = "ad-button";
            listen.textContent = box.getAttribute("data-listen");
            listen.addEventListener("click", function () {
              api.ankiTtsSetLanguage(lang).then(function () { return api.ankiTtsSpeak(text, 0); });
            });
            box.appendChild(listen);
          }
          var speak = document.createElement("button");
          speak.className = "ad-button";
          speak.textContent = box.getAttribute("data-speak") || "Speak";
          box.appendChild(speak);
          box.appendChild(result);
          window.ankiSttResult = function (raw) {
            speak.disabled = false;
            var response;
            try { response = JSON.parse(raw); } catch (e) { return; }
            if (!response.success) { result.textContent = response.value; return; }
            var heard = [];
            try { heard = JSON.parse(response.value); } catch (e) { heard = [response.value]; }
            var best = null;
            heard.forEach(function (candidate) {
              var comparison = adCompare(text, candidate);
              if (!best || comparison.score > best.score) { best = comparison; }
            });
            if (best) {
              result.innerHTML = best.html + '<div class="ad-score">' + Math.round(best.score * 100) + " %</div>";
            }
          };
          speak.addEventListener("click", function () {
            speak.disabled = true;
            result.textContent = "…";
            api.ankiSttSetLanguage(lang)
              .then(function () { return api.ankiSttStart(); })
              .catch(function () { speak.disabled = false; });
          });
        });
        """.trimIndent()

    /** Script of the 'Recite the quote' card */
    val RECITE_QUOTE = "<script>\n$COMPARE\n$AID\n${speech("ad-recite")}\n</script>"

    /** Script of the English cards with a word to pronounce */
    val PRONOUNCE = "<script>\n$COMPARE\n${speech("ad-pronounce")}\n</script>"
}
