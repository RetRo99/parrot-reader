package com.retro99.reader.ui.ask

import com.retro99.reader.domain.ask.AskFailure

/** A passage an answer rests on, as the sheet lists it: tap = jump to [href] at [progression]. */
data class AskSourceUi(val id: Int, val href: String, val progression: Double, val title: String?, val excerpt: String) {
    // Book text stays out of logs.
    override fun toString(): String = "AskSourceUi($id, $href)"
}

data class AskMessageUi(
    val id: Long,
    val fromReader: Boolean,
    /** The answer as the service wrote it, citation marks included (the sheet takes them out); empty while it has not started. */
    val text: String,
    val sources: List<AskSourceUi> = emptyList(),
    val streaming: Boolean = false,
    /** The answer reached the size limit and was cut off: the sheet says so under it. */
    val truncated: Boolean = false,
) {
    override fun toString(): String = "AskMessageUi($id, fromReader=$fromReader, chars=${text.length})"
}

enum class AskPhase { Idle, Preparing, Writing }

/** What stopped a question: the book's text, or the service ([failure]). */
sealed interface AskIssue {
    data object BookText : AskIssue
    data class Service(val failure: AskFailure) : AskIssue
}

data class AskUiState(
    val messages: List<AskMessageUi> = emptyList(),
    val input: String = "",
    val phase: AskPhase = AskPhase.Idle,
    val issue: AskIssue? = null,
    /** A service with an address and a model is set up. */
    val configured: Boolean = false,
    /** The stored key could not be read back: the person is asked to type it again. */
    val keyUnreadable: Boolean = false,
    /** The host the questions go to; null until a service is set up. */
    val host: String? = null,
    /** The reader has accepted that the text goes to [host]. */
    val noticeAccepted: Boolean = false,
    /** Names met so far in the book, for "Who is …?" suggestions. */
    val names: List<String> = emptyList(),
    /** A selected word or passage that opened the sheet: the sheet turns it into a question in the box, once. */
    val seed: String? = null,
    val settingsOpen: Boolean = false,
) {
    val busy: Boolean get() = phase != AskPhase.Idle

    /** The address a retyped key would go to, shown with "enter your key again"; null when no key is wanted. */
    val keyAddress: String? get() = if (keyUnreadable) host else null
    override fun toString(): String = "AskUiState(messages=${messages.size}, phase=$phase, configured=$configured)"
}

sealed interface AskAction {
    /** Opens the sheet; [seed] is a selection to ask about. */
    data class Open(val seed: String? = null) : AskAction
    data object Close : AskAction
    data class InputChanged(val text: String) : AskAction
    /** Sends [text], or the text in the box when it is null. */
    data class Send(val text: String? = null) : AskAction
    data object Stop : AskAction
    data object Retry : AskAction
    data object StartOver : AskAction
    data object AcceptNotice : AskAction
    data object SeedUsed : AskAction
    data class Jump(val source: AskSourceUi) : AskAction
    data object OpenSettings : AskAction
    data object CloseSettings : AskAction
}

/** Where the reader is: the chapter file and, when the page knows them, the words that pin the place. */
data class AskPlace(val href: String, val progression: Double?, val quote: String, val before: String)
