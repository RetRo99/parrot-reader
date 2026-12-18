package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.translate.LanguageMode
import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.reader.ui.tts.BilingualHint
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Turns bilingual read-along on or off. [attempt] says whether it took: it cannot while read-aloud or the
 * book's language is not known yet, so turning on tries again, slower each time up to [MAX_RETRY_MS], at most [maxAttempts] times (about 25 s):
 * a book that never says its language must not keep the loop awake for good. Returns false when it gave up.
 * Run it in a cancellable collector so a newer mode ends the waiting.
 */
internal suspend fun applyBilingual(on: Boolean, retryMs: Long = 500L, maxAttempts: Int = MAX_ATTEMPTS, attempt: (on: Boolean) -> Boolean): Boolean {
    if (!on) return attempt(false)
    var wait = retryMs
    var tries = 1
    while (!attempt(true)) {
        if (++tries > maxAttempts) return false
        delay(wait)
        wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
    }
    return true
}

private const val MAX_RETRY_MS = 5_000L
private const val MAX_ATTEMPTS = 8

/** Polls [value] until it is known, like [applyBilingual]: null when it still is not after [maxAttempts] looks. */
internal suspend fun <T : Any> awaitKnown(retryMs: Long = 500L, maxAttempts: Int = MAX_ATTEMPTS, value: () -> T?): T? {
    var wait = retryMs
    var looks = 1
    while (true) {
        value()?.let { return it }
        if (++looks > maxAttempts) return null
        delay(wait)
        wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
    }
}

/**
 * Language mode (or bilingual) was just turned on: warm the translator for the book's language once it is known,
 * so the first sentence does not wait for the engine to start (QA-BUG-0485, 6.4 s measured).
 */
internal suspend fun warmTranslator(translator: com.retro99.base.ui.translate.SentenceTranslator, bookLanguage: () -> String?, to: String, keepMs: Long = 30_000L, inUse: () -> Boolean = { false }) {
    if (!translator.available) return
    val from = awaitKnown { com.retro99.base.bookLanguageCode(bookLanguage()) } ?: return
    if (from == to) return
    // Closed when the mode changes or ends (cancel), or when bilingual is not using it within keepMs.
    try {
        translator.warmUp(from, to)
        delay(keepMs)
    } finally {
        if (!inUse()) translator.close()
    }
}

/** Whether the reader's read-aloud speaks translations: waits (like [applyBilingual]) while there is no read-aloud yet. */
internal suspend fun awaitReadsTranslations(reads: () -> Boolean?): Boolean = awaitKnown(value = reads) ?: false

/** Whether Listen translated can work for this book: its language must be known, and the pair translatable unless nothing needs translating (QA-BUG-2126). */
internal suspend fun listenPairOffered(from: String?, to: String, translator: SentenceTranslator): Boolean =
    from != null && (from == to || translator.pairOffered(from, to))

/** A saved Listen mode is not followed where its switch is hidden: read-aloud would only fall back to the original (QA-BUG-2126). */
internal fun followedMode(mode: LanguageMode, listenOffered: Boolean): LanguageMode =
    if (mode == LanguageMode.Listen && !listenOffered) LanguageMode.Off else mode

/** What the Listen sheet needs from read-aloud to follow the book's language mode. */
internal fun interface BilingualSetter {
    fun set(translator: SentenceTranslator?, from: String?, to: String?, translationOnly: Boolean)
}

/**
 * The book's language mode changed (or the target did): warm the translator, hand read-aloud the translations
 * for it, and say why they are not coming (the book names no language, or is in the target language already).
 */
internal suspend fun followLanguageMode(
    mode: LanguageMode,
    translator: SentenceTranslator,
    target: () -> String,
    bookLanguage: () -> String?,
    setter: () -> BilingualSetter?,
    setHint: (BilingualHint?) -> Unit,
) = coroutineScope {
    setHint(null)
    if (mode != LanguageMode.Off) {
        // The engine starts now, not at the first sentence (QA-BUG-0485); a newer mode cancels it.
        launch { warmTranslator(translator, bookLanguage, target(), inUse = { mode.readsTranslations }) }
    }
    // Said as soon as the book's language is known, not after read-aloud took (it may come much later or never).
    if (mode.readsTranslations) launch {
        if (awaitKnown { bookLanguage() }?.let { sameLanguage(it, target()) } == true) setHint(BilingualHint.SameLanguage)
    }
    // Read-aloud or the book's language may come after the mode: applyBilingual waits for them.
    val took = applyBilingual(mode.readsTranslations) { on ->
        val controller = setter()
        val from = bookLanguage()
        when {
            !on -> { controller?.set(null, null, null, false); true }
            controller == null || from == null -> false
            else -> { controller.set(translator, from, target(), mode == LanguageMode.Listen); true }
        }
    }
    // Gave up: say so when the book never names its language (the only wait that can last).
    if (!took && bookLanguage() == null) setHint(BilingualHint.NoLanguage)
}
