package com.brahmadeo.supertonic.tts.utils.sk

import org.json.JSONObject
import java.text.Normalizer
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Slovak TTS text normaliser: a port of the Slovak paths of `normalize.py`.
 *
 * Guiding rule: digits stay digits unless the spoken form is decidable from the
 * digits alone. Rule order (do not reorder): dates, ordinals, times, thousands,
 * currency, percent, magnitudes, decimals, abbreviations, bare numbers, space
 * run collapse. Pure JVM, no android.* imports.
 */
object SlovakTextNormalizer {

    // ------------------------------------------------------------------
    // -a noun gender classification (loaded by the integrator at startup)
    // ------------------------------------------------------------------
    @Volatile private var nounsM: Set<String> = emptySet()
    @Volatile private var nounsN: Set<String> = emptySet()
    @Volatile private var nounsX: Set<String> = emptySet()

    fun setNounsA(m: Set<String>, n: Set<String>, x: Set<String>) {
        nounsM = m.toHashSet()
        nounsN = n.toHashSet()
        nounsX = x.toHashSet()
    }

    /** Parse `{"m":[...],"n":[...],"x":[...]}`. Malformed input classifies nothing. */
    fun loadNounsA(json: String) {
        try {
            val o = JSONObject(json)
            fun read(key: String): Set<String> {
                val arr = o.optJSONArray(key) ?: return emptySet()
                val out = HashSet<String>(arr.length() * 2)
                for (i in 0 until arr.length()) out.add(arr.getString(i))
                return out
            }
            setNounsA(read("m"), read("n"), read("x"))
        } catch (e: Exception) {
            setNounsA(emptySet(), emptySet(), emptySet())
        }
    }

    /** Gender index (0 m, 1 f, 2 n) for a nominative-looking -a word, or null to keep digits. */
    private fun nounAGender(word: String): Int? {
        val low = word.lowercase()
        if (low in nounsX) return null
        if (low in nounsM) return 0
        if (low in nounsN) return 2
        return 1 // unclassified: feminine default
    }

    // ------------------------------------------------------------------
    // tables
    // ------------------------------------------------------------------
    private const val ONE = 0
    private const val FEW = 1
    private const val MANY = 2
    private const val DEC = 3

    private val SK_CURRENCY = mapOf(
        "EUR" to arrayOf("euro", "eurá", "eur", "eura"),
        "USD" to arrayOf("dolár", "doláre", "dolárov", "dolára"),
        "GBP" to arrayOf("libra", "libry", "libier", "libry"),
        "CZK" to arrayOf("koruna", "koruny", "korún", "koruny"),
    )
    private val SYMBOL_TO_CODE = mapOf("€" to "EUR", "$" to "USD", "£" to "GBP", "Kč" to "CZK")
    private val CURRENCY_GENDER = mapOf("EUR" to 'n', "USD" to 'm', "GBP" to 'f', "CZK" to 'f')
    private val SK_PERCENT = arrayOf("percento", "percentá", "percent", "percenta")
    private val SK_MAGNITUDE = mapOf(
        "mil" to arrayOf("milión", "milióny", "miliónov", "milióna"),
        "mld" to arrayOf("miliarda", "miliardy", "miliárd", "miliardy"),
    )
    private val MAGNITUDE_GENDER = mapOf("mil" to 'm', "mld" to 'f')

    /** Invariable abbreviations (lowercase key -> expansion). */
    private val SK_ABBREV = mapOf(
        "atď." to "a tak ďalej",
        "atd." to "a tak ďalej",
        "apod." to "a podobne",
        "resp." to "respektíve",
        "t.j." to "to jest",
        "t. j." to "to jest",
        "tj." to "to jest",
        "tzn." to "to znamená",
        "napr." to "napríklad",
    )

