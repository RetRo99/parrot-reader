package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.NowPlayingInfo

internal enum class MiniPlayerPlacement { Hidden, Floating, Frame }

internal fun miniPlayerPlacement(
    isInReader: Boolean,
    info: NowPlayingInfo?,
    frameShowsTabs: Boolean,
): MiniPlayerPlacement = when {
    isInReader || info == null -> MiniPlayerPlacement.Hidden
    frameShowsTabs && info.bookType != BookType.AUDIOBOOK -> MiniPlayerPlacement.Frame
    else -> MiniPlayerPlacement.Floating
}

internal fun miniPlayerDestination(info: NowPlayingInfo?): HomeDestination.Reader? = info?.let {
    readerDestination(it.serverId, it.bookUuid, it.bookType).copy(
        showListeningControls = it.bookType == BookType.EBOOK || it.bookType == BookType.READALOUD,
    )
}
