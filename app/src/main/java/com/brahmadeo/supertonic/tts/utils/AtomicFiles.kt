package com.brahmadeo.supertonic.tts.utils

import android.util.AtomicFile

/** Replaces the whole content, or leaves the old one if anything goes wrong on the way. */
internal fun AtomicFile.writeText(text: String) {
    val out = startWrite()
    try {
        out.write(text.toByteArray())
        finishWrite(out)
    } catch (e: Exception) {
        failWrite(out)
        throw e
    }
}
