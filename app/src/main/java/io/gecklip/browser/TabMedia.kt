package io.gecklip.browser

internal data class DetectedMedia(
    val url: String,
    val mime: String,
    val size: Long,
    val isHls: Boolean,
    val referer: String,
    val isImage: Boolean = false
) {
    val isHlsStream: Boolean
        get() = !isImage && (isHls || MediaRules.isHlsMime(mime) || MediaRules.isHlsUrl(url))

    companion object {
        fun fromUrl(url: String, referer: String): DetectedMedia {
            val hls = MediaRules.isHlsUrl(url)
            val mime = if (hls) "application/vnd.apple.mpegurl" else "video/mp4"
            return DetectedMedia(url, mime, -1L, hls, referer)
        }
    }
}

internal class TabMedia {
    var playingUrl: String? = null
    private val detections = mutableListOf<DetectedMedia>()
    private val imageDetections = mutableListOf<DetectedMedia>()

    fun clearDetections() {
        detections.clear()
        imageDetections.clear()
    }

    fun record(item: DetectedMedia, pageUrl: String) {
        val normalized = if (UrlPolicy.https(item.referer)) item else item.copy(referer = pageUrl)
        val bucket = if (item.isImage) imageDetections else detections
        val limit = if (item.isImage) 40 else 10
        bucket.removeAll { it.url == item.url }
        bucket.add(0, normalized)
        if (bucket.size > limit) bucket.removeAt(bucket.lastIndex)
    }

    fun items(pageUrl: String): List<DetectedMedia> = buildList {
        val src = playingUrl
        if (src != null && UrlPolicy.https(src) && detections.none { it.url == src }) {
            add(DetectedMedia.fromUrl(src, pageUrl))
        }
        addAll(detections)
    }

    fun images(): List<DetectedMedia> = imageDetections.toList()
}
