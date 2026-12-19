package com.brahmadeo.supertonic.tts.utils

import java.util.regex.Pattern
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.sk.SlovakPronunciation
import com.brahmadeo.supertonic.tts.utils.sk.SlovakTextNormalizer

/**
 * Enhanced TextNormalizer with comprehensive rule set
 * Handles currencies, numbers, abbreviations, and more for natural TTS
 */
class TextNormalizer {
    companion object {
        private val NAME_PREFIX_REGEX = Regex("\\b(Mc|Mac|Fitz)([A-Z])")
        
        // Hoisted patterns from normalize() and normalizeHindi()
        private val SMUSHED_SENTENCE_PATTERN = Pattern.compile("([a-z])\\.([A-Z])")
        private val SMUSHED_WORD_PATTERN_1 = Pattern.compile("([a-z])([A-Z])")
        private val SMUSHED_WORD_PATTERN_2 = Pattern.compile("([A-Z])([A-Z][a-z])")
        private val NUMBER_PATTERN = Pattern.compile("\\b(\\d+(?:\\.\\d+)?)\\b")
        
        // Hindi specific patterns
        private val COMMA_PATTERN = Pattern.compile("(?<=\\d),(?=\\d)")
        private val RANGE_PATTERN = Pattern.compile("\\b(\\d+)\\s*[-–—]\\s*(\\d+)\\b")
        private val CURRENCY_PATTERN = Pattern.compile("(?:\\bINR|₹)\\s*(\\d+(?:\\.\\d+)?)\\b")
        private val PERCENT_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*%")

        // Bulgarian & German specific patterns
        private val THOUSANDS_DOT_PATTERN = Pattern.compile("(?<=\\d)\\.(?=\\d{3}(?:\\D|$))")
        private val DECIMAL_COMMA_PATTERN = Pattern.compile("(?<=\\d),(?=\\d)")

        private val NEGATIVE_SIGN_PATTERN = Pattern.compile("(?<=\\s|^|\\()[-–—−](?=\\d)")

        data class Rule(val pattern: Pattern, val replacement: (java.util.regex.Matcher) -> String)
        private val rules: List<Rule> = initializeRules()

    private fun initializeRules(): List<Rule> {
        val rulesList = mutableListOf<Rule>()
        
        fun addStr(regex: String, replacement: String) {
            rulesList.add(Rule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE)) { replacement })
        }
        
