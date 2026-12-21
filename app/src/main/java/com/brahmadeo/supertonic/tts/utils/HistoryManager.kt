package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import com.brahmadeo.supertonic.tts.R
import com.brahmadeo.supertonic.tts.viewmodel.MainViewModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryItem(
    val text: String,
    val timestamp: Long,
    val dateString: String,
    val voiceName: String,
    /** Where the reading came from (e.g. "Summary"); empty for the editor. */
    val source: String = ""
)

object HistoryManager {
    private const val FILE_NAME = "synthesis_history.json"
    private const val MAX_ITEMS = 100
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Saves off the main thread (for readings started outside the editor). */
    fun saveItemAsync(context: Context, text: String, voiceName: String, source: String) {
        val app = context.applicationContext
        io.execute { saveItem(app, text, voiceName, source) }
    }

    /** Display name of the voice currently selected in the app settings. */
    fun currentVoiceLabel(context: Context): String {
        val prefs = context.getSharedPreferences("SupertonicPrefs", Context.MODE_PRIVATE)
        fun label(file: String?): String {
            val name = (file ?: "").substringAfterLast('/').removeSuffix(".json")
            val res = when (name) {
                "M1" -> R.string.voice_m1; "M2" -> R.string.voice_m2; "M3" -> R.string.voice_m3
                "M4" -> R.string.voice_m4; "M5" -> R.string.voice_m5; "F1" -> R.string.voice_f1
                "F2" -> R.string.voice_f2; "F3" -> R.string.voice_f3; "F4" -> R.string.voice_f4
                "F5" -> R.string.voice_f5; else -> null
            }
            return res?.let { context.getString(it) } ?: name.ifEmpty { "Unknown" }
        }
        val v1 = label(prefs.getString("selected_voice", MainViewModel.DEFAULT_VOICE))
        return if (prefs.getBoolean("is_mixing_enabled", false)) {
            "Mixed: $v1 + ${label(prefs.getString("selected_voice_2", MainViewModel.DEFAULT_VOICE_2))}"
        } else v1
    }

    @Synchronized
    fun saveItem(context: Context, text: String, voiceName: String, source: String = "") {
        val list = loadHistory(context).toMutableList()
        
        // Remove duplicate text if exists to bump it to top
        list.removeAll { it.text == text }
        
        val timestamp = System.currentTimeMillis()
        val dateString = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()).format(Date(timestamp))
        
        list.add(0, HistoryItem(text, timestamp, dateString, voiceName, source))
        
        if (list.size > MAX_ITEMS) {
            list.removeAt(list.size - 1)
        }
        
        saveList(context, list)
    }

    @Synchronized
    fun loadHistory(context: Context): List<HistoryItem> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()

        val items = mutableListOf<HistoryItem>()
        try {
            val jsonString = file.readText()
            val jsonArray = JSONArray(jsonString)
            
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                items.add(HistoryItem(
                    text = obj.getString("text"),
                    timestamp = obj.getLong("timestamp"),
                    dateString = obj.optString("dateString", ""),
                    voiceName = obj.optString("voiceName", "Unknown"),
                    source = obj.optString("source", "")
                ))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return items
    }
    
    @Synchronized
    fun deleteItem(context: Context, item: HistoryItem) {
        val list = loadHistory(context).toMutableList()
        if (list.removeAll { it.timestamp == item.timestamp && it.text == item.text }) {
            saveList(context, list)
        }
    }

    @Synchronized
    fun clearHistory(context: Context) {
        val file = File(context.filesDir, FILE_NAME)
        if (file.exists()) file.delete()
    }

    private fun saveList(context: Context, list: List<HistoryItem>) {
        try {
            val jsonArray = JSONArray()
            for (item in list) {
                val obj = JSONObject()
                obj.put("text", item.text)
                obj.put("timestamp", item.timestamp)
                obj.put("dateString", item.dateString)
                obj.put("voiceName", item.voiceName)
                if (item.source.isNotEmpty()) obj.put("source", item.source)
                jsonArray.put(obj)
            }
            
            val file = File(context.filesDir, FILE_NAME)
            file.writeText(jsonArray.toString())
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
