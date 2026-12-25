package io.gecklip.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabMediaTest {
    private val page = "https://example.com/watch"
    private val video = "https://cdn.example.com/video.mp4"

    @Test
    fun repeatedDetectionUpdatesMetadataAndMovesToFrontWithinTenItemLimit() {
        val media = TabMedia()
        for (i in 0..10) media.record(DetectedMedia.fromUrl("$video?$i", page), page)
        val updated = DetectedMedia.fromUrl("$video?1", "http://invalid.example").copy(size = 1024L)
        media.record(updated, page)
        val items = media.items(page)
        assertEquals(updated.copy(referer = page), items.first())
        assertEquals(listOf(1) + (10 downTo 2), items.map { it.url.substringAfter('?').toInt() })
    }

    @Test
    fun playbackFallbackDoesNotReplaceDetectedMetadataOrPersistAfterPlayback() {
        val media = TabMedia()
        val detected = DetectedMedia.fromUrl(video, "https://example.com/embed").copy(size = 99L)
        media.record(detected, page)
        media.playingUrl = video
        assertEquals(listOf(detected), media.items(page))
        media.playingUrl = "https://cdn.example.com/master.m3u8"
        assertTrue(media.items(page).first().isHlsStream)
        media.playingUrl = "http://example.com/unsafe.mp4"
        assertEquals(listOf(detected), media.items(page))
        media.playingUrl = null
        assertEquals(listOf(detected), media.items(page))
    }

    @Test
    fun clearingOneTabDoesNotAffectAnotherOrAnOpenList() {
        val first = TabMedia()
        val second = TabMedia()
        val item = DetectedMedia.fromUrl(video, page)
        first.record(item, page)
        assertTrue(second.items(page).isEmpty())
        second.record(item, page)
        val snapshot = first.items(page)
        first.clearDetections()
        assertTrue(first.items(page).isEmpty())
        assertEquals(listOf(item), snapshot)
        assertEquals(listOf(item), second.items(page))
    }

    @Test
    fun imagesAreTrackedSeparatelyUpToFortyWithoutEvictingVideos() {
        val media = TabMedia()
        val clip = DetectedMedia.fromUrl(video, page)
        media.record(clip, page)
        for (i in 1..45) {
            media.record(DetectedMedia("https://img.example.com/$i.webp", "image/webp", 50_000L, false, page, isImage = true), page)
        }
        assertEquals(listOf(clip), media.items(page))
        assertEquals(40, media.images().size)
        assertEquals("https://img.example.com/45.webp", media.images().first().url)
        media.clearDetections()
        assertTrue(media.images().isEmpty())
    }
}
