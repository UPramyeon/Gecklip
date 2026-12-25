package io.gecklip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingPositionTest {
    @Test fun lazyImagesAndAnotherPausePreserveTheOriginalTarget() {
        val page = ReadingPosition()
        page.observe(12450f)
        page.remember()
        page.pageStarted()
        page.observe(0f)
        assertEquals(12450, page.nextAttempt(0))
        page.observe(4200f)
        page.remember()
        assertEquals(12450, page.saved)
        assertEquals(12450, page.nextAttempt(1))
        page.observe(12449f)
        assertNull(page.nextAttempt(2))
        page.observe(0f)
        assertEquals(0, page.saved)
    }

    @Test fun touchAndNavigationStopRetries() {
        val page = ReadingPosition()
        page.remember(3000)
        page.observe(100f)
        page.cancel()
        assertNull(page.nextAttempt(1))
        assertEquals(100, page.saved)
        page.remember()
        page.reset()
        assertNull(page.nextAttempt(0))
        assertEquals(0, page.saved)
    }

    @Test fun liveTabsDoNotJumpAndShorterPagesStopRetrying() {
        val page = ReadingPosition()
        page.observe(300f)
        page.remember()
        assertNull(page.nextAttempt(0))
        page.remember(10000)
        assertNull(page.nextAttempt(6))
        assertEquals(300, page.saved)
        page.reset()
        page.remember(-100)
        assertNull(page.nextAttempt(0))
    }

    @Test fun lateImageGrowthMovesAnAlreadyReachedTargetUntilTouch() {
        val page = ReadingPosition()
        val image = ImageMark(12, 44, 0.5)
        page.remember(4000)
        page.restoreMark(image)
        var request = 0
        page.measure = { mark, id -> assertEquals(image, mark); request = id }
        page.observe(4000f)
        assertNull(page.nextAttempt(0))
        page.measured(request, 5300)
        assertEquals(5300, page.nextAttempt(1))
        page.observe(5300f)
        page.cancel()
        page.measured(request, 7000)
        assertNull(page.nextAttempt(2))
        assertEquals(5300, page.saved)
        page.observe(0f)
        assertNull(page.mark)
    }

    @Test fun reachedTargetWithDisconnectedMeasureStopsImmediately() {
        val page = ReadingPosition()
        page.remember(4000)
        page.restoreMark(ImageMark(3, 99, 0.25))
        page.observe(4000f)
        assertEquals(true, page.atTarget)
        assertNull(page.nextAttempt(0))
        assertEquals(false, page.pending)
    }
}
