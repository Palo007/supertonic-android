package com.brahmadeo.supertonic.tts.summary

import androidx.annotation.StringRes
import com.brahmadeo.supertonic.tts.R

data class SummaryLanguage(val code: String, @StringRes val nameRes: Int, val englishName: String)

object SummaryLanguages {
    const val ENGLISH = "en"

    val all: List<SummaryLanguage> = listOf(
        SummaryLanguage("en", R.string.lang_english, "English"),
        SummaryLanguage("sk", R.string.lang_slovak, "Slovak")
    ) + listOf(
        SummaryLanguage("ar", R.string.lang_arabic, "Arabic"),
        SummaryLanguage("bg", R.string.lang_bulgarian, "Bulgarian"),
        SummaryLanguage("hr", R.string.lang_croatian, "Croatian"),
        SummaryLanguage("cs", R.string.lang_czech, "Czech"),
        SummaryLanguage("da", R.string.lang_danish, "Danish"),
        SummaryLanguage("nl", R.string.lang_dutch, "Dutch"),
        SummaryLanguage("et", R.string.lang_estonian, "Estonian"),
        SummaryLanguage("fi", R.string.lang_finnish, "Finnish"),
        SummaryLanguage("fr", R.string.lang_french, "French"),
        SummaryLanguage("de", R.string.lang_german, "German"),
        SummaryLanguage("el", R.string.lang_greek, "Greek"),
        SummaryLanguage("hi", R.string.lang_hindi, "Hindi"),
        SummaryLanguage("hu", R.string.lang_hungarian, "Hungarian"),
        SummaryLanguage("id", R.string.lang_indonesian, "Indonesian"),
        SummaryLanguage("it", R.string.lang_italian, "Italian"),
        SummaryLanguage("ja", R.string.lang_japanese, "Japanese"),
        SummaryLanguage("ko", R.string.lang_korean, "Korean"),
        SummaryLanguage("lv", R.string.lang_latvian, "Latvian"),
        SummaryLanguage("lt", R.string.lang_lithuanian, "Lithuanian"),
        SummaryLanguage("pl", R.string.lang_polish, "Polish"),
        SummaryLanguage("pt", R.string.lang_portuguese, "Portuguese"),
        SummaryLanguage("ro", R.string.lang_romanian, "Romanian"),
        SummaryLanguage("ru", R.string.lang_russian, "Russian"),
        SummaryLanguage("sl", R.string.lang_slovenian, "Slovenian"),
        SummaryLanguage("es", R.string.lang_spanish, "Spanish"),
        SummaryLanguage("sv", R.string.lang_swedish, "Swedish"),
        SummaryLanguage("tr", R.string.lang_turkish, "Turkish"),
        SummaryLanguage("uk", R.string.lang_ukrainian, "Ukrainian"),
        SummaryLanguage("vi", R.string.lang_vietnamese, "Vietnamese")
    )

    fun byCode(code: String): SummaryLanguage = all.firstOrNull { it.code == code } ?: all.first()

    /** English names (list order) for the given codes. */
    fun englishNames(codes: Set<String>): List<String> =
        all.filter { it.code in codes }.map { it.englishName }
}
