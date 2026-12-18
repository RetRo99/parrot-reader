package com.retro99.saved.ui

/** What a quote's audio clip is made from; filled by the reader, which knows the book and its voice. */
data class QuoteClipRequest(
    val text: String,
    val voiceId: String? = null,
    val rate: Float = 1f,
    val pitch: Float = 1f,
    /** The book's BCP 47 language, null when unknown. */
    val language: String? = null,
    /** Narrated book: the narrator's own audio for the passage, instead of a voice reading it. A selection across chapters has one span per chapter, in order. */
    val narrators: List<QuoteNarratorSpan> = emptyList(),
    /** The file's name without its extension ("Pride and Prejudice quote"); null for a generic one. */
    val fileBase: String? = null,
)

/** A stretch of a narrated book's own audio file, in milliseconds from the file's start. */
data class QuoteNarratorSpan(val audioPath: String, val fromMs: Long, val toMs: Long)

/** Why a clip is not offered here, so the sheet can say it instead of hiding the control without a word. */
enum class QuoteClipReason { Web, NotHere, NoVoice }

sealed interface QuoteClipAvailability {
    data class Available(val narrator: Boolean) : QuoteClipAvailability
    data class Unavailable(val reason: QuoteClipReason) : QuoteClipAvailability
}

sealed interface QuoteClipResult {
    /** [path] is an .m4a under the app's cache; [limited] when the 60 s cap cut the text short. */
    data class Ready(val path: String, val durationMs: Long, val limited: Boolean) : QuoteClipResult
    data object Failed : QuoteClipResult
}

/** The audio clip of a quote. Android has it; the web and iPhone do not (see [QuoteClipReason]). */
interface QuoteAudioClips {
    suspend fun availability(request: QuoteClipRequest): QuoteClipAvailability

    /** [onProgress] is told "sentence [done] of [total]" as the voice makes them; it may be called from any thread. */
    suspend fun render(request: QuoteClipRequest, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): QuoteClipResult

    /** Deletes the clips made earlier except those newer than [keepNewerThanMs] (one may still be on its way to another app). */
    fun cleanUp(keepNewerThanMs: Long = 0L) {}
}
