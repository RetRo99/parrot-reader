package com.retro99.reader.ui.tts

import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.base.ui.translate.SENTENCE_MAX_CHARS
import com.retro99.base.ui.translate.TranslationFailure
import com.retro99.base.ui.translate.TranslationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.TimeSource
import okio.Path

/** The spoken translation of one sentence: its audio file and the voice that made it. */
data class TranslationClip(val file: Path, val voiceId: String?)

/**
 * What bilingual read-aloud needs: for a sentence, the audio of its translation. The engine plays it after the
 * sentence; highlight and position stay on the original. Everything here may take a while, so the engine asks
 * ahead with [prefetch] and only waits in [clipFor] when it is not ready.
 */
interface TranslationAudio {
    /** Starts making the clips of the sentences from [from] on (a few only); drops work for sentences before it. */
    fun prefetch(sentences: List<TtsSentence>, from: Int, rate: Float, pitch: Float)

    /** The clip for [sentence], or null when it cannot be had (no voice, no model, translation failed): the engine skips it. */
    suspend fun clipFor(sentence: TtsSentence, rate: Float, pitch: Float): TranslationClip?

    /** Forgets everything made so far. */
    fun clear()
}

/** Why bilingual reading left a translation out; reported once per language, not for every sentence. NoLanguage: the book never says its language. SameLanguage: the book is already in the target language. */
enum class BilingualHint { NoVoice, NoModel, NoLanguage, SameLanguage }

/**
 * The real [TranslationAudio]: translate the sentence on the device, then speak it with a voice of the target
 * language. Work runs on [scope] (off the main thread); only [ahead] sentences are held, so memory stays bounded
 * however long the chapter is. Hints are reported from the caller's thread, once each.
 */
class SentenceTranslationAudio(
    private val scope: CoroutineScope,
    private val translator: SentenceTranslator,
    private val audio: TtsSentenceAudioSource,
    private val from: String,
    private val to: String,
    private val voiceFor: suspend (String) -> TtsVoice?,
    private val onHint: (BilingualHint) -> Unit,
    private val ahead: Int = 3,
) : TranslationAudio {
    private class Made(val clip: TranslationClip?, val hint: BilingualHint? = null)

    /** A clip is only good at the rate and pitch it was made at: a job for another one is made again. */
    private class Entry(val rate: Float, val pitch: Float, val made: Deferred<Made>)

    private val jobs = HashMap<Int, Entry>()
    private val hinted = HashSet<BilingualHint>()

    override fun prefetch(sentences: List<TtsSentence>, from: Int, rate: Float, pitch: Float) {
        val window = sentences.drop(from.coerceAtLeast(0)).take(ahead)
        val keep = window.map { it.index }.toSet()
        jobs.keys.filter { it !in keep }.forEach { jobs.remove(it)?.made?.cancel() }
        window.forEach { sentence -> jobFor(sentence, rate, pitch) }
    }

    private fun jobFor(sentence: TtsSentence, rate: Float, pitch: Float): Entry {
        jobs[sentence.index]?.let { job ->
            if (job.rate == rate && job.pitch == pitch) return job
            job.made.cancel()
        }
        return Entry(rate, pitch, make(sentence, rate, pitch)).also { jobs[sentence.index] = it }
    }

    override suspend fun clipFor(sentence: TtsSentence, rate: Float, pitch: Float): TranslationClip? {
        val entry = jobFor(sentence, rate, pitch)
        val made = try {
            entry.made.await()
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            jobs.remove(sentence.index)
            return null
        }
        made.hint?.let { hint -> if (hinted.add(hint)) onHint(hint) }
        return made.clip
    }

    override fun clear() {
        jobs.values.forEach { it.made.cancel() }
        jobs.clear()
    }

    private fun make(sentence: TtsSentence, rate: Float, pitch: Float): Deferred<Made> = scope.async {
        try {
            val voice = voiceFor(to) ?: return@async Made(null, BilingualHint.NoVoice)
            val started = TimeSource.Monotonic.markNow()
            val translated = when (val result = translator.translate(sentence.text.take(SENTENCE_MAX_CHARS), from, to)) {
                is TranslationResult.Text -> result.text
                is TranslationResult.Failure ->
                    return@async Made(null, BilingualHint.NoModel.takeIf { result.reason == TranslationFailure.ModelMissing })
            }
            val translatedMs = started.elapsedNow().inWholeMilliseconds
            val made = audio.synthesize(translated, voice.id, rate, if (voice.neuralVoicePackage != null) 1f else pitch, to)
            TtsTrace.log("listen.made", "idx" to sentence.index, "translateMs" to translatedMs, "speakMs" to started.elapsedNow().inWholeMilliseconds - translatedMs, "voice" to voice.id)
            val file = made.file
            if (made.status == TtsSynthesisStatus.SUCCESS && file != null) Made(TranslationClip(file, voice.id)) else Made(null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Made(null)
        }
    }
}
