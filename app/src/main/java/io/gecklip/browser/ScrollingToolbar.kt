package io.gecklip.browser

import android.view.View
import android.widget.FrameLayout
import org.mozilla.geckoview.GeckoView

internal class ScrollingToolbar(
    private val header: View,
    private val footer: View,
    private val pageLayer: View,
    private val browserContainer: View,
    private val startPage: View,
    private val surface: GeckoView,
    private val isChromeHidden: () -> Boolean,
    autoHide: Boolean
) {
    var autoHide = autoHide
        set(value) {
            field = value
            reveal()
        }
    private val scrollBars = ScrollBars()
    private val topButton = browserContainer.findViewById<View>(R.id.scrollToTop)
    private var deepInPage = false
    var barsHidden = false
        private set
    private var fractionHidden = 0f
    private var maxBarsHeight = -1
    private var barsLockUntil = 0L
    private var barsAnimator: android.animation.ValueAnimator? = null

    init {
        for (view in listOf(header, footer, browserContainer)) {
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionBars() }
        }
        header.isClickable = true
        footer.isClickable = true
    }

    fun updateTopButton(positionDp: Float) {
        deepInPage = positionDp >= 320f
        syncTopButton()
    }

    private fun syncTopButton() {
        topButton.visibility = if (deepInPage && !barsHidden && !isChromeHidden()) View.VISIBLE else View.GONE
    }

    fun onRelease() {
        animateBars(scrollBars.release())
    }

    fun show() {
        scrollBars.reset()
        animateBars(false)
    }

    fun onScroll(deltaDp: Float, positionDp: Float, user: Boolean, touching: Boolean) {
        if (positionDp <= 0f) {
            show()
            return
        }
        if (barsAnimator?.isRunning == true || android.os.SystemClock.elapsedRealtime() < barsLockUntil) {
            scrollBars.clearTravel()
            return
        }
        animateBars(scrollBars.update(deltaDp, positionDp, user, touching))
    }

    fun cancelAnimation() {
        barsAnimator?.cancel()
    }

    private fun positionBars() {
        val hidden = isChromeHidden()
        val top = if (hidden) 0 else header.height
        val bottom = if (hidden) 0 else footer.height
        val total = top + bottom
        val dynamic = autoHide && total < browserContainer.height && !hidden
        val maximum = if (dynamic) total else 0
        if (maxBarsHeight != maximum) {
            maxBarsHeight = maximum
            surface.setDynamicToolbarMaxHeight(maximum)
        }
        // Keep the Gecko surface at a constant size throughout the slide.
        val up = if (dynamic) Math.round(top * fractionHidden) else 0
        val down = if (dynamic) Math.round(bottom * fractionHidden) else 0
        header.translationY = -up.toFloat()
        footer.translationY = down.toFloat()
        topButton.translationY = (down - bottom).toFloat()
        topButton.alpha = 1f - fractionHidden
        pageLayer.translationY = (top - up).toFloat()
        surface.setVerticalClipping(-up - down)
        val reserved = if (dynamic) 0 else total
        if (pageLayer.paddingBottom != reserved) pageLayer.setPadding(0, 0, 0, reserved)
        val params = startPage.layoutParams as FrameLayout.LayoutParams
        if (params.bottomMargin != maximum) {
            params.bottomMargin = maximum
            startPage.layoutParams = params
        }
    }

    fun reveal() {
        scrollBars.reset()
        barsLockUntil = 0L
        barsAnimator?.cancel()
        barsHidden = false
        syncTopButton()
        fractionHidden = 0f
        positionBars()
    }

    private fun animateBars(hide: Boolean) {
        if (barsHidden == hide) return
        barsHidden = hide
        syncTopButton()
        // Ignore compositor scroll echo produced by dynamic toolbar clipping changes.
        barsLockUntil = android.os.SystemClock.elapsedRealtime() + 320L
        scrollBars.clearTravel()
        barsAnimator?.cancel()
        barsAnimator = android.animation.ValueAnimator.ofFloat(fractionHidden, if (hide) 1f else 0f).apply {
            duration = 180L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                fractionHidden = it.animatedValue as Float
                positionBars()
            }
            start()
        }
    }
}
