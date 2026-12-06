package com.brahmadeo.supertonic.tts.utils.sk

/**
 * Slovak cardinal speller reproducing `num2words(n, lang="sk")` (including its
 * quirks: compound words are written solid, and a milliard/million chunk
 * followed by only one more chunk is concatenated without a space).
 *
 * Gender forms for exactly 1 and 2 follow the Python `_spell_int`:
 * m: jeden/dva, f: jedna/dve, n: jedno/dve.
 */
object SlovakNumberSpeller {
    private const val MAX_DIGITS = 9

    private val ONES = arrayOf("", "jeden", "dva", "tri", "štyri", "päť", "šesť", "sedem", "osem", "deväť")
    private val TENS = arrayOf(
        "desať", "jedenásť", "dvanásť", "trinásť", "štrnásť",
        "pätnásť", "šestnásť", "sedemnásť", "osemnásť", "devätnásť",
    )
    private val TWENTIES = arrayOf(
        "", "", "dvadsať", "tridsať", "štyridsať", "päťdesiat",
        "šesťdesiat", "sedemdesiat", "osemdesiat", "deväťdesiat",
    )
    private val HUNDREDS = arrayOf(
        "", "sto", "dvesto", "tristo", "štyristo", "päťsto",
        "šesťsto", "sedemsto", "osemsto", "deväťsto",
    )

    // index = chunk position (10^3 per step); only up to 10^9 reachable (<= 9 digits)
    private val THOUSANDS = arrayOf(
        arrayOf("", "", ""),
        arrayOf("tisíc", "tisíc", "tisíc"),
        arrayOf("milión", "milióny", "miliónov"),
        arrayOf("miliarda", "miliardy", "miliárd"),
    )

    private val GENDERED = mapOf(
        'm' to arrayOf("jeden", "dva"),
        'f' to arrayOf("jedna", "dve"),
        'n' to arrayOf("jedno", "dve"),
    )

    fun spell(digits: String, gender: Char = 'm'): String {
        if (digits.isEmpty() || !digits.all { it.isDigit() } || digits.length > MAX_DIGITS) return digits
        if (digits.length > 1 && digits[0] == '0') {
            return digits.map { spell(it.toString(), gender) }.joinToString(" ")
        }
        val value = digits.toInt()
        if (value == 1 || value == 2) {
            val forms = GENDERED[gender] ?: GENDERED.getValue('m')
            return forms[value - 1]
        }
        return cardinal(value)
    }

    private fun cardinal(n: Int): String {
        if (n == 0) return "nula"
        val chunks = ArrayList<Int>()
        var r = n
        while (r > 0) {
            chunks.add(r % 1000)
            r /= 1000
        }
        chunks.reverse() // most significant first
        val words = ArrayList<String>()
        val levels = ArrayList<Int>()
        var i = chunks.size
        for (x in chunks) {
            i--
            if (x == 0) continue
            val n3 = x / 100
            val n2 = (x / 10) % 10
            val n1 = x % 10
            val sb = StringBuilder()
            if (n3 > 0) sb.append(HUNDREDS[n3])
            if (n2 > 1) sb.append(TWENTIES[n2])
            if (n2 == 1) {
                sb.append(TENS[n1])
            } else if (n1 > 0 && !(i > 0 && x == 1)) {
                // 2 takes the feminine "dve" directly before tisíc (i == 1)
                if (n2 == 0 && n3 == 0 && n1 == 2 && i == 1) sb.append("dve") else sb.append(ONES[n1])
            }
            if (i > 1 && sb.isNotEmpty()) sb.append(' ')
            if (i > 0) {
                val form = when {
                    x == 1 -> 0
                    x in 2..4 -> 1
                    else -> 2
                }
                sb.append(THOUSANDS[i][form])
            }
            words.add(sb.toString())
            levels.add(i)
        }
        // Slovak writes everything below a million as one word ("dvestotridsaťštyritisícpäťsto"),
        // but a million/billion group stands apart. num2words glued the last group to a million
        // ("miliónjeden"); here a space follows every million-or-higher group instead.
        val out = StringBuilder()
        for ((k, w) in words.withIndex()) {
            if (k > 0 && levels[k - 1] >= 2) out.append(' ')
            out.append(w)
        }
        return out.toString()
    }
}
