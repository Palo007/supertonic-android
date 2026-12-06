package com.brahmadeo.supertonic.tts.utils.sk

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * Respells Slovak text for the Supertonic model, which reads letters only and
 * softens t/d/n/l before i/i/e/e by itself.
 *
 * Pure-Kotlin port of the espeak-free parts of supertonic-reader/slovak.py:
 *  1. hardening of loan words (hard stems, exact words, numeral blocks): the
 *     i/i after t/d/n/l becomes y/y; `say_as` gives whole replacements;
 *  2. hard adjective plurals (`arogantni` -> `arogantny`) using prev/next words;
 *  3. measured fix rows (sk_fixes_supertonic.json);
 *  4. Supertonic-only text rules (prefix d + isť, grave e, long vowels).
 *
 * Not ported (need espeak): soften(), to_ipa, hard_suffixes, noun soft marks.
 */
object SlovakPronunciation {

    const val HARD_WORDS_FILE = "sk/sk_hard_words.json"
    const val ADJ_PLURAL_FILE = "sk/sk_adj_plural.json"
    const val FIXES_FILE = "sk/sk_fixes_supertonic.json"

    private const val CACHE_MAX = 20000
    private const val NONE = "\u0000"

    private class Data(
        val stems: List<String>,
        val hardExact: Set<String>,
        val softWords: Set<String>,
        val sayAs: Map<String, String>,
        val numPrefixes: List<String>, // longest first
        val numWords: Set<String>,
        val adjHard: Set<String>,
        val adjTwins: Map<String, Pair<String, String>>,
        val adjSoft: Set<String>,
        val fixes: Map<String, String>,
    ) {
        /** Context-free per-word result; NONE = nothing to change. */
        val cache = ConcurrentHashMap<String, String>()

        val nonEmpty: Boolean
            get() = stems.isNotEmpty() || hardExact.isNotEmpty() || sayAs.isNotEmpty() ||
                numPrefixes.isNotEmpty() || adjHard.isNotEmpty() || adjTwins.isNotEmpty() ||
                fixes.isNotEmpty()
    }

    @Volatile
    private var data: Data? = null

    /** True once at least one data file was read with content. */
    val isLoaded: Boolean
        get() = data != null

    // ------------------------------------------------------------------
    // loading
    // ------------------------------------------------------------------

    /**
     * Reads the three data files through [open] (names as in the constants).
     * A missing or bad file degrades to empty tables; never throws.
     */
    fun load(open: (String) -> InputStream?) {
        val hard = readJson(open, HARD_WORDS_FILE)
        val adj = readJson(open, ADJ_PLURAL_FILE)
        val fixes = readJson(open, FIXES_FILE)

        val block = safe { hard?.optJSONObject("numeral_blocks") }
        val twins = HashMap<String, Pair<String, String>>()
        safe {
            val o = adj?.optJSONObject("twins")
            o?.keys()?.forEach { k ->
                val t = o.optJSONObject(k)
                if (t != null) twins[k] = Pair(t.getString("default"), t.getString("other"))
            }
        }
        val sayAs = HashMap<String, String>()
        safe {
            val o = hard?.optJSONObject("say_as")
            o?.keys()?.forEach { k -> sayAs[norm(k)] = o.getString(k) }
        }
        val fixMap = HashMap<String, String>()
        safe {
            val o = fixes?.optJSONObject("words")
            o?.keys()?.forEach { k -> fixMap[k.lowercase()] = o.getString(k) }
        }

        val d = Data(
            stems = safe { strings(hard?.optJSONArray("hard_stems")).map(::norm) } ?: emptyList(),
            hardExact = safe { strings(hard?.optJSONArray("hard_words")).map(::norm).toSet() } ?: emptySet(),
            softWords = safe { strings(hard?.optJSONArray("soft_words")).map(::norm).toSet() } ?: emptySet(),
            sayAs = sayAs,
            numPrefixes = safe {
                strings(block?.optJSONArray("prefixes")).map(::norm).sortedByDescending { it.length }
            } ?: emptyList(),
            numWords = safe { strings(block?.optJSONArray("hard_words")).map(::norm).toSet() } ?: emptySet(),
            adjHard = safe { strings(adj?.optJSONArray("hard")).toSet() } ?: emptySet(),
            adjTwins = twins,
            adjSoft = safe { strings(adj?.optJSONArray("soft")).toSet() } ?: emptySet(),
            fixes = fixMap,
        )
        data = if (d.nonEmpty) d else null
    }

