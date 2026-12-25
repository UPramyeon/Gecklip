package io.gecklip.browser

import android.os.SystemClock.elapsedRealtime
import org.mozilla.geckoview.MediaSession
import java.security.MessageDigest

// Gecko sends a position and rate on changes. No recurring task is needed.
internal class Playback {
    var controller: MediaSession? = null
    var playing = false
        private set
    var ratio = 16f / 9
    private var pausedAt = 0L
    private var duration = 0.0
    private var position = 0.0
    private var rate = 1.0
    private var stamp = 0L
    private var lastWrite = 0L
    private var checked = false
    private var key: String? = null
    private var keyUrl: String? = null

    fun wasPlayingRecently(windowMs: Long = 1500L): Boolean =
        playing || (pausedAt > 0L && elapsedRealtime() - pausedAt <= windowMs)

    private fun now(): Double {
        val delta = if (playing) (elapsedRealtime() - stamp) * rate / 1000 else 0.0
        return (position + delta).coerceIn(0.0, duration)
    }

    fun setRunning(media: MediaSession, running: Boolean) {
        controller = media
        position = now()
        stamp = elapsedRealtime()
        if (!running && playing) pausedAt = stamp
        else if (running) pausedAt = 0L
        playing = running
    }

    fun update(media: MediaSession, state: MediaSession.PositionState, url: String) {
        controller = media
        if (!state.position.isFinite() || !state.duration.isFinite() || state.duration <= 0) {
            duration = 0.0
            key = null
            keyUrl = null
            return
        }
        if (key == null || keyUrl != url || kotlin.math.abs(duration - state.duration) > 1) {
            val bytes = MessageDigest.getInstance("SHA-256").digest("$url|${state.duration.toLong()}".toByteArray())
            key = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            keyUrl = url
            checked = false
            lastWrite = 0
        }
        duration = state.duration
        position = state.position
        rate = state.playbackRate.takeIf { it.isFinite() && it != 0.0 } ?: 1.0
        stamp = elapsedRealtime()
    }

    fun skip(direction: Int): Boolean {
        val media = controller ?: return false
        if (duration <= 0) return false
        position = FeatureRules.seek(now(), duration, direction)
        stamp = elapsedRealtime()
        media.seekTo(position, false)
        return true
    }

    fun resume(store: BrowserStore): Int {
        val id = key ?: return 0
        if (!playing || checked) return 0
        checked = true
        val saved = store.getPosition(id)
        if (now() > 4 || !FeatureRules.remember(saved.toDouble(), duration)) return 0
        controller?.seekTo(saved.toDouble(), false) ?: return 0
        position = saved.toDouble()
        stamp = elapsedRealtime()
        return saved.toInt()
    }

    fun save(store: BrowserStore, force: Boolean) {
        val id = key ?: return
        if (!checked || (!force && elapsedRealtime() - lastWrite < 20000)) return
        val at = now()
        if (at < 10 && at < duration - 10) return
        lastWrite = elapsedRealtime()
        store.updatePosition(id, if (FeatureRules.remember(at, duration)) at.toLong() else null)
    }
}
