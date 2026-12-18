package com.retro99.books.ui.list

/** The web library's cover-size slider is for a wall of books, not for one or two (QA-BUG-2392). */
fun coverSizeSliderShown(bookCount: Int): Boolean = bookCount >= 6
