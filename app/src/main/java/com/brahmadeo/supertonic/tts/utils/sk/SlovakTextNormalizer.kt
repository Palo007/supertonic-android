package com.brahmadeo.supertonic.tts.utils.sk

import com.brahmadeo.supertonic.tts.utils.LanguageDetector
import com.brahmadeo.supertonic.tts.utils.UnicodeRegex
import org.json.JSONObject
import java.text.Normalizer
import java.util.regex.Pattern

/**
 * Slovak TTS text normaliser: a port of the Slovak paths of `normalize.py`.
 *
 * Guiding rule: digits stay digits unless the spoken form is decidable from the
 * digits alone. Rule order (do not reorder): dates, ordinals, times, thousands,
 * currency, degrees, percent, magnitudes, decimals, titles, abbreviations, bare
 * numbers, space run collapse. Pure JVM, no android.* imports.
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
    private val SK_DEGREE = arrayOf("stupeň", "stupne", "stupňov", "stupňa")
    private val DEGREE_SCALE = mapOf("C" to " Celzia", "F" to " Fahrenheita")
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

    /** Titles before a name (masculine, feminine). */
    private val TITLES = mapOf(
        "Ing" to ("inžinier" to "inžinierka"),
        "Mgr" to ("magister" to "magisterka"),
        "MUDr" to ("doktor" to "doktorka"),
        "JUDr" to ("doktor" to "doktorka"),
        "PhDr" to ("doktor" to "doktorka"),
        "RNDr" to ("doktor" to "doktorka"),
        "Dr" to ("doktor" to "doktorka"),
        "prof" to ("profesor" to "profesorka"),
        "doc" to ("docent" to "docentka"),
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

    private val GENITIVE_PREPOSITIONS = setOf("z", "zo", "do", "od", "bez", "u", "podľa", "počas", "okolo", "okrem")
    private val LOCATIVE_PREPOSITIONS = setOf("v", "vo", "pri", "na", "po", "o")
    /** "v 2. nedeľu" is an accusative, unlike "v 2. polroku". */
    private val WEEKDAYS_ACC = setOf("stredu", "sobotu", "nedeľu")

    // ------------------------------------------------------------------
    // patterns (all Unicode-aware; \d \w \b \s must not be ASCII-only)
    // ------------------------------------------------------------------
    private const val SPACES = "    " // normal, no-break, narrow no-break, thin
    private const val SYMBOLS = "€\$£"
    private const val AMOUNT = "\\d+(?:[.,]\\d+)?"
    private fun re(p: String, ignoreCase: Boolean = false): Regex =
        UnicodeRegex.regex(p, if (ignoreCase) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0)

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
    // Optional start of a range, optional glued minus sign, amount, optional scale.
    private val DEGREE_RE =
        re("(?<![\\w.,])(?:($AMOUNT)[$SPACES]?[-–][$SPACES]?|([-−–]))?($AMOUNT)[$SPACES]?°(?:[$SPACES]?([CF])(?!\\w))?")
    private val TITLE_RE = run {
        val title = "(?:${TITLES.keys.joinToString("|")})\\."
        val name = "\\p{Lu}[\\p{L}-]*"
        re("(?<!\\w)(${TITLES.keys.joinToString("|")})\\.(?=[$SPACES]+(?:(?:$title|\\p{Lu}\\.|$name)[$SPACES]+)*($name))")
    }
    private val MAGNITUDE_RE = re("($AMOUNT)[$SPACES]?(mil|mld)\\.", ignoreCase = true)
    // Uppercase M only (lowercase m = meters); glued or one space, not followed by a word char.
    private val MAGNITUDE_M_RE = re("(?<!\\w)($AMOUNT)[$SPACES]?M(?!\\w)(?!\\.[$SPACES]+\\p{Lu})")
    private val SK_DECIMAL_RE = re("(?<!\\d)(\\d+),(\\d+)(?!\\d)")
    private val SPACE_RUN_RE = re("[$SPACES\\t]{2,}")
    private val CENTS_RE = re("(\\d+)[.,](\\d{2})")
    private val SK_ORDINAL_RE = re("(?<!\\d)(\\d{1,2})\\.[$SPACES]+([^\\W\\d_]+)")
    private val WORD_BEFORE_RE = re("([^\\W\\d_]+)[$SPACES]*$").toPattern() // needs region()
    private val GENITIVE_END_RE = re("[eé]ho(?!\\w)")
    private val FEMININE_END_RE = re("(?:ia|a|á)(?!\\w)")
    private val DIGITS_RE = re("\\d+")
    private const val JOINERS = ".,:/-"

    private val SK_ABBREV_RE: Regex = run {
        val body = SK_ABBREV.keys.sortedByDescending { it.length }.joinToString("|") { Pattern.quote(it) }
        re("(?<!\\w)($body)(?!\\w)", ignoreCase = true)
    }

    private val MONTHS_BY_PLAIN: Map<String, String> = MONTHS_GEN.associateBy { LanguageDetector.stripDiacritics(it) }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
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

    private fun stripGroups(m: MatchResult): String =
        m.groupValues[1] + m.groupValues[2].filter { it.isDigit() }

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
        for (yearFirst in listOf(ISO_DATE_RE, DOT_ISO_DATE_RE)) {
            text = yearFirst.replace(text) { m ->
                val month = m.groupValues[2].toInt()
                val day = m.groupValues[3].toInt()
                if (!validDM(day, month)) m.value else "$day. $month. ${m.groupValues[1]}"
            }
        }
        text = COMPACT_DATE_RE.replace(text) { m ->
            val day = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            if (!validDM(day, month)) m.value else "$day. $month. ${m.groupValues[3]}"
        }
        return SPOKEN_DATE_RE.replace(text) { m ->
            val day = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val year = m.groupValues[3]
            if (!validDM(day, month)) {
                m.value
            } else {
                val said = "${dayOrdinal(day)} ${MONTHS_GEN[month - 1]}"
                if (year.isNotEmpty()) "$said ${spellInt(year)}" else said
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

    /** Only where the preposition and the ending leave one form: "z 2. nástupišťa", "v 1. polroku", "do 3. triedy". */
    private fun ordinalAfter(preposition: String, value: Int, word: String): String? {
        val isAdjectiveF = word.endsWith("ej")
        val last = word.last()
        return when (preposition) {
            in GENITIVE_PREPOSITIONS -> when {
                isAdjectiveF || last in "yei" -> ordinalFeminineOblique(value)
                last in "au" || word.endsWith("ho") -> dayOrdinal(value)
                else -> null
            }
            in LOCATIVE_PREPOSITIONS -> when {
                isAdjectiveF -> ordinalFeminineOblique(value)
                last == 'í' || word.endsWith("om") ||
                    (last == 'u' && preposition in setOf("v", "vo", "pri") && word !in WEEKDAYS_ACC) ->
                    dayOrdinal(value).replace("tretieho", "treťom").replace(GENITIVE_END_RE, "om")
                else -> null
            }
            else -> null
        }
    }

    private fun ordinalFeminineOblique(value: Int): String? = ordinalNom(value, 1)?.replace(FEMININE_END_RE, "ej")

    private fun ordinals(text: String): String = SK_ORDINAL_RE.replace(text) { m ->
        val value = m.groupValues[1].toInt()
        val word = m.groupValues[2]
        if (value !in 1..31 || !word[0].isLowerCase()) return@replace m.value

        // 1. month name: always genitive; matched without diacritics
        val month = MONTHS_BY_PLAIN[LanguageDetector.stripDiacritics(word.lowercase())]
        if (month != null) return@replace "${dayOrdinal(value)} $month"

        // "2. a 3. miesto", "2. až 5. miesto": the noun comes later
        if (word.length < 3 || word == "alebo") return@replace m.value

        // 2. a noun after a preposition
        val bm = WORD_BEFORE_RE.matcher(text)
        bm.region(0, m.range.first)
        val preposition = if (bm.find()) bm.group(1)!!.lowercase() else ""
        if (preposition in PREPOSITIONS) {
            return@replace ordinalAfter(preposition, value, word)?.let { "$it $word" } ?: m.value
        }

        // 3. nominative noun
        val last = word[word.length - 1].lowercaseChar()
        val gender: Int? = when {
            last == 'a' -> nounAGender(word)
            last == 'o' || last == 'e' -> 2
            last in VOWELS -> null
            else -> 0
        }
        if (gender == null) return@replace m.value
        val said = ordinalNom(value, gender)
        if (said != null) "$said $word" else m.value
    }

    private fun times(text: String): String = TIME_RE.replace(text) { m ->
        val hour = m.groupValues[1]
        val minute = m.groupValues[2]
        val second = m.groupValues[3]
        if (hour.toInt() > 23 || minute.toInt() > 59) return@replace m.value
        var out = "$hour $minute"
        if (second.isNotEmpty()) out += " $second"
        out
    }

    private fun thousands(text: String): String {
        val t = THOUSANDS_SPACE_RE.replace(text) { stripGroups(it) }
        return THOUSANDS_DOT_RE.replace(t) { stripGroups(it) }
    }

    private fun money(amount: String, code: String): String {
        val cm = CENTS_RE.matchEntire(amount)
        val stem = cm?.groupValues?.get(1) ?: amount
        val word = skForm(stem, SK_CURRENCY.getValue(code))
        val gender = CURRENCY_GENDER.getValue(code)
        return if (cm != null) {
            "${spellInt(stem, gender)} $word ${spellInt(cm.groupValues[2], 'm')}"
        } else {
            "${spellAmount(amount, gender)} $word"
        }
    }

    private fun currency(text0: String): String {
        var text = text0
        text = SYMBOL_BEFORE_RE.replace(text) { m -> money(m.groupValues[2], SYMBOL_TO_CODE.getValue(m.groupValues[1])) }
        text = SYMBOL_AFTER_RE.replace(text) { m -> money(m.groupValues[1], SYMBOL_TO_CODE.getValue(m.groupValues[2])) }
        text = KC_AFTER_RE.replace(text) { m -> money(m.groupValues[1], "CZK") }
        text = CODE_AFTER_RE.replace(text) { m -> money(m.groupValues[1], m.groupValues[2]) }
        return CODE_BEFORE_RE.replace(text) { m -> money(m.groupValues[2], m.groupValues[1]) }
    }

    private fun degrees(text: String): String = DEGREE_RE.replace(text) { m ->
        val (from, minus, amount, scale) = m.destructured
        val start = if (from.isNotEmpty()) "${spellAmount(from, 'm')} až " else if (minus.isNotEmpty()) "mínus " else ""
        val gap = if (text.getOrNull(m.range.last + 1)?.isLetterOrDigit() == true) " " else "" // "5°Celzia", "48°12'"
        "$start${spellAmount(amount, 'm')} ${skForm(amount, SK_DEGREE)}${DEGREE_SCALE[scale].orEmpty()}$gap"
    }

    private fun percent(text: String): String = PERCENT_RE.replace(text) { m ->
        val amount = m.groupValues[1]
        "${spellAmount(amount, 'n')} ${skForm(amount, SK_PERCENT)}"
    }

    private fun magnitude(text0: String): String {
        val text = MAGNITUDE_M_RE.replace(text0) { m ->
            val amount = m.groupValues[1]
            "${spellAmount(amount, 'm')} ${skForm(amount, SK_MAGNITUDE.getValue("mil"))}"
        }
        return magnitudeDotted(text)
    }

    private fun magnitudeDotted(text: String): String = MAGNITUDE_RE.replace(text) { m ->
        val amount = m.groupValues[1]
        val key = m.groupValues[2].lowercase()
        val word = skForm(amount, SK_MAGNITUDE.getValue(key))
        "${spellAmount(amount, MAGNITUDE_GENDER.getValue(key))} $word"
    }

    private fun decimals(text: String): String = SK_DECIMAL_RE.replace(text) { m ->
        val whole = m.groupValues[1]
        val frac = m.groupValues[2]
        val joiner = skForm(whole, arrayOf("celá", "celé", "celých", "celej"))
        "${spellInt(whole, 'f')} $joiner ${spellFraction(frac)}"
    }

    /** "Ing. Kováčová" -> "Inžinierka Kováčová". Other cases than the nominative keep the abbreviation. */
    private fun titles(text: String): String = TITLE_RE.replace(text) { m ->
        val (title, name) = m.destructured
        val (masculine, feminine) = TITLES.getValue(title)
        val said = when {
            name.last() == 'á' -> feminine
            name.last() in "aeéiíuúm" || name.endsWith("ej") || name.endsWith("ho") -> return@replace m.value
            else -> masculine
        }
        if (title[0].isUpperCase()) said.replaceFirstChar { it.uppercaseChar() } else said
    }

    private fun abbreviations(text: String): String = SK_ABBREV_RE.replace(text) { m ->
        val hit = m.groupValues[1]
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

    private fun bareNumbers(text: String): String = DIGITS_RE.replace(text) { m ->
        val i = m.range.first
        val j = m.range.last + 1
        val before = if (i > 0) text[i - 1] else null
        val after = if (j < text.length) text[j] else null
        val glued =
            (before != null && (before.isLetterOrDigit() || before == '_')) ||
                (before != null && before in JOINERS && i >= 2 && text[i - 2].isDigit()) ||
                (after != null && (after.isLetterOrDigit() || after == '_')) ||
                (after != null && after in JOINERS && j + 1 < text.length && text[j + 1].isDigit())
        if (glued || isOrdinal(text, j)) m.value else spellInt(m.value)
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
        t = degrees(t)          // e2
        t = percent(t)          // f
        t = magnitude(t)        // g
        t = decimals(t)         // h
        t = titles(t)           // h2
        t = abbreviations(t)    // i
        t = bareNumbers(t)      // j
        return SPACE_RUN_RE.replace(t, " ") // k
    }
}
