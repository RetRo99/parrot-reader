package com.retro99.base.ui.compose

import androidx.compose.runtime.mutableStateListOf

/**
 * Who decides the status bar's icon style: a reader that sits on a page colour of its own says so here, and the app's
 * theme decides only while nobody has (QA-BUG-2455). The latest wish stands, so a second reader opening before the
 * first has left (a book-to-book switch) is the one heard, and leaving restores the one before it, else the theme.
 */
class StatusBarIconWishes {
    private val wishes = mutableStateListOf<Pair<Any, Boolean>>()

    /** [owner] wants dark icons ([dark]) or light ones; a repeat from the same owner keeps its place. */
    fun set(owner: Any, dark: Boolean) {
        val at = wishes.indexOfFirst { it.first === owner }
        if (at < 0) wishes.add(owner to dark) else if (wishes[at].second != dark) wishes[at] = owner to dark
    }

    fun clear(owner: Any) {
        wishes.removeAll { it.first === owner }
    }

    /** Dark icons for the status bar: the latest wish while one is set, else what the theme wants ([themeLight]). */
    fun darkIcons(themeLight: Boolean): Boolean = wishes.lastOrNull()?.second ?: themeLight
}

/** The one app-wide holder: the reader writes it, the app's window effect reads it. */
val StatusBarWishes = StatusBarIconWishes()
