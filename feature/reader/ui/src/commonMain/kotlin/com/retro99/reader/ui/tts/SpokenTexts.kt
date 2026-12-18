package com.retro99.reader.ui.tts

import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.ResolveBookSeriesKeysUseCase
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

    fun spoken(bookId: String?, text: String): String {
        if (bookId == null) return text
        val source = testing ?: lexicon ?: runCatching { KoinPlatform.getKoin().get<PronunciationLexicon>() }.getOrNull()
            ?.also { lexicon = it }
        val spoken = source?.spoken(bookId, text) ?: text
        // Debug trace only (off in release): what a fix made of a sentence, for device checks.
        if (spoken != text) TtsTrace.log("spoken", "text" to spoken)
        return spoken
    }

    /**
     * The fixes in force for the book, exactly: part of the identity of keys computed from them, so a different list
     * can never be taken for the one before (a hash could collide and reuse old audio).
     */
    fun stamp(bookId: String?): String {
        if (bookId == null) return ""
        val source = testing ?: lexicon ?: runCatching { KoinPlatform.getKoin().get<PronunciationLexicon>() }.getOrNull()
        return source?.rulesFor(bookId).orEmpty()
            .joinToString("\u0001") { "${it.scope.ordinal}\u0002${it.rule.word}\u0002${it.rule.sounds}" }
    }

    /**
     * Before the texts of a book that may not have been opened are read for preparation: learns its series from the
     * library, so the series' fixes reach it too.
     */
    suspend fun prepare(serverId: String?, bookId: String) {
        val source = testing ?: lexicon ?: runCatching { KoinPlatform.getKoin().get<PronunciationLexicon>() }.getOrNull() ?: return
        val resolver = seriesResolver ?: runCatching { KoinPlatform.getKoin().get<ResolveBookSeriesKeysUseCase>() }.getOrNull() ?: return
        source.ensureSeries(bookId) { resolver(serverId.orEmpty(), bookId) }
    }

    /** A host test's library lookup, or null for the app's. */
    internal var seriesResolver: ResolveBookSeriesKeysUseCase? = null
}
