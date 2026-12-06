package com.brahmadeo.supertonic.tts.utils

import java.text.Normalizer

/**
 * Heuristic Slovak-vs-English detector. Port of supertonic-reader/detect_lang.py.
 * Pure JVM, deterministic, no android.* imports.
 */
object LanguageDetector {
    data class Result(val lang: String, val score: Double)

    const val CONFIDENCE_FLOOR = 1.0

    private const val SK_DIACRITICS = "áäčďéíĺľňóôŕšťúýžÁÄČĎÉÍĹĽŇÓÔŔŠŤÚÝŽ"

    private val COMBINING_RE = Regex("[\\u0300-\\u036f]")
    // Python: \b\w+\b with re.UNICODE == maximal runs of letters/digits/underscore.
    private val WORD_RE = Regex("[\\p{L}\\p{N}_]+")
    private val SPAN_RE = UnicodeRegex.regex("[.!?]+\\s+|\\n+")

    internal fun stripDiacritics(text: String): String =
        COMBINING_RE.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "")

    internal val SK_STOPWORD_LIST: List<String> = listOf(
        "a", "aj", "az", "k", "o", "s", "u", "v", "z", "aby", "ale", "alebo", "ani", "asi", "atd",
        "bez", "bol", "bola", "bolo", "boli", "by", "byt", "co", "da", "dat", "do", "dnes", "este",
        "hej", "ho", "hoj", "hoci", "ja", "je", "jeho", "jej", "jemu", "kam", "kazdy", "kde",
        "kedy", "kto", "ku", "ako", "lebo", "ma", "mat", "mi", "mne", "mnou", "moja", "moje",
        "moj", "mu", "mam", "mas", "nad", "nam", "nas", "na", "nich", "nie", "nic", "no", "nuz",
        "od", "on", "ona", "ono", "oni", "ony", "po", "pod", "pre", "preco", "preto", "pri",
        "prave", "prosim", "sa", "si", "som", "sme", "ste", "su", "svoje", "svoj", "ta", "tak",
        "tam", "ten", "tento", "tato", "toto", "tie", "to", "toho", "tom", "tu", "ty", "uz", "ved",
        "velmi", "viac", "za", "ze", "zo", "potom", "teraz", "nikdy", "vsetko", "vzdy", "aky",
        "ake", "aka", "taky", "take", "taka", "prvy", "prva", "druhy", "druha", "treti", "sty",
        "piaty", "maly", "mlady", "stary", "velky", "dlhy", "hlavny", "hlavne", "raz", "den",
        "rok", "cas", "miesto", "svet", "praca", "skola", "hrad", "dom", "pracujem", "pracujes",
        "pracuje", "pracujeme", "pracujete", "pracuju", "pracovat", "pracoval", "pracovala",
        "pracovalo", "pracovali", "bydlim", "byvam", "byvas", "byva", "byvame", "byvate", "byvaju",
        "byvat", "byval", "byvala", "byvalo", "byvali", "vidiet", "vidim", "vidis", "vidi",
        "vidime", "vidia", "videl", "videla", "videlo", "videli", "pocut", "pocujem", "pocujes",
        "pocuje", "pisat", "pisem", "pises", "pise", "piseme", "pisete", "pisu", "pisal", "pisala",
        "pisalo", "pisali", "citat", "cim", "cita", "citas", "citam", "hovorit", "hovorim",
        "hovoris", "hovori", "hovoria", "hovoril", "hovorila", "hovorilo", "hovorili", "mysliet",
        "myslim", "myslis", "mysli", "myslia", "myslel", "myslela", "myslelo", "mysleli", "vediet",
        "viem", "vies", "vie", "vieme", "viete", "vedia", "vedel", "vedela", "vedelo", "vedeli",
        "stat", "stojim", "stojis", "stoji", "stoja", "stal", "stala", "stalo", "stali", "ist",
        "idem", "ides", "ide", "ideme", "idete", "idu", "isiel", "isla", "islo", "isli", "prist",
        "pridem", "prides", "pride", "prideme", "pridete", "pridu", "prisiel", "prisla", "prislo",
        "prisli", "niest", "nesiem", "nesies", "nesie", "nesieme", "nesiete", "nesu", "niesol",
        "niesla", "nieslo", "niesli", "viest", "vediem", "vedies", "vedie", "vedieme", "vediete",
        "vedu", "viedol", "viedla", "viedlo", "viedli", "jest", "jem", "jes", "jeme", "jete",
        "jedia", "jedol", "jedla", "jedlo", "jedli", "pit", "pijem", "pijes", "pije", "pijeme",
        "pijete", "piju", "pil", "pila", "pilo", "pili", "spat", "spim", "spis", "spi", "spime",
        "spite", "spia", "spal", "spala", "spalo", "spali", "zit", "zijem", "zijes", "zije",
        "zijeme", "zijete", "ziju", "zil", "zila", "zilo", "zili", "dam", "das", "dame", "date",
        "daju", "dal", "dala", "dalo", "dali", "brat", "beriem", "beries", "berie", "berieme",
        "beriete", "beru", "bral", "brala", "bralo", "brali", "skole", "skolu", "skoly", "skolach",
        "pracu", "pracou", "pracach", "domu", "domov", "domoch", "sveta", "svete", "svetu",
        "clovek", "ludia", "chlap", "zena", "deti", "dieta", "robot", "peniaze", "casu", "casom",
        "miesta", "mieste", "miestach", "rokoch", "roku", "roky", "dnisa", "dnom", "dni", "dobry",
        "dobre", "dobra", "dobru", "dobrim", "zle", "zla", "zlu", "zlom", "lepse", "lepsi",
        "lepsia", "lepsie", "lepsiu", "najlepsie", "najlepsi", "najlepsia", "pekny", "pekna",
        "pekne", "peknu", "novy", "nova", "nove", "novu", "novom", "stara", "stare", "staru",
        "starych", "velka", "velke", "velku", "velkom", "mala", "male", "malu", "malom", "dlha",
        "dlhe", "dlhu", "dlhom", "kratky", "kratka", "kratke", "kratku", "hlavna", "hlavnu",
        "prve", "prvu", "prvom", "druhe", "druhu", "tretia", "tretie", "tretiu", "mlada", "mlade",
        "mladu", "ano", "dakujem", "ahoj", "cau", "nazdar",
    )

    internal val EN_STOPWORD_LIST: List<String> = listOf(
        "a", "about", "above", "after", "again", "against", "all", "also", "am", "an", "and",
        "any", "are", "as", "at", "be", "because", "been", "before", "being", "between", "both",
        "but", "by", "can", "could", "did", "do", "does", "doing", "down", "during", "each", "for",
        "from", "further", "had", "has", "have", "having", "he", "her", "here", "hers", "herself",
        "him", "himself", "his", "how", "i", "if", "in", "into", "is", "it", "its", "itself",
        "just", "let", "me", "might", "more", "most", "my", "myself", "no", "nor", "not", "now",
        "of", "off", "on", "once", "one", "or", "other", "our", "ours", "ourselves", "out", "over",
        "own", "she", "should", "so", "some", "such", "than", "that", "the", "their", "theirs",
        "them", "themselves", "then", "there", "these", "they", "this", "those", "through", "to",
        "too", "under", "until", "up", "us", "very", "was", "we", "were", "what", "when", "where",
        "which", "while", "who", "whom", "why", "will", "with", "would", "you", "your", "yours",
        "yourself", "yourselves",
    )

    internal val SK_STOPWORDS: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) { SK_STOPWORD_LIST.toHashSet() }
    internal val EN_STOPWORDS: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) { EN_STOPWORD_LIST.toHashSet() }

    /** Stopword set for a language code, or null when there is none (only sk/en have one). */
    internal fun stopwordsFor(lang: String): Set<String>? = when (lang) {
        "sk" -> SK_STOPWORDS
        "en" -> EN_STOPWORDS
        else -> null
    }

    private fun words(text: String): List<String> =
        WORD_RE.findAll(text.lowercase()).map { it.value }.toList()

    private fun countDiacritics(text: String): Int = text.count { it in SK_DIACRITICS }

    private fun countStopwords(words: List<String>, stop: Set<String>): Int =
        words.count { stripDiacritics(it) in stop }

    /** Score is SK minus EN: positive = Slovak, zero/negative = English. */
    fun detectDetailed(text: String): Result {
        if (text.isBlank()) return Result("en", 0.0)
        val t = text.trim()
        val diacritics = countDiacritics(t)
        val ws = words(t)
        val wordCount = maxOf(ws.size, 1)

        var sk = 0.0
        var en = 0.0
        val diaWords = ws.count { w -> w.any { it in SK_DIACRITICS } }
        if (diacritics >= 2) {
            val share = diaWords.toDouble() / wordCount
            sk += minOf(12.0, 24.0 * share)
        }
        sk += countStopwords(ws, SK_STOPWORDS).toDouble() / wordCount * 8.0
        en += countStopwords(ws, EN_STOPWORDS).toDouble() / wordCount * 8.0

        return Result(if (sk > en) "sk" else "en", sk - en)
    }

    fun detect(text: String): String = detectDetailed(text).lang

    /** One language per segment; segments scoring below CONFIDENCE_FLOOR inherit the running language. */
    fun runs(segments: List<String>, default: String? = null): List<String> {
        if (segments.isEmpty()) return emptyList()
        var running = default ?: detect(segments.joinToString(" "))
        val out = ArrayList<String>(segments.size)
        for (seg in segments) {
            val r = detectDetailed(seg)
            if (kotlin.math.abs(r.score) >= CONFIDENCE_FLOOR) running = r.lang
            out.add(running)
        }
        return out
    }

    /** Cut after sentence punctuation+whitespace or newline runs; joining the result equals the input. */
    fun splitSpans(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var last = 0
        for (m in SPAN_RE.findAll(text)) {
            val end = m.range.last + 1
            if (end > last) {
                out.add(text.substring(last, end))
                last = end
            }
        }
        if (last < text.length) out.add(text.substring(last))
        return out
    }

    /** Language covering the most characters; tie -> "en". */
    fun dominant(segments: List<String>, langs: List<String>): String {
        var sk = 0
        var en = 0
        for (i in 0 until minOf(segments.size, langs.size)) {
            when (langs[i]) {
                "sk" -> sk += segments[i].length
                "en" -> en += segments[i].length
            }
        }
        return if (sk > en) "sk" else "en"
    }

}
