package com.brahmadeo.supertonic.tts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import com.brahmadeo.supertonic.tts.utils.AssetManager
import com.brahmadeo.supertonic.tts.utils.LANGUAGES

/**
 * Activity that handles the CHECK_TTS_DATA intent.
 * This is required by some apps (like Tasker) to verify that the TTS engine is functional
 * and to discover which languages are supported.
 */
class CheckDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("SupertonicPrefs", MODE_PRIVATE)
        val savedLang = prefs.getString("selected_lang", "en") ?: "en"
        val preferredEngine = prefs.getString("preferred_model_engine", "default") ?: "default"
        val modelVersion = AssetManager.resolveModelVersion(preferredEngine, savedLang)

        val voices = ArrayList(LANGUAGES.filter { AssetManager.isLanguageSupported(modelVersion, it.code) }.map { it.ttsTag })
        val isReady = AssetManager.isVersionReady(this, modelVersion)

        val returnIntent = Intent()
            .putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, if (isReady) voices else ArrayList())
            .putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, if (isReady) ArrayList() else voices)
        val result = if (isReady) TextToSpeech.Engine.CHECK_VOICE_DATA_PASS else TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL
        setResult(result, returnIntent)
        finish()
    }
}