    /** Tokens that end in a dot but do not end a sentence (same list as Python). */
    val NON_TERMINAL_ABBREV: Set<String> = setOf(
        // Slovak
        "napr.", "atď.", "atd.", "apod.", "tzn.", "tzv.", "resp.", "t.j.", "tj.",
        "str.", "č.", "mil.", "mld.", "tis.", "hod.", "min.", "sek.", "cca.",
        "roč.", "obr.", "tab.", "odst.", "písm.", "zb.", "s.r.o.", "a.s.",
        "prof.", "doc.", "ing.", "mgr.", "bc.", "phdr.", "mudr.", "judr.", "rndr.",
        // English
        "e.g.", "i.e.", "etc.", "vs.", "approx.", "cf.", "al.", "fig.", "no.",
        "inc.", "ltd.", "co.", "corp.", "dept.", "est.", "dr.", "mr.", "mrs.",
        "ms.", "st.", "jr.", "sr.", "sen.", "gen.", "gov.", "rev.", "ave.",
        "vol.", "pp.", "ed.", "eds.", "trans.", "a.m.", "p.m.",
    )

    private val DAY_UNITS = arrayOf(
        "prvého", "druhého", "tretieho", "štvrtého", "piateho", "šiesteho",
        "siedmeho", "ôsmeho", "deviateho", "desiateho", "jedenásteho",
        "dvanásteho", "trinásteho", "štrnásteho", "pätnásteho", "šestnásteho",
        "sedemnásteho", "osemnásteho", "devätnásteho",
    )
    private val DAY_TENS = mapOf(20 to "dvadsiateho", 30 to "tridsiateho")
    private val MONTHS_GEN = arrayOf(
        "januára", "februára", "marca", "apríla", "mája", "júna",
        "júla", "augusta", "septembra", "októbra", "novembra", "decembra",
    )

    /** nominative ordinals (masculine, feminine, neuter) */
    private val ORD_NOM = mapOf(
        1 to arrayOf("prvý", "prvá", "prvé"),
        2 to arrayOf("druhý", "druhá", "druhé"),
        3 to arrayOf("tretí", "tretia", "tretie"),
        4 to arrayOf("štvrtý", "štvrtá", "štvrté"),
        5 to arrayOf("piaty", "piata", "piate"),
        6 to arrayOf("šiesty", "šiesta", "šieste"),
        7 to arrayOf("siedmy", "siedma", "siedme"),
        8 to arrayOf("ôsmy", "ôsma", "ôsme"),
        9 to arrayOf("deviaty", "deviata", "deviate"),
        10 to arrayOf("desiaty", "desiata", "desiate"),
        11 to arrayOf("jedenásty", "jedenásta", "jedenáste"),
        12 to arrayOf("dvanásty", "dvanásta", "dvanáste"),
        13 to arrayOf("trinásty", "trinásta", "trináste"),
        14 to arrayOf("štrnásty", "štrnásta", "štrnáste"),
        15 to arrayOf("pätnásty", "pätnásta", "pätnáste"),
        16 to arrayOf("šestnásty", "šestnásta", "šestnáste"),
        17 to arrayOf("sedemnásty", "sedemnásta", "sedemnáste"),
        18 to arrayOf("osemnásty", "osemnásta", "osemnáste"),
        19 to arrayOf("devätnásty", "devätnásta", "devätnáste"),
        20 to arrayOf("dvadsiaty", "dvadsiata", "dvadsiate"),
        30 to arrayOf("tridsiaty", "tridsiata", "tridsiate"),
    )

    private val VOWELS = "aáäeéiíoóôuúyý".toSet()

    private val PREPOSITIONS: Set<String> = """
        v vo na o po pri za do od z zo k ku s so u bez pre cez nad pod pred
        medzi okolo podľa počas oproti voči vďaka kvôli popri mimo okrem
        namiesto pomocou prostredníctvom ponad popod spod spoza spomedzi dňa
    """.trim().split(Regex("\\s+")).toSet()

    // ------------------------------------------------------------------
    // patterns (all Unicode-aware; \d \w \b \s must not be ASCII-only)
    // ------------------------------------------------------------------
    private const val SPACES = "    " // normal, no-break, narrow no-break, thin
    private const val SYMBOLS = "€\$£"
    private const val AMOUNT = "\\d+(?:[.,]\\d+)?"
    private val U = com.brahmadeo.supertonic.tts.utils.UnicodeRegex.FLAG

    private fun re(p: String, ignoreCase: Boolean = false): Pattern =
        Pattern.compile(p, if (ignoreCase) U or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else U)

