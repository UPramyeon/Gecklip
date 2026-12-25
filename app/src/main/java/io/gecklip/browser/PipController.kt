package io.gecklip.browser

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.view.View

internal class PipController(
    private val activity: Activity,
    private val surface: View,
    private val activeTab: () -> BrowserTab?,
    private val allowed: () -> Boolean,
    private val fullscreen: () -> Boolean
) {
    private val supportsPip by lazy { activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    private fun mayPip(): Boolean {
        val tab = activeTab() ?: return false
        if (!allowed() || tab.isIncognito || tab.showHome || activity.isFinishing) return false
        // Allow PiP when media is playing (including brief blur-pause during Home swipe)
        // or in fullscreen when a custom/iframe player never activates Gecko MediaSession.
        return tab.playback.wasPlayingRecently() || (fullscreen() && tab.playback.controller == null)
    }
    private fun pipParams(): android.app.PictureInPictureParams {
        val ratio = (activeTab()?.playback?.ratio ?: 1.78f).coerceIn(.43f, 2.38f)
        val params = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational((ratio * 1000).toInt(), 1000))
        val rect = android.graphics.Rect()
        if (surface.getGlobalVisibleRect(rect)) params.setSourceRectHint(rect)
        if (Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(mayPip())
        return params.build()
    }
    fun update() {
        if (supportsPip && Build.VERSION.SDK_INT >= 31 && !activity.isDestroyed)
            runCatching { activity.setPictureInPictureParams(pipParams()) }
    }
    fun enter() {
        if (supportsPip && !activity.isInPictureInPictureMode && mayPip())
            runCatching { activity.enterPictureInPictureMode(pipParams()) }
    }
}
