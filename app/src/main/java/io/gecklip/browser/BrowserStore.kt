package io.gecklip.browser

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal data class Bookmark(val title: String, val url: String)
internal data class HistoryItem(val title: String, val url: String, val time: Long)
internal data class DownloadRecord(val id: Long, val fileName: String)

// Keeps frequently accessed browser lists in memory and serializes encrypted writes off the UI thread.
internal class BrowserStore(private val prefs: SharedPreferences) {
    private val io = Executors.newSingleThreadExecutor()
    private val writeGen = AtomicLong(0L)
    private val bookmarks = mutableListOf<Bookmark>()
    private val bookmarkUrls = hashSetOf<String>()
    private val history = mutableListOf<HistoryItem>()
    private val downloads = mutableListOf<DownloadRecord>()
    private val popupRules = mutableMapOf<String, Int>()
    private val positions = LinkedHashMap<String, Long>()

    init {
        loadBookmarks()
        loadHistory()
        loadDownloads()
        loadPopupRules()
        loadPositions()
    }

    private fun loadBookmarks() {
        val raw = prefs.getString(KEY_BOOKMARKS, "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val title = obj.optString("title")
                val url = obj.optString("url")
                if (url.isNotBlank()) {
                    bookmarks.add(Bookmark(if (title.isBlank()) url else title, url))
                    bookmarkUrls.add(url)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun loadHistory() {
        val raw = prefs.getString(KEY_HISTORY, "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val url = obj.optString("url")
                if (url.isNotBlank()) {
                    history.add(
                        HistoryItem(
                            title = obj.optString("title").ifBlank { url },
                            url = url,
                            time = obj.optLong("time", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun loadDownloads() {
        val raw = prefs.getString(KEY_DOWNLOADS, "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optLong("id", -1L)
                val name = obj.optString("fileName")
                if (id >= 0 && name.isNotBlank()) {
                    downloads.add(DownloadRecord(id, name))
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun loadPopupRules() {
        val raw = prefs.getString(KEY_POPUP_RULES, "{}") ?: "{}"
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val mode = obj.optInt(k, 0).coerceIn(0, 2)
                if (mode != 0) popupRules[k] = mode
            }
        } catch (_: Exception) {
        }
    }

    private fun loadPositions() {
        val raw = prefs.getString(KEY_POSITIONS, "{}") ?: "{}"
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optLong(k, 0L)
                if (v > 0L) positions[k] = v
            }
        } catch (_: Exception) {
        }
    }

    private fun writeAsync(task: () -> Unit) {
        val gen = writeGen.get()
        if (!io.isShutdown) {
            io.execute {
                if (writeGen.get() == gen) task()
            }
        }
    }

    // Bookmarks
    fun getBookmarks(): List<Bookmark> = bookmarks.toList()
    fun isBookmarked(url: String): Boolean = url.isNotBlank() && url in bookmarkUrls

    fun toggleBookmark(title: String, url: String): Boolean {
        val idx = bookmarks.indexOfFirst { it.url == url }
        val added = if (idx >= 0) {
            bookmarks.removeAt(idx)
            bookmarkUrls.remove(url)
            false
        } else {
            bookmarks.add(0, Bookmark(title.ifBlank { url }, url))
            bookmarkUrls.add(url)
            true
        }
        persistBookmarks()
        return added
    }

    fun removeBookmarkAt(index: Int): Boolean {
        if (index !in bookmarks.indices) return false
        val removed = bookmarks.removeAt(index)
        if (bookmarks.none { it.url == removed.url }) bookmarkUrls.remove(removed.url)
        persistBookmarks()
        return true
    }

    private fun persistBookmarks() {
        val snapshot = bookmarks.toList()
        writeAsync {
            val arr = JSONArray()
            for (item in snapshot) {
                arr.put(JSONObject().apply {
                    put("title", item.title)
                    put("url", item.url)
                })
            }
            prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply()
        }
    }

    // History
    fun getHistory(): List<HistoryItem> = history.toList()

    fun addHistory(title: String, url: String) {
        history.removeAll { it.url == url }
        history.add(0, HistoryItem(title.ifBlank { url }, url, System.currentTimeMillis()))
        while (history.size > 100) history.removeAt(history.lastIndex)
        val snapshot = history.toList()
        writeAsync {
            val arr = JSONArray()
            for (item in snapshot) {
                arr.put(JSONObject().apply {
                    put("title", item.title)
                    put("url", item.url)
                    put("time", item.time)
                })
            }
            prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
        }
    }

    fun clearHistoryAndPositions() {
        history.clear()
        positions.clear()
        writeAsync {
            prefs.edit().remove(KEY_HISTORY).remove(KEY_POSITIONS).apply()
        }
    }

    // Downloads
    fun getDownloads(): List<DownloadRecord> = downloads.toList()

    fun addDownload(record: DownloadRecord) {
        downloads.add(0, record)
        while (downloads.size > 50) downloads.removeAt(downloads.lastIndex)
        val snapshot = downloads.toList()
        writeAsync {
            val arr = JSONArray()
            for (item in snapshot) {
                arr.put(JSONObject().apply {
                    put("id", item.id)
                    put("fileName", item.fileName)
                })
            }
            prefs.edit().putString(KEY_DOWNLOADS, arr.toString()).apply()
        }
    }

    fun clearDownloads() {
        downloads.clear()
        writeAsync { prefs.edit().remove(KEY_DOWNLOADS).apply() }
    }

    // Popup rules (O(1) memory lookup)
    fun getPopupRule(originKey: String): Int = popupRules[originKey] ?: 0

    fun setPopupRule(originKey: String, mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        if (clamped == 0) popupRules.remove(originKey) else popupRules[originKey] = clamped
        val snapshot = popupRules.toMap()
        writeAsync {
            val obj = JSONObject()
            for ((k, v) in snapshot) obj.put(k, v)
            prefs.edit().putString(KEY_POPUP_RULES, obj.toString()).apply()
        }
    }

    // Video resume positions (LRU up to 50 entries)
    fun getPosition(id: String): Long = positions[id] ?: 0L

    fun updatePosition(id: String, seconds: Long?) {
        positions.remove(id)
        if (seconds != null && seconds > 0L) positions[id] = seconds
        while (positions.size > 50) {
            val oldest = positions.keys.iterator().next()
            positions.remove(oldest)
        }
        val snapshot = LinkedHashMap(positions)
        writeAsync {
            val obj = JSONObject()
            for ((k, v) in snapshot) obj.put(k, v)
            prefs.edit().putString(KEY_POSITIONS, obj.toString()).apply()
        }
    }

    fun clearPositions() {
        positions.clear()
        writeAsync { prefs.edit().remove(KEY_POSITIONS).apply() }
    }

    // Tabs (async encrypted persistence)
    fun loadSavedTabs(): Pair<String?, Int> =
        prefs.getString(KEY_SAVED_TABS, null) to prefs.getInt(KEY_SAVED_ACTIVE_TAB, 0)

    fun persistTabsAsync(tabsJson: String, activeNormalIdx: Int) {
        writeAsync {
            prefs.edit()
                .putString(KEY_SAVED_TABS, tabsJson)
                .putInt(KEY_SAVED_ACTIVE_TAB, activeNormalIdx)
                .apply()
        }
    }

    // Full site data clear: runs on the same single-thread queue and invalidates any earlier queued writes.
    fun clearSiteDataAsync(onDone: (Boolean) -> Unit) {
        val gen = writeGen.incrementAndGet()
        history.clear()
        downloads.clear()
        popupRules.clear()
        positions.clear()
        if (io.isShutdown) {
            onDone(false)
            return
        }
        io.execute {
            val ok = if (writeGen.get() != gen) false else runCatching {
                prefs.edit().putBoolean("wipePending", true)
                    .remove(KEY_SAVED_TABS).remove(KEY_SAVED_ACTIVE_TAB).remove(KEY_HISTORY)
                    .remove(KEY_DOWNLOADS).remove(KEY_POSITIONS).remove(KEY_POPUP_RULES).commit()
            }.getOrDefault(false)
            onDone(ok)
        }
    }

    fun shutdown() {
        io.shutdown()
        runCatching { io.awaitTermination(2, TimeUnit.SECONDS) }
    }

    companion object {
        const val KEY_BOOKMARKS = "bookmarks_json"
        const val KEY_HISTORY = "history_json"
        const val KEY_SAVED_TABS = "saved_tabs_json"
        const val KEY_SAVED_ACTIVE_TAB = "saved_active_tab"
        const val KEY_DOWNLOADS = "download_records_json"
        const val KEY_POPUP_RULES = "popupRulesData"
        const val KEY_POSITIONS = "positions"
    }
}
