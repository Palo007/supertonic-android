package com.brahmadeo.supertonic.tts.utils

import java.util.Locale
import java.util.regex.Pattern

class CurrencyNormalizer {

    private val currencySymbols = mapOf(
        "$" to "dollars",
        "£" to "pounds",
        "€" to "euros",
        "₹" to "rupees",
        "¥" to "yen",
        "₩" to "won"
    )

    private val currencyPrefixes = mapOf(
        "C$" to "Canadian dollars",
        "CA$" to "Canadian dollars",
        "CAD" to "Canadian dollars",
        "A$" to "Australian dollars",
        "AU$" to "Australian dollars",
        "AUD" to "Australian dollars",
        "US$" to "US dollars",
        "USD" to "US dollars",
        "NZ$" to "New Zealand dollars",
        "NZD" to "New Zealand dollars",
        "HK$" to "Hong Kong dollars",
        "HKD" to "Hong Kong dollars",
        "SGD" to "Singapore dollars",
        "S$" to "Singapore dollars",
        "GBP" to "British pounds",
        "EUR" to "euros",
        "INR" to "Indian rupees",
        "JPY" to "Japanese yen",
        "CNY" to "Chinese yuan",
        "KRW" to "South Korean won",
        "SR" to "Saudi Riyals",
        "RMB" to "Renminbi"
    )

    private class Rule(val regex: Regex, val replacement: (MatchResult) -> String)

    private val rules: List<Rule> = initializeCurrencyRules()

