package io.gecklip.browser

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.URLUtil
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.Executors

internal class ExternalDownloadHelper(
    private val activity: AppCompatActivity,
    private val dialogBuilder: () -> AlertDialog.Builder,
    private val requestLegacyStorage: (() -> Unit) -> Boolean,
    private val onFallbackUrlDownload: (url: String, fileName: String, isPrivate: Boolean) -> Unit,
    private val onStreamDownloadSaved: (fileName: String, isPrivate: Boolean) -> Unit
) {
    private val executor = Executors.newFixedThreadPool(2)

    fun handleExternalResponse(response: WebResponse, isPrivate: Boolean) {
        val uri = response.uri
        if (!UrlPolicy.https(uri) || activity.isFinishing || activity.isDestroyed) {
            closeQuietly(response.body)
            return
        }
        val headers = response.headers
        val disposition = headerIgnoreCase(headers, "content-disposition")
        val contentType = headerIgnoreCase(headers, "content-type")
            ?.substringBefore(";")?.trim()?.takeIf { it.isNotBlank() }
        val guessed = URLUtil.guessFileName(uri, disposition, contentType)
        val fileName = UrlPolicy.downloadName(guessed)
        val host = Uri.parse(uri).host ?: uri
        val executable = UrlPolicy.isExecutableDownload(fileName)
        val body = response.body

        val msg = buildString {
            append(activity.getString(R.string.ext_dl_msg, fileName, host))
            if (isPrivate) append(activity.getString(R.string.ext_dl_private_warn))
            if (executable) append(activity.getString(R.string.ext_dl_exec_warn))
        }

        var accepted = false
        dialogBuilder()
            .setTitle(R.string.ext_dl_title)
            .setMessage(msg)
            .setPositiveButton(R.string.action_save) { _, _ ->
                accepted = true
                if (body != null) {
                    saveResponseStream(body, uri, fileName, contentType ?: "application/octet-stream", isPrivate)
                } else {
                    onFallbackUrlDownload(uri, fileName, isPrivate)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .setOnDismissListener {
                if (!accepted) closeQuietly(body)
            }
            .show()
    }

    private fun saveResponseStream(
        stream: InputStream,
        sourceUrl: String,
        fileName: String,
        mimeType: String,
        isPrivate: Boolean
    ) {
        if (!requestLegacyStorage { onFallbackUrlDownload(sourceUrl, fileName, isPrivate) }) {
            closeQuietly(stream)
            return
        }
        Toast.makeText(activity, activity.getString(R.string.ext_dl_started, fileName), Toast.LENGTH_SHORT).show()
        executor.execute {
            val savedName = runCatching {
                stream.use { input ->
                    writeToDownloads(fileName, mimeType) { output ->
                        copyStream(input, output)
                    }
                }
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                savedName.onSuccess { finalName ->
                    onStreamDownloadSaved(finalName, isPrivate)
                    Toast.makeText(activity, activity.getString(R.string.dl_saved, finalName), Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(activity, R.string.ext_dl_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Writes to Downloads (MediaStore on Q+, public dir on P-) and deletes partial output on error. */
    fun writeToDownloads(
        fileName: String,
        mimeType: String,
        write: (java.io.OutputStream) -> Unit
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = activity.contentResolver
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed")
            try {
                resolver.openOutputStream(itemUri)?.use { output ->
                    write(output)
                    output.flush()
                } ?: error("OutputStream unavailable")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                return fileName
            } catch (e: Exception) {
                resolver.delete(itemUri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val target = reserveUniqueFile(dir, fileName)
            try {
                FileOutputStream(target).use { output ->
                    write(output)
                    output.flush()
                }
                return target.name
            } catch (e: Exception) {
                target.delete()
                throw e
            }
        }
    }

    // Atomically claims a filename via createNewFile() so concurrent downloads cannot overwrite each other.
    private fun reserveUniqueFile(dir: File, name: String): File {
        val initial = File(dir, name)
        if (runCatching { initial.createNewFile() }.getOrDefault(false)) return initial
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1..999) {
            val candidate = File(dir, "$base ($i)$ext")
            if (runCatching { candidate.createNewFile() }.getOrDefault(false)) return candidate
        }
        val fallback = File(dir, "${base}_${System.currentTimeMillis()}$ext")
        fallback.createNewFile()
        return fallback
    }

    private fun copyStream(input: InputStream, output: java.io.OutputStream) {
        val buf = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            if (read > 0) output.write(buf, 0, read)
        }
        output.flush()
    }

    private fun closeQuietly(stream: InputStream?) {
        if (stream == null) return
        executor.execute { runCatching { stream.close() } }
    }

    fun shutdown() {
        executor.shutdown()
    }
}

internal fun headerIgnoreCase(headers: Map<String, String>, target: String): String? =
    headers.entries.firstOrNull { it.key.equals(target, ignoreCase = true) }?.value
