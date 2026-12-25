package io.gecklip.browser

import android.app.Activity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

internal class BrowserGestures(
    private val activity: Activity,
    private val browserContainer: View,
    private val enabled: (String) -> Boolean,
    private val playback: () -> Playback?,
    private val fullscreen: () -> Boolean,
    private val dialogShowing: () -> Boolean,
    private val canSwipe: (MotionEvent) -> Boolean,
    private val switchTab: (Int) -> Unit,
    private val dispatchCancel: (MotionEvent) -> Unit,
    private val download: () -> Unit
) {
    private val window get() = activity.window
    private var startX = 0f
    private var startLocalX = 0f
    private var startY = 0f
    private var tabSwipe = false
    private var adjustVideo = false
    private var consumed = false
    private var originalBrightness: Float? = null
    private var levelStart = 0f
    private var lastLevel = -1
    private val audio by lazy { activity.getSystemService(android.media.AudioManager::class.java) }
    private val feedback by lazy {
        TextView(activity).apply {
            textSize = 16f
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(0xB0202020.toInt())
            setPadding(32, 18, 32, 18)
            visibility = View.GONE
            (browserContainer as FrameLayout).addView(this, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        }
    }
    private val clearFeedback = Runnable { feedback.visibility = View.GONE }
    private fun indicate(label: String) {
        feedback.text = label
        feedback.visibility = View.VISIBLE
        feedback.removeCallbacks(clearFeedback)
        feedback.postDelayed(clearFeedback, 750)
    }
    private fun adjustLevel(dy: Float) {
        val left = startLocalX < browserContainer.width / 2
        val stream = android.media.AudioManager.STREAM_MUSIC
        val max = if (left) 100 else audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        if (!consumed) {
            levelStart = if (left) {
                val system = window.attributes.screenBrightness
                if (originalBrightness == null) originalBrightness = system
                if (system >= 0) system else android.provider.Settings.System.getInt(activity.contentResolver,
                    android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
            } else audio.getStreamVolume(stream).toFloat() / max
        }
        val value = (levelStart - dy / (browserContainer.height * .8f)).coerceIn(0f, 1f)
        val level = Math.round(value * max)
        if (level == lastLevel) return
        lastLevel = level
        if (left) {
            window.attributes = window.attributes.apply { screenBrightness = value.coerceAtLeast(.03f) }
            indicate(activity.getString(R.string.gesture_brightness, level.coerceAtLeast(3)))
        } else {
            try {
                audio.setStreamVolume(stream, level, 0)
                indicate(activity.getString(R.string.gesture_volume, level, max))
            } catch (_: SecurityException) { indicate(activity.getString(R.string.gesture_use_volume_keys)) }
        }
    }

    private val fullscreenGestureDetector = GestureDetector(
        activity,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!fullscreen() || !enabled("seek") || dialogShowing() || e.y < browserContainer.height * .12 ||
                    e.y > browserContainer.height * .82) return false
                val direction = when {
                    e.x < browserContainer.width * .4 -> -1
                    e.x > browserContainer.width * .6 -> 1
                    else -> return false
                }
                val playback = playback() ?: return false
                if (!playback.skip(direction)) {
                    indicate(activity.getString(R.string.gesture_no_seek))
                    return false
                }
                adjustVideo = false
                consumed = true
                indicate(activity.getString(if (direction < 0) R.string.gesture_skip_back else R.string.gesture_skip_forward))
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (fullscreen() && !consumed && !dialogShowing()) {
                    download()
                }
            }
        }
    )

    fun hideFeedback() { feedback.visibility = View.GONE }

    fun leaveFullscreen() {
        adjustVideo = false
        originalBrightness?.let { value -> window.attributes = window.attributes.apply { screenBrightness = value } }
        originalBrightness = null
    }

    private fun cancelPageTouch(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev)
        cancel.action = MotionEvent.ACTION_CANCEL
        dispatchCancel(cancel)
        fullscreenGestureDetector.onTouchEvent(cancel)
        cancel.recycle()
    }

    fun onTouch(ev: MotionEvent): Boolean {
        val density = activity.resources.displayMetrics.density
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            consumed = false
            lastLevel = -1
            startX = ev.rawX
            startLocalX = ev.x
            startY = ev.rawY
            tabSwipe = canSwipe(ev)
            adjustVideo = fullscreen() && enabled("levels") && playback()?.controller != null &&
                ev.y > browserContainer.height * .13 && ev.y < browserContainer.height * .82 &&
                (ev.x < browserContainer.width * .37 || ev.x > browserContainer.width * .63)
        }
        if (ev.pointerCount > 1) {
            tabSwipe = false
            adjustVideo = false
        }
        if (action == MotionEvent.ACTION_MOVE) {
            val dx = ev.rawX - startX
            val dy = ev.rawY - startY
            if (tabSwipe && !consumed) {
                val step = FeatureRules.swipe(dx / density, dy / density)
                if (step != 0) {
                    cancelPageTouch(ev)
                    consumed = true
                    switchTab(step)
                }
            } else if (fullscreen() && adjustVideo && (consumed ||
                    (kotlin.math.abs(dy) > 22 * density && kotlin.math.abs(dy) > 2 * kotlin.math.abs(dx)))) {
                if (!consumed) cancelPageTouch(ev)
                adjustLevel(dy)
                consumed = true
            }
        }
        if (fullscreen() && (!consumed || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL))
            fullscreenGestureDetector.onTouchEvent(ev)
        return consumed
    }
}
