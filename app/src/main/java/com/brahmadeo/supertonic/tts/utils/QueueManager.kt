package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.Executors

data class QueueItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val lang: String,
    val stylePath: String,
    val steps: Int = 5,
    val startIndex: Int = 0
)

/** What is read after the current text. Used on the main thread only; the file is written in the background. */
object QueueManager {
    private const val FILE_NAME = "playback_queue.json"
    private val queue = ArrayDeque<QueueItem>()
    private val listeners = mutableListOf<(List<QueueItem>) -> Unit>()
    private var file: AtomicFile? = null
    private val io = Executors.newSingleThreadExecutor() // one thread keeps the writes in order

    /** Loads the saved queue once per process: later the file can be older than the queue. */
    fun initialize(context: Context) {
        if (file != null) return
        file = AtomicFile(File(context.applicationContext.filesDir, FILE_NAME)).also { load(it) }
    }

    fun add(item: QueueItem) {
        queue.addLast(item)
        saveQueue()
        notifyListeners()
    }

    fun next(): QueueItem? {
        val item = queue.removeFirstOrNull()
        if (item != null) {
            saveQueue()
            notifyListeners()
        }
        return item
    }

    fun peek(): QueueItem? {
        return queue.firstOrNull()
    }

    fun clear() {
        queue.clear()
        saveQueue()
        notifyListeners()
    }

    fun getList(): List<QueueItem> = queue.toList()

    fun addListener(listener: (List<QueueItem>) -> Unit) {
        listeners.add(listener)
        listener(getList())
    }

    fun removeListener(listener: (List<QueueItem>) -> Unit) {
        listeners.remove(listener)
    }

    fun replaceAll(newItems: List<QueueItem>) {
        queue.clear()
        queue.addAll(newItems)
        saveQueue()
        notifyListeners()
    }

    private fun notifyListeners() {
        val list = getList()
        listeners.toList().forEach { it(list) }
    }

    private fun saveQueue() {
        val file = file ?: return
        val items = getList()
        io.execute {
            try {
                val array = JSONArray()
                for (item in items) {
                    array.put(
                        JSONObject()
                            .put("id", item.id)
                            .put("text", item.text)
                            .put("lang", item.lang)
                            .put("stylePath", item.stylePath)
                            .put("steps", item.steps)
                            .put("startIndex", item.startIndex)
                    )
                }
                file.writeText(array.toString())
            } catch (e: Exception) {
                Log.e("QueueManager", "Saving the queue failed", e)
            }
        }
    }

    private fun load(file: AtomicFile) {
        try {
            val array = JSONArray(String(file.readFully()))
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                queue.add(QueueItem(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    text = obj.getString("text"),
                    lang = obj.getString("lang"),
                    stylePath = obj.getString("stylePath"),
                    steps = obj.optInt("steps", 5),
                    startIndex = obj.optInt("startIndex", 0)
                ))
            }
        } catch (_: FileNotFoundException) {
            // nothing queued yet
        } catch (e: Exception) {
            Log.e("QueueManager", "Loading the queue failed", e)
        }
    }
}
