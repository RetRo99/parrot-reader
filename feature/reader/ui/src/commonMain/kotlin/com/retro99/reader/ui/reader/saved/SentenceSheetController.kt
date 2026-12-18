package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.base.ui.translate.TranslationFailure
import com.retro99.base.ui.translate.TranslationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What the sentence sheet shows: the original, and where the translation is. */
data class SentenceSheetState(val original: String, val from: String?, val to: String, val phase: SentencePhase)

sealed interface SentencePhase {
    data object Translating : SentencePhase

    /** [languages] models are missing; [sizeMb] is about what they take together. */
    data class NeedsDownload(val languages: List<String>, val sizeMb: Int, val metered: Boolean = false) : SentencePhase

    data class Downloading(val language: String, val languages: List<String>) : SentencePhase

    /** [originalVoice] and [translationVoice]: a voice of that language can speak now. */
    data class Ready(val translation: String, val originalVoice: Boolean, val translationVoice: Boolean) : SentencePhase

    data class Failed(val reason: TranslationFailure, val languages: List<String> = emptyList()) : SentencePhase

    /** The book does not say its language, so there is nothing to translate from. */
    data object NoBookLanguage : SentencePhase

    /** The book is already in the language asked for. */
    data object SameLanguage : SentencePhase
}

/** Drives the sentence sheet: translate, or ask for the model first, download it, cancel, retry. Kept free of the reader so it can be tested. */
class SentenceSheetController(
    private val translator: SentenceTranslator,
    private val scope: CoroutineScope,
    /** Whether a voice of the language can speak now. */
    private val canSpeak: suspend (String) -> Boolean,
    private val publish: (SentenceSheetState?) -> Unit,
    /** On mobile data or another metered connection: a download asks first. */
    private val isMetered: () -> Boolean = { false },
    private val answers: com.retro99.base.network.MobileDataAnswers = com.retro99.base.network.MobileDataAnswers(),
) {
    private var job: Job? = null
    private var state: SentenceSheetState? = null

    fun open(original: String, from: String?, to: String) {
        job?.cancel()
        if (original.isBlank()) return
        val src = from?.substringBefore('-')?.lowercase()
        show(SentenceSheetState(original, src, to, SentencePhase.Translating))
        when {
            src == null -> show(state!!.copy(phase = SentencePhase.NoBookLanguage))
            src == to -> show(state!!.copy(phase = SentencePhase.SameLanguage))
            !translator.available || !translator.supports(src) || !translator.supports(to) -> show(state!!.copy(phase = SentencePhase.Failed(TranslationFailure.Unsupported)))
            else -> job = scope.launch { translateOrAsk() }
        }
    }

    private suspend fun translateOrAsk() {
        val s = state ?: return
        val from = s.from ?: return
        if (!translator.pairOffered(from, s.to)) {
            return publishPhase(s, SentencePhase.Failed(TranslationFailure.Unsupported))
        }
        val need = translator.missingModels(from, s.to)
        if (need.isNotEmpty()) return offerDownload(s, need)
        publishPhase(s, SentencePhase.Translating)
        when (val result = translator.translate(s.original, from, s.to)) {
            is TranslationResult.Text -> publishPhase(s, SentencePhase.Ready(result.text, canSpeak(from), canSpeak(s.to)))
            is TranslationResult.Failure -> {
                // A model can disappear between checking and translating. Ask once for what is actually missing.
                val missing = if (result.reason == TranslationFailure.ModelMissing) translator.missingModels(from, s.to) else emptyList()
                if (missing.isNotEmpty()) offerDownload(s, missing) else publishPhase(s, SentencePhase.Failed(result.reason))
            }
        }
    }

    private suspend fun offerDownload(s: SentenceSheetState, need: List<String>) {
        val metered = isMetered() && !answers.isAccepted(MOBILE_DATA_KIND)
        publishPhase(s, SentencePhase.NeedsDownload(need, need.sumOf { translator.modelSizeMb(it) ?: 0 }, metered))
    }

    private suspend fun publishPhase(s: SentenceSheetState, phase: SentencePhase) {
        currentCoroutineContext().ensureActive()
        show(s.copy(phase = phase))
    }

    /** The person agreed to the download shown by [SentencePhase.NeedsDownload] (or pressed Try again). */
    fun download() {
        // "Download now" on mobile data holds for this app run, as for voice packs and chapters.
        if (isMetered()) answers.accept(MOBILE_DATA_KIND)
        job?.cancel()
        job = scope.launch {
            val s = state ?: return@launch
            val from = s.from ?: return@launch
            val need = translator.missingModels(from, s.to)
            for (language in need) {
                publishPhase(s, SentencePhase.Downloading(language, need))
                translator.downloadModel(language, from, s.to)?.let { return@launch publishPhase(s, SentencePhase.Failed(it, need)) }
            }
            translateOrAsk()
        }
    }

    fun close() {
        job?.cancel()
        state = null
        publish(null)
    }

    private fun show(next: SentenceSheetState) {
        state = next
        publish(next)
    }
}

/** The kind a "Download now" on mobile data is remembered under (see [com.retro99.base.network.MobileDataAnswers]). */
private const val MOBILE_DATA_KIND = "translation:models"
