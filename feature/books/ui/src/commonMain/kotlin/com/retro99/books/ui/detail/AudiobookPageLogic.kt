package com.retro99.books.ui.detail

import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel

/** Which of the page's secondary actions move into the top bar's More menu (QA-BUG-2285). */
internal data class MoreMenuActions(val markFinished: Boolean, val playNext: Boolean, val addToQueue: Boolean) {
    val any: Boolean get() = markFinished || playNext || addToQueue
}

internal fun audiobookMoreActions(primaryIsAudiobook: Boolean, canQueue: Boolean): MoreMenuActions =
    if (!primaryIsAudiobook) MoreMenuActions(false, false, false)
    else MoreMenuActions(markFinished = true, playNext = canQueue, addToQueue = canQueue)

internal fun moreActionsFor(book: BookUiModel?, media: List<DetailMedia>): MoreMenuActions {
    val canQueue = !showsMissingOnServerNote(book, media) &&
        media.any { it.type == BookType.AUDIOBOOK && (it.canOpen || it.canDownload) }
    return audiobookMoreActions(detailActionMedia(media).firstOrNull()?.type == BookType.AUDIOBOOK, canQueue)
}

/** A description without its web addresses, and the site of the first one ("archive.org"). */
internal data class DescriptionSource(val text: String, val host: String?)

private val webAddress = Regex("""\(?\s*https?://[^\s)]+\s*\)?""")

internal fun splitDescriptionSource(description: String): DescriptionSource {
    val first = webAddress.find(description) ?: return DescriptionSource(description, null)
    val host = first.value.substringAfter("://").substringBefore('/').removePrefix("www.")
    val text = webAddress.replace(description, " ").replace(Regex("[ \\t]+"), " ").replace(" .", ".").trim()
    return DescriptionSource(text, host)
}
