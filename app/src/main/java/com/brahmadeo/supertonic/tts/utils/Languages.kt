package com.brahmadeo.supertonic.tts.utils

import androidx.annotation.StringRes
import com.brahmadeo.supertonic.tts.R

/** [ttsTag] is the three-letter language and country that Android's TTS data check expects. */
class Language(val code: String, @StringRes val nameRes: Int, val ttsTag: String)

/** The languages of model v3, in the order of the language menu. Model v1 speaks only English. */
val LANGUAGES = listOf(
    Language("en", R.string.lang_english, "eng-USA"),
    Language("fr", R.string.lang_french, "fra-FRA"),
    Language("pt", R.string.lang_portuguese, "por-PRT"),
    Language("es", R.string.lang_spanish, "spa-ESP"),
    Language("ko", R.string.lang_korean, "kor-KOR"),
    Language("ja", R.string.lang_japanese, "jpn-JPN"),
    Language("ar", R.string.lang_arabic, "ara-SAU"),
    Language("bg", R.string.lang_bulgarian, "bul-BGR"),
    Language("cs", R.string.lang_czech, "ces-CZE"),
    Language("da", R.string.lang_danish, "dan-DNK"),
    Language("de", R.string.lang_german, "deu-DEU"),
    Language("el", R.string.lang_greek, "ell-GRC"),
    Language("et", R.string.lang_estonian, "est-EST"),
    Language("fi", R.string.lang_finnish, "fin-FIN"),
    Language("hi", R.string.lang_hindi, "hin-IND"),
    Language("hr", R.string.lang_croatian, "hrv-HRV"),
    Language("hu", R.string.lang_hungarian, "hun-HUN"),
    Language("id", R.string.lang_indonesian, "ind-IDN"),
    Language("it", R.string.lang_italian, "ita-ITA"),
    Language("lt", R.string.lang_lithuanian, "lit-LTU"),
    Language("lv", R.string.lang_latvian, "lav-LVA"),
    Language("nl", R.string.lang_dutch, "nld-NLD"),
    Language("pl", R.string.lang_polish, "pol-POL"),
    Language("ro", R.string.lang_romanian, "ron-ROU"),
    Language("ru", R.string.lang_russian, "rus-RUS"),
    Language("sk", R.string.lang_slovak, "slk-SVK"),
    Language("sl", R.string.lang_slovenian, "slv-SVN"),
    Language("sv", R.string.lang_swedish, "swe-SWE"),
    Language("tr", R.string.lang_turkish, "tur-TUR"),
    Language("uk", R.string.lang_ukrainian, "ukr-UKR"),
    Language("vi", R.string.lang_vietnamese, "vie-VNM")
)

fun languageOf(code: String): Language = LANGUAGES.firstOrNull { it.code == code } ?: LANGUAGES.first()
