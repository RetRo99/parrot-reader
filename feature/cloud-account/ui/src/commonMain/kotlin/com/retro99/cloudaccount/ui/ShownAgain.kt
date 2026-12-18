package com.retro99.cloudaccount.ui

/** Runs [action] each time the screen is shown again; the first showing is covered by the view model's init. */
internal class ShownAgain(private val action: () -> Unit) {
    private var shownBefore = false

    fun onShown() {
        if (shownBefore) action()
        shownBefore = true
    }
}
