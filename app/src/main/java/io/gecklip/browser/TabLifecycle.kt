package io.gecklip.browser

import android.app.Activity
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.ScreenLength

internal class TabLifecycle(
    private val activity: Activity,
    private val runtime: GeckoRuntime,
    private val surface: GeckoView,
    private val manager: TabManager,
    private val clearing: () -> Boolean,
    private val idleEnabled: () -> Boolean,
    private val savePosition: (BrowserTab) -> Unit,
    private val onDetached: () -> Unit,
    private val onProcessGone: () -> Unit,
    private val onRecovered: (BrowserTab) -> Unit,
    private val onBackgroundChanged: () -> Unit,
    private val notice: (String) -> Unit
) {
    private val tabs get() = manager.tabs
    private val activeTab get() = manager.active
    private var isResumed = false

    fun resume() {
        isResumed = true
        if (!clearing()) {
            activeTab?.let { tab ->
                if (!tab.showHome && (!tab.session.isOpen || tab.sleeping || surface.session !== tab.session)) {
                    recoverTab(tab, fromCrash = false)
                } else if (tab.session.isOpen) {
                    tab.session.setActive(true)
                    if (tab.progress == 100) resumeReading(tab, live = true)
                }
            }
            planSleep()
        }
    }

    fun pause() {
        isResumed = false
        surface.removeCallbacks(restoreReading)
        activeTab?.let {
            it.reading.remember()
            savePosition(it)
            if (it.session.isOpen && !it.sleeping) it.session.flushSessionState()
        }
    }

    fun cancelCallbacks() {
        surface.removeCallbacks(idleCheck)
        surface.removeCallbacks(restoreReading)
    }

    fun attach(index: Int) {
        surface.removeCallbacks(restoreReading)
        val target = tabs[index].session
        if (surface.session !== target || !target.isOpen) {
            if (surface.session !== target) {
                tabs.find { it.session === surface.session }?.let {
                    it.reading.remember()
                    it.lastVisit = android.os.SystemClock.elapsedRealtime()
                    savePosition(it)
                }
            }
            surface.releaseSession()?.setActive(false)
            if (!target.isOpen) target.open(runtime)
            surface.setSession(target)
            target.setActive(true)
            onDetached()
        }
    }

    fun wake(current: BrowserTab, deferLoad: Boolean) {
        // Background tabs restored from disk must not compete for the first connection.
        if (current.sleeping) {
            current.sleeping = false
            current.restoreOrLoad(allowState = true, deferLoad = deferLoad)
        } else if (current.pendingLoad && !deferLoad) {
            current.pendingLoad = false
            current.session.loadUri(current.url)
        }
        planSleep()
    }

    fun handleProcessGone(tab: BrowserTab, crashed: Boolean) {
        if (clearing() || activity.isDestroyed || !tabs.contains(tab)) return
        savePosition(tab)
        tab.reading.remember()
        tab.sleeping = true
        tab.playback = Playback()
        tab.identity = null
        tab.progress = 0
        tab.scrollInitialized = false
        if (tab === activeTab) {
            onProcessGone()
            if (crashed) {
                val now = android.os.SystemClock.elapsedRealtime()
                val rapidCrash = tab.lastCrashAt > 0L && now - tab.lastCrashAt < 10_000L
                tab.lastCrashAt = now
                if (rapidCrash) {
                    notice(activity.getString(R.string.notice_crash_stopped))
                    return
                }
            }
            if (isResumed && !activity.isFinishing) recoverTab(tab, fromCrash = crashed)
        } else onBackgroundChanged()
    }

    fun recoverTab(tab: BrowserTab, fromCrash: Boolean) {
        if (clearing() || activity.isDestroyed || !tabs.contains(tab)) return
        val session = tab.session
        val isActive = tab === activeTab
        if (isActive) {
            // Detach and reattach when reopening a dead session so GeckoView binds a fresh surface.
            if (surface.session === session && !session.isOpen) surface.releaseSession()
            else if (surface.session !== session) surface.releaseSession()?.setActive(false)
            if (!session.isOpen) session.open(runtime)
            if (surface.session !== session) surface.setSession(session)
            session.setActive(true)
            onDetached()
        } else if (!session.isOpen) {
            session.open(runtime)
        }
        tab.sleeping = false
        tab.pendingLoad = false
        tab.loadError = null
        tab.scrollInitialized = false
        if (tab.showHome || !UrlPolicy.https(tab.url)) return
        tab.restoreOrLoad(allowState = !fromCrash, deferLoad = false)
        if (isActive) {
            onRecovered(tab)
        }
    }

    private var readingAttempt = 0
    private val restoreReading = object : Runnable {
        override fun run() {
            val tab = activeTab ?: return
            if (!isResumed || clearing() || tab.sleeping || tab.showHome || tab.loadError != null ||
                surface.session !== tab.session || !tab.session.isOpen) return
            val y = tab.reading.nextAttempt(readingAttempt++)
            if (tab.reading.pending) surface.postDelayed(this, minOf(750L, 250L * readingAttempt))
            if (y == null) return
            tab.session.panZoomController.scrollTo(
                ScreenLength.zero(), ScreenLength.fromPixels(y.toDouble()), PanZoomController.SCROLL_BEHAVIOR_AUTO
            )
        }
    }

    fun resumeReading(tab: BrowserTab, live: Boolean = false) {
        surface.removeCallbacks(restoreReading)
        if (!isResumed || !tab.reading.pending) return
        if (live && tab.reading.atTarget) {
            tab.reading.cancel()
            return
        }
        readingAttempt = 0
        surface.postDelayed(restoreReading, 120L)
    }

    private val idleCheck = Runnable { planSleep() }
    fun planSleep() {
        surface.removeCallbacks(idleCheck)
        if (!idleEnabled() || activity.isDestroyed || activity.isFinishing) return
        val now = android.os.SystemClock.elapsedRealtime()
        var delay = Long.MAX_VALUE
        for (t in tabs) {
            if (!t.session.isOpen || t === activeTab || t.playback.playing || t.progress in 1..99 ||
                t.showHome || !UrlPolicy.https(t.url) || t.sleeping) continue
            val elapsed = now - t.lastVisit
            if (FeatureRules.canSleep(t === activeTab, t.playback.playing, t.progress in 1..99, elapsed)) {
                savePosition(t)
                t.sleeping = true
                t.playback = Playback()
                t.identity = null
                t.session.close()
                onBackgroundChanged()
            } else delay = minOf(delay, FeatureRules.IDLE_MS - elapsed)
        }
        if (delay != Long.MAX_VALUE) surface.postDelayed(idleCheck, delay.coerceAtLeast(1))
    }
}