    private val ISO_DATE_RE = re("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)")
    private val DOT_ISO_DATE_RE = re("(?<!\\w)(\\d{4})\\.(\\d{1,2})\\.(\\d{1,2})(?!\\d)")
    private val COMPACT_DATE_RE = re("(?<!\\d)(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})(?!\\d)")
    private val SPOKEN_DATE_RE =
        re("(?<!\\d)(\\d{1,2})\\.[$SPACES]+(\\d{1,2})\\.(?:[$SPACES]+(\\d{4})(?!\\d))?")
    private val TIME_RE = re("(?<!\\d)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?!\\d)")
    private val THOUSANDS_SPACE_RE = re("(?<!\\d)(?<!\\d[$SPACES])([1-9]\\d{0,2})((?:[$SPACES]\\d{3})+)(?!\\d)")
    private val THOUSANDS_DOT_RE = re("(?<!\\d)(?<!\\d\\.)(\\d{1,3})((?:\\.\\d{3})+)(?!\\d)(?!\\.\\d)")
    private val SYMBOL_BEFORE_RE = re("([$SYMBOLS])\\s?($AMOUNT)")
    private val SYMBOL_AFTER_RE = re("($AMOUNT)[$SPACES]?([$SYMBOLS])")
    private val KC_AFTER_RE = re("($AMOUNT)[$SPACES]?Kč")
    private val CODE_AFTER_RE = re("($AMOUNT)[$SPACES]?(EUR|USD|GBP|CZK)\\b")
    private val CODE_BEFORE_RE = re("\\b(EUR|USD|GBP|CZK)[$SPACES]?($AMOUNT)")
    private val PERCENT_RE = re("($AMOUNT)[$SPACES]?%")
    private val MAGNITUDE_RE = re("($AMOUNT)[$SPACES]?(mil|mld)\\.", ignoreCase = true)
    // Uppercase M only (lowercase m = meters); glued or one space, not followed by a word char.
    private val MAGNITUDE_M_RE = re("(?<!\\w)($AMOUNT)[$SPACES]?M(?!\\w)(?!\\.[$SPACES]+\\p{Lu})")
    private val SK_DECIMAL_RE = re("(?<!\\d)(\\d+),(\\d+)(?!\\d)")
    private val SPACE_RUN_RE = re("[$SPACES\\t]{2,}")
    private val CENTS_RE = re("(\\d+)[.,](\\d{2})")
    private val SK_ORDINAL_RE = re("(?<!\\d)(\\d{1,2})\\.[$SPACES]+([^\\W\\d_]+)")
    private val WORD_BEFORE_RE = re("([^\\W\\d_]+)[$SPACES]*$")
    private val DIGITS_RE = re("\\d+")
    private const val JOINERS = ".,:/-"

    private val SK_ABBREV_RE: Pattern = run {
        val body = SK_ABBREV.keys.sortedByDescending { it.length }.joinToString("|") { Pattern.quote(it) }
        re("(?<!\\w)($body)(?!\\w)", ignoreCase = true)
    }

    private val MONTHS_BY_PLAIN: Map<String, String> = MONTHS_GEN.associateBy { stripAccents(it) }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private fun Pattern.sub(text: String, f: (Matcher) -> String): String {
        val m = matcher(text)
        var last = 0
        var sb: StringBuilder? = null
        while (m.find()) {
            if (sb == null) sb = StringBuilder(text.length + 16)
            sb.append(text, last, m.start())
            sb.append(f(m))
            last = m.end()
        }
        if (sb == null) return text
        sb.append(text, last, text.length)
        return sb.toString()
    }