    private fun readJson(open: (String) -> InputStream?, name: String): JSONObject? = try {
        open(name)?.use { JSONObject(String(it.readBytes(), Charsets.UTF_8)) }
    } catch (_: Throwable) {
        null
    }

    private inline fun <T> safe(block: () -> T?): T? = try {
        block()
    } catch (_: Throwable) {
        null
    }

    private fun strings(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>(a.length())
        for (i in 0 until a.length()) out.add(a.getString(i))
        return out
    }

    /** lowercase, diacritics dropped (NFD, marks removed). Length-preserving for Slovak letters. */
    private fun norm(s: String): String = stripDiacritics(s.lowercase())

    private fun stripDiacritics(s: String): String {
        val n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
        val sb = StringBuilder(n.length)
        for (c in n) {
            when (Character.getType(c).toByte()) {
                Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK,
                Character.ENCLOSING_MARK -> {}
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------
    // public entry
    // ------------------------------------------------------------------

    /** Respells [text] for Supertonic. Without loaded data only the regex rules run. */
    fun apply(text: String): String {
        if (text.isEmpty()) return text
        val d = data
        val staged = if (d != null) applyWords(d, text) else text
        return supertonicRules(staged)
    }

    // ------------------------------------------------------------------
    // word pass
    // ------------------------------------------------------------------

    private val WORD_RE: Pattern = Pattern.compile("\\p{L}+")

    private fun applyWords(d: Data, text: String): String {
        val m = WORD_RE.matcher(text)
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        val words = ArrayList<String>()
        while (m.find()) {
            starts.add(m.start()); ends.add(m.end()); words.add(m.group())
        }
        if (words.isEmpty()) return text
        val sb = StringBuilder(text.length + 16)
        var last = 0
        for (i in words.indices) {
            val w = words[i]
            sb.append(text, last, starts[i])
            var out = contextFree(d, w)
            if (out == null) {
                val prev = if (i > 0) words[i - 1] else null
                val next = if (i + 1 < words.size) words[i + 1] else null
                out = if (adjPlural(d, w, prev, next)) hardenLast(w) else w
            }
            sb.append(out)
            last = ends[i]
        }
        sb.append(text, last, text.length)
        return sb.toString()
    }

    /** say_as, fix row, or hardening; null when none applies (adjective check follows). */
    private fun contextFree(d: Data, w: String): String? {
        val hit = d.cache[w]
        if (hit != null) return if (hit == NONE) null else hit
        val r = computeContextFree(d, w)
        if (d.cache.size > CACHE_MAX) d.cache.clear()
        d.cache[w] = r ?: NONE
        return r
    }

    private fun computeContextFree(d: Data, w: String): String? {
        val n = norm(w)
        d.sayAs[n]?.let { return matchCase(w, it) }
        d.fixes[w.lowercase()]?.let { said ->
            return if (w[0].isUpperCase()) said.take(1).uppercase() + said.drop(1) else said
        }
        val at = hardMatch(d, n, w.length)
        if (at != NO_MATCH) {
            return if (at <= 0) hardenWord(w) else w.substring(0, at) + hardenWord(w.substring(at))
        }
        return null
    }

    /** `_said_as` casing: all caps -> upper, capital first -> capitalised. */
    private fun matchCase(word: String, said: String): String {
        val upper = word.any { it.isUpperCase() } && word.none { it.isLowerCase() }
        return when {
            upper -> said.uppercase()
            word[0].isUpperCase() -> said.take(1).uppercase() + said.drop(1)
            else -> said
        }
    }

    // ------------------------------------------------------------------
    // hard match (stems, exact words, numeral blocks)
    // ------------------------------------------------------------------

    private const val NO_MATCH = -1

    /** NO_MATCH, or the index from which to harden (0 = whole word). */
    private fun hardMatch(d: Data, norm: String, wordLen: Int): Int {
        if (norm in d.softWords) return NO_MATCH
        if (norm in d.hardExact) return 0
        if (d.stems.any { norm.startsWith(it) }) return 0
        val at = numeralMatch(d, norm)
        // the index is only safe on the original when norm kept its length
        if (at != null && norm.length == wordLen) return at
        return NO_MATCH
    }

    private fun numeralMatch(d: Data, norm: String): Int? {
        if (d.numPrefixes.isEmpty()) return null
        var rest = norm
        repeat(4) {
            val cut = d.numPrefixes.firstOrNull { rest.startsWith(it) && rest.length > it.length }
                ?: return null
            rest = rest.substring(cut.length)
            if (rest in d.numWords || d.stems.any { rest.startsWith(it) }) {
                return norm.length - rest.length
            }
        }
        return null
    }

    // ------------------------------------------------------------------
    // hardening
    // ------------------------------------------------------------------

    private const val VOWELS_AFTER_I = "aeiouyáéíóúýôäAEIOUYÁÉÍÓÚÝÔÄ"
    private val HARD_SWAP_RE = Regex("([tdnlTDNL])([iíIÍ])(?![$VOWELS_AFTER_I])")
    private val LATIN_IUM_RE: Regex = Pattern.compile(
        "([tdnlTDNL])([iíIÍ])(?=(?:um|us)\$)",
        Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
    ).toRegex()

    private fun swapSoftI(m: MatchResult): String {
        val cons = m.groupValues[1]
        val vow = m.groupValues[2][0]
        val hard = if (vow == 'í' || vow == 'Í') 'ý' else 'y'
        return cons + (if (vow.isUpperCase()) hard.uppercaseChar() else hard)
    }

    private fun hardenWord(word: String): String =
        HARD_SWAP_RE.replace(LATIN_IUM_RE.replace(word, ::swapSoftI), ::swapSoftI)

    private fun hardenLast(word: String): String {
        val h = when (word.last()) {
            'í' -> 'ý'; 'i' -> 'y'; 'Í' -> 'Ý'; 'I' -> 'Y'
            else -> return word
        }
        return word.dropLast(1) + h
    }

    // ------------------------------------------------------------------
    // adjective plurals
    // ------------------------------------------------------------------

    private val ADJ_FALLBACK = Regex("^.{3,}[^aeiouyáéíóúýôä]ní$")
    private val NOUN_CUE = setOf(
        "z", "zo", "do", "od", "odo", "bez", "u", "okolo", "počas", "podľa", "vrátane",
        "okrem", "miesto", "namiesto", "zoči", "kvôli", "pomocou", "ohľadom", "veľa", "viac",
        "menej", "mnoho", "množstvo", "niekoľko", "pár", "zopár", "počet", "desiatky", "stovky",
        "tisíce", "dva", "dve", "tri", "štyri", "päť", "šesť", "sedem", "osem", "deväť", "desať",
        "tých", "týchto",
    )
    private val ADJ_CUE = setOf(
        "sú", "boli", "sme", "ste", "budú", "budeme", "budete", "nie", "neboli", "nebudú",
        "zostali", "ostali", "zostávajú", "stali", "zdajú", "všetci",
    )
    private val VERB_CUE = setOf("on", "ona", "ono", "to", "kto", "čo", "ktorý", "ktorá", "ktoré", "ten", "tá")
    private val PREP = setOf(
        "v", "vo", "na", "o", "po", "pri", "z", "zo", "do", "od", "odo", "bez", "u", "k", "ku",
        "s", "so", "za", "pred", "pod", "podo", "nad", "nado", "medzi", "cez", "pre", "proti",
        "voči", "okolo", "počas", "podľa", "vrátane", "okrem", "miesto", "namiesto", "kvôli",
        "pomocou", "ohľadom", "vďaka", "popri", "spred", "spod",
    )
    private val ADJ_NEXT = setOf("sme", "ste", "sú", "boli", "budú", "budeme", "budete", "neboli", "nebudú")

    private fun adjPlural(d: Data, word: String, prev: String?, next: String?): Boolean {
        val low = word.lowercase()
        if (low.length < 4 || low[low.length - 2] !in "ntdl" || low.last() !in "ií") return false
        val p = (prev ?: "").lowercase()
        if (p in PREP) return false
        if (low in d.adjHard) return true
        val twin = d.adjTwins[low]
        if (twin != null) {
            val (default, other) = twin
            if (p in ADJ_CUE) return true
            if (other == "noun" && (p in NOUN_CUE || p.endsWith("ých") || p.endsWith("ych") || p.endsWith("ich"))) {
                return false
            }
            if (other == "verb" && p in VERB_CUE) return false
            if ((next ?: "").lowercase() in ADJ_NEXT) return true
            return default == "adj"
        }
        if (low in d.adjSoft) return false
        return ADJ_FALLBACK.containsMatchIn(low)
    }

    // ------------------------------------------------------------------
    // Supertonic-only rules (engine_fixes, engine == "supertonic")
    // ------------------------------------------------------------------

    private val FLAGS = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE or com.brahmadeo.supertonic.tts.utils.UnicodeRegex.FLAG

    private val PREFIX_D_FULL: Regex = Pattern.compile(
        "(?<!\\w)(?:(?:n|ň)e)?(?:o|po|na|pre)[dď]" +
            "(?:[íý](?:sť|[dď](?:em|eš|e|eme|ete|u|úc)|ď(?:me|te)?)|[iy](?:šiel|šla|šlo|šli))(?!\\w)",
        FLAGS,
    ).toRegex()
    private val PREFIX_D_SPLIT: Regex = Pattern.compile(
        "^((?:[nň]e)?(?:o|po|na|pre))[dď]([iíyý])",
        Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
    ).toRegex()

    private val ADJ_HARD_E_RE: Regex =
        Pattern.compile("\\b(\\w{2,}[dtnDTN])([eE])(ho|mu|j|HO|MU|J)\\b", com.brahmadeo.supertonic.tts.utils.UnicodeRegex.FLAG).toRegex()
    private val ADJ_HARD_E_SKIP = listOf("nádej", "zlodej", "dobrodej", "menej", "matej")

    private val LENGTHEN_RE = Regex("[áéíýúóÁÉÍÝÚÓ]")

    // Mirrors _LENGTHEN in slovak.py (a -> a is unchanged there).
    private fun lengthenOf(lower: Char): String = when (lower) {
        'á' -> "á"
        'é' -> "éé"
        'í' -> "ií"
        'ý' -> "yý"
        'ú' -> "uú"
        'ó' -> "óó"
        else -> lower.toString()
    }

    private fun supertonicRules(text: String): String {
        var t = prefixD(text)
        t = adjHardE(t)
        t = lengthen(t)
        return t.replace('ÿ', 'ý').replace('Ÿ', 'Ý')
    }

    private fun prefixD(text: String): String = PREFIX_D_FULL.replace(text) { m ->
        val w = m.value
        val pre = PREFIX_D_SPLIT.find(w) ?: return@replace w
        val head = pre.groupValues[1]
        val v = pre.groupValues[2][0]
        val dd = w[head.length]
        val d = if (dd == 'D' || dd == 'Ď') "D" else "d"
        val y = when (v) {
            'í', 'ý' -> 'ÿ'
            'Í', 'Ý' -> 'Ÿ'
            else -> v // i -> i is mapped to y below
        }
        val yy = when (v) {
            'i' -> 'y'
            'I' -> 'Y'
            else -> y
        }
        head + d + yy + w.substring(head.length + 2)
    }

    private fun adjHardE(text: String): String = ADJ_HARD_E_RE.replace(text) { m ->
        val w = m.value
        if (w.length < 5 || ADJ_HARD_E_SKIP.any { w.lowercase().endsWith(it) }) {
            w
        } else {
            m.groupValues[1] + (if (m.groupValues[2] == "E") "È" else "è") + m.groupValues[3]
        }
    }

    private fun lengthen(text: String): String = LENGTHEN_RE.replace(text) { m ->
        val ch = m.value[0]
        val out = lengthenOf(ch.lowercaseChar())
        if (ch.isUpperCase()) out.take(1).uppercase() + out.drop(1) else out
    }
}
