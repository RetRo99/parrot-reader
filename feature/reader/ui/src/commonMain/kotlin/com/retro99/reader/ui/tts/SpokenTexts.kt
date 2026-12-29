package com.retro99.reader.ui.tts

import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.ResolveBookSeriesKeysUseCase
import com.retro99.reader.domain.pronunciation.ScopedPronunciationRule
import com.retro99.reader.domain.pronunciation.applyPronunciations
import org.koin.mp.KoinPlatform

/**
 * The one place a sentence's text becomes what the voice is given: the book's pronunciation fixes applied.
 * Everything that turns text into a prepared-audio key or into sound goes through here (the live engine,
 * chapter preparation, the Dropbox receive match, the web voices), so every voice hears the same words and a
 * prepared sentence is found again by the text it was made from. What is on the page is never changed.
 */
object SpokenTexts {
    @kotlin.concurrent.Volatile
    private var lexicon: PronunciationLexicon? = null

    /** A host test's own lexicon, or null to go back to the app's. */
    internal var testing: PronunciationLexicon? = null

    fun spoken(bookId: String?, text: String): String = spoken(text, snapshot(bookId))

    /** A prepared-audio lookup only needs the spoken texts if it finds a chapter to match. */
    internal fun forChapter(bookId: String, sentences: List<TtsSentence>): List<String> {
        val rules = snapshot(bookId)
        return object : AbstractList<String>() {
            private val spokenTexts by lazy { sentences.map { spoken(it.text, rules) } }

            override val size: Int get() = sentences.size
            override fun get(index: Int): String = spokenTexts[index]
        }
    }

    internal fun spoken(text: String, rules: List<ScopedPronunciationRule>): String {
        if (rules.isEmpty()) return text
        val spoken = applyPronunciations(text, rules.map { it.rule })
        // Debug trace only (off in release): what a fix made of a sentence, for device checks.
        if (spoken != text) TtsTrace.log("spoken", "text" to spoken)
        return spoken
    }

    /** The book's immutable rules, kept with the audio when its keys are computed later. */
    internal fun snapshot(bookId: String?): List<ScopedPronunciationRule> =
        bookId?.let { source()?.rulesFor(it) }.orEmpty()

    /**
     * Before the texts of a book that may not have been opened are read for preparation: learns its series from the
     * library, so the series' fixes reach it too.
     */
    suspend fun prepare(serverId: String?, bookId: String) {
        val source = source() ?: return
        val resolver = seriesResolver ?: runCatching { KoinPlatform.getKoin().get<ResolveBookSeriesKeysUseCase>() }.getOrNull() ?: return
        source.ensureSeries(bookId) { resolver(serverId.orEmpty(), bookId) }
    }

    private fun source(): PronunciationLexicon? = testing ?: lexicon
        ?: runCatching { KoinPlatform.getKoin().get<PronunciationLexicon>() }.getOrNull()?.also { lexicon = it }

    /** A host test's library lookup, or null for the app's. */
    internal var seriesResolver: ResolveBookSeriesKeysUseCase? = null
}
