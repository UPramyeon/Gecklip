package io.gecklip.browser

import android.net.Uri
import org.mozilla.geckoview.*
import org.mozilla.geckoview.MediaSession
import io.gecklip.browser.BrowserTab.Companion.HOME_URL

internal class GeckoTabEvents(
    private val tab: BrowserTab,
    private val manager: TabManager,
    private val surface: GeckoView,
    private val tabLifecycle: TabLifecycle,
    private val toolbar: ScrollingToolbar,
    private val pip: PipController,
    private val current: () -> Boolean,
    private val clearing: () -> Boolean,
    private val destroyed: () -> Boolean,
    private val overviewShown: () -> Boolean,
    private val isChromeHidden: () -> Boolean,
    private val savePosition: (BrowserTab, Boolean) -> Unit
) {
    private val engine get() = tab.session
    private val tabs get() = manager.tabs

    fun bindNavigation(
        popupMode: () -> Int,
        openPopup: () -> BrowserTab,
        confirmExternalScheme: (String) -> Unit,
        notice: (String) -> Unit,
        display: (String) -> Unit,
        updateStartPage: () -> Unit,
        updateNavButtons: () -> Unit,
        updateIdentity: () -> Unit,
        stopLoading: () -> Unit,
        hideFindBar: () -> Unit,
        showProgress: (Int) -> Unit,
        addHistory: (String, String) -> Unit,
        persistTabs: () -> Unit
    ) {
        engine.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                if (clearing() || !tabs.contains(tab)) return GeckoResult.deny()
                val url = request.uri
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW &&
                    (!current() || overviewShown() || !FeatureRules.popup(popupMode(), request.hasUserGesture))) return GeckoResult.deny()
                if (UrlPolicy.externalScheme(url)) {
                    if (current() && request.hasUserGesture && !overviewShown()) {
                        confirmExternalScheme(url)
                    }
                    return GeckoResult.deny()
                }
                if (url.startsWith("http://", true) && current()) {
                    notice(surface.context.getString(R.string.notice_http_blocked))
                }
                return if (UrlPolicy.https(url) || url == HOME_URL)
                    GeckoResult.allow() else GeckoResult.deny()
            }

            override fun onSubframeLoadRequest(session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? =
                if (clearing() || !UrlPolicy.allowedSubframe(request.uri)) GeckoResult.deny() else null

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (!current() || overviewShown() || popupMode() == 1 ||
                    (uri.isNotEmpty() && uri != HOME_URL && !UrlPolicy.https(uri))) return null
                return GeckoResult.fromValue(openPopup().session)
            }

            override fun onLocationChange(session: GeckoSession, url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
                if (url == null || !UrlPolicy.https(url)) {
                    tab.identity = null
                    // Reopened or recovering sessions briefly report about:blank before restoring; keep the real URL.
                    if (url == HOME_URL && !tab.showHome && tab.loadError == null && !UrlPolicy.https(tab.url)) {
                        tab.navigateTo(HOME_URL)
                        tab.title = surface.context.getString(R.string.tab_blank)
                    }
                    if (current()) display(tab.url)
                    return
                }
                if (hasUserGesture && url.substringBefore('#') != tab.url.substringBefore('#')) {
                    tab.fallbackForwardUrl = null
                }
                tab.navigateTo(url)
                tab.showHome = false
                if (current()) {
                    display(tab.url)
                    updateStartPage()
                    updateNavButtons()
                }
            }
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canBack = canGoBack
                if (current()) updateNavButtons()
            }
            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canForward = canGoForward
                if (current()) updateNavButtons()
            }
            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                tab.identity = null
                tab.loadError = error.code
                if (current()) updateIdentity()
                val ctx = surface.context
                val reason = ctx.getString(
                    when {
                        error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING -> R.string.error_safebrowsing
                        error.code == WebRequestError.ERROR_HTTPS_ONLY -> R.string.error_https_only
                        error.category == WebRequestError.ERROR_CATEGORY_SECURITY -> R.string.error_security
                        else -> R.string.error_generic
                    }
                )
                tab.title = ctx.getString(R.string.tab_load_failed)
                if (current()) stopLoading()
                val heading = ctx.getString(R.string.error_page_heading)
                val geckoCode = ctx.getString(R.string.conn_gecko_error, error.code)
                val html = """<meta charset="utf-8"><meta name="viewport" content="width=device-width">
                    <style>body{color-scheme:light dark;font:16px sans-serif;padding:12vh 8%;line-height:1.6}</style>
                    <h2>$heading</h2>$reason
                    <p>$geckoCode</p>"""
                return GeckoResult.fromValue("data:text/html;charset=utf-8," + Uri.encode(html))
            }
        }
        engine.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onSecurityChange(session: GeckoSession, securityInfo: GeckoSession.ProgressDelegate.SecurityInformation) {
                tab.identity = securityInfo
                if (current()) updateIdentity()
            }
            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                if (!tab.sleeping && !destroyed()) tab.state = sessionState
            }
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.identity = null
                if (current()) {
                    updateIdentity()
                    hideFindBar()
                }
                if (!UrlPolicy.https(url)) return
                savePosition(tab, true)
                tab.playback = Playback()
                tab.reading.pageStarted()
                tab.scrollDp = 0f
                tab.scrollInitialized = false
                if (current()) pip.update()
                if (tab.url != url) tab.media.clearDetections()
                tab.navigateTo(url)
                tab.showHome = false
                tab.progress = 1
                tab.loadError = null
                tab.media.playingUrl = null
                tab.started = android.os.SystemClock.elapsedRealtime()
                if (current()) {
                    display(url)
                    updateStartPage()
                    toolbar.reveal()
                    showProgress(1)
                }
            }
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                tab.progress = progress
                if (current()) showProgress(progress)
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (!tabs.contains(tab) || destroyed()) return
                tab.progress = 100
                if (!current()) tabLifecycle.planSleep()
                if (tab.started != 0L) tab.elapsed = android.os.SystemClock.elapsedRealtime() - tab.started
                if (current()) {
                    stopLoading()
                    updateNavButtons()
                }
                if (success && current()) tabLifecycle.resumeReading(tab)
                if (success && !tab.isIncognito && tab.loadError == null && UrlPolicy.https(tab.url))
                    addHistory(tab.title, tab.url)
                persistTabs()
            }
        }
    }

    fun bindContent(
        editing: () -> Boolean,
        touchDown: () -> Boolean,
        refreshTitles: () -> Unit,
        closeTab: (Int) -> Unit,
        setFullscreen: (Boolean) -> Unit,
        download: (WebResponse, Boolean) -> Unit,
        dialogShowing: () -> Boolean,
        videoMenu: (String?) -> Unit,
        showLinkLongPressMenu: (String?, String?) -> Unit
    ) {
        engine.compositorScrollDelegate = object : GeckoSession.CompositorScrollDelegate {
            private var lastY = 0f
            override fun onScrollChanged(session: GeckoSession, update: GeckoSession.ScrollPositionUpdate) {
                val delta = if (tab.scrollInitialized) update.scrollY - lastY else 0f
                lastY = update.scrollY
                tab.scrollInitialized = true
                val scale = update.zoom / surface.resources.displayMetrics.density
                tab.scrollDp = lastY * scale
                if (!current() || tab.showHome) return
                if (!tab.sleeping && tab.loadError == null) tab.reading.observe(lastY)
                toolbar.updateTopButton(tab.scrollDp)
                if (!toolbar.autoHide || isChromeHidden() || overviewShown() || editing() || (tab.scrollDp > 0 && surface.shouldPinOnScreen())) return
                val user = update.source == GeckoSession.ScrollPositionUpdate.SOURCE_USER_INTERACTION
                toolbar.onScroll(delta * scale, tab.scrollDp, user, touchDown())
            }
        }
        engine.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                tab.scrollY = scrollY
            }
        }
        engine.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onFirstContentfulPaint(session: GeckoSession) {
                if (current()) tabLifecycle.resumeReading(tab)
            }
            override fun onShowDynamicToolbar(geckoSession: GeckoSession) {
                if (current() && !isChromeHidden()) toolbar.show()
            }
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank()) tab.title = title
                if (overviewShown()) refreshTitles()
            }
            override fun onCloseRequest(session: GeckoSession) { closeTab(tabs.indexOf(tab)) }
            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (current() && !overviewShown()) setFullscreen(fullScreen)
                else if (fullScreen) session.exitFullScreen()
            }
            override fun onKill(session: GeckoSession) {
                tabLifecycle.handleProcessGone(tab, crashed = false)
            }
            override fun onCrash(session: GeckoSession) {
                tabLifecycle.handleProcessGone(tab, crashed = true)
            }
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                if (current()) download(response, tab.isIncognito)
            }
            override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int,
                element: GeckoSession.ContentDelegate.ContextElement) {
                if (!current() || dialogShowing()) return
                val source = element.srcUri?.takeIf { UrlPolicy.https(it) }
                if (element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_VIDEO) {
                    videoMenu(source)
                } else if (!isChromeHidden()) {
                    showLinkLongPressMenu(element.linkUri?.takeIf { UrlPolicy.https(it) },
                        source?.takeIf { element.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE })
                }
            }
        }
    }

    fun bindMedia(
        enabled: (String) -> Boolean,
        resumeVideo: (BrowserTab) -> Unit,
        pipSync: Runnable,
        inPip: () -> Boolean,
        orientVideo: (Boolean) -> Unit
    ) {
        engine.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                tab.playback.setRunning(mediaSession, true)
                resumeVideo(tab)
                if (current()) pip.update()
            }
            override fun onPositionState(session: GeckoSession, mediaSession: MediaSession,
                state: MediaSession.PositionState) {
                if (tab.sleeping || (!enabled("seek") && !enabled("resume"))) return
                tab.playback.update(mediaSession, state, tab.url)
                resumeVideo(tab)
                savePosition(tab, false)
            }
            private fun paused(media: MediaSession) {
                tab.playback.setRunning(media, false)
                savePosition(tab, true)
                if (current()) {
                    pip.update()
                    surface.removeCallbacks(pipSync)
                    surface.postDelayed(pipSync, 1600L)
                } else {
                    tab.lastVisit = android.os.SystemClock.elapsedRealtime()
                    tabLifecycle.planSleep()
                }
            }
            override fun onPause(session: GeckoSession, mediaSession: MediaSession) = paused(mediaSession)
            override fun onStop(session: GeckoSession, mediaSession: MediaSession) = paused(mediaSession)
            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                paused(mediaSession)
                tab.playback = Playback()
                if (current()) pip.update()
            }
            override fun onFullscreen(session: GeckoSession, mediaSession: MediaSession,
                enabled: Boolean, meta: MediaSession.ElementMetadata?) {
                if (enabled && meta != null && meta.height > 0 && meta.width > 0)
                    tab.playback.ratio = meta.width.toFloat() / meta.height
                if (current()) pip.update()
                if (enabled) tab.media.playingUrl = meta?.source?.takeIf { UrlPolicy.https(it) }
                else if (!inPip()) tab.media.playingUrl = null
                if (!current() || overviewShown() || inPip()) return
                orientVideo(enabled && meta != null && meta.width > meta.height && meta.height > 0)
            }
        }
    }
}
