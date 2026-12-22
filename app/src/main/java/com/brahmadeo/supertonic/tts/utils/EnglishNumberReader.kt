package com.brahmadeo.supertonic.tts.utils

import java.util.regex.Pattern

/**
 * Reads every digit-bearing token of English text as words. The WHOLE token is classified first
 * (date, time, version, IP, unit, magnitude, decade, ordinal, range, phone, hex, year, identifier ...)
 * so numbers inside larger tokens are read correctly. All matching is case-sensitive.
 * Pure Kotlin; no UNICODE_CHARACTER_CLASS (unsupported on Android).
 */
object EnglishNumberReader {

    fun normalize(text: String): String {
        return try {
            run(text)
        } catch (e: Exception) {
            text
        } catch (e: StackOverflowError) {
            text
        }
    }

    // ---------------------------------------------------------------- scanning

    private val CANDIDATE = Pattern.compile("(?<![A-Za-z0-9_])['’]?[A-Za-z_]*\\d[A-Za-z0-9_.,:/'’°µ%\\-–]*")
    private const val TRAIL = ".,:;'’/-–"
    // Not before ". Capital": "In 1985 M. Smith wrote" is an initial, not a magnitude or a unit.
    private val SPACED_UNIT = Pattern.compile(" ([A-Za-z]+(?:/[A-Za-z]+)?)(?![A-Za-z0-9_\\-&'’])(?!\\.[ \\u00A0]+[A-Z])")

    private fun run(text: String): String {
        if (text.none { it in '0'..'9' }) return text
        val m = CANDIDATE.matcher(text)
        val out = StringBuilder(text.length + 32)
        var copied = 0
        var pos = 0
        while (pos < text.length && m.find(pos)) {
            val s = m.start()
            val e = m.end()
            var tokEnd = e
            while (tokEnd > s && TRAIL.indexOf(text[tokEnd - 1]) >= 0) tokEnd--
            val tok = text.substring(s, tokEnd)
            if (tok.none { it in '0'..'9' }) { pos = e; continue }
            var consumedEnd = tokEnd
            var rep: String? = null
            if (tokEnd == e && e + 1 < text.length && text[e] == '&' && text[e + 1].isLetter() && tok[0] in '0'..'9') {
                // "2M&Ms": the digits belong to a brand-like identifier, not to a magnitude
                out.append(text, copied, s).append(ident(tok))
                copied = e
                pos = e
                continue
            }
            if (tokEnd == e) {
                val sp = spaced(tok, text, e)
                if (sp != null) { rep = sp.first; consumedEnd = sp.second }
            }
            if (rep == null) rep = classify(tok)
            out.append(text, copied, s).append(rep)
            copied = consumedEnd
            pos = maxOf(e, consumedEnd)
        }
        out.append(text, copied, text.length)
        return out.toString()
    }

    /** Number followed by ONE space and a unit/magnitude word. Returns (replacement, consumedEnd). */
    private fun spaced(tok: String, text: String, end: Int): Pair<String, Int>? {
        if (end >= text.length || text[end] != ' ') return null
        val sm = SPACED_UNIT.matcher(text)
        sm.region(end, text.length)
        if (!sm.lookingAt()) return null
        val u = sm.group(1) ?: return null
        val consumed = sm.end()
        if (TIME.matches(tok) && !tok.endsWith("m") && !tok.endsWith("M")) {
            if (u == "am" || u == "pm" || u == "AM" || u == "PM") {
                val base = classify(tok)
                return Pair(base + " " + ampm(u), consumed)
            }
            return null
        }
        if (!NUM.matches(tok)) return null
        // A lone spaced "B"/"T"/"k" is far more often a label ("Plan 5 B") than a magnitude.
        val mag = if (u in SPACED_MAGS) MAGS[u] else null
        if (mag != null) return Pair(amountWords(tok) + " " + mag, consumed)
        val unit = UNITS[u]
        if (unit != null && unit.spaced) {
            return Pair(amountWords(tok) + " " + (if (tok == "1") unit.one else unit.many), consumed)
        }
        return null
    }

    // ---------------------------------------------------------------- tables

    private class U(val one: String, val many: String, val spaced: Boolean)

    private fun u(one: String, many: String = one + "s", spaced: Boolean = true) = U(one, many, spaced)

