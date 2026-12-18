package com.retro99.reader.ui.navigator

/**
 * The one door the parity harness uses, and the only reason anything here is public.
 *
 * Preparing a chapter that is not on screen reads its text without a reader
 * ([headlessChapterSentenceTexts]); playing a chapter reads it by evaluating
 * [ChapterSentenceExtractor]'s script in the reader's WebView. The prepared store keys a
 * sentence by its **text**, so if the two disagree by one character a chapter prepared
 * ahead is never found when the reader plays it and every sentence is generated again, in
 * silence. The design calls this the riskiest part of the phase and asks for a parity test
 * over several real EPUBs.
 *
 * That test cannot be a host test: one side of it is JavaScript inside a WebView. So it
 * runs in the isolated fixture profile (`tools/ember-fixtures`, no network, no account, no
 * database), which needs to reach both sides — and both sides are `internal`. Widening
 * every declaration they are made of would be a worse trade than one named door, which is
 * the choice `PrepareBoard` already made for the screenshot harness.
 *
 * Nothing in the app references this, so it draws and decides nothing in the shipped
 * product.
 */
object ChapterTextParity {

    /** The reader's own extraction script, to evaluate in a WebView over a chapter. */
    fun readerScript(): String = ChapterSentenceExtractor.getScript()

    /**
     * The sentence texts the reader's path produces from that script's result — the same
     * [ChapterSentenceExtractor.parseResult] the book controller calls, chunking included.
     */
    fun readerSentences(scriptResult: String): List<String> =
        ChapterSentenceExtractor.parseResult(scriptResult).map { sentence -> sentence.text }

    /** The sentence texts the headless path produces from the same chapter's XHTML. */
    fun headlessSentences(xhtml: String): List<String> = headlessChapterSentenceTexts(xhtml)

    /** The version of the headless extractor, as a queued job records it. */
    fun extractionVersion(): Int = HEADLESS_EXTRACTION_VERSION
}