        fun addLambda(regex: String, replacement: (java.util.regex.Matcher) -> String) {
            rulesList.add(Rule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), replacement))
        }

        // QUOTE PUNCTUATION SPACING (Model Stability)
        // Adds space between double quote and punctuation (".) -> (" .) to prevent audio glitches
        addLambda("([\"”])([.!?])") { m ->
            "${m.group(1)} ${m.group(2)}"
        }

        // PARENTHESES SPACING (Audio Fix)
        // Adds space inside parentheses to fix tokenization artifacts
        addLambda("\\(([^)]+)\\)") { m ->
            "( ${m.group(1)} )"
        }

        // EM DASH NORMALIZATION (Priority: High)
        // Replace em dashes with comma to prevent hard pauses/sentence splitting
        addStr("\\s*[—]\\s*", ", ")

        // Numbers, units, magnitudes, dates, times, versions, ranges, ordinals and years are
        // read by EnglishNumberReader, which classifies the whole token first (case-sensitive:
        // 5M is million, 5 m is meters). It runs before these rules, in normalize().

        // TITLES
        addLambda("\\b(Prof|Dr|Mr|Mrs|Ms)\\.\\s+") { m ->
            when (m.group(1)) {
                "Prof" -> "Professor "
                "Dr" -> "Doctor "
                "Mr" -> "Mister "
                "Mrs" -> "Missus "
                "Ms" -> "Miss "
                null -> m.group(0) ?: ""
                else -> m.group(0) ?: ""
            }
        }

        // ABBREVIATIONS
        addLambda("\\b(approx|vs|etc)\\.\\b") { m ->
            when (m.group(1)?.lowercase()) {
                "approx" -> "approximately"
                "vs" -> "versus"
                "etc" -> "et cetera"
                else -> m.group(0) ?: ""
            }
        }

        return rulesList
    }

        private val currencyNormalizer = CurrencyNormalizer()

        const val PREF_AUTO_LANG = "auto_lang_detect"
        const val PREF_SENTENCE_GAP = "sentence_gap"
        const val DEFAULT_SENTENCE_GAP = 0.2f

        /** Silence after each sentence item in heard seconds; layout pauses are multiples of it. */
        fun sentenceGapSeconds(context: android.content.Context): Float =
            context.getSharedPreferences("SupertonicPrefs", android.content.Context.MODE_PRIVATE)
                .getFloat(PREF_SENTENCE_GAP, DEFAULT_SENTENCE_GAP).coerceIn(0f, 2f)

        /** Per-sentence Slovak/English auto detection (Settings toggle, on by default). */
        fun isAutoLangEnabled(context: android.content.Context): Boolean =
            context.getSharedPreferences("SupertonicPrefs", android.content.Context.MODE_PRIVATE)
                .getBoolean(PREF_AUTO_LANG, true)

        /**
         * Loads the Slovak data assets once per process (cheap no-op afterwards). Safe to call
         * from any startup path; missing assets degrade to "no Slovak respelling".
         */
        @Volatile private var slovakLoaded = false
        fun ensureSlovakData(context: android.content.Context) {
            if (slovakLoaded) return
            synchronized(this) {
                if (slovakLoaded) return
                val assets = context.applicationContext.assets
                val open: (String) -> java.io.InputStream? = { name ->
                    try { assets.open(name) } catch (_: Exception) { null }
                }
                try {
                    open("sk/sk_nouns_a.json")?.use { SlovakTextNormalizer.loadNounsA(it.bufferedReader().readText()) }
                } catch (e: Exception) {
                    android.util.Log.w("TextNormalizer", "sk_nouns_a.json not loaded", e)
                }
                SlovakPronunciation.load(open)
                slovakLoaded = true
            }
        }
    }

    /**
     * [alreadyClean]: the text is a piece of [splitWithPauses] output, which has run the markdown /
     * code filter on the whole document already. A second pass is not idempotent (escaped pipes "a \| b"
     * would become a table row, "&amp;lt;" would be decoded twice), so it is skipped.
     */
    fun normalize(
        text: String,
        lang: String = "en",
        isAdvancedEnabled: Boolean = false,
        alreadyClean: Boolean = false
    ): String {
        val lowerLang = lang.lowercase()
        
        val baseLang = lowerLang.substringBefore('-').substringBefore('_')

        // Remove soft hyphens (\u00AD) globally, then drop web/chat noise (URLs, markdown, citations)
        val noSoftHyphens = text.replace("\u00AD", "")
        val preprocessed = if (alreadyClean) noSoftHyphens else TextPreprocessor.preprocess(noSoftHyphens)
        if (preprocessed.isBlank()) return ""

        // Slovak has its own chain: numbers -> caps -> user Lexicon -> pronunciation respelling
        if (baseLang == "sk") {
            return normalizeSlovak(preprocessed)
        }

        val cleanText = CapsNormalizer.normalize(preprocessed, baseLang)

        // 1. Lexicon applies to all languages except Korean
        val processedText = if (lowerLang != "ko") {
            LexiconManager.apply(cleanText, baseLang)
        } else {
            cleanText
        }

        if (lowerLang.startsWith("hi")) {
            return normalizeHindi(processedText)
        }

        if (lowerLang.startsWith("bg")) {
            return normalizeBulgarian(processedText)
        }

        if (lowerLang.startsWith("de")) {
            return normalizeGerman(processedText)
        }

        // 2. Determine if we should apply English-style normalization rules
        // Currently: Always for English, or if toggle is on for Romance languages
        val isRomance = lowerLang.startsWith("fr") || lowerLang.startsWith("es") || lowerLang.startsWith("pt")
        val shouldNormalize = lowerLang.startsWith("en") || (isRomance && isAdvancedEnabled)

        if (!shouldNormalize) {
            return processedText
        }

        // Clean up negative signs: "-5" -> "minus 5"
        val negativeNormalizedText = NEGATIVE_SIGN_PATTERN.matcher(processedText).replaceAll("minus ")

        // Step 1: Currency ("$5M" -> "5 million dollars"); digits are still digits here
        val currencyText = currencyNormalizer.normalize(negativeNormalizedText)

        // Step 2: every digit-bearing token, classified whole and case-sensitively
        // (5M million, 5 m meters, 1.2.3 version, 2026-09-04 date, x86_64 identifier...).
        // Runs before the smushed-word splits below, which would cut "kB"/"MHz"/"x86" apart.
        val spokenNumbers = EnglishNumberReader.normalize(currencyText)

        // Normalize names like McDonald, MacDonald, FitzGerald to Mcdonald, Macdonald, Fitzgerald
        // to prevent them from being split by SMUSHED_WORD_PATTERN_1 and to ensure correct pronunciation.
        val preparedText = NAME_PREFIX_REGEX.replace(spokenNumbers) { matchResult ->
            matchResult.groupValues[1] + matchResult.groupValues[2][0].lowercaseChar()
        }

        // Step 3: Fix smushed text from webpage layouts
        // Fix smushed sentences: lowercase char, period, uppercase char (reserved.Reuse)
        var fixedText = SMUSHED_SENTENCE_PATTERN.matcher(preparedText).replaceAll("$1. $2")

        // Fix smushed words: lowercase char, uppercase char (economyIMF)
        fixedText = SMUSHED_WORD_PATTERN_1.matcher(fixedText).replaceAll("$1 $2")

        // Fix smushed words: Uppercase followed by Uppercase+Lowercase (FTNews)
        fixedText = SMUSHED_WORD_PATTERN_2.matcher(fixedText).replaceAll("$1 $2")

        // Step 4: Other rules (quotes, parentheses, dashes, titles, abbreviations)
        var normalized = fixedText
        for (rule in rules) {
            val matcher = rule.pattern.matcher(normalized)
            val sb = StringBuffer()
            while (matcher.find()) {
                val replacement = rule.replacement(matcher).replace("\\", "\\\\").replace("$", "\\$")
                matcher.appendReplacement(sb, replacement)
            }
            matcher.appendTail(sb)
            normalized = sb.toString()
        }

        return normalized
    }

    fun splitIntoSentences(text: String, lang: String = "en"): List<String> =
        splitWithPauses(text, lang).sentences

    /** Playback items plus the pause after each one, as a multiple of the sentence gap. */
    data class SentencePlan(val sentences: List<String>, val pauses: List<Float>)

    /**
     * Splits block by block (see [LayoutPlanner]) so a heading, a list item or a paragraph never
     * runs into the next one, and gives the last item of each block the pause its layout asks for:
     * sentence x1.0, line break x1.6, blank line x2.5, heading x3.5. Markdown, code fences, diffs,
     * tables and URLs are removed from the whole text first (see [TextPreprocessor]). Every caller (playback,
     * display, export, system TTS) must use this so sentence indices line up.
     */
    fun splitWithPauses(text: String, lang: String = "en"): SentencePlan {
        val sentences = ArrayList<String>()
        val pauses = ArrayList<Float>()
        // Same order as the Windows reader: layout first (it must still see the "#" marks), then
        // the markdown/code filter on the WHOLE text, so a fenced block, a diff or a table is
        // dropped as one unit instead of line by line after splitting.
        val cleaned = TextPreprocessor.preprocess(LayoutPlanner.annotate(text.replace("\u00AD", "")))
        for ((block, newlines) in LayoutPlanner.blocks(cleaned)) {
            val chunks = SupertonicTTS.chunkText(block, lang).filter { c -> c.any { it.isLetterOrDigit() } }
            if (chunks.isEmpty()) continue
            for (c in chunks) {
                sentences.add(c)
                pauses.add(LayoutPlanner.PAUSE_SENTENCE)
            }
            pauses[pauses.size - 1] = LayoutPlanner.pauseFor(newlines)
        }
        if (sentences.isEmpty()) {
            // Only code / markup: nothing to say. Every caller handles an empty plan (the loops
            // simply do not run), and falling back to the raw text would read the code aloud.
            if (cleaned.isBlank()) return SentencePlan(emptyList(), emptyList())
            val whole = SupertonicTTS.chunkText(cleaned, lang)
            return SentencePlan(whole, whole.map { LayoutPlanner.PAUSE_SENTENCE })
        }
        return SentencePlan(sentences, pauses)
    }

    /**
     * Slovak chain, in the order the Windows reader uses: numbers/dates first (so an expanded
     * word is never read as shouting), then caps, then the user's Lexicon (it can still override
     * anything produced above), then the built-in respelling for the Supertonic model (a word the
     * user rewrote no longer matches its keys, so the user's spelling wins).
     */
    private fun normalizeSlovak(text: String): String {
        var t = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)
        t = SlovakTextNormalizer.normalize(t)
        t = CapsNormalizer.normalize(t, "sk")
        t = LexiconManager.apply(t, "sk")
        return SlovakPronunciation.apply(t)
    }

    /**
     * One sentence -> the pieces to synthesize, each normalized in its own language.
     * With auto detection off (or a base language other than sk/en) this is a single piece.
     * Pieces that normalize to nothing are dropped, so the result may be empty.
     */
    fun normalizeSpans(
        sentence: String,
        sentenceLang: String,
        autoDetect: Boolean,
        isAdvancedEnabled: Boolean,
        isSupported: (String) -> Boolean
    ): List<SpeechSpan> {
        return SpeechPlanner.spans(sentence, sentenceLang, autoDetect, isSupported)
            .map { SpeechSpan(normalize(it.text, it.lang, isAdvancedEnabled, alreadyClean = true), it.lang) }
            .filter { span -> span.text.any { it.isLetterOrDigit() } }
    }

    private fun normalizeHindi(text: String): String {
        // 0. Clean up negative signs
        var normalized = NEGATIVE_SIGN_PATTERN.matcher(text).replaceAll("माइनस ")

        // 1. Convert Devanagari digits (०-९) to Latin digits (0-9)
        normalized = convertDevanagariDigits(normalized)

        // 2. Clean up commas in numbers (e.g. "1,50,000" -> "150000")
        normalized = COMMA_PATTERN.matcher(normalized).replaceAll("")

        // 3. Hindi Range Normalization (e.g., "10-15" -> "10 से 15")
        val rangeMatcher = RANGE_PATTERN.matcher(normalized)
        val rangeSb = StringBuffer()
        while (rangeMatcher.find()) {
            val replacement = "${rangeMatcher.group(1)} से ${rangeMatcher.group(2)}"
            rangeMatcher.appendReplacement(rangeSb, replacement)
        }
        rangeMatcher.appendTail(rangeSb)
        normalized = rangeSb.toString()

        // 4. Currency symbols (e.g. "₹500" or "INR 500" -> "500 रुपये")
        val currencyMatcher = CURRENCY_PATTERN.matcher(normalized)
        val currencySb = StringBuffer()
        while (currencyMatcher.find()) {
            val amount = currencyMatcher.group(1) ?: ""
            val replacement = "$amount रुपये"
            currencyMatcher.appendReplacement(currencySb, replacement)
        }
        currencyMatcher.appendTail(currencySb)
        normalized = currencySb.toString()

        // 5. Percentages (e.g. "5%" -> "5 प्रतिशत")
        val percentMatcher = PERCENT_PATTERN.matcher(normalized)
        val percentSb = StringBuffer()
        while (percentMatcher.find()) {
            val amount = percentMatcher.group(1) ?: ""
            val replacement = "$amount प्रतिशत"
            percentMatcher.appendReplacement(percentSb, replacement)
        }
        percentMatcher.appendTail(percentSb)
        normalized = percentSb.toString()

        // 6. Convert remaining numbers to words (CRITICAL for C++ Engine)
        val numberMatcher = NUMBER_PATTERN.matcher(normalized)
        val sb = StringBuffer()
        while (numberMatcher.find()) {
            val numStr = numberMatcher.group(1) ?: ""
            try {
                val replacement = if (numStr.contains(".")) {
                    NumberUtils.convertHindiDouble(numStr.toDouble())
                } else {
                    NumberUtils.convertHindi(numStr.toLong())
                }
                numberMatcher.appendReplacement(sb, replacement)
            } catch (_: Exception) {
                numberMatcher.appendReplacement(sb, numStr)
            }
        }
        numberMatcher.appendTail(sb)
        normalized = sb.toString()

        return normalized
    }

    private fun convertDevanagariDigits(text: String): String {
        val sb = StringBuilder()
        for (char in text) {
            val replaced = when (char) {
                '०' -> '0'
                '१' -> '1'
                '२' -> '2'
                '३' -> '3'
                '४' -> '4'
                '५' -> '5'
                '६' -> '6'
                '७' -> '7'
                '८' -> '8'
                '९' -> '9'
                else -> char
            }
            sb.append(replaced)
        }
        return sb.toString()
    }

    private fun normalizeBulgarian(text: String): String {
        // 0. Clean up negative signs
        var normalized = NEGATIVE_SIGN_PATTERN.matcher(text).replaceAll("минус ")

        // 1. Clean up thousands dot separators
        normalized = THOUSANDS_DOT_PATTERN.matcher(normalized).replaceAll("")

        // 2. Clean up decimal commas
        normalized = DECIMAL_COMMA_PATTERN.matcher(normalized).replaceAll(".")

        // 3. Range normalization: "10-15" -> "10 до 15"
        val rangeMatcher = RANGE_PATTERN.matcher(normalized)
        val rangeSb = StringBuffer()
        while (rangeMatcher.find()) {
            val replacement = "${rangeMatcher.group(1)} до ${rangeMatcher.group(2)}"
            rangeMatcher.appendReplacement(rangeSb, replacement)
        }
        rangeMatcher.appendTail(rangeSb)
        normalized = rangeSb.toString()

        // 4. Percentages: "5%" -> "5 процента", "21%" -> "21 процент"
        val percentMatcher = PERCENT_PATTERN.matcher(normalized)
        val percentSb = StringBuffer()
        while (percentMatcher.find()) {
            val amountStr = percentMatcher.group(1) ?: ""
            val amount = amountStr.toDoubleOrNull() ?: 0.0
            val amountLong = amount.toLong()
            val isInt = amount == amountLong.toDouble()
            val suffix = if (isInt && amountLong % 10L == 1L && amountLong % 100L != 11L) {
                "процент"
            } else {
                "процента"
            }
            val word = if (isInt) {
                NumberUtils.convertBulgarian(amountLong)
            } else {
                NumberUtils.convertBulgarianDouble(amount)
            }
            val adjustedWord = if (suffix == "процент") {
                if (word == "едно") "един"
                else if (word.endsWith(" едно")) word.substring(0, word.length - 4) + "един"
                else word
            } else {
                if (word == "две") "два"
                else if (word.endsWith(" две")) word.substring(0, word.length - 3) + "два"
                else word
            }
            val replacement = "$adjustedWord $suffix"
            percentMatcher.appendReplacement(percentSb, replacement)
        }
        percentMatcher.appendTail(percentSb)
        normalized = percentSb.toString()

        // 5. Convert remaining numbers to words
        val numberMatcher = NUMBER_PATTERN.matcher(normalized)
        val sb = StringBuffer()
        while (numberMatcher.find()) {
            val numStr = numberMatcher.group(1) ?: ""
            try {
                val replacement = if (numStr.contains(".")) {
                    NumberUtils.convertBulgarianDouble(numStr.toDouble())
                } else {
                    NumberUtils.convertBulgarian(numStr.toLong())
                }
                numberMatcher.appendReplacement(sb, replacement)
            } catch (_: Exception) {
                numberMatcher.appendReplacement(sb, numStr)
            }
        }
        numberMatcher.appendTail(sb)
        normalized = sb.toString()

        return normalized
    }

    private fun normalizeGerman(text: String): String {
        // 0. Clean up negative signs
        var normalized = NEGATIVE_SIGN_PATTERN.matcher(text).replaceAll("minus ")

        // 1. Clean up thousands dot separators
        normalized = THOUSANDS_DOT_PATTERN.matcher(normalized).replaceAll("")

        // 2. Clean up decimal commas
        normalized = DECIMAL_COMMA_PATTERN.matcher(normalized).replaceAll(".")

        // 3. Range normalization: "10-15" -> "10 bis 15"
        val rangeMatcher = RANGE_PATTERN.matcher(normalized)
        val rangeSb = StringBuffer()
        while (rangeMatcher.find()) {
            val replacement = "${rangeMatcher.group(1)} bis ${rangeMatcher.group(2)}"
            rangeMatcher.appendReplacement(rangeSb, replacement)
        }
        rangeMatcher.appendTail(rangeSb)
        normalized = rangeSb.toString()

        // 4. Percentages: "5%" -> "5 Prozent"
        val percentMatcher = PERCENT_PATTERN.matcher(normalized)
        val percentSb = StringBuffer()
        while (percentMatcher.find()) {
            val amountStr = percentMatcher.group(1) ?: ""
            val amount = amountStr.toDoubleOrNull() ?: 0.0
            val amountLong = amount.toLong()
            val isInt = amount == amountLong.toDouble()
            val word = if (isInt) {
                NumberUtils.convertGerman(amountLong)
            } else {
                NumberUtils.convertGermanDouble(amount)
            }
            val adjustedWord = if (word.endsWith("eins")) word.dropLast(1) else word
            val replacement = "$adjustedWord Prozent"
            percentMatcher.appendReplacement(percentSb, replacement)
        }
        percentMatcher.appendTail(percentSb)
        normalized = percentSb.toString()

        // 5. Convert remaining numbers to words
        val numberMatcher = NUMBER_PATTERN.matcher(normalized)
        val sb = StringBuffer()
        while (numberMatcher.find()) {
            val numStr = numberMatcher.group(1) ?: ""
            try {
                val replacement = if (numStr.contains(".")) {
                    NumberUtils.convertGermanDouble(numStr.toDouble())
                } else {
                    NumberUtils.convertGerman(numStr.toLong())
                }
                numberMatcher.appendReplacement(sb, replacement)
            } catch (_: Exception) {
                numberMatcher.appendReplacement(sb, numStr)
            }
        }
        numberMatcher.appendTail(sb)
        normalized = sb.toString()

        return normalized
    }
}
