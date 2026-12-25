package io.gecklip.browser

import android.content.Context
import androidx.appcompat.app.AlertDialog

internal class BrowsingLibrary(
    private val context: Context,
    private val store: BrowserStore,
    private val tabManager: TabManager,
    private val sheets: BrowserSheets,
    private val secureDialog: () -> AlertDialog.Builder,
    private val openAddress: (String) -> Unit,
    private val notice: (String) -> Unit
) {
    fun showHistoryDialog() {
        val list = store.getHistory()
        val entries = list.map { item ->
            SheetListEntry(
                title = item.title,
                subtitle = item.url.removePrefix("https://"),
                onClick = { openAddress(item.url) }
            )
        }
        sheets.showListSheet(
            title = context.getString(R.string.menu_history),
            emptyMessage = context.getString(R.string.history_empty),
            entries = entries,
            headerActionLabel = if (entries.isNotEmpty()) context.getString(R.string.history_clear) else null,
            onHeaderAction = { sheet ->
                tabManager.clearClosed()
                store.clearHistoryAndPositions()
                sheet.dismiss()
                notice(context.getString(R.string.history_cleared))
            }
        )
    }

    fun toggleBookmark() {
        val selected = tabManager.active ?: return
        val url = selected.url
        if (!UrlPolicy.retain(url)) {
            notice(context.getString(R.string.bookmark_invalid_url))
            return
        }
        val added = store.toggleBookmark(selected.title, url)
        notice(context.getString(if (added) R.string.bookmark_added else R.string.bookmark_removed))
    }

    fun showBookmarksDialog() {
        val list = store.getBookmarks()
        val entries = list.mapIndexed { position, item ->
            SheetListEntry(
                title = item.title,
                subtitle = item.url.removePrefix("https://"),
                onClick = { openAddress(item.url) },
                onDelete = {
                    secureDialog()
                        .setTitle(R.string.bookmark_delete_title)
                        .setMessage(context.getString(R.string.bookmark_delete_msg, item.title))
                        .setPositiveButton(R.string.action_delete) { _, _ ->
                            store.removeBookmarkAt(position)
                            showBookmarksDialog()
                        }
                        .setNegativeButton(R.string.action_cancel) { _, _ -> showBookmarksDialog() }
                        .show()
                }
            )
        }
        val tab = tabManager.active
        val canSaveCurrent = tab != null && !tab.showHome && UrlPolicy.retain(tab.url)
        val headerLabel = if (canSaveCurrent) {
            context.getString(if (store.isBookmarked(tab.url)) R.string.bookmark_remove_current else R.string.bookmark_add_current)
        } else null
        sheets.showListSheet(
            title = context.getString(R.string.menu_bookmarks),
            emptyMessage = context.getString(R.string.bookmarks_empty),
            entries = entries,
            headerActionLabel = headerLabel,
            onHeaderAction = if (canSaveCurrent) {
                { sheet ->
                    toggleBookmark()
                    sheet.dismiss()
                    showBookmarksDialog()
                }
            } else null
        )
    }
}
