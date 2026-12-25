package io.gecklip.browser

// Gecko's compositor and ScreenLength.fromPixels both use CSS pixels.
internal class ReadingPosition {
    private var current = 0
    private var target = 0
    val saved get() = if (target > 0) target else current
    val pending get() = target > 0
    val atTarget get() = pending && kotlin.math.abs(target - current) <= 2

    var measure: ((ImageMark, Int) -> Unit)? = null
    private var request = 0
    private var markY = 0
    var mark: ImageMark? = null
        private set

    fun capture(image: ImageMark, y: Int) {
        if (pending || y <= 0 || kotlin.math.abs(y - current) > 12) return
        mark = image
        markY = y
    }

    fun restoreMark(image: ImageMark?) {
        if (!pending) return
        mark = image
        markY = target
    }

    fun measured(attempt: Int, y: Int) {
        if (!pending || mark == null || attempt != request || y <= 0) return
        target = y
        markY = y
    }

    fun observe(y: Float) {
        if (y.isFinite()) current = y.toInt().coerceAtLeast(0)
        if (!pending && kotlin.math.abs(markY - current) > 12) mark = null
    }

    // Keep the original target through initial zeroes and partially loaded images.
    fun remember(y: Int = saved) {
        target = y.coerceAtLeast(0)
    }

    fun pageStarted() {
        current = 0
        measure = null
        if (!pending) mark = null
    }

    fun cancel() {
        target = 0
        request++
        if (kotlin.math.abs(markY - current) > 12) mark = null
    }

    fun reset() {
        current = 0
        mark = null
        cancel()
    }

    fun nextAttempt(attempt: Int): Int? {
        val image = mark?.takeIf { measure != null }
        val reached = kotlin.math.abs(target - current) <= 2
        if (!pending || attempt >= (if (image == null) 6 else 12) || (reached && image == null)) {
            cancel()
            return null
        }
        // Even after reaching the pixel offset, preceding images can still grow.
        if (image != null) measure?.invoke(image, ++request)
        return if (reached) null else target
    }
}
