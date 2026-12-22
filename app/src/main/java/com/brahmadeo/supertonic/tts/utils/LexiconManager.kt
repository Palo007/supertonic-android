package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.regex.Matcher
import java.util.regex.Pattern

data class LexiconItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    var term: String,
    var replacement: String,
    var ignoreCase: Boolean = true,
    var isRegex: Boolean = false,
    /** "" = all languages; otherwise a base language code such as "sk" or "en". */
    var lang: String = "",
    var enabled: Boolean = true
)

data class LexiconImportResult(
    val items: List<LexiconItem>,
    val skippedCount: Int
)

/** Compiled form of the rules for one language. */
internal class CompiledLexicon(
    val plainPattern: Pattern?,
    val csMap: Map<String, String>,
    val ciMap: Map<String, String>,
    val regexRules: List<Pair<Pattern, String>>
)

object LexiconManager {
    private const val TAG = "LexiconManager"
    private const val FILE_NAME = "user_lexicon.json"
    private const val WORD_CHARS = "[\\p{L}\\p{N}\\p{M}_]"

    private var cachedRules: List<LexiconItem> = emptyList()
    @Volatile private var isLoaded = false
    @Volatile private var loadFailed = false
    private val compiledCache = HashMap<String, CompiledLexicon>() // by base language

    internal fun baseLang(lang: String): String =
        lang.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')

    private fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

    internal fun itemFromJson(obj: JSONObject, term: String, replacement: String) = LexiconItem(
        id = obj.optString("id", java.util.UUID.randomUUID().toString()),
        term = term,
        replacement = replacement,
        ignoreCase = obj.optBoolean("ignoreCase", true),
        isRegex = obj.optBoolean("isRegex", false),
        lang = baseLang(obj.optString("lang", "")),
        enabled = obj.optBoolean("enabled", true)
    )