    private fun initializeCurrencyRules(): List<Rule> {
        val symPattern = "[£€₹¥₩$]"
        val rulesList = mutableListOf<Rule>()
        // ISO-style codes, and those plus the "C$"-style prefixes
        val codes = currencyPrefixes.keys.filter { '$' !in it }.joinToString("|")
        val prefixes = currencyPrefixes.keys.joinToString("|") { it.replace("$", "\\$") }

        // Pattern.toRegex(): Regex(p, IGNORE_CASE) would also turn on UNICODE_CASE.
        fun add(regex: String, replacement: (MatchResult) -> String) {
            rulesList.add(Rule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE).toRegex(), replacement))
        }

        // ----------------------------------------------------------------------
        // RULE 0: Global Comma Cleanup
        // ----------------------------------------------------------------------
        // Removes commas from numbers (e.g., "5,000" -> "5000") to make parsing easier.
        add("(\\d{1,3}(?:,\\d{3})+)") { m ->
            m.value.replace(",", "")
        }

        // ----------------------------------------------------------------------
        // RULE 1: Dual Magnitude (The "Lakh Crore" Fix) -> High Priority
        // ----------------------------------------------------------------------
        // Matches: INR 42.7 lakh crore, ₹ 15.7 thousand crore
        add("\\b(INR|₹)\\s*([\\d.]+(?:\\.\\d+)?)\\s*(lakh|thousand|k)\\s*(crore|cr)\\b") { m ->
            val symbol = m.groupValues[1].uppercase(Locale.ROOT)
            val amount = m.groupValues[2]
            val mag1 = expandMagnitude(m.groupValues[3])
            val mag2 = expandMagnitude(m.groupValues[4])

            val currencyName = if (symbol == "₹" || symbol == "INR") "Indian rupees" else "rupees"
            val formattedAmount = formatAmount(amount)
            
            "$formattedAmount $mag1 $mag2 $currencyName"
        }

        // ----------------------------------------------------------------------
        // RULE 2: Parenthetical Currency Ranges
        // ----------------------------------------------------------------------
        // Matches: (INR5,000-INR10,000), (INR50crore-INR100crore)
        add("\\(($codes)\\s*([\\d.]+(?:\\s*(?:crore|lakh|bn|mn|m|b|k))?)\\s*-\\s*\\1\\s*([\\d.]+(?:\\s*(?:crore|lakh|bn|mn|m|b|k))?)\\)") { m ->
            val code = m.groupValues[1].uppercase(Locale.ROOT)
            val val1 = m.groupValues[2].trim()
            val val2 = m.groupValues[3].trim()

            val currencyName = currencyPrefixes[code] ?: code
            "between $val1 and $val2 $currencyName"
        }

        // ----------------------------------------------------------------------
        // RULE 3: Prefixed currencies with magnitude
        // ----------------------------------------------------------------------
        // Matches: SR3mn, RMB2bn, USD 5 billion
        add("($prefixes)\\s*([\\d.]+(?:\\.\\d+)?)\\s*(trillion|billion|million|crore|lakh|bn|mn|tn|m|b|k)") { m ->
            val prefix = m.groupValues[1]
            val amount = m.groupValues[2]
            val suffix = m.groupValues[3]

            val key = prefix.uppercase(Locale.ROOT)
            val currencyName = currencyPrefixes[key] ?: key
            val magnitude = expandMagnitude(suffix)
            val formattedAmount = formatAmount(amount)
            "$formattedAmount $magnitude $currencyName"
        }

        // ----------------------------------------------------------------------
        // RULE 4: Standard ISO code without magnitude
        // ----------------------------------------------------------------------
        // Matches: CAD 500, INR 5000
        add("\\b($codes)\\s*([\\d.]+(?:\\.\\d+)?)\\b") { m ->
            val code = m.groupValues[1].uppercase(Locale.ROOT)
            val amount = m.groupValues[2]

            val currencyName = currencyPrefixes[code] ?: code
            val formattedAmount = formatAmount(amount)
            "$formattedAmount $currencyName"
        }

        // ----------------------------------------------------------------------
        // RULE 5: Symbol + amount + magnitude
        // ----------------------------------------------------------------------
        // Matches: £800m, €500bn
        add("($symPattern)([\\d.]+(?:\\.\\d+)?)\\s*(trillion|billion|million|crore|lakh|bn|mn|tn|m|b|k)\\b") { m ->
            val symbol = m.groupValues[1]
            val amount = m.groupValues[2]
            val suffix = m.groupValues[3]

            val currencyName = currencySymbols[symbol] ?: "dollars"
            val magnitude = expandMagnitude(suffix)
            val formattedAmount = formatAmount(amount)
            "$formattedAmount $magnitude $currencyName"
        }

        // ----------------------------------------------------------------------
        // RULE 6: Parenthetical Equivalents
        // ----------------------------------------------------------------------
        // Matches: ($1.08bn), (SR3mn)
        add("\\(($symPattern|C\\$|CA\\$|A\\$|AU\\$|US\\$|SR|RMB)\\s*([\\d.]+(?:\\.\\d+)?)(?:\\s*(trillion|billion|million|crore|lakh|bn|mn|tn|m|b|k))?\\)") { m ->
            val symbol = m.groupValues[1]
            val amount = m.groupValues[2]
            val suffix = m.groupValues[3]

            val currencyName = currencyPrefixes[symbol.uppercase(Locale.ROOT)] ?: currencySymbols[symbol] ?: "dollars"

            val magnitude = if (suffix.isNotEmpty()) expandMagnitude(suffix) else ""
            val formattedAmount = formatAmount(amount)
            
            val magString = if (magnitude.isNotEmpty()) " $magnitude" else ""
            "equivalent to $formattedAmount$magString $currencyName"
        }

        // ----------------------------------------------------------------------
        // RULE 7: Plain symbol + amount, with or without cents
        // ----------------------------------------------------------------------
        // Matches: £10.50, $5.99, $500, ₹100
        add("($symPattern)(\\d+)(?:\\.(\\d{2}))?\\b") { m ->
            val (symbol, whole, cents) = m.destructured
            val currencyName = currencySymbols[symbol] ?: "dollars"
            if (cents.isEmpty() || cents == "00") {
                "$whole $currencyName"
            } else {
                "$whole $currencyName and $cents ${if (symbol == "₹") "paise" else "cents"}"
            }
        }

        return rulesList
    }

    private fun expandMagnitude(suffix: String): String {
        return when (suffix.lowercase(Locale.ROOT)) {
            "tn" -> "trillion"
            "bn" -> "billion"
            "mn", "m" -> "million"
            "b" -> "billion"
            "k" -> "thousand"
            "cr", "crore" -> "crore"
            "lakh" -> "lakh"
            else -> suffix
        }
    }

    private fun formatAmount(amount: String): String {
        return if (amount.contains(".")) {
            val parts = amount.split(".")
            "${parts[0]} point ${parts[1]}"
        } else {
            amount
        }
    }

    fun normalize(text: String): String =
        rules.fold(text) { t, rule -> rule.regex.replace(t) { rule.replacement(it) } }
}
