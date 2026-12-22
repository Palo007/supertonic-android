package com.brahmadeo.supertonic.tts.utils

/** A run of raw (not yet normalized) text to be spoken in one language. */
data class SpeechSpan(val text: String, val lang: String)

/** Pure planner: decides the language per sentence and per clause-sized chunk. */
object SpeechPlanner {
    /** Max piece length (bytes) for the progressive first chunk (whole sentences only). */
    const val PROGRESSIVE_MAX_LEN = 100
    const val VOLUME_BOOST_FACTOR = 2.5f

    private val AUTO_LANGS = setOf("sk", "en")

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

    /** Languages whose first item may be spoken in whole-sentence pieces, to start sooner. */
    fun isProgressive(lang: String): Boolean {
        val l = lang.lowercase()
        return !(l.startsWith("ko") || l.startsWith("ja") || l.startsWith("zh"))
    }

    /**
     * Trimmed text plus " .", which keeps the diffusion model from cutting off the last word.
     * Not for Korean; "" stays "".
     */
    fun withEndGuard(text: String, lang: String): String {
        val trimmed = text.trim()
        return if (trimmed.isEmpty() || trimmed.endsWith(" .") || lang.lowercase().startsWith("ko")) trimmed
        else "$trimmed ."
    }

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

        val raw = ArrayList<SpeechSpan>()
        var start = 0
        for (end in cuts + sentence.length) {
            val piece = sentence.substring(start, end)
            start = end
            raw.add(SpeechSpan(piece, pieceLang(piece, sentenceLang, isSupported)))
        }

        val out = ArrayList<SpeechSpan>()
        for (span in raw) {
            var piece = span
            if (piece.lang != sentenceLang) {
                // "…povedal, že the quick brown fox…": the cut fell before "že", a word only the
                // sentence's own language has. Hand such leading words back to that language.
                val (head, tail) = peelLeading(piece.text, sentenceLang, piece.lang)
                if (head.isNotEmpty()) {
                    append(out, SpeechSpan(head, sentenceLang))
                    piece = SpeechSpan(tail, piece.lang)
                }
            }
            append(out, piece)
        }
        return out
    }

    private fun append(out: MutableList<SpeechSpan>, span: SpeechSpan) {
        if (span.text.isEmpty()) return
        val prev = out.lastOrNull()
        if (prev != null && prev.lang == span.lang) {
            out[out.size - 1] = SpeechSpan(prev.text + span.text, span.lang)
        } else {
            out.add(span)
        }
    }

    private val LEADING_WORD_RE = Regex("^(\\s*)([\\p{L}\\p{N}_]+)(\\s+)")

    /**
     * Splits off leading words that are stopwords of [fromLang] but not of [toLang] (Slovak
     * "že", "aby", "lebo" before an English clause). Keeps at least one word in the tail.
     * Returns (head, tail) with head + tail == text; head is "" when nothing moves.
     */
    internal fun peelLeading(text: String, fromLang: String, toLang: String): Pair<String, String> {
        val from = LanguageDetector.stopwordsFor(fromLang) ?: return "" to text
        val to = LanguageDetector.stopwordsFor(toLang) ?: emptySet()
        var at = 0
        while (true) {
            val m = LEADING_WORD_RE.find(text.substring(at)) ?: break
            val w = LanguageDetector.stripDiacritics(m.groupValues[2].lowercase())
            if (w !in from || w in to) break
            val next = at + m.value.length
            if (wordCount(text.substring(next)) < 1) break
            at = next
        }
        return text.substring(0, at) to text.substring(at)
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
