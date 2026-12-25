package io.gecklip.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchEngineTest {
    @Test
    fun oldPreferencesKeepTheirSearchProviderAndUnknownKeysUseBrave() {
        assertEquals("https://search.naver.com/search.naver?query=", SearchEngine.fromKey("naver").prefix)
        assertEquals("https://duckduckgo.com/?q=", SearchEngine.fromKey("ddg").prefix)
        assertEquals("Google", SearchEngine.fromKey("google").label)
        assertEquals(SearchEngine.BRAVE, SearchEngine.fromKey(null))
        assertEquals(SearchEngine.BRAVE, SearchEngine.fromKey("unknown"))
    }
}
