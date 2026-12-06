package com.brahmadeo.supertonic.tts.utils

/** A run of raw (not yet normalized) text to be spoken in one language. */
data class SpeechSpan(val text: String, val lang: String)

/** Pure planner: decides the language per sentence and per clause-sized chunk. */
object SpeechPlanner {
    val AUTO_LANGS = setOf("sk", "en")

    private const val MIN_SENTENCE_WORDS = 8
    private const val MIN_PIECE_WORDS = 3

    private val WORD_RE = Regex("[\\p{L}\\p{N}_]+")
    private val CLAUSE_RE = UnicodeRegex.regex(
        // sentence ends first: the playback "sentence" is really a chunk of up to ~300 chars
        // that can hold several sentences, each of which may be in a different language
        "[.!?…]+[\"'”’»)\\]]*\\s+|[,;:]\\s+|\\s[-–—]\\s|\\n+"
    )
    private val STRETCH_RE = Regex(
        "\\([^()]*\\)|\"[^\"]*\"|„[^“”]*[“”]|“[^”]*”|«[^»]*»"
    )

    /** Auto detection only applies when the user's base language is sk or en. */
    fun isAutoCapable(baseLang: String): Boolean = baseLang in AUTO_LANGS

    /** "sk" splitter knows both languages' abbreviations; otherwise the base language. */
    fun splitLang(baseLang: String, auto: Boolean): String =
        if (auto && isAutoCapable(baseLang)) "sk" else baseLang

    fun sentenceLangs(
        sentences: List<String>,
        baseLang: String,
        auto: Boolean,
        isSupported: (String) -> Boolean,
    ): List<String> {
        if (!auto || !isAutoCapable(baseLang)) return sentences.map { baseLang }
        return LanguageDetector.runs(sentences, default = baseLang)
            .map { if (isSupported(it)) it else baseLang }
    }

    fun spans(
        sentence: String,
        sentenceLang: String,
        auto: Boolean,
        isSupported: (String) -> Boolean,
    ): List<SpeechSpan> {
        val single = listOf(SpeechSpan(sentence, sentenceLang))
        if (!auto || sentenceLang !in AUTO_LANGS) return single
        if (wordCount(sentence) < MIN_SENTENCE_WORDS) return single

        val cuts = sortedSetOf<Int>()
        for (m in CLAUSE_RE.findAll(sentence)) {
            // punctuation/dash stays with the preceding piece; for " - " the cut is after the dash+space
            cuts.add(m.range.last + 1)
        }
        for (m in STRETCH_RE.findAll(sentence)) {
            cuts.add(m.range.first)
            cuts.add(m.range.last + 1)
        }
        cuts.removeAll { it <= 0 || it >= sentence.length }
        if (cuts.isEmpty()) return single

        val out = ArrayList<SpeechSpan>()
        var start = 0
        for (end in cuts + sentence.length) {
            val piece = sentence.substring(start, end)
            start = end
            val lang = pieceLang(piece, sentenceLang, isSupported)
            val prev = out.lastOrNull()
            if (prev != null && prev.lang == lang) {
                out[out.size - 1] = SpeechSpan(prev.text + piece, lang)
            } else {
                out.add(SpeechSpan(piece, lang))
            }
        }
        return out
    }

    private fun pieceLang(piece: String, sentenceLang: String, isSupported: (String) -> Boolean): String {
        if (wordCount(piece) < MIN_PIECE_WORDS) return sentenceLang
        val r = LanguageDetector.detectDetailed(piece)
        return if (kotlin.math.abs(r.score) >= LanguageDetector.CONFIDENCE_FLOOR &&
            r.lang != sentenceLang && isSupported(r.lang)
        ) r.lang else sentenceLang
    }

    private fun wordCount(text: String): Int = WORD_RE.findAll(text).count()
}
