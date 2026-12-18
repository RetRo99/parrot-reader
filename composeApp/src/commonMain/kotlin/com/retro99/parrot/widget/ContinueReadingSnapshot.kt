package com.retro99.parrot.widget

import com.retro99.base.deeplink.DeepLinkUriBuilder
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.base.ui.compose.resolveEmberMode
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel

/**
 * What the iPhone "Continue reading" widget shows: the same book, progress and streak as
 * Android's ContinueReadingWidget, in its English wording. [bookUuid] is null for the empty state.
 */
data class ContinueReadingSnapshot(
    val bookUuid: String?,
    val title: String?,
    val percent: Int,
    /** "42% read · 3-day streak", only the streak when no book is open, null when there is neither. */
    val detail: String?,
    /** The reader deep link the tap opens; null opens the app as it is. */
    val url: String?,
    val coverUrl: String?,
    /** The app's Ember mode, "night", "day" or "eink", or "system" where the app follows the system. */
    val theme: String,
)

fun continueReadingSnapshot(
    book: CurrentlyReadingDomainModel?,
    streak: Int,
    themeMode: ThemeMode?,
    isEinkDevice: Boolean,
): ContinueReadingSnapshot {
    val streakText = if (streak > 0) "$streak-day streak" else null
    val theme = continueReadingTheme(themeMode, isEinkDevice)
    if (book == null) {
        return ContinueReadingSnapshot(null, null, 0, streakText, null, null, theme)
    }
    val percent = book.shownPercent
    return ContinueReadingSnapshot(
        bookUuid = book.bookUuid,
        title = book.bookTitle,
        percent = percent,
        detail = listOfNotNull("$percent% read", streakText).joinToString(" · "),
        url = DeepLinkUriBuilder.buildReaderUri(book.serverId, book.bookUuid, book.bookType.value),
        coverUrl = book.coverUrl,
        theme = theme,
    )
}

/** The app's own choice (App() and Android's widget use the same [resolveEmberMode]); "system" when it depends on dark mode. */
fun continueReadingTheme(themeMode: ThemeMode?, isEinkDevice: Boolean): String {
    val light = resolveEmberMode(themeMode, isSystemDark = false, isEinkDevice = isEinkDevice)
    val dark = resolveEmberMode(themeMode, isSystemDark = true, isEinkDevice = isEinkDevice)
    return if (light == dark) light.name.lowercase() else "system"
}

/** The widget's tap: `parrot://reader` alone or with a query, not `parrot://readerX`. */
fun isContinueReadingLink(uri: String): Boolean {
    val reader = DeepLinkUriBuilder.SCHEME + DeepLinkUriBuilder.PATH_READER
    return uri == reader || uri.startsWith("$reader?")
}
