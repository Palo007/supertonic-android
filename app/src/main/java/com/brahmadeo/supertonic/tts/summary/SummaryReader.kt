package com.brahmadeo.supertonic.tts.summary

import android.content.Context
import com.brahmadeo.supertonic.tts.a11y.ScreenSpeaker

/** One process-wide speaker, so reading keeps going after the share activity finishes. */
object SummaryReader {
    @Volatile private var instance: ScreenSpeaker? = null

    fun speaker(ctx: Context): ScreenSpeaker =
        instance ?: synchronized(this) {
            instance ?: ScreenSpeaker(ctx.applicationContext).also { instance = it }
        }
}
