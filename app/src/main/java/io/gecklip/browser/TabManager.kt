package io.gecklip.browser

import android.content.Context
import io.gecklip.browser.BrowserTab.Companion.HOME_URL
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession

internal class TabManager(
    private val context: Context,
    private val newSession: (Boolean) -> GeckoSession,
    private val bind: (BrowserTab) -> Unit
) {
    private val open = mutableListOf<BrowserTab>()
    val tabs: List<BrowserTab> get() = open
    private var nextTabId = 1L
    var activeIndex = 0
        private set
    val active get() = tabs.getOrNull(activeIndex)
    val privateRules = mutableMapOf<String, Int>()
    private val closed = ClosedTabs()
    val closedCount get() = if (active?.isIncognito == false) closed.size else 0

    fun create(
        url: String,
        isIncognito: Boolean = false,
        openerId: Long = 0L,
        popup: Boolean = false
    ): BrowserTab {
        val tab = buildTab(nextTabId++, url, isIncognito, openerId, popup)
        open.add(tab)
        return tab
    }

    // A new session stops the old page and discards its history without closing the tab.
    fun resetToHome() {
        val old = open[activeIndex]
        open[activeIndex] = buildTab(old.id, HOME_URL, old.isIncognito, old.openerId, popup = false)
    }

    private fun buildTab(id: Long, url: String, isIncognito: Boolean, openerId: Long, popup: Boolean) =
        BrowserTab(
            id = id,
            openerId = openerId,
            showHome = TabNavigation.showStartPage(url, popup),
            pendingLoad = url != HOME_URL && !popup,
            session = newSession(isIncognito),
            title = context.getString(
                when {
                    popup -> R.string.tab_opening
                    isIncognito -> R.string.tab_private
                    else -> R.string.tab_new
                }
            ),
            url = url,
            isIncognito = isIncognito
        ).also(bind)

    fun select(index: Int): BrowserTab {
        val tab = tabs[index]
        activeIndex = index
        return tab
    }

    fun remove(index: Int, remember: Boolean): Int? {
        val currentId = active?.id ?: 0L
        val removed = open.removeAt(index)
        if (remember) closed.record(removed.url, removed.openerId, removed.isIncognito)
        if (tabs.none { it.isIncognito }) privateRules.clear()
        for (tab in tabs) {
            if (tab.openerId == removed.id) tab.openerId = removed.openerId
        }
        if (tabs.isEmpty()) {
            activeIndex = 0
            return null
        }
        activeIndex = TabNavigation.afterClose(tabs.map { it.id }, currentId, removed.openerId, index)
        return activeIndex
    }

    fun clearClosed() = closed.clear()

    fun takeClosed(): Pair<String, Long>? {
        val (url, parent) = closed.take(active?.isIncognito == true) ?: return null
        val opener = tabs.find { it.id == parent } ?: active
        return url to (opener?.id ?: 0L)
    }

    fun clear(): List<BrowserTab> {
        val old = tabs.toList()
        open.clear()
        activeIndex = 0
        closed.clear()
        privateRules.clear()
        return old
    }

    fun restore(store: BrowserStore): Int? {
        val (persistedJson, persistedActive) = store.loadSavedTabs()
        if (!persistedJson.isNullOrBlank()) {
            try {
                val arr = JSONArray(persistedJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val url = obj.optString("url").takeIf { UrlPolicy.retain(it) } ?: HOME_URL
                    val title = obj.optString("title").ifBlank { context.getString(R.string.tab_new) }
                    val opener = tabs.getOrNull(obj.optInt("opener", -1))?.id ?: 0L
                    val tab = create(url, openerId = opener)
                    tab.title = title
                    if (!tab.showHome) {
                        tab.reading.remember(obj.optInt("scrollY", 0))
                        obj.optJSONObject("image")?.let { tab.reading.restoreMark(ImageMark.parse(it)) }
                    }
                    tab.canReturnHome = !tab.showHome && obj.optBoolean("canReturnHome", false)
                }
                if (tabs.isNotEmpty()) {
                    return persistedActive.coerceIn(0, tabs.lastIndex)
                }
            } catch (_: Exception) {
                // Fall back to a fresh home tab if restoration fails.
            }
        }

        return null
    }

    fun persist(store: BrowserStore) {
        val normalTabs = tabs.filter { !it.isIncognito }
        val idToIndex = HashMap<Long, Int>(normalTabs.size)
        normalTabs.forEachIndexed { idx, t -> idToIndex[t.id] = idx }
        val arr = JSONArray()
        for (tab in normalTabs) {
            arr.put(JSONObject().apply {
                val keep = UrlPolicy.retain(tab.url)
                put("url", if (keep) tab.url else HOME_URL)
                put("title", if (keep) tab.title else context.getString(R.string.tab_new))
                if (keep && tab.reading.saved > 0) {
                    put("scrollY", tab.reading.saved)
                    tab.reading.mark?.let { put("image", it.json()) }
                }
                if (keep && tab.canReturnHome) put("canReturnHome", true)
                put("opener", if (tab.openerId == 0L) -1 else idToIndex[tab.openerId] ?: -1)
            })
        }
        val activeNormalIdx = (active?.id?.let { idToIndex[it] } ?: 0).coerceAtLeast(0)
        store.persistTabsAsync(arr.toString(), activeNormalIdx)
    }
}

internal class ClosedTabs {
    private val entries = ArrayDeque<Pair<String, Long>>()
    val size get() = entries.size

    fun record(url: String, opener: Long, isPrivate: Boolean) {
        if (isPrivate || !UrlPolicy.retain(url)) return
        entries.addFirst(url to opener)
        if (entries.size > 10) entries.removeLast()
    }

    fun take(isPrivate: Boolean) = if (isPrivate) null else entries.removeFirstOrNull()

    fun clear() = entries.clear()
}
