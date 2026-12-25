package io.gecklip.browser

internal enum class MenuAction {
    BOOKMARK, FIND, SHARE, COPY, MEDIA, IMAGES, REOPEN, POPUP, CONNECTION,
    BOOKMARKS, HISTORY, DOWNLOADS, PRIVATE_TAB, SETTINGS, CLOSE
}

internal fun BrowserSheets.showBrowserMenu(
    isWebPage: Boolean,
    bookmarked: Boolean,
    mediaCount: Int,
    imageCount: Int,
    closedCount: Int,
    popupLabel: String?,
    verified: Boolean,
    bookmarkCount: Int,
    select: (MenuAction) -> Unit
) {
    val quick = if (isWebPage) {
        listOf(
            QuickMenuAction(R.drawable.ic_star, str(if (bookmarked) R.string.menu_bookmark_remove else R.string.menu_bookmark_add), active = bookmarked, onClick = { select(MenuAction.BOOKMARK) }),
            QuickMenuAction(R.drawable.ic_search, str(R.string.menu_find), onClick = { select(MenuAction.FIND) }),
            QuickMenuAction(R.drawable.ic_share, str(R.string.menu_share), onClick = { select(MenuAction.SHARE) }),
            QuickMenuAction(R.drawable.ic_copy, str(R.string.menu_copy_url), onClick = { select(MenuAction.COPY) })
        )
    } else emptyList()

    val primary = mutableListOf<MenuRowAction>()
    if (isWebPage && mediaCount > 0) {
        primary.add(MenuRowAction(R.drawable.ic_download, str(R.string.menu_detected_videos), badge = str(R.string.badge_count, mediaCount), onClick = { select(MenuAction.MEDIA) }))
    }
    if (isWebPage && imageCount > 0) {
        primary.add(MenuRowAction(R.drawable.ic_download, str(R.string.menu_detected_images), badge = str(R.string.badge_count, imageCount), onClick = { select(MenuAction.IMAGES) }))
    }
    if (closedCount > 0) {
        primary.add(MenuRowAction(R.drawable.ic_refresh, str(R.string.menu_reopen_tab), badge = closedCount.toString(), onClick = { select(MenuAction.REOPEN) }))
    }
    if (isWebPage) {
        if (popupLabel != null) {
            primary.add(MenuRowAction(R.drawable.ic_info, str(R.string.menu_site_popups), badge = popupLabel, onClick = { select(MenuAction.POPUP) }))
        }
        val lockIcon = if (verified) R.drawable.ic_lock else R.drawable.ic_info
        val lockBadge = str(if (verified) R.string.badge_https_verified else R.string.badge_needs_check)
        primary.add(MenuRowAction(lockIcon, str(R.string.menu_connection_info), badge = lockBadge, onClick = { select(MenuAction.CONNECTION) }))
    }

    val secondary = listOf(
        MenuRowAction(R.drawable.ic_star, str(R.string.menu_bookmarks), badge = bookmarkCount.takeIf { it > 0 }?.let { str(R.string.badge_count, it) }, onClick = { select(MenuAction.BOOKMARKS) }),
        MenuRowAction(R.drawable.ic_history, str(R.string.menu_history), onClick = { select(MenuAction.HISTORY) }),
        MenuRowAction(R.drawable.ic_download, str(R.string.menu_downloads), onClick = { select(MenuAction.DOWNLOADS) }),
        MenuRowAction(R.drawable.ic_incognito, str(R.string.menu_open_private_tab), onClick = { select(MenuAction.PRIVATE_TAB) }),
        MenuRowAction(R.drawable.ic_settings, str(R.string.menu_settings), onClick = { select(MenuAction.SETTINGS) }),
        MenuRowAction(R.drawable.ic_clear, str(R.string.menu_close_tab), danger = true, onClick = { select(MenuAction.CLOSE) })
    )

    showMenuSheet(quick, primary, secondary)
}
