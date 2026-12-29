package com.retro99.reader.ui.navigator

/**
 * Read aloud's move to a sentence: [go], then wait for the page to settle only when the sentence was not on it. A sentence
 * already showing moves nothing, so waiting there ran the whole settle timeout and drew every highlight a second late.
 */
internal suspend fun goToSentenceAndSettle(showsOnPage: Boolean, go: () -> Unit, settle: suspend () -> Unit) {
    go()
    if (!showsOnPage) settle()
}
