package com.pdfdoc.pdftotext.engine

import com.pdfdoc.pdftotext.data.DoubtWord
import kotlin.math.min

/**
 * 100% OFFLINE OCR cleanup, line-join, basic Hindi/English spelling fix,
 * and doubtful word highlighter. Zero internet or AI API needed.
 */
object OfflineTextFixer {

    private val commonReplacements = mapOf(
        "teh" to "the",
        "adn" to "and",
        "taht" to "that",
        "wiht" to "with",
        "fomr" to "from",
        "recieve" to "receive",
        "seperate" to "separate",
        "occured" to "occurred",
        "goverment" to "government",
        "documnet" to "document",
        "infromation" to "information",
        "importnat" to "important",
        "bharat" to "भारत",
        "सरकार|" to "सरकार।",
        "हैं|" to "हैं।",
        "है|" to "है।",
        "था|" to "था।"
    )

    private val dictionary = listOf(
        "the", "and", "that", "with", "from", "this", "have", "will", "document",
        "information", "government", "important", "number", "page", "report",
        "letter", "application", "department", "office", "india", "subject",
        "date", "name", "address", "please", "thank", "received", "separate",
        "भारत", "सरकार", "सूचना", "विभाग", "आवेदन", "विषय", "दिनांक", "नाम",
        "पता", "कृपया", "धन्यवाद", "कार्यालय", "दस्तावेज़", "महत्वपूर्ण", "निर्णय",
        "शिक्षा", "स्वास्थ्य", "अधिकारी", "योजना", "कार्यक्रम", "समय", "स्थान"
    )

    fun autoFix(input: String): String {
        if (input.isBlank()) return input
        var text = input

        // 1. Remove extra spaces around punctuation & collapse multiple spaces
        text = text.replace("\r\n", "\n").replace("\r", "\n")
        text = text.replace(Regex("[ \t]+"), " ")
        text = text.replace(Regex(" +([,.?!:;।])"), "$1")

        // 2. Fix hyphenated broken words across lines (e.g., "docu-\nment" -> "document")
        text = text.replace(Regex("([A-Za-z])-\\n([a-z])"), "$1$2")

        // 3. Join broken lines inside paragraphs while keeping headings, bullets, numbers, tables
        val lines = text.split("\n")
        val merged = mutableListOf<String>()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                merged.add("")
                continue
            }
            val isListOrHeading = line.startsWith("#") ||
                line.startsWith("•") ||
                line.startsWith("- ") ||
                line.startsWith("* ") ||
                line.contains(" | ") ||
                Regex("^\\d+[.)]\\s+").containsMatchIn(line)

            if (merged.isEmpty() || merged.last().isEmpty() || isListOrHeading) {
                merged.add(line)
            } else {
                val prev = merged.last()
                val endsSentence = prev.endsWith(".") || prev.endsWith("।") ||
                    prev.endsWith("?") || prev.endsWith("!") || prev.endsWith(":")
                if (endsSentence) merged.add(line)
                else merged[merged.lastIndex] = "$prev $line"
            }
        }
        text = merged.joinToString("\n")

        // 4. Replace Devanagari vertical bar confusion '|' at end of Hindi sentences with '।'
        text = text.replace(Regex("([\\u0900-\\u097F])\\|"), "$1।")

        // 5. Common OCR typos
        for ((wrong, right) in commonReplacements) {
            text = text.replace(Regex("(?i)\\b${Regex.escape(wrong)}\\b"), right)
        }

        // 6. Normalize blank lines
        return text.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    fun findDoubtWords(text: String): List<DoubtWord> {
        val doubts = mutableListOf<DoubtWord>()
        val tokenRegex = Regex("[^\\s,.;:!?()\\[\\]{}\"'।]+")
        for (match in tokenRegex.findAll(text)) {
            val token = match.value
            val hasDeva = token.any { it in '\u0900'..'\u097F' }
            val hasLatin = token.any { it in 'a'..'z' || it in 'A'..'Z' }
            val hasDigit = token.any { it.isDigit() }
            val hasWeirdMix = (hasDeva && hasLatin) ||
                (hasLatin && hasDigit && token.length > 2 && !token.matches(Regex("^[A-Z]+\\d+$"))) ||
                commonReplacements.containsKey(token.lowercase())

            val suggestions = mutableListOf<String>()
            commonReplacements[token.lowercase()]?.let { suggestions.add(it) }

            if (hasWeirdMix && suggestions.isEmpty()) {
                val nearest = dictionary
                    .map { it to editDistance(token.lowercase(), it.lowercase()) }
                    .filter { it.second in 1..2 }
                    .sortedBy { it.second }
                    .take(3)
                    .map { it.first }
                suggestions.addAll(nearest)
                if (hasDigit) {
                    suggestions.add(token.replace('0', 'O').replace('1', 'l'))
                }
            }

            if (hasWeirdMix) {
                doubts.add(
                    DoubtWord(
                        word = token,
                        startIndex = match.range.first,
                        endIndex = match.range.last + 1,
                        suggestions = suggestions.distinct().filter { it != token }.take(4)
                    )
                )
            }
        }
        return doubts
    }

    private fun editDistance(a: String, b: String): Int {
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = min(min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost)
            }
        }
        return dp[a.length][b.length]
    }
}