    private val MAGS = mapOf(
        "M" to "million", "mn" to "million",
        "B" to "billion", "bn" to "billion",
        "T" to "trillion", "tn" to "trillion",
        "k" to "thousand", "K" to "thousand"
    )

    private val SPACED_MAGS = setOf("M", "mn", "bn", "tn")

    private val UNITS: Map<String, U> = mapOf(
        "m" to u("meter"), "km" to u("kilometer"), "cm" to u("centimeter"), "mm" to u("millimeter"),
        "mi" to u("mile"), "yd" to u("yard"), "ft" to u("foot", "feet"),
        "kg" to u("kilogram"), "g" to u("gram", spaced = false), "mg" to u("milligram"),
        "lb" to u("pound"), "lbs" to u("pound"), "oz" to u("ounce"),
        "L" to u("liter", spaced = false), "l" to u("liter", spaced = false),
        "ml" to u("milliliter"), "mL" to u("milliliter"),
        "KB" to u("kilobyte"), "kB" to u("kilobyte"), "MB" to u("megabyte"), "GB" to u("gigabyte"),
        "TB" to u("terabyte"), "PB" to u("petabyte"),
        "KiB" to u("kibibyte"), "MiB" to u("mebibyte"), "GiB" to u("gibibyte"),
        "Hz" to u("hertz", "hertz"), "kHz" to u("kilohertz", "kilohertz"),
        "MHz" to u("megahertz", "megahertz"), "GHz" to u("gigahertz", "gigahertz"),
        "ms" to u("millisecond"), "µs" to u("microsecond", spaced = false),
        "us" to u("microsecond", spaced = false), "ns" to u("nanosecond"),
        "h" to u("hour"), "hr" to u("hour"), "hrs" to u("hour"),
        "min" to u("minute"), "mins" to u("minute"), "sec" to u("second"), "secs" to u("second"),
        "W" to u("watt", spaced = false), "kW" to u("kilowatt"),
        "kWh" to u("kilowatt hour"), "V" to u("volt", spaced = false),
        "mAh" to u("milliamp hour"), "dB" to u("decibel", spaced = false),
        "fps" to u("frame per second", "frames per second"),
        "px" to u("pixel"), "dpi" to u("D P I", "D P I"),
        "kbps" to u("kilobit per second", "kilobits per second"),
        "Mbps" to u("megabit per second", "megabits per second"),
        "Gbps" to u("gigabit per second", "gigabits per second"),
        "°C" to u("degree Celsius", "degrees Celsius", false),
        "°F" to u("degree Fahrenheit", "degrees Fahrenheit", false),
        "°" to u("degree", spaced = false),
        "km/h" to u("kilometer per hour", "kilometers per hour"),
        "kph" to u("kilometer per hour", "kilometers per hour"),
        "mph" to u("mile per hour", "miles per hour"),
        "m/s" to u("meter per second", "meters per second"),
        "%" to u("percent", "percent", false),
        "x" to u("times", "times", false),
        "am" to u("A M", "A M"), "pm" to u("P M", "P M"),
        "AM" to u("A M", "A M"), "PM" to u("P M", "P M")
    )

    private fun ampm(s: String) = if (s.equals("am", ignoreCase = true)) "A M" else "P M"

    private val MONTHS = arrayOf(
        "January", "February", "March", "April", "May", "June", "July", "August",
        "September", "October", "November", "December"
    )
    private val TENS = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val ONES = arrayOf(
        "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
        "eighteen", "nineteen"
    )

    /** [n] >= 0 as words. */
    private fun cardinal(n: Long): String {
        fun split(unit: Long, name: String) =
            cardinal(n / unit) + " " + name + (if (n % unit != 0L) " " + cardinal(n % unit) else "")
        return when {
            n == 0L -> "zero"
            n < 20 -> ONES[n.toInt()]
            n < 100 -> TENS[n.toInt() / 10] + (if (n % 10 != 0L) " " + ONES[(n % 10).toInt()] else "")
            n < 1_000 -> split(100, "hundred")
            n < 1_000_000 -> split(1_000, "thousand")
            n < 1_000_000_000 -> split(1_000_000, "million")
            else -> split(1_000_000_000, "billion")
        }
    }

    // ---------------------------------------------------------------- patterns

