package com.retro99.base.ui.translate

/** Why a download or a translation did not happen; each has its own plain-language line in the UI. */
enum class TranslationFailure { Offline, NoSpace, Failed, Unsupported, ModelMissing }

sealed interface TranslationResult {
    data class Text(val text: String) : TranslationResult
    data class Failure(val reason: TranslationFailure) : TranslationResult
}

/**
 * Translates text on the device. Nothing goes to a Parrot server: the engine is the platform's (Android ML Kit,
 * the browser's Translator API). The reader's language mode uses it for a sentence; a later whole-book run
 * can use it too, so it knows nothing of the reader.
 *
 * Languages are BCP 47 base tags ("en", "de", "sl").
 */
interface SentenceTranslator {
    /** An engine exists here (false on iPhone for now, and on browsers without a translator). Hide the feature when false. */
    val available: Boolean

    fun supports(language: String): Boolean

    /** About how many MB the model of [language] takes to download, or null when the platform manages it itself. */
    fun modelSizeMb(language: String): Int?

    /** Languages whose model is on the device now. English is always there and never listed. */
    suspend fun downloaded(): Set<String>

    /** Downloads the model of [language]; cancel the coroutine to stop waiting. Null when it worked, else why not. */
    suspend fun download(language: String): TranslationFailure?

    /** Models missing for the active direction, in the order the reader can download them. */
    suspend fun missingModels(from: String, to: String): List<String> {
        val have = downloaded()
        return modelsFor(from, to).filter { it !in have }
    }

    /** Downloads a missing model for this translation. Platforms with shared models ignore the direction. */
    suspend fun downloadModel(language: String, from: String, to: String): TranslationFailure? = download(language)

    suspend fun delete(language: String)

    /** False where the platform keeps the models itself (a browser): there is nothing of ours to delete, so Delete is not offered. */
    val canDelete: Boolean get() = true

    /** Releases translator clients kept open for speed; the next [translate] opens one again. Called when bilingual reading ends. */
    fun close() = Unit

    /**
     * Gets the engine ready for [from] to [to] so the first real translation does not wait for it (QA-BUG-0485).
     * Never downloads a model; does nothing when one is missing. Safe to call again.
     */
    suspend fun warmUp(from: String, to: String) = Unit

    /**
     * Whether a translation from [from] to [to] can be had here, now or after a download: true where the platform always can
     * (Android), the browser's own answer for the pair on the web. Listen translated shows its switch only when it is true.
     */
    suspend fun pairOffered(from: String, to: String): Boolean = true

    /** Translates [text] with the active pair's models. A missing model returns [TranslationFailure.ModelMissing]. */
    suspend fun translate(text: String, from: String, to: String): TranslationResult
}

/** The default where no engine exists. */
object NoSentenceTranslator : SentenceTranslator {
    override val available = false
    override fun supports(language: String) = false
    override fun modelSizeMb(language: String): Int? = null
    override suspend fun downloaded(): Set<String> = emptySet()
    override suspend fun download(language: String): TranslationFailure = TranslationFailure.Unsupported
    override suspend fun delete(language: String) = Unit
    override suspend fun translate(text: String, from: String, to: String): TranslationResult =
        TranslationResult.Failure(TranslationFailure.Unsupported)
}
