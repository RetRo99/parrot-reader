package com.retro99.settings.ui.servers

/**
 * Which server's own page Server management shows, and where Back from it goes. A page opened from outside
 * (an Add books Your sources row) hands Back to the caller; one opened from the server list returns to the list.
 */
data class ServerDetailNav(val serverId: String? = null, val fromOutside: Boolean = false) {
    fun openedFromOutside(id: String) = ServerDetailNav(id, fromOutside = true)
    fun opened(id: String) = ServerDetailNav(id)

    /** Back from the open page leaves Server management (to where it was opened from) instead of showing the list. */
    val backLeavesPage: Boolean get() = serverId != null && fromOutside

    /** The open server is gone: the list shows, and the next page opened from it is the list's own. */
    fun serverGone() = ServerDetailNav()

    /** Back to the list. */
    fun toList() = ServerDetailNav()
}
