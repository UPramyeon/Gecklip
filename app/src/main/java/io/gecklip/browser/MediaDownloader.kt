package io.gecklip.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class ActiveMediaDownload(
    val title: String,
    val isPrivate: Boolean,
    @Volatile var status: String,
    val cancel: () -> Unit
)

/**
 * Downloads direct videos, images, and non-encrypted HLS (.m3u8) streams through GeckoWebExecutor
 * so browser cookies, Referer/Origin headers, and SNI bypass apply.
 */
internal class MediaDownloader(
    private val activity: AppCompatActivity,
    runtime: GeckoRuntime,
    private val externalDownloads: ExternalDownloadHelper,
    private val dialogBuilder: () -> AlertDialog.Builder,
    private val requestLegacyStorage: (() -> Unit) -> Boolean,
    private val onSaved: (fileName: String, isPrivate: Boolean) -> Unit
) {
    private val webExecutor = GeckoWebExecutor(runtime)
    private val workers = Executors.newFixedThreadPool(2)
    private val segmentWorkers = Executors.newFixedThreadPool(HLS_PREFETCH)
    private val thumbLock = Any()
    private var thumbWorkers: ExecutorService? = null
    private val activeThumbLoaders = CopyOnWriteArrayList<ThumbnailLoader>()
    private val activeDownloads = CopyOnWriteArrayList<ActiveMediaDownload>()

    fun activeDownloadsFor(isPrivate: Boolean): List<ActiveMediaDownload> =
        activeDownloads.filter { it.isPrivate == isPrivate }

    fun cancelAll() {
        activeDownloads.forEach { it.cancel() }
    }

    private fun str(id: Int, vararg args: Any): String =
        if (args.isEmpty()) activity.getString(id) else activity.getString(id, *args)

    private fun plurals(id: Int, count: Int, vararg args: Any): String =
        activity.resources.getQuantityString(id, count, *args)

    fun start(item: DetectedMedia, pageTitle: String, isPrivate: Boolean) {
        if (!UrlPolicy.https(item.url)) {
            toast(str(R.string.media_video_https_only))
            return
        }
        if (MediaRules.isDashUrl(item.url)) {
            toast(str(R.string.media_dash_unsupported))
            return
        }
        if (!requestLegacyStorage { start(item, pageTitle, isPrivate) }) return
        if (item.isHlsStream) startHls(item, pageTitle, isPrivate)
        else startDirect(item, pageTitle, isPrivate)
    }

    fun downloadFile(url: String, referer: String, rawFileName: String, isPrivate: Boolean) {
        if (!UrlPolicy.https(url)) {
            toast(str(R.string.dl_https_only))
            return
        }
        if (!requestLegacyStorage { downloadFile(url, referer, rawFileName, isPrivate) }) return
        val safeName = UrlPolicy.downloadName(rawFileName)
        val canceled = AtomicBoolean(false)
        val activeStreams = ConcurrentHashMap.newKeySet<InputStream>()
        val activeLatches = ConcurrentHashMap.newKeySet<CountDownLatch>()
        val cancelAction: () -> Unit = { cancelTransfer(canceled, activeStreams, activeLatches) }
        val connecting = str(R.string.dl_connecting)
        val handle = ActiveMediaDownload(safeName, isPrivate, connecting, cancelAction)
        activeDownloads.add(handle)
        val progress = showProgress(str(R.string.dl_saving_file), connecting, cancelAction)
        workers.execute {
            val result = runCatching {
                val resp = fetchBlocking(url, referer, isPrivate, 30_000L, canceled, activeLatches)
                val body = resp.body ?: error(str(R.string.dl_err_no_body))
                activeStreams.add(body)
                if (canceled.get()) {
                    runCatching { body.close() }
                    error("canceled")
                }
                try {
                    if (!UrlPolicy.https(resp.uri) || resp.statusCode !in 200..299) {
                        error("HTTP ${resp.statusCode}")
                    }
                    val mime = headerIgnoreCase(resp.headers, "content-type")
                        ?.substringBefore(";")?.trim()?.takeIf { it.isNotBlank() }
                        ?: "application/octet-stream"
                    val totalBytes = headerIgnoreCase(resp.headers, "content-length")?.toLongOrNull() ?: -1L
                    resp.setReadTimeoutMillis(60_000L)
                    externalDownloads.writeToDownloads(safeName, mime) { out ->
                        streamWithProgress(body, out, totalBytes, canceled) { msg ->
                            handle.status = msg
                            updateProgress(progress, msg)
                        }
                    }
                } finally {
                    activeStreams.remove(body)
                    runCatching { body.close() }
                }
            }
            activeDownloads.remove(handle)
            finishDownload(progress, result, canceled.get(), isPrivate)
        }
    }

    fun downloadImage(url: String, referer: String, rawFileName: String, isPrivate: Boolean) {
        if (!UrlPolicy.https(url)) {
            toast(str(R.string.dl_image_https_only))
            return
        }
        if (!requestLegacyStorage { downloadImage(url, referer, rawFileName, isPrivate) }) return
        val canceled = AtomicBoolean(false)
        val activeStreams = ConcurrentHashMap.newKeySet<InputStream>()
        val activeLatches = ConcurrentHashMap.newKeySet<CountDownLatch>()
        val handle = ActiveMediaDownload(rawFileName.ifBlank { str(R.string.ctx_save_image) }, isPrivate, str(R.string.dl_saving)) {
            cancelTransfer(canceled, activeStreams, activeLatches)
        }
        activeDownloads.add(handle)
        toast(str(R.string.dl_saving_image))
        workers.execute {
            val result = runCatching {
                saveSingleImage(url, referer, rawFileName, isPrivate, canceled, activeStreams, activeLatches)
            }
            activeDownloads.remove(handle)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                when {
                    canceled.get() -> toast(str(R.string.dl_image_canceled))
                    result.isSuccess -> {
                        val finalName = result.getOrThrow()
                        onSaved(finalName, isPrivate)
                        toast(str(R.string.dl_saved, finalName))
                    }
                    else -> {
                        val reason = result.exceptionOrNull()?.message?.take(60).orEmpty()
                        toast(if (reason.isNotBlank()) str(R.string.dl_image_failed_reason, reason) else str(R.string.dl_image_failed))
                    }
                }
            }
        }
    }

    fun downloadImages(items: List<DetectedMedia>, isPrivate: Boolean) {
        val valid = items.filter { UrlPolicy.https(it.url) }
        if (valid.isEmpty()) {
            toast(str(R.string.dl_no_https_images))
            return
        }
        if (!requestLegacyStorage { downloadImages(valid, isPrivate) }) return
        val total = valid.size
        val canceled = AtomicBoolean(false)
        val activeStreams = ConcurrentHashMap.newKeySet<InputStream>()
        val activeLatches = ConcurrentHashMap.newKeySet<CountDownLatch>()
        val cancelAction: () -> Unit = { cancelTransfer(canceled, activeStreams, activeLatches) }
        val initStatus = str(R.string.dl_batch_progress, 0, total)
        val handle = ActiveMediaDownload(plurals(R.plurals.dl_images_count_title, total, total), isPrivate, initStatus, cancelAction)
        activeDownloads.add(handle)
        val progress = showProgress(str(R.string.dl_saving_images_batch), initStatus, cancelAction)
        workers.execute {
            var saved = 0
            var failed = 0
            for (index in valid.indices) {
                if (canceled.get()) break
                val item = valid[index]
                val msg = str(R.string.dl_batch_progress, index + 1, total)
                handle.status = msg
                updateProgress(progress, msg)
                val res = runCatching {
                    saveSingleImage(
                        url = item.url,
                        referer = item.referer,
                        rawFileName = MediaRules.guessImageFileName(item.url, item.mime, index + 1),
                        isPrivate = isPrivate,
                        canceled = canceled,
                        activeStreams = activeStreams,
                        activeLatches = activeLatches
                    )
                }
                if (res.isSuccess) {
                    saved++
                    val finalName = res.getOrThrow()
                    activity.runOnUiThread {
                        if (!activity.isDestroyed) onSaved(finalName, isPrivate)
                    }
                } else if (!canceled.get()) {
                    failed++
                }
            }
            activeDownloads.remove(handle)
            activity.runOnUiThread {
                if (!activity.isDestroyed && progress.isShowing) runCatching { progress.dismiss() }
                if (activity.isDestroyed) return@runOnUiThread
                val summary = when {
                    canceled.get() -> if (saved > 0) str(R.string.dl_image_canceled_partial, saved) else str(R.string.dl_image_canceled)
                    saved == 0 -> str(R.string.dl_image_failed)
                    failed == 0 -> plurals(R.plurals.dl_images_done, saved, saved)
                    else -> plurals(R.plurals.dl_images_partial, saved, saved, failed)
                }
                toast(summary)
            }
        }
    }

    private fun saveSingleImage(
        url: String,
        referer: String,
        rawFileName: String,
        isPrivate: Boolean,
        canceled: AtomicBoolean,
        activeStreams: MutableSet<InputStream>,
        activeLatches: MutableSet<CountDownLatch>
    ): String {
        val resp = fetchBlocking(url, referer, isPrivate, 25_000L, canceled, activeLatches)
        val body = resp.body ?: error(str(R.string.dl_err_no_body))
        activeStreams.add(body)
        if (canceled.get()) {
            runCatching { body.close() }
            throw PermanentSegmentException("canceled")
        }
        try {
            if (!UrlPolicy.https(resp.uri) || resp.statusCode !in 200..299) {
                error("HTTP ${resp.statusCode}")
            }
            val rawMime = MediaRules.normalizeMime(headerIgnoreCase(resp.headers, "content-type"))
            val mime = when {
                rawMime.startsWith("image/") && rawMime != "image/svg+xml" &&
                    rawMime != "image/x-icon" && rawMime != "image/vnd.microsoft.icon" -> rawMime
                (rawMime.isEmpty() || rawMime == "application/octet-stream") &&
                    MediaRules.cleanPath(resp.uri).let { p ->
                        p.endsWith(".jpg") || p.endsWith(".jpeg") || p.endsWith(".png") ||
                            p.endsWith(".webp") || p.endsWith(".gif") || p.endsWith(".avif") || p.endsWith(".bmp")
                    } -> when (MediaRules.guessImageExtension(resp.uri, "")) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "gif" -> "image/gif"
                        "avif" -> "image/avif"
                        "bmp" -> "image/bmp"
                        else -> "image/jpeg"
                    }
                else -> error(str(R.string.dl_err_not_image))
            }
            val safeName = resolveImageFileName(rawFileName, mime)
            resp.setReadTimeoutMillis(30_000L)
            return externalDownloads.writeToDownloads(safeName, mime) { out ->
                val buf = ByteArray(64 * 1024)
                var copied = 0L
                while (true) {
                    if (canceled.get()) throw PermanentSegmentException("canceled")
                    val n = body.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        copied += n
                        if (copied > MAX_IMAGE_BYTES) error(str(R.string.dl_err_image_too_large))
                        out.write(buf, 0, n)
                    }
                }
                if (copied == 0L) error(str(R.string.dl_err_empty_image))
            }
        } finally {
            activeStreams.remove(body)
            runCatching { body.close() }
        }
    }

    private fun resolveImageFileName(rawFileName: String, mime: String): String {
        UrlPolicy.mediaName(rawFileName)?.let { return it }
        val ext = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/avif" -> "avif"
            "image/bmp" -> "bmp"
            else -> "jpg"
        }
        val base = UrlPolicy.downloadName(rawFileName).substringBeforeLast('.').ifBlank { "image_${System.currentTimeMillis()}" }
        return UrlPolicy.mediaName("$base.$ext") ?: "image_${System.currentTimeMillis()}.$ext"
    }

    private fun startDirect(item: DetectedMedia, pageTitle: String, isPrivate: Boolean) {
        val canceled = AtomicBoolean(false)
        val activeStreams = ConcurrentHashMap.newKeySet<InputStream>()
        val activeLatches = ConcurrentHashMap.newKeySet<CountDownLatch>()
        val label = pageTitle.ifBlank { str(R.string.ctx_save_video) }
        val cancelAction: () -> Unit = { cancelTransfer(canceled, activeStreams, activeLatches) }
        val connecting = str(R.string.dl_connecting)
        val handle = ActiveMediaDownload(label, isPrivate, connecting, cancelAction)
        activeDownloads.add(handle)
        val progress = showProgress(str(R.string.dl_saving_video), connecting, cancelAction)
        workers.execute {
            val result = runCatching {
                val resp = fetchBlocking(item.url, item.referer, isPrivate, 30_000L, canceled, activeLatches)
                val body = resp.body ?: error(str(R.string.dl_err_no_body))
                activeStreams.add(body)
                if (canceled.get()) {
                    runCatching { body.close() }
                    error("canceled")
                }
                try {
                    if (!UrlPolicy.https(resp.uri) || resp.statusCode !in 200..299) {
                        error("HTTP ${resp.statusCode}")
                    }
                    val respContentType = headerIgnoreCase(resp.headers, "content-type")
                    if (MediaRules.isRejectedMediaMime(respContentType)) {
                        error(str(R.string.dl_err_not_video, MediaRules.normalizeMime(respContentType)))
                    }
                    val contentType = respContentType ?: item.mime
                    val ext = MediaRules.guessExtension(resp.uri, contentType)
                    if (ext == "ts") error(str(R.string.dl_err_playlist_resp))
                    val fileName = MediaRules.buildFileName(pageTitle, resp.uri, ext)
                    val mime = MediaRules.extensionMime(ext)
                    val totalBytes = headerIgnoreCase(resp.headers, "content-length")?.toLongOrNull() ?: item.size
                    resp.setReadTimeoutMillis(60_000L)
                    externalDownloads.writeToDownloads(fileName, mime) { out ->
                        streamWithProgress(body, out, totalBytes, canceled) { msg ->
                            handle.status = msg
                            updateProgress(progress, msg)
                        }
                    }
                } finally {
                    activeStreams.remove(body)
                    runCatching { body.close() }
                }
            }
            activeDownloads.remove(handle)
            finishDownload(progress, result, canceled.get(), isPrivate)
        }
    }

    private fun streamWithProgress(
        body: InputStream,
        out: java.io.OutputStream,
        totalBytes: Long,
        canceled: AtomicBoolean,
        onStatus: (String) -> Unit
    ) {
        val buf = ByteArray(64 * 1024)
        var copied = 0L
        var lastUi = 0L
        while (true) {
            if (canceled.get()) error("canceled")
            val n = body.read(buf)
            if (n < 0) break
            if (n > 0) {
                out.write(buf, 0, n)
                copied += n
                val now = System.currentTimeMillis()
                if (now - lastUi > 300L) {
                    lastUi = now
                    val msg = if (totalBytes > 0) {
                        val pct = ((copied * 100L) / totalBytes).coerceIn(0, 100)
                        "$pct% · ${formatDownloadSize(copied)} / ${formatDownloadSize(totalBytes)}"
                    } else {
                        formatDownloadSize(copied)
                    }
                    onStatus(msg)
                }
            }
        }
        if (copied == 0L) error(str(R.string.dl_err_empty))
    }

    private fun startHls(item: DetectedMedia, pageTitle: String, isPrivate: Boolean) {
        toast(str(R.string.dl_hls_checking))
        workers.execute {
            val parsedResult = runCatching {
                val (resolvedUrl, text) = fetchText(item.url, item.referer, isPrivate)
                MediaRules.parseHlsPlaylist(resolvedUrl, text)
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                parsedResult.onFailure {
                    toast(str(R.string.dl_hls_load_failed))
                }.onSuccess { playlist ->
                    if (playlist.encrypted) {
                        toast(str(R.string.dl_hls_encrypted))
                        return@onSuccess
                    }
                    if (playlist.isMaster) {
                        val labels = playlist.variants.map { v ->
                            val res = v.resolution.ifBlank { str(R.string.dl_hls_quality) }
                            val mbps = if (v.bandwidth > 0) " (${String.format("%.1f", v.bandwidth / 1_000_000.0)} Mbps)" else ""
                            res + mbps
                        }.toTypedArray()
                        dialogBuilder()
                            .setTitle(if (playlist.separateAudio) R.string.dl_hls_pick_quality_no_audio else R.string.dl_hls_pick_quality)
                            .setItems(labels) { _, which ->
                                val picked = playlist.variants[which]
                                workers.execute {
                                    val subResult = runCatching {
                                        val (subUrl, subText) = fetchText(picked.url, item.referer, isPrivate)
                                        MediaRules.parseHlsPlaylist(subUrl, subText)
                                    }
                                    activity.runOnUiThread {
                                        if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                                        subResult.onFailure {
                                            toast(str(R.string.dl_hls_sub_load_failed))
                                        }.onSuccess { subPlaylist ->
                                            downloadHlsSegments(
                                                subPlaylist,
                                                item.referer,
                                                pageTitle,
                                                isPrivate,
                                                playlist.separateAudio || subPlaylist.separateAudio
                                            )
                                        }
                                    }
                                }
                            }
                            .setNegativeButton(R.string.action_cancel, null)
                            .show()
                    } else {
                        downloadHlsSegments(playlist, item.referer, pageTitle, isPrivate, playlist.separateAudio)
                    }
                }
            }
        }
    }

    private fun downloadHlsSegments(
        playlist: MediaRules.HlsPlaylist,
        referer: String,
        pageTitle: String,
        isPrivate: Boolean,
        separateAudio: Boolean
    ) {
        if (playlist.encrypted) {
            toast(str(R.string.dl_hls_encrypted))
            return
        }
        if (playlist.live) {
            toast(str(R.string.dl_hls_live))
            return
        }
        if (playlist.byteRange) {
            toast(str(R.string.dl_hls_byterange))
            return
        }
        if (playlist.truncated) {
            toast(str(R.string.dl_hls_too_long, MediaRules.MAX_HLS_SEGMENTS))
            return
        }
        if (playlist.hasInvalidSegment) {
            toast(str(R.string.dl_hls_insecure_seg))
            return
        }
        if (playlist.segments.isEmpty()) {
            toast(str(R.string.dl_hls_no_segments))
            return
        }
        if (separateAudio) {
            toast(str(R.string.dl_hls_separate_audio_note))
        }
        val isFmp4 = playlist.initSegmentUrl != null
        val ext = if (isFmp4) "mp4" else "ts"
        val fileName = MediaRules.buildFileName(pageTitle, playlist.segments.first(), ext)
        val mime = MediaRules.extensionMime(ext)
        val allUrls = buildList {
            playlist.initSegmentUrl?.let { add(it) }
            addAll(playlist.segments)
        }
        val total = allUrls.size
        val canceled = AtomicBoolean(false)
        val activeStreams = ConcurrentHashMap.newKeySet<InputStream>()
        val activeLatches = ConcurrentHashMap.newKeySet<CountDownLatch>()
        val activeFutures = ConcurrentHashMap.newKeySet<Future<*>>()
        val cancelAction: () -> Unit = { cancelTransfer(canceled, activeStreams, activeLatches, activeFutures) }
        val initSeg = str(R.string.dl_segments_progress, 0, total)
        val handle = ActiveMediaDownload(fileName, isPrivate, initSeg, cancelAction)
        activeDownloads.add(handle)
        val progress = showProgress(str(R.string.dl_saving_stream), initSeg, cancelAction)

        workers.execute {
            val pending = ArrayDeque<Future<ByteArrayOutputStream>>()
            val result = runCatching {
                externalDownloads.writeToDownloads(fileName, mime) { out ->
                    var nextToSubmit = 0
                    fun enqueueMore() {
                        while (nextToSubmit < total && pending.size < HLS_PREFETCH && !canceled.get()) {
                            val segUrl = allUrls[nextToSubmit++]
                            val future = segmentWorkers.submit(Callable {
                                fetchSegmentWithRetry(segUrl, referer, isPrivate, canceled, activeStreams, activeLatches)
                            })
                            activeFutures.add(future)
                            pending.addLast(future)
                        }
                    }

                    enqueueMore()
                    for (index in 0 until total) {
                        if (canceled.get()) error("canceled")
                        val future = pending.removeFirst()
                        val segBuffer = try {
                            future.get()
                        } finally {
                            activeFutures.remove(future)
                        }
                        enqueueMore()
                        segBuffer.writeTo(out)
                        if (index == 0 || (index + 1) % 3 == 0 || index == total - 1) {
                            val msg = str(R.string.dl_segments_progress, index + 1, total)
                            handle.status = msg
                            updateProgress(progress, msg)
                        }
                    }
                }
            }
            while (pending.isNotEmpty()) {
                val future = pending.removeFirst()
                activeFutures.remove(future)
                future.cancel(true)
            }
            activeDownloads.remove(handle)
            finishDownload(progress, result, canceled.get(), isPrivate)
        }
    }

    private class PermanentSegmentException(message: String) : IllegalStateException(message)

    private fun fetchSegmentWithRetry(
        url: String,
        referer: String,
        isPrivate: Boolean,
        canceled: AtomicBoolean,
        activeStreams: MutableSet<InputStream>,
        activeLatches: MutableSet<CountDownLatch>
    ): ByteArrayOutputStream {
        var lastError: Exception? = null
        for (attempt in 0..HLS_SEGMENT_RETRIES) {
            if (canceled.get()) throw PermanentSegmentException("canceled")
            try {
                val resp = fetchBlocking(url, referer, isPrivate, 25_000L, canceled, activeLatches)
                val body = resp.body ?: error(str(R.string.dl_err_seg_no_body))
                activeStreams.add(body)
                if (canceled.get()) {
                    runCatching { body.close() }
                    throw PermanentSegmentException("canceled")
                }
                try {
                    if (!UrlPolicy.https(resp.uri)) {
                        throw PermanentSegmentException(str(R.string.dl_err_seg_insecure))
                    }
                    if (resp.statusCode in 400..499) {
                        throw PermanentSegmentException("HTTP ${resp.statusCode}")
                    }
                    if (resp.statusCode !in 200..299) {
                        error("HTTP ${resp.statusCode}")
                    }
                    val respMime = headerIgnoreCase(resp.headers, "content-type")
                    if (MediaRules.isRejectedMediaMime(respMime)) {
                        throw PermanentSegmentException(str(R.string.dl_err_seg_not_video))
                    }
                    resp.setReadTimeoutMillis(30_000L)
                    val baos = ByteArrayOutputStream(256 * 1024)
                    val buf = ByteArray(64 * 1024)
                    var segBytes = 0L
                    while (true) {
                        if (canceled.get()) throw PermanentSegmentException("canceled")
                        val n = body.read(buf)
                        if (n < 0) break
                        if (n > 0) {
                            segBytes += n
                            if (segBytes > MAX_SEGMENT_BYTES) {
                                throw PermanentSegmentException(str(R.string.dl_err_seg_too_large))
                            }
                            baos.write(buf, 0, n)
                        }
                    }
                    if (segBytes == 0L) error(str(R.string.dl_err_seg_empty))
                    return baos
                } finally {
                    activeStreams.remove(body)
                    runCatching { body.close() }
                }
            } catch (e: PermanentSegmentException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (canceled.get() || attempt == HLS_SEGMENT_RETRIES) throw e
                try {
                    Thread.sleep(300L * (attempt + 1))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
        throw lastError ?: IllegalStateException("segment failed")
    }

    private fun fetchText(url: String, referer: String, isPrivate: Boolean): Pair<String, String> {
        val resp = fetchBlocking(url, referer, isPrivate, 20_000L)
        val body = resp.body ?: error(str(R.string.dl_err_no_body))
        try {
            if (!UrlPolicy.https(resp.uri) || resp.statusCode !in 200..299) {
                error("HTTP ${resp.statusCode}")
            }
            resp.setReadTimeoutMillis(20_000L)
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = body.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_PLAYLIST_BYTES) error(str(R.string.dl_err_playlist_too_large))
                baos.write(buf, 0, n)
            }
            return resp.uri to baos.toString(StandardCharsets.UTF_8.name())
        } finally {
            runCatching { body.close() }
        }
    }

    private fun fetchBlocking(
        url: String,
        referer: String,
        isPrivate: Boolean,
        timeoutMs: Long,
        canceled: AtomicBoolean? = null,
        activeLatches: MutableSet<CountDownLatch>? = null
    ): WebResponse {
        if (canceled?.get() == true) throw PermanentSegmentException("canceled")
        val builder = WebRequest.Builder(url).method("GET")
        if (UrlPolicy.https(referer)) {
            builder.referrer(referer)
            MediaRules.originOf(referer)?.let { builder.header("Origin", it) }
        }
        val req = builder.build()
        val flags = if (isPrivate) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
        val timedOut = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        activeLatches?.add(latch)
        if (canceled?.get() == true) {
            activeLatches?.remove(latch)
            throw PermanentSegmentException("canceled")
        }
        var ok: WebResponse? = null
        var err: Throwable? = null
        try {
            activity.runOnUiThread {
                if (activity.isDestroyed || timedOut.get() || canceled?.get() == true) {
                    err = IllegalStateException("canceled")
                    latch.countDown()
                    return@runOnUiThread
                }
                try {
                    webExecutor.fetch(req, flags).accept(
                        { response ->
                            if (timedOut.get() || canceled?.get() == true) {
                                response?.body?.let { body ->
                                    Thread { runCatching { body.close() } }.start()
                                }
                            } else {
                                ok = response
                                latch.countDown()
                            }
                        },
                        { error ->
                            err = error
                            latch.countDown()
                        }
                    )
                } catch (t: Throwable) {
                    err = t
                    latch.countDown()
                }
            }
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                timedOut.set(true)
                error(str(R.string.dl_err_timeout))
            }
            if (canceled?.get() == true) {
                timedOut.set(true)
                ok?.body?.let { body -> Thread { runCatching { body.close() } }.start() }
                throw PermanentSegmentException("canceled")
            }
            err?.let { throw it }
            return ok ?: error(str(R.string.dl_err_empty))
        } finally {
            activeLatches?.remove(latch)
        }
    }

    private fun cancelTransfer(
        canceled: AtomicBoolean,
        activeStreams: MutableSet<InputStream>,
        activeLatches: MutableSet<CountDownLatch>,
        activeFutures: MutableSet<Future<*>>? = null
    ) {
        canceled.set(true)
        val latches = activeLatches.toList()
        activeLatches.clear()
        latches.forEach { it.countDown() }
        if (activeFutures != null) {
            val futures = activeFutures.toList()
            activeFutures.clear()
            futures.forEach { it.cancel(true) }
        }
        val open = activeStreams.toList()
        activeStreams.clear()
        if (open.isNotEmpty()) {
            Thread { open.forEach { runCatching { it.close() } } }.start()
        }
    }

    private fun showProgress(
        title: String,
        initialMsg: String,
        onCancel: () -> Unit
    ): AlertDialog {
        return dialogBuilder()
            .setTitle(title)
            .setMessage(initialMsg)
            .setCancelable(true)
            .setPositiveButton(R.string.action_hide, null)
            .setNegativeButton(R.string.action_cancel) { _, _ -> onCancel() }
            .show()
    }

    private fun updateProgress(dialog: AlertDialog, msg: String) {
        activity.runOnUiThread {
            if (!activity.isDestroyed && dialog.isShowing) {
                dialog.setMessage(msg)
            }
        }
    }

    private fun finishDownload(dialog: AlertDialog, result: Result<String>, canceled: Boolean, isPrivate: Boolean) {
        activity.runOnUiThread {
            if (!activity.isDestroyed && dialog.isShowing) runCatching { dialog.dismiss() }
            if (activity.isDestroyed) return@runOnUiThread
            when {
                canceled -> toast(str(R.string.dl_canceled))
                result.isSuccess -> {
                    val fileName = result.getOrThrow()
                    onSaved(fileName, isPrivate)
                    toast(str(R.string.dl_saved, fileName))
                }
                else -> {
                    val reason = result.exceptionOrNull()?.message?.take(60).orEmpty()
                    toast(if (reason.isNotBlank()) str(R.string.dl_failed_reason, reason) else str(R.string.dl_failed))
                }
            }
        }
    }

    fun newThumbnailLoader(isPrivate: Boolean): ThumbnailLoader {
        val loader = ThumbnailLoader(isPrivate)
        activeThumbLoaders.add(loader)
        return loader
    }

    internal inner class ThumbnailLoader(private val isPrivate: Boolean) {
        private val canceled = AtomicBoolean(false)
        private val activeStreams = ConcurrentHashMap.newKeySet<InputStream>()
        private val activeLatches = ConcurrentHashMap.newKeySet<CountDownLatch>()
        private val views = CopyOnWriteArrayList<ImageView>()
        private val bitmaps = CopyOnWriteArrayList<Bitmap>()

        fun bind(url: String, referer: String, target: ImageView) {
            if (canceled.get() || !UrlPolicy.https(url)) return
            views.add(target)
            val pool = synchronized(thumbLock) {
                thumbWorkers ?: Executors.newFixedThreadPool(2).also { thumbWorkers = it }
            }
            runCatching {
                pool.execute {
                    if (canceled.get() || activity.isDestroyed) return@execute
                    val bmp = runCatching {
                        fetchThumbnail(url, referer, isPrivate, canceled, activeStreams, activeLatches)
                    }.getOrNull() ?: return@execute
                    if (canceled.get() || activity.isDestroyed) {
                        bmp.recycle()
                        return@execute
                    }
                    bitmaps.add(bmp)
                    activity.runOnUiThread {
                        if (canceled.get() || activity.isDestroyed) {
                            if (bitmaps.remove(bmp)) bmp.recycle()
                            return@runOnUiThread
                        }
                        target.setImageBitmap(bmp)
                    }
                }
            }
        }

        fun close() {
            if (!canceled.compareAndSet(false, true)) return
            activeThumbLoaders.remove(this)
            cancelTransfer(canceled, activeStreams, activeLatches)
            val boundViews = views.toList()
            views.clear()
            val ownedBitmaps = bitmaps.toList()
            bitmaps.clear()
            activity.runOnUiThread {
                boundViews.forEach { it.setImageDrawable(null) }
                ownedBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    private fun fetchThumbnail(
        url: String,
        referer: String,
        isPrivate: Boolean,
        canceled: AtomicBoolean,
        activeStreams: MutableSet<InputStream>,
        activeLatches: MutableSet<CountDownLatch>
    ): Bitmap? {
        val resp = fetchBlocking(url, referer, isPrivate, 10_000L, canceled, activeLatches)
        val body = resp.body ?: return null
        activeStreams.add(body)
        if (canceled.get()) {
            runCatching { body.close() }
            return null
        }
        try {
            if (!UrlPolicy.https(resp.uri) || resp.statusCode !in 200..299) return null
            val rawMime = MediaRules.normalizeMime(headerIgnoreCase(resp.headers, "content-type"))
            if (rawMime == "image/svg+xml" || rawMime == "image/x-icon" || rawMime == "image/vnd.microsoft.icon") return null
            if (rawMime.isNotEmpty() && !rawMime.startsWith("image/") && rawMime != "application/octet-stream") return null
            val declaredLen = headerIgnoreCase(resp.headers, "content-length")?.toLongOrNull() ?: -1L
            if (declaredLen > MAX_THUMB_BYTES) return null
            resp.setReadTimeoutMillis(10_000L)
            val baos = ByteArrayOutputStream(32 * 1024)
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                if (canceled.get()) return null
                val n = body.read(buf)
                if (n < 0) break
                if (n > 0) {
                    total += n
                    if (total > MAX_THUMB_BYTES) return null
                    baos.write(buf, 0, n)
                }
            }
            if (total == 0) return null
            val bytes = baos.toByteArray()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = MediaRules.computeSampleSize(bounds.outWidth, bounds.outHeight, THUMB_TARGET_PX)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } finally {
            activeStreams.remove(body)
            runCatching { body.close() }
        }
    }

    private fun toast(msg: String) {
        activity.runOnUiThread {
            if (!activity.isDestroyed) Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun shutdown() {
        cancelAll()
        activeDownloads.clear()
        activeThumbLoaders.toList().forEach { it.close() }
        workers.shutdownNow()
        segmentWorkers.shutdownNow()
        synchronized(thumbLock) { thumbWorkers?.shutdownNow() }
    }

    companion object {
        private const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024
        private const val MAX_IMAGE_BYTES = 50L * 1024L * 1024L
        private const val MAX_THUMB_BYTES = 4 * 1024 * 1024
        private const val THUMB_TARGET_PX = 128
        private const val MAX_SEGMENT_BYTES = 64L * 1024L * 1024L
        private const val HLS_PREFETCH = 3
        private const val HLS_SEGMENT_RETRIES = 2
    }
}
