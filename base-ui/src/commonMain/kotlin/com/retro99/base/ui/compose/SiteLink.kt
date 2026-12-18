package com.retro99.base.ui.compose

import androidx.compose.ui.Modifier
import com.retro99.base.server.LOCAL_SERVER_ID

/**
 * Web: the element is a link to the page at [address] (B3, docs/web-look-like-web-report.txt).
 * Hovering shows the address at the window's corner, Ctrl/Cmd-click and middle-click open it in
 * a new tab, a plain click does what it always did. Null, and every other platform: nothing.
 */
expect fun Modifier.siteLink(address: String?): Modifier

/** Parrot's pages on the web: the web footer, Create account and Settings > Help open the same ones. */
object ParrotWebsite {
    const val HELP = "https://parrot.lunariastudios.dev/support"
    const val PRIVACY = "https://parrotapp.dev/privacy"
    const val TERMS = "https://parrotapp.dev/terms"
}

/** Web page addresses that shared screens link to; web/app SiteAddress.kt reads them back. */
object PageAddress {
    const val READER_SETTINGS = "/settings/reader"
    const val SERVERS = "/settings/servers"
    const val CLOUD = "/settings/cloud"
    const val DIAGNOSTICS = "/settings/diagnostics"
    const val NOTES = "/notes"
    const val HOME = "/home"
    const val YOU = "/you"
    const val STATISTICS = "/stats"

    fun book(serverId: String, bookUuid: String): String = "/book/" + bookPath(serverId, bookUuid)

    fun bookPath(serverId: String, bookUuid: String): String =
        if (serverId == LOCAL_SERVER_ID) encodePart(bookUuid) else encodePart(serverId) + "/" + encodePart(bookUuid)

    fun series(seriesUuid: String, seriesName: String): String =
        "/series/" + encodePart(seriesUuid) + "/" + encodePart(seriesName)

    /** Like the browser's encodeURIComponent: UTF-8, every byte but A-Z a-z 0-9 - _ . ! ~ * ' ( ) as %XX. */
    fun encodePart(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val c = (byte.toInt() and 0xFF).toChar()
            if (c.isLetterOrDigit() && c.code < 0x80 || c in "-_.!~*'()") append(c)
            else append('%').append(HEX[c.code shr 4]).append(HEX[c.code and 0xF])
        }
    }

    private const val HEX = "0123456789ABCDEF"
}