    private val NUM = Regex("\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?")
    private val DECADE = Regex("^['’]?(\\d{2}|\\d{4})(?:s|['’]s)$")
    private val POSS = Regex("^(\\d.*\\d|\\d)['’]s$")
    private val SLASH2 = Regex("^(\\d+)/(\\d+)$")
    private val SLASH3 = Regex("^(\\d{1,2})/(\\d{1,2})/(\\d{4}|\\d{2})$")
    private val VERSION = Regex("^v(\\d+(?:\\.\\d+)*)$")
    private val HEX = Regex("^0[xX]([0-9A-Fa-f]+)$")
    private val ISO = Regex("^(\\d{4})([-.])(\\d{2})\\2(\\d{2})$")
    private val TIME = Regex("^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(am|pm|AM|PM)?$")
    private val COLONS = Regex("^\\d+(?::\\d+)+$")
    private val GROUPED = Regex("^(\\d{1,3}(?:,\\d{3})+)(\\.\\d+)?$")
    private val DOTTED = Regex("^\\d+(?:\\.\\d+){2,}$")
    private val DECIMAL = Regex("^(\\d+)\\.(\\d+)$")
    private val ORDINAL = Regex("^(\\d+)(?:st|nd|rd|th|ST|ND|RD|TH)$")
    private val BY = Regex("^(\\d+)x(\\d+)$")
    private val GLUED = Regex("^(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)([A-Za-z°µ%].*)$")
    private val HYPHENS = Regex("^(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:[-–](?:\\d{1,3}(?:,\\d{3})+|\\d+))+$")
    private val PLAIN = Regex("^\\d+$")
    private val PIECES = Regex("\\d+(?:\\.\\d+)*|[A-Za-z]+|.")
    private val SEPS = Regex("[^-–/:,]+|[-–/:,]")

    // ---------------------------------------------------------------- classification

    private fun classify(tok: String): String {
        if (tok.isEmpty()) return tok
        decade(tok)?.let { return it }
        POSS.matchEntire(tok)?.let { return classify(it.groupValues[1]) + "'s" }
        if (tok[0] == '\'' || tok[0] == '’') return "'" + classify(tok.substring(1))
        if (tok[0] !in '0'..'9') {
            VERSION.matchEntire(tok)?.let { return "version " + dotted(it.groupValues[1], false) }
            return fallback(tok)
        }
        HEX.matchEntire(tok)?.let { return "hex " + it.groupValues[1].map { c -> if (c in '0'..'9') word(c - '0') else c.toString() }.joinToString(" ") }
        ISO.matchEntire(tok)?.let {
            val y = it.groupValues[1].toInt()
            val mo = it.groupValues[3].toInt()
            val d = it.groupValues[4].toInt()
            if (mo in 1..12 && d in 1..31) return MONTHS[mo - 1] + " " + ordWords(d.toLong()) + ", " + yearWords(y)
        }
        TIME.matchEntire(tok)?.let { time(it)?.let { r -> return r } }
        COLONS.matchEntire(tok)?.let {
            val parts = tok.split(":")
            return if (parts.size == 2) partWords(parts[0]) + " to " + partWords(parts[1])
            else parts.joinToString(" ") { p -> partWords(p) }
        }
        GROUPED.matchEntire(tok)?.let {
            val ip = it.groupValues[1].replace(",", "")
            val frac = it.groupValues[2]
            return partWords(ip) + (if (frac.isNotEmpty()) " point " + digits(frac.substring(1)) else "")
        }
        DOTTED.matchEntire(tok)?.let { return dotted(tok, true) }
        DECIMAL.matchEntire(tok)?.let { return decimal(it.groupValues[1], it.groupValues[2]) }
        ORDINAL.matchEntire(tok)?.let {
            val d = it.groupValues[1]
            if (d.length <= 15) return ordWords(d.toLong())
        }
        BY.matchEntire(tok)?.let { return partWords(it.groupValues[1]) + " by " + partWords(it.groupValues[2]) }
        GLUED.matchEntire(tok)?.let {
            val num = it.groupValues[1]
            val suf = it.groupValues[2]
            if (suf == "K" && num in setOf("2", "4", "8")) return amountWords(num) + " K"
            MAGS[suf]?.let { w -> return amountWords(num) + " " + w }
            UNITS[suf]?.let { un -> return amountWords(num) + " " + (if (num == "1") un.one else un.many) }
        }
        SLASH3.matchEntire(tok)?.let {
            val y = it.groupValues[3]
            return slashNum(it.groupValues[1]) + " " + slashNum(it.groupValues[2]) + " " +
                (if (y.length == 4) plainRange(y) else slashNum(y))
        }
        SLASH2.matchEntire(tok)?.let { return slashPair(it.groupValues[1], it.groupValues[2]) }
        HYPHENS.matchEntire(tok)?.let { return hyphenated(tok) }
        PLAIN.matchEntire(tok)?.let { return plainInt(tok) }
        return fallback(tok)
    }