    private fun stripAccents(word: String): String {
        val d = Normalizer.normalize(word.lowercase(), Normalizer.Form.NFD)
        val sb = StringBuilder(d.length)
        for (c in d) if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) sb.append(c)
        return sb.toString()
    }

    private fun skForm(amount: String, forms: Array<String>): String {
        if (',' in amount || '.' in amount) return forms[DEC]
        val t = amount.trimStart('0')
        return when (t) {
            "1" -> forms[ONE]
            "2", "3", "4" -> forms[FEW]
            else -> forms[MANY]
        }
    }

    private fun spellInt(digits: String, gender: Char = 'm'): String = SlovakNumberSpeller.spell(digits, gender)

    private fun spellAmount(amount: String, gender: Char): String =
        if (',' in amount || '.' in amount) amount else spellInt(amount, gender)

    private fun spellFraction(digits: String): String =
        if (digits.length <= 2) spellInt(digits, 'f')
        else digits.map { spellInt(it.toString(), 'f') }.joinToString(" ")

    private fun stripGroups(m: Matcher): String =
        m.group(1) + m.group(2).filter { it.isDigit() }

    private fun validDM(day: Int, month: Int) = month in 1..12 && day in 1..31

    // ------------------------------------------------------------------
    // rules
    // ------------------------------------------------------------------
    private fun dayOrdinal(day: Int): String {
        if (day <= 19) return DAY_UNITS[day - 1]
        val tens = day / 10
        val unit = day % 10
        val head = DAY_TENS.getValue(tens * 10)
        return if (unit == 0) head else "$head ${DAY_UNITS[unit - 1]}"
    }

    private fun dates(text0: String): String {
        var text = text0
        text = ISO_DATE_RE.sub(text) { m ->
            val month = m.group(2).toInt()
            val day = m.group(3).toInt()
            if (!validDM(day, month)) m.group() else "$day. $month. ${m.group(1)}"
        }
        text = DOT_ISO_DATE_RE.sub(text) { m ->
            val month = m.group(2).toInt()
            val day = m.group(3).toInt()
            if (!validDM(day, month)) m.group() else "$day. $month. ${m.group(1)}"
        }
        text = COMPACT_DATE_RE.sub(text) { m ->
            val day = m.group(1).toInt()
            val month = m.group(2).toInt()
            if (!validDM(day, month)) m.group() else "$day. $month. ${m.group(3)}"
        }
        return SPOKEN_DATE_RE.sub(text) { m ->
            val day = m.group(1).toInt()
            val month = m.group(2).toInt()
            val year: String? = m.group(3)
            if (!validDM(day, month)) {
                m.group()
            } else {
                val said = "${dayOrdinal(day)} ${MONTHS_GEN[month - 1]}"
                if (year != null) "$said ${spellInt(year)}" else said
            }
        }
    }

    private fun ordinalNom(value: Int, gender: Int): String? {
        ORD_NOM[value]?.let { return it[gender] }
        val tens = value / 10
        val unit = value % 10
        if (tens !in 2..3 || unit == 0) return null
        return "${ORD_NOM.getValue(tens * 10)[gender]} ${ORD_NOM.getValue(unit)[gender]}"
    }

    private fun ordinals(text: String): String = SK_ORDINAL_RE.sub(text) { m ->
        val value = m.group(1).toInt()
        val word = m.group(2)
        if (value !in 1..31 || !word[0].isLowerCase()) return@sub m.group()

        // 1. month name: always genitive; matched without diacritics
        val month = MONTHS_BY_PLAIN[stripAccents(word)]
        if (month != null) return@sub "${dayOrdinal(value)} $month"

        // 2. nominative noun with no governing preposition
        val bm = WORD_BEFORE_RE.matcher(text)
        bm.region(0, m.start())
        if (bm.find() && bm.group(1).lowercase() in PREPOSITIONS) return@sub m.group()
        val last = word[word.length - 1].lowercaseChar()
        val gender: Int? = when {
            last == 'a' -> nounAGender(word)
            last == 'o' || last == 'e' -> 2
            last in VOWELS -> null
            else -> 0
        }
        if (gender == null) return@sub m.group()
        val said = ordinalNom(value, gender)
        if (said != null) "$said $word" else m.group()
    }

    private fun times(text: String): String = TIME_RE.sub(text) { m ->
        val hour = m.group(1)
        val minute = m.group(2)
        val second: String? = m.group(3)
        if (hour.toInt() > 23 || minute.toInt() > 59) return@sub m.group()
        var out = "$hour $minute"
        if (second != null) out += " $second"
        out
    }

    private fun thousands(text: String): String {
        val t = THOUSANDS_SPACE_RE.sub(text) { stripGroups(it) }
        return THOUSANDS_DOT_RE.sub(t) { stripGroups(it) }
    }

    private fun money(amount: String, code: String): String {
        val cm = CENTS_RE.matcher(amount)
        val cents = cm.matches()
        val stem = if (cents) cm.group(1) else amount
        val word = skForm(stem, SK_CURRENCY.getValue(code))
        val gender = CURRENCY_GENDER.getValue(code)
        return if (cents) {
            "${spellInt(stem, gender)} $word ${spellInt(cm.group(2), 'm')}"
        } else {
            "${spellAmount(amount, gender)} $word"
        }
    }

    private fun currency(text0: String): String {
        var text = text0
        text = SYMBOL_BEFORE_RE.sub(text) { m -> money(m.group(2), SYMBOL_TO_CODE.getValue(m.group(1))) }
        text = SYMBOL_AFTER_RE.sub(text) { m -> money(m.group(1), SYMBOL_TO_CODE.getValue(m.group(2))) }
        text = KC_AFTER_RE.sub(text) { m -> money(m.group(1), "CZK") }
        text = CODE_AFTER_RE.sub(text) { m -> money(m.group(1), m.group(2)) }
        return CODE_BEFORE_RE.sub(text) { m -> money(m.group(2), m.group(1)) }
    }

    private fun percent(text: String): String = PERCENT_RE.sub(text) { m ->
        val amount = m.group(1)
        "${spellAmount(amount, 'n')} ${skForm(amount, SK_PERCENT)}"
    }

    private fun magnitude(text0: String): String {
        val text = MAGNITUDE_M_RE.sub(text0) { m ->
            val amount = m.group(1)
            "${spellAmount(amount, 'm')} ${skForm(amount, SK_MAGNITUDE.getValue("mil"))}"
        }
        return magnitudeDotted(text)
    }

    private fun magnitudeDotted(text: String): String = MAGNITUDE_RE.sub(text) { m ->
        val amount = m.group(1)
        val key = m.group(2).lowercase()
        val word = skForm(amount, SK_MAGNITUDE.getValue(key))
        "${spellAmount(amount, MAGNITUDE_GENDER.getValue(key))} $word"
    }

    private fun decimals(text: String): String = SK_DECIMAL_RE.sub(text) { m ->
        val whole = m.group(1)
        val frac = m.group(2)
        val joiner = skForm(whole, arrayOf("celá", "celé", "celých", "celej"))
        "${spellInt(whole, 'f')} $joiner ${spellFraction(frac)}"
    }

    private fun abbreviations(text: String): String = SK_ABBREV_RE.sub(text) { m ->
        val hit = m.group(1)
        var out = SK_ABBREV.getValue(hit.lowercase())
        if (hit[0].isUpperCase()) out = out[0].uppercaseChar() + out.substring(1)
        out
    }

    private fun isOrdinal(text: String, end: Int): Boolean {
        if (end >= text.length || text[end] != '.') return false
        var nxt = end + 1
        while (nxt < text.length && text[nxt].isWhitespace()) nxt++
        return nxt < text.length && (text[nxt].isDigit() || text[nxt].isLowerCase())
    }

    private fun bareNumbers(text: String): String {
        val m = DIGITS_RE.matcher(text)
        val out = StringBuilder(text.length + 16)
        var last = 0
        while (m.find()) {
            val i = m.start()
            val j = m.end()
            val before = if (i > 0) text[i - 1] else null
            val after = if (j < text.length) text[j] else null
            val glued =
                (before != null && (before.isLetterOrDigit() || before == '_')) ||
                    (before != null && before in JOINERS && i >= 2 && text[i - 2].isDigit()) ||
                    (after != null && (after.isLetterOrDigit() || after == '_')) ||
                    (after != null && after in JOINERS && j + 1 < text.length && text[j + 1].isDigit())
            if (glued || isOrdinal(text, j)) continue
            out.append(text, last, i)
            out.append(spellInt(m.group()))
            last = j
        }
        out.append(text, last, text.length)
        return out.toString()
    }

    // ------------------------------------------------------------------
    // public API
    // ------------------------------------------------------------------
    fun normalize(text: String): String {
        if (text.isEmpty()) return text
        var t = Normalizer.normalize(text, Normalizer.Form.NFC)
        t = dates(t)            // a
        t = ordinals(t)         // b2
        t = times(t)            // c
        t = thousands(t)        // d
        t = currency(t)         // e
        t = percent(t)          // f
        t = magnitude(t)        // g
        t = decimals(t)         // h
        t = abbreviations(t)    // i
        t = bareNumbers(t)      // j
        return SPACE_RUN_RE.sub(t) { " " } // k
    }
}
