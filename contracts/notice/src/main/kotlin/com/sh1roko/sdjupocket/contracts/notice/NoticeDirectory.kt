package com.sh1roko.sdjupocket.contracts.notice

/**
 * Local rules for published addresses and opaque cursors. No session or network is needed
 * to restore an old index or open a category in the browser. Not a network permission.
 */
interface NoticeDirectory {
    fun categoryUrl(category: NoticeCategory): String
    fun acceptsHeadline(address: String): Boolean
    fun acceptsCursor(category: NoticeCategory, cursor: String): Boolean
    fun canOpen(address: String): Boolean
}
