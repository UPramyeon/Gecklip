package io.gecklip.browser

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

internal fun formatDownloadSize(bytes: Long): String {
    if (bytes < 0) return "—"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(java.util.Locale.getDefault(), "%.1f MB", mb)
    } else {
        String.format(java.util.Locale.getDefault(), "%.0f KB", bytes / 1024.0)
    }
}

internal class DownloadHistory(
    private val activity: Activity,
    private val store: BrowserStore,
    private val sheets: BrowserSheets,
    private val secureDialog: () -> AlertDialog.Builder
) {
    fun show(activeItems: List<ActiveMediaDownload>) {
        val records = store.getDownloads()
        val statusMap = statuses(records)

        val entries = buildList {
            for (dl in activeItems) {
                add(
                    SheetListEntry(
                        title = activity.getString(R.string.downloads_in_progress_title, dl.title),
                        subtitle = activity.getString(R.string.downloads_in_progress_sub, dl.status),
                        onClick = {
                            secureDialog()
                                .setTitle(R.string.downloads_cancel_title)
                                .setMessage(activity.getString(R.string.downloads_cancel_msg, dl.title))
                                .setPositiveButton(R.string.downloads_cancel_confirm) { _, _ -> dl.cancel() }
                                .setNegativeButton(R.string.downloads_keep_going, null)
                                .show()
                        }
                    )
                )
            }
            for (record in records) {
                val st = if (record.id == 0L) {
                    activity.getString(R.string.downloads_done_folder)
                } else {
                    statusMap[record.id] ?: activity.getString(R.string.downloads_missing)
                }
                add(
                    SheetListEntry(
                        title = record.fileName,
                        subtitle = st,
                        onClick = { openFolder(reportFailure = false) }
                    )
                )
            }
        }

        sheets.showListSheet(
            title = activity.getString(R.string.menu_downloads),
            emptyMessage = activity.getString(R.string.downloads_empty),
            entries = entries,
            headerActionLabel = if (records.isNotEmpty()) activity.getString(R.string.downloads_clear) else null,
            onHeaderAction = { sheet ->
                store.clearDownloads()
                sheet.dismiss()
                Toast.makeText(activity, R.string.downloads_cleared, Toast.LENGTH_SHORT).show()
            },
            footerActionLabel = activity.getString(R.string.downloads_open_folder),
            onFooterAction = { sheet ->
                sheet.dismiss()
                openFolder(reportFailure = true)
            }
        )
    }

    private fun openFolder(reportFailure: Boolean) {
        try {
            activity.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (_: Exception) {
            if (reportFailure) Toast.makeText(activity, R.string.downloads_open_folder_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun statuses(records: List<DownloadRecord>): Map<Long, String> {
        val ids = records.map { it.id }.filter { it > 0L }.toLongArray()
        if (ids.isEmpty()) return emptyMap()
        val statusMap = mutableMapOf<Long, String>()
        try {
            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(*ids)
            dm.query(query)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
                val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val downloadedIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                while (cursor.moveToNext()) {
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else -1
                    val downloaded = if (downloadedIdx >= 0) cursor.getLong(downloadedIdx) else 0L
                    val total = if (totalIdx >= 0) cursor.getLong(totalIdx) else -1L
                    val text = when (status) {
                        DownloadManager.STATUS_PENDING -> activity.getString(R.string.downloads_status_pending)
                        DownloadManager.STATUS_RUNNING -> {
                            if (total > 0) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                activity.getString(
                                    R.string.downloads_status_running_pct,
                                    pct,
                                    formatDownloadSize(downloaded),
                                    formatDownloadSize(total)
                                )
                            } else {
                                activity.getString(R.string.downloads_status_running, formatDownloadSize(downloaded))
                            }
                        }
                        DownloadManager.STATUS_PAUSED ->
                            activity.getString(R.string.downloads_status_paused, formatDownloadSize(downloaded))
                        DownloadManager.STATUS_SUCCESSFUL ->
                            activity.getString(
                                R.string.downloads_status_done,
                                formatDownloadSize(if (total > 0) total else downloaded)
                            )
                        DownloadManager.STATUS_FAILED -> activity.getString(R.string.downloads_status_failed)
                        else -> activity.getString(R.string.downloads_status_unknown)
                    }
                    statusMap[id] = text
                }
            }
        } catch (_: Exception) {
            // Keep local history available when the system download provider is unavailable.
        }
        return statusMap
    }
}
