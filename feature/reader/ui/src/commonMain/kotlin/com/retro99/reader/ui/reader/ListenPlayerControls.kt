package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType

enum class ListenPlayerAction { Play, Open }
data class ListenPlayerControl(val action: ListenPlayerAction, val label: String)

/** The book kind never changes the primary controls or their names. Null means no app player. */
fun listenPlayerControls(
    kind: BookType?,
    playLabel: String,
    openLabel: String,
    openFirst: Boolean = false,
): List<ListenPlayerControl> =
    if (kind == null) emptyList() else listOf(
        ListenPlayerControl(ListenPlayerAction.Play, playLabel),
        ListenPlayerControl(ListenPlayerAction.Open, openLabel),
    ).let { if (openFirst) it.asReversed() else it }
