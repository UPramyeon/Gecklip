package io.gecklip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClosedTabsTest {
    @Test
    fun privateTabsCannotAddOrConsumeHistoryAndSensitiveUrlsAreOmitted() {
        val history = ClosedTabs()
        history.record("https://example.org/public", 3L, false)
        history.record("https://example.org/private", 4L, true)
        history.record("https://example.org/?token=example", 5L, false)
        history.record("about:blank", 6L, false)
        assertNull(history.take(isPrivate = true))
        assertEquals(1, history.size)
        assertEquals("https://example.org/public" to 3L, history.take(isPrivate = false))
        assertNull(history.take(isPrivate = false))
    }

    @Test
    fun newestTenAreRestoredInReverseOrderAndClearingDropsTheRest() {
        val history = ClosedTabs()
        for (i in 1..11) history.record("https://example.org/$i", i.toLong(), false)
        assertEquals(10, history.size)
        for (i in 11 downTo 2) {
            assertEquals("https://example.org/$i" to i.toLong(), history.take(false))
        }
        assertNull(history.take(false))
        history.record("https://example.org/", 1L, false)
        history.clear()
        assertNull(history.take(false))
    }
}
