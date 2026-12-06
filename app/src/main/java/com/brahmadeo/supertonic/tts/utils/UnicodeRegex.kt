package com.brahmadeo.supertonic.tts.utils

import java.util.regex.Pattern

/**
 * Unicode-aware regex flags that work on both runtimes.
 *
 * Desktop Java needs [Pattern.UNICODE_CHARACTER_CLASS] for `\w`, `\b`, `\d`, `\s` to see Slovak
 * letters (č, š, ž, á…). Android's ICU-based regex is Unicode-aware by default and THROWS
 * `IllegalArgumentException("UNICODE_CHARACTER_CLASS flag not supported")` when the flag is passed.
 * So the flag is probed once and is 0 on Android, the real flag in JVM unit tests.
 */
object UnicodeRegex {
    @JvmField
    val FLAG: Int = try {
        Pattern.compile("\\w", Pattern.UNICODE_CHARACTER_CLASS)
        Pattern.UNICODE_CHARACTER_CLASS
    } catch (_: IllegalArgumentException) {
        0
    }

    fun compile(regex: String, flags: Int = 0): Pattern = Pattern.compile(regex, flags or FLAG)

    fun regex(regex: String, flags: Int = 0): Regex = compile(regex, flags).toRegex()
}
