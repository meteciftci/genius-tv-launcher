package dev.evim.tv.data

import android.content.Context
import org.json.JSONArray
import java.io.File

/** Dosya değişirse eski konum kullanılmaz. Son açılan kayıtlar listenin sonunda tutulur. */
internal class PlaybackPositions(context: Context) {
    private val prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE)

    fun resumePosition(key: String): Long = synchronized(lock) {
        val entries = read()
        val position = entries.remove(key) ?: return@synchronized 0L
        entries[key] = position
        write(entries)
        position
    }

    fun save(key: String, positionMs: Long, durationMs: Long) = synchronized(lock) {
        // Süre henüz bilinmiyorsa önceki kaydı koru.
        if (durationMs <= 0L) return@synchronized
        val entries = read()
        val previous = entries.remove(key)
        if (positionMs > 30_000L && positionMs < durationMs * 0.95) {
            entries[key] = positionMs
        } else if (previous == null) {
            return@synchronized
        }
        write(entries)
    }

    private fun read(): LinkedHashMap<String, Long> {
        val array = runCatching { JSONArray(prefs.getString(ENTRIES, "[]") ?: "[]") }
            .getOrElse { JSONArray() }
        val entries = LinkedHashMap<String, Long>()
        for (i in 0 until array.length()) {
            val item = array.optJSONArray(i) ?: continue
            val key = item.optString(0)
            val position = item.optLong(1)
            if (key.isNotEmpty() && position > 30_000L) entries[key] = position
        }
        return entries
    }

    private fun write(entries: Map<String, Long>) {
        val array = JSONArray()
        for ((key, position) in entries.entries.toList().takeLast(MAX_ENTRIES)) {
            array.put(JSONArray().put(key).put(position))
        }
        prefs.edit().putString(ENTRIES, array.toString()).apply()
    }

    companion object {
        private const val ENTRIES = "positions"
        private const val MAX_ENTRIES = 200
        private val lock = Any()

        fun key(file: File): String = "${file.absolutePath}\n${file.length()}\n${file.lastModified()}"
    }
}
