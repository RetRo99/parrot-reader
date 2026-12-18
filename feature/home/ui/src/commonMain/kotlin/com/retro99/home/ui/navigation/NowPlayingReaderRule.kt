package com.retro99.home.ui.navigation

/**
 * When a book starts playing under Home, Home opens its reader to keep the phone in sync (a book picked from Android Auto). One
 * Home view model has one rule. Round 9, QA-BUG-1077: what already plays when the view model is made (the activity was recreated
 * while a Listen voice plays) is not a book that started: Home stays and shows the mini-player.
 */
internal class NowPlayingReaderRule {
    private var previousBook: String? = null
    private var looked = false

    /** True when [book] (null: nothing plays) is a book that started playing since the last look. */
    fun startedPlaying(book: String?): Boolean {
        // The first look is what plays when this view model is made: a book already playing is not one that started.
        val changed = looked && book != null && previousBook != book
        looked = true
        previousBook = book
        return changed
    }
}
