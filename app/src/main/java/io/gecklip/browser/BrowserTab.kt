package io.gecklip.browser

import org.mozilla.geckoview.GeckoSession

internal data class BrowserTab(
    val id: Long,
    val session: GeckoSession,
    var playback: Playback = Playback(),
    var state: GeckoSession.SessionState? = null,
    var sleeping: Boolean = false,
    var lastVisit: Long = android.os.SystemClock.elapsedRealtime(),
    var identity: GeckoSession.ProgressDelegate.SecurityInformation? = null,
    var canBack: Boolean = false,
    var canForward: Boolean = false,
    val reading: ReadingPosition = ReadingPosition(),
    var scrollY: Int = 0,
    var scrollDp: Float = 0f,
    var scrollInitialized: Boolean = false,
    var lastCrashAt: Long = 0L,
    var progress: Int = 0,
    val media: TabMedia = TabMedia(),
    var loadError: Int? = null,
    var started: Long = 0,
    var elapsed: Long = 0,
    var title: String = "",
    var url: String = HOME_URL,
    var openerId: Long = 0L,
    var showHome: Boolean = false,
    var canReturnHome: Boolean = false,
    var fallbackBackUrl: String? = null,
    var fallbackForwardUrl: String? = null,
    var pendingLoad: Boolean = false,
    val isIncognito: Boolean = false
) {
    fun navigateTo(destination: String) {
        if (destination.substringBefore('#') != url.substringBefore('#')) reading.reset()
        url = destination
        if (fallbackBackUrl != null && destination.substringBefore('#') == fallbackBackUrl?.substringBefore('#')) {
            fallbackBackUrl = null
        }
        if (fallbackForwardUrl != null && destination.substringBefore('#') == fallbackForwardUrl?.substringBefore('#')) {
            fallbackForwardUrl = null
        }
    }

    fun restoreOrLoad(allowState: Boolean, deferLoad: Boolean) {
        reading.remember()
        progress = 0
        val snapshot = if (allowState) state else null
        val matches = snapshot != null && runCatching {
            snapshot[snapshot.currentIndex].uri == url
        }.getOrDefault(false)
        if (matches) {
            session.restoreState(snapshot)
        } else {
            canBack = false
            canForward = false
            if (!deferLoad) session.loadUri(url) else pendingLoad = true
        }
    }

    companion object {
        const val HOME_URL = "about:blank"
    }
}

// A sniffer event has no tab ID. Never guess between multiple background matches.
internal fun List<BrowserTab>.mediaTarget(
    activeTab: BrowserTab?,
    pageUrl: String,
    isPrivate: Boolean
): BrowserTab? {
    val sameMode = filter { it.isIncognito == isPrivate && !it.showHome }
    if (sameMode.isEmpty()) return null
    val exact = if (pageUrl.isNotBlank()) sameMode.filter { it.url == pageUrl } else emptyList()
    val matches = exact.ifEmpty {
        val origin = MediaRules.originOf(pageUrl) ?: return sameMode.singleOrNull()
        sameMode.filter { MediaRules.originOf(it.url) == origin }
    }
    return matches.firstOrNull { it === activeTab } ?: matches.singleOrNull()
}
