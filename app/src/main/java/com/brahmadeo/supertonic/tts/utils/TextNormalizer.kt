package com.brahmadeo.supertonic.tts.utils

import java.util.regex.Pattern
import com.brahmadeo.supertonic.tts.SupertonicTTS
import com.brahmadeo.supertonic.tts.utils.sk.SlovakPronunciation
import com.brahmadeo.supertonic.tts.utils.sk.SlovakTextNormalizer

/**
 * Turns text into what the model should read: Slovak has its own chain, English gets currencies,
 * numbers and abbreviations expanded, other languages only the clean-up and the user's Lexicon.
 */
class TextNormalizer {
    companion object {
        private val NAME_PREFIX_REGEX = Regex("\\b(Mc|Mac|Fitz)([A-Z])")
        
        // Hoisted patterns from normalize()
        private val SMUSHED_SENTENCE_PATTERN = Pattern.compile("([a-z])\\.([A-Z])")
        private val SMUSHED_WORD_PATTERN_1 = Pattern.compile("([a-z])([A-Z])")
        private val SMUSHED_WORD_PATTERN_2 = Pattern.compile("([A-Z])([A-Z][a-z])")
        private val NEGATIVE_SIGN_PATTERN = Pattern.compile("(?<=\\s|^|\\()[-–—−](?=\\d)")

        // Adds space between double quote and punctuation (".) -> (" .) to prevent audio glitches
        private val QUOTE_PUNCT_REGEX = Regex("([\"”])([.!?])")
        // Adds space inside parentheses to fix tokenization artifacts
        private val PARENTHESES_REGEX = Regex("\\(([^)]+)\\)")
        // Em dashes become commas to prevent hard pauses/sentence splitting
        private val EM_DASH_REGEX = Regex("\\s*—\\s*")
        private val TITLE_REGEX = Regex("\\b(Prof|Dr|Mr|Mrs|Ms)\\.\\s+")
        private val TITLES = mapOf(
            "Prof" to "Professor ", "Dr" to "Doctor ", "Mr" to "Mister ", "Mrs" to "Missus ", "Ms" to "Miss "
        )
        // Pattern.toRegex(): Regex(p, IGNORE_CASE) would also turn on UNICODE_CASE.
        private val ABBREVIATION_REGEX =
            Pattern.compile("\\b(approx|vs|etc)\\.\\b", Pattern.CASE_INSENSITIVE).toRegex()
        private val ABBREVIATIONS = mapOf("approx" to "approximately", "vs" to "versus", "etc" to "et cetera")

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
        
        val baseLang = LexiconManager.baseLang(lang)

        // Remove soft hyphens (\u00AD) globally, then drop web/chat noise (URLs, markdown, citations)
        val noSoftHyphens = text.replace("\u00AD", "")
        val preprocessed = if (alreadyClean) noSoftHyphens else TextPreprocessor.preprocess(noSoftHyphens)
        if (preprocessed.isBlank()) return ""

        // Slovak has its own chain: numbers -> caps -> user Lexicon -> pronunciation respelling
        if (baseLang == "sk") {
            return normalizeSlovak(preprocessed)
        }

        val cleanText = CapsNormalizer.normalize(preprocessed)

        // 1. Lexicon applies to all languages except Korean
        val processedText = if (lowerLang != "ko") {
            LexiconManager.apply(cleanText, baseLang)
        } else {
            cleanText
        }

        // The model gets Latin digits for Devanagari ones.
        if (baseLang == "hi") {
            return processedText.map { if (it in '०'..'९') '0' + (it - '०') else it }.joinToString("")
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
        fixedText = QUOTE_PUNCT_REGEX.replace(fixedText, "$1 $2")
        fixedText = PARENTHESES_REGEX.replace(fixedText, "( $1 )")
        fixedText = EM_DASH_REGEX.replace(fixedText, ", ")
        fixedText = TITLE_REGEX.replace(fixedText) { TITLES[it.groupValues[1]] ?: it.value }
        return ABBREVIATION_REGEX.replace(fixedText) { ABBREVIATIONS[it.groupValues[1].lowercase()] ?: it.value }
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
        var t = SlovakTextNormalizer.normalize(text) // also does the NFC step
        t = CapsNormalizer.normalize(t)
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
}