    private fun decade(tok: String): String? {
        val m = DECADE.matchEntire(tok) ?: return null
        val d = m.groupValues[1]
        if (d.length == 2) {
            val n = d.toInt()
            if (n == 0 || n % 10 != 0) return null
            return tensPlural(n)
        }
        val y = d.toInt()
        val lo = y % 100
        if (lo % 10 != 0) return null
        val hi = y / 100
        val hiW = cardinal(hi.toLong())
        return when {
            lo == 0 -> if (hi == 20) "two thousands" else "$hiW hundreds"
            else -> "$hiW " + tensPlural(lo)
        }
    }

    private fun tensPlural(n: Int): String {
        if (n == 10) return "tens"
        val w = TENS[n / 10]
        return w.dropLast(1) + "ies"
    }

    private fun time(m: MatchResult): String? {
        val h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].toInt()
        val sRaw = m.groupValues[3]
        val suffix = m.groupValues[4]
        val s = if (sRaw.isEmpty()) -1 else sRaw.toInt()
        if (h > 23 || mi > 59 || s > 59) return null
        val hw = cardinal(h.toLong())
        val sb = StringBuilder()
        if (mi == 0 && s < 0) {
            if (suffix.isNotEmpty()) sb.append(hw)
            else if (h == 0 || h > 12) sb.append(hw).append(" hundred")
            else sb.append(hw).append(" o'clock")
        } else {
            sb.append(hw).append(' ')
            if (mi < 10) sb.append("oh ")
            sb.append(cardinal(mi.toLong()))
            if (s >= 0) sb.append(" and ").append(cardinal(s.toLong())).append(if (s == 1) " second" else " seconds")
        }
        if (suffix.isNotEmpty()) sb.append(' ').append(ampm(suffix))
        return sb.toString()
    }

    /** Dotted chain of numbers. When [allowIp] and 4 parts in 0..255 (<=3 digits) -> " dot ". */
    private fun dotted(s: String, allowIp: Boolean): String {
        val parts = s.split(".")
        if (parts.size == 1) return partWords(parts[0])
        if (parts.size == 2) return decimal(parts[0], parts[1])
        val ip = allowIp && parts.size == 4 && parts.all { it.length <= 3 && it.toInt() <= 255 }
        return parts.joinToString(if (ip) " dot " else " point ") { partWords(it) }
    }

    private fun decimal(int: String, frac: String): String = partWords(int) + " point " + digits(frac)

    private fun amountWords(num: String): String {
        val n = num.replace(",", "")
        val dot = n.indexOf('.')
        return if (dot >= 0) decimal(n.substring(0, dot), n.substring(dot + 1)) else partWords(n)
    }

    /** Integer string -> cardinal (digit by digit if leading zero or absurdly long). */
    private fun partWords(s: String): String {
        if (s.length > 1 && s[0] == '0') return digits(s)
        if (s.length > 18) return digits(s)
        return cardinal(s.toLong())
    }

    private fun word(d: Int): String = cardinal(d.toLong())

    private fun digits(s: String): String = s.map { if (it in '0'..'9') word(it - '0') else it.toString() }.joinToString(" ")

    private fun plainInt(s: String): String {
        if (s == "911" || s == "112" || s == "999") return digits(s)
        if (s.length > 1 && s[0] == '0') return digits(s)
        if (s.length > 12) return digits(s)
        val n = s.toLong()
        if (s.length == 4 && isYear(n)) return yearWords(n.toInt())
        return cardinal(n)
    }

    private fun isYear(n: Long) = n in 1500..1999 || n in 2000..2099

    private fun yearWords(y: Int): String {
        if (y in 2000..2009) return if (y == 2000) "two thousand" else "two thousand " + cardinal((y - 2000).toLong())
        if (y in 1000..9999 && (y in 1500..1999 || y in 2010..2099)) {
            val hi = cardinal((y / 100).toLong())
            val lo = y % 100
            return when {
                lo == 0 -> "$hi hundred"
                lo < 10 -> "$hi oh " + cardinal(lo.toLong())
                else -> "$hi " + cardinal(lo.toLong())
            }
        }
        return cardinal(y.toLong())
    }

    private fun hyphenated(tok: String): String {
        val parts = tok.split('-', '–')
        if (parts.any { ',' in it }) {
            val clean = parts.map { it.replace(",", "") }
            return clean.joinToString(if (clean.size == 2) " to " else ", ") { partWords(it) }
        }
        if (parts.size == 2) {
            val a = parts[0]
            val b = parts[1]
            val noZero = a[0] != '0' && b[0] != '0'
            if (a.length == 3 && b.length == 4) return parts.joinToString(", ") { digits(it) }
            if (noZero && a.length <= 4 && b.length <= 4) {
                return plainRange(a) + " to " + plainRange(b)
            }
            // "5000-10000" (the currency step has already dropped the commas of 5,000-10,000):
            // an ascending pair of ordinary amounts is a range, not a code.
            if (noZero && a.length <= 9 && b.length <= 9 && b.toLong() > a.toLong()) {
                return cardinal(a.toLong()) + " to " + cardinal(b.toLong())
            }
            if (a.length == 4 && isYear(a.toLong()) && b.length == 2 && noZero && b.toInt() > a.toInt() % 100) {
                return yearWords(a.toInt()) + " to " + partWords(b)
            }
        }
        return parts.joinToString(", ") { digits(it) }
    }

    private fun slashNum(s: String): String =
        if (s.length == 2 && s[0] == '0') cardinal(s.toLong()) else partWords(s)

    private fun slashPair(a: String, b: String): String {
        if (a.length <= 2 && b.length == 1 && a[0] != '0') {
            val n = a.toInt()
            val d = b.toInt()
            if (d in 2..4 && n < d) {
                val num = cardinal(n.toLong())
                val den = when (d) { 2 -> "half"; 3 -> "third"; else -> "quarter" }
                return num + " " + (if (n == 1) den else if (d == 2) "halves" else den + "s")
            }
        }
        return slashNum(a) + " " + slashNum(b)
    }

    private fun plainRange(s: String): String =
        if (s.length == 4 && isYear(s.toLong())) yearWords(s.toInt()) else cardinal(s.toLong())

    private val ONES_ORD = mapOf(
        "one" to "first", "two" to "second", "three" to "third", "five" to "fifth",
        "eight" to "eighth", "nine" to "ninth", "twelve" to "twelfth"
    )

    private fun ordWords(n: Long): String {
        val w = cardinal(n)
        val i = w.lastIndexOf(' ')
        val head = if (i >= 0) w.substring(0, i + 1) else ""
        val last = w.substring(i + 1)
        val ord = ONES_ORD[last] ?: if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th"
        return head + ord
    }

    // ---------------------------------------------------------------- identifiers / leftovers

    private fun fallback(tok: String): String {
        if (tok.any { it == '-' || it == '–' || it == '/' || it == ':' || it == ',' }) {
            val sb = StringBuilder()
            for (m in SEPS.findAll(tok)) {
                val p = m.value
                if (p.length == 1 && "-–/:,".indexOf(p[0]) >= 0) {
                    sb.append(
                        when (p[0]) {
                            ',' -> ", "
                            '/' -> " "
                            else -> " "
                        }
                    )
                } else {
                    sb.append(if (p.any { it in '0'..'9' }) classify(p) else p)
                }
            }
            return sb.toString()
        }
        return ident(tok)
    }

    private fun ident(tok: String): String {
        val words = ArrayList<String>()
        var glue = false
        fun add(w: String) {
            if (glue && words.isNotEmpty()) words[words.size - 1] = words[words.size - 1] + w else words.add(w)
            glue = false
        }
        for (m in PIECES.findAll(tok)) {
            val p = m.value
            val c = p[0]
            when {
                c in '0'..'9' -> add(dotted(p, false))
                c in 'A'..'Z' || c in 'a'..'z' -> add(p)
                c == '_' -> glue = false
                c == '\'' -> {
                    if (words.isNotEmpty()) { words[words.size - 1] = words[words.size - 1] + "'"; glue = true }
                }
                c == '%' -> add("percent")
                c == '°' -> add("degrees")
                c == '.' -> add("dot")
                else -> add(p)
            }
        }
        return words.joinToString(" ")
    }
}
