package com.retro99.home.ui.home

import com.retro99.books.domain.model.BookType

/** What a tap on the Home book card does. */
enum class HomeCardAction {
    /** Opens the book (an audiobook's player, an ebook's reader) at its place. */
    OpenBook,

    /** Starts read aloud for the book in the mini-player, without leaving Home. */
    ListenInMiniPlayer,
}

/** The card's main action and its second, [listen], which only a book with a voice has. */
data class HomeCardActions(val main: HomeCardAction, val listen: HomeCardAction?)

/** An audiobook's one action opens its player, which plays; any other book can also be listened to from the card. */
fun homeCardActions(type: BookType): HomeCardActions = HomeCardActions(
    main = HomeCardAction.OpenBook,
    listen = if (type == BookType.AUDIOBOOK) null else HomeCardAction.ListenInMiniPlayer,
)
