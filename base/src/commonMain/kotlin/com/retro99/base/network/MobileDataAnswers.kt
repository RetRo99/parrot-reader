package com.retro99.base.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Which kinds of download the person answered "Download now" to on a metered connection (QA-BUG-0343).
 * Kept for the app run only: closing Parrot asks again, and Wi-Fi never asks at all.
 */
class MobileDataAnswers {
    private val accepted = MutableStateFlow(emptySet<String>())

    fun isAccepted(kind: String): Boolean = kind in accepted.value

    fun accept(kind: String) = accepted.update { it + kind }

    /** Forgets every answer: tests that touch [Session] call it afterwards so none leaks into the next. */
    fun reset() { accepted.value = emptySet() }

    companion object {
        /** The one shared by every screen of the app run. */
        val Session = MobileDataAnswers()

        /** The kind the book page asks and remembers under for an audiobook download; the Up next queue shares it. */
        const val AUDIOBOOK_DOWNLOAD_KIND = "book:AUDIOBOOK"
    }
}
