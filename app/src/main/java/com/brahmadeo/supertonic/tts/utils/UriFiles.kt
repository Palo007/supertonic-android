package com.brahmadeo.supertonic.tts.utils

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns

/** The file name the other app gives for this file, or null. Asks that app: not for the main thread. */
fun Uri.displayName(resolver: ContentResolver): String? = try {
    resolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?.takeIf { it.isNotBlank() }
} catch (_: Exception) { // any app can be behind this
    null
}

/** "pdf" or "epub" by type, file name or address; null for other files. Not for the main thread. */
fun Uri.ebookType(resolver: ContentResolver): String? {
    when (resolver.getType(this)) {
        "application/pdf" -> return "pdf"
        "application/epub+zip" -> return "epub"
    }
    val names = listOfNotNull(displayName(resolver), toString().substringBefore('?')).map { it.lowercase() }
    return listOf("pdf", "epub").firstOrNull { type -> names.any { it.endsWith(".$type") } }
}