    /** Parses the stored lexicon file format. Throws on malformed JSON. */
    internal fun parseRulesJson(jsonString: String): List<LexiconItem> {
        val items = mutableListOf<LexiconItem>()
        val jsonArray = JSONArray(jsonString)
        val ids = HashSet<String>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.getJSONObject(i)
            val item = itemFromJson(obj, obj.getString("term"), obj.getString("replacement"))
            // The lexicon list is keyed by id, and earlier imports could store one id twice.
            items.add(if (ids.add(item.id)) item else item.copy(id = java.util.UUID.randomUUID().toString()))
        }
        return items
    }

    fun toJsonArray(items: List<LexiconItem>): JSONArray {
        val jsonArray = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("term", item.term)
            obj.put("replacement", item.replacement)
            obj.put("ignoreCase", item.ignoreCase)
            obj.put("isRegex", item.isRegex)
            obj.put("lang", item.lang)
            obj.put("enabled", item.enabled)
            jsonArray.put(obj)
        }
        return jsonArray
    }

    @Synchronized
    fun load(context: Context): List<LexiconItem> {
        if (isLoaded) return cachedRules

        val file = File(context.filesDir, FILE_NAME)
        var items: List<LexiconItem> = emptyList()
        loadFailed = false
        if (file.exists()) {
            try {
                items = parseRulesJson(file.readText())
            } catch (e: Exception) {
                Log.e(TAG, "Failed to parse $FILE_NAME; saving is disabled until it is fixed", e)
                loadFailed = true
            }
        }
        cachedRules = items
        compiledCache.clear()
        isLoaded = true
        return items
    }

    /**
     * Saves the rules. Returns false (and writes nothing) if the last load could not parse
     * an existing file, or if writing failed.
     */
    @Synchronized
    fun save(context: Context, items: List<LexiconItem>): Boolean {
        if (loadFailed) {
            Log.e(TAG, "Refusing to save: the existing $FILE_NAME could not be parsed")
            return false
        }
        try {
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists()) {
                file.copyTo(File(context.filesDir, "$FILE_NAME.bak"), overwrite = true)
            }
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(toJsonArray(items).toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) {
                    Log.e(TAG, "Could not move temp lexicon file into place")
                    return false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save lexicon", e)
            return false
        }
        cachedRules = items.toList()
        isLoaded = true
        compiledCache.clear()
        return true
    }

    fun apply(text: String, lang: String = ""): String {
        // Consumers must ensure load(context) is called at app start.
        val base = baseLang(lang)
        // Rules and cache are read under one lock, so a concurrent save() cannot cache stale rules.
        val compiled = synchronized(this) {
            if (cachedRules.isEmpty()) return text
            compiledCache.getOrPut(base) { compile(cachedRules, base) }
        }
        return applyCompiled(compiled, text)
    }

    /** Pure variant of [apply] used by tests and internally; no caching. */
    internal fun applyRules(rules: List<LexiconItem>, text: String, lang: String = ""): String {
        if (rules.isEmpty()) return text
        return applyCompiled(compile(rules, baseLang(lang)), text)
    }

    internal fun compile(rules: List<LexiconItem>, base: String): CompiledLexicon {
        val csMap = LinkedHashMap<String, String>()
        val ciMap = LinkedHashMap<String, String>()
        val regexRules = mutableListOf<Pair<Pattern, String>>()

        data class Plain(val term: String, val ci: Boolean)
        val plain = mutableListOf<Plain>()

        for (item in rules) {
            if (!item.enabled || item.term.isBlank()) continue
            if (item.lang.isNotEmpty() && baseLang(item.lang) != base) continue
            if (item.isRegex) {
                try {
                    val flags = if (item.ignoreCase) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0
                    regexRules.add(Pattern.compile(item.term, flags) to item.replacement)
                } catch (e: Exception) {
                    Log.w(TAG, "Invalid regex rule '${item.term}'", e)
                }
            } else {
                val term = nfc(item.term)
                val replacement = nfc(item.replacement)
                if (item.ignoreCase) {
                    val key = term.lowercase(Locale.ROOT)
                    if (ciMap.containsKey(key)) continue
                    ciMap[key] = replacement
                } else {
                    if (csMap.containsKey(term)) continue
                    csMap[term] = replacement
                }
                plain.add(Plain(term, item.ignoreCase))
            }
        }

        var pattern: Pattern? = null
        if (plain.isNotEmpty()) {
            val alternation = plain.sortedByDescending { it.term.length }.joinToString("|") { p ->
                val first = p.term.codePointAt(0)
                val last = p.term.codePointBefore(p.term.length)
                val lead = if (Character.isLetterOrDigit(first)) "(?<!$WORD_CHARS)" else ""
                val trail = if (Character.isLetterOrDigit(last)) "(?!$WORD_CHARS)" else ""
                val body = Pattern.quote(p.term)
                if (p.ci) "$lead(?iu:$body)$trail" else "$lead$body$trail"
            }
            pattern = try {
                Pattern.compile(alternation)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to compile plain lexicon pattern", e)
                null
            }
        }
        return CompiledLexicon(pattern, csMap, ciMap, regexRules)
    }

    private fun applyCompiled(c: CompiledLexicon, input: String): String {
        var text = nfc(input)
        val pattern = c.plainPattern
        if (pattern != null) {
            val m = pattern.matcher(text)
            val sb = StringBuffer()
            while (m.find()) {
                val found = m.group()
                val rep = c.csMap[found] ?: c.ciMap[found.lowercase(Locale.ROOT)] ?: found
                m.appendReplacement(sb, Matcher.quoteReplacement(rep))
            }
            m.appendTail(sb)
            text = sb.toString()
        }
        for ((p, rep) in c.regexRules) {
            try {
                text = p.matcher(text).replaceAll(rep)
            } catch (e: Exception) {
                Log.w(TAG, "Regex rule failed", e)
            }
        }
        return text
    }

    fun parseImportJson(jsonString: String): LexiconImportResult {
        val items = mutableListOf<LexiconItem>()
        var skippedCount = 0
        val jsonArray = JSONArray(jsonString)
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i)
            if (obj == null) {
                skippedCount++
                continue
            }

            val term = when {
                obj.has("term") -> obj.optString("term")
                obj.has("word") -> obj.optString("word")
                else -> null
            }

            val replacement = when {
                obj.has("replacement") -> obj.optString("replacement")
                obj.has("pronunciation") -> obj.optString("pronunciation")
                obj.has("ipa") -> obj.optString("ipa")
                else -> null
            }

            if (!term.isNullOrBlank() && !replacement.isNullOrBlank()) {
                // A fresh id: the file's id may belong to a rule that was renamed since the export.
                items.add(itemFromJson(obj, term.trim(), replacement.trim()).copy(id = java.util.UUID.randomUUID().toString()))
            } else {
                skippedCount++
            }
        }
        return LexiconImportResult(items, skippedCount)
    }

    /**
     * Adds [imported] rules to [current]; a rule with the same term and language is updated in place
     * and keeps its id. Returns the new list and the (added, updated) counts.
     */
    fun mergeImport(current: List<LexiconItem>, imported: List<LexiconItem>): Pair<List<LexiconItem>, Pair<Int, Int>> {
        val items = current.toMutableList()
        var added = 0
        var updated = 0
        for (rule in imported) {
            val i = items.indexOfFirst { it.term == rule.term && it.lang == rule.lang }
            if (i == -1) {
                items.add(rule)
                added++
                continue
            }
            val merged = items[i].copy(
                replacement = rule.replacement,
                ignoreCase = rule.ignoreCase,
                isRegex = rule.isRegex,
                enabled = rule.enabled
            )
            if (merged != items[i]) {
                items[i] = merged
                updated++
            }
        }
        return items to (added to updated)
    }
}
