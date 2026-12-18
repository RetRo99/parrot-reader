package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointConfig
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointEngine
import com.retro99.reader.domain.tts.endpoint.SpeechEndpointSettings
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.domain.tts.endpoint.SpeechResult
import com.retro99.reader.ui.navigator.endpointFailureReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import okio.FileSystem
import okio.Path
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException

/**
 * The reader's own OpenAI-compatible speech server as one more voice ([ENDPOINT_VOICE_ID]). Every sentence is one request through the
 * engine; the answer is a WAV file like any other engine's, so live reading and prepared chapters need nothing else. Nothing is sent
 * until the notice that the book text goes to that origin (scheme, host, port) was accepted on this device, however the setup got here (a pulled definition
 * has no notice). The failure of the last sentence is kept for the screen ([lastEndpointFailure]) and never carries the server's words.
 */
class EndpointSpeechSynthesizer(
    private val settings: SpeechEndpointSettings,
    private val engine: SpeechEndpointEngine,
    scope: CoroutineScope,
) : NeuralTtsSynthesizer {

    @Volatile
    private var snapshot = SpeechEndpointConfig()

    @Volatile
    private var failure: SpeechFailure? = null

    init {
        settings.config.onEach { snapshot = it }.launchIn(scope)
    }

    private fun usable(config: SpeechEndpointConfig) = config.isUsable

    override fun isReady(): Boolean = usable(snapshot)

    override suspend fun awaitReady(timeoutMs: Long): Boolean = usable(settings.current())

    override fun availableVoices(): List<TtsVoice> {
        val config = snapshot
        if (!usable(config)) return emptyList()
        return listOf(
            TtsVoice(
                id = ENDPOINT_VOICE_ID,
                name = config.voice.trim(),
                locale = "",
                quality = 500,
                latency = 500,
                requiresNetwork = true,
                isNeural = true,
                isDownloaded = true,
            ),
        )
    }

    override fun defaultVoice(): TtsVoice? = null

    /** Nothing to load: the voice is "warm" while the server is set up. No request goes out. */
    override suspend fun warmUp(voiceId: String?): Boolean = usable(settings.current())

    // Prepared audio made with another server, model or voice is "other settings", never mixed with this one.
    override fun activeModelVersion(voiceId: String?): String? = snapshot.takeIf(::usable)?.fingerprint

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult {
        val config = settings.current()
        val origin = config.origin
        if (!usable(config) || origin == null) return fail(SpeechFailure.NOT_CONFIGURED)
        if (!settings.isNoticeAccepted(origin)) return fail(SpeechFailure.NOTICE_NEEDED)
        // Stopping cancels this one request (and only it): the caller is not cancelled, the sentence just ends without a failure.
        val result = speakCancellable(config, text, rate) ?: return TtsSynthesisResult(TtsSynthesisStatus.CANCELLED)
        if (result !is SpeechResult.Audio) return fail((result as SpeechResult.Failed).failure)
        val fs = systemFileSystem
        return try {
            outputFile.parent?.let { fs.createDirectories(it) }
            fs.write(outputFile) { write(result.wav) }
            failure = null
            TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile)
        } catch (error: CancellationException) {
            fs.delete(outputFile, mustExist = false)
            throw error
        } catch (error: Exception) {
            // The output file is the cache entry: a partial write must leave nothing behind.
            fs.delete(outputFile, mustExist = false)
            fail(SpeechFailure.NETWORK)
        }
    }

    override suspend fun synthesizeIfDownloaded(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = synthesize(text, voiceId, rate, pitch, outputFile, language)

    private val inFlight = MutableStateFlow<Set<Job>>(emptySet())

    private suspend fun speakCancellable(config: SpeechEndpointConfig, text: String, speed: Float): SpeechResult? = coroutineScope {
        val call = async { engine.speak(config, text, speed) }
        inFlight.update { it + call }
        try {
            call.await()
        } catch (error: CancellationException) {
            // Cancelled by stop() while the caller is still running: no result. Cancelled with the caller: passed on.
            if (call.isCancelled && currentCoroutineContext().isActive) null else throw error
        } finally {
            inFlight.update { it - call }
        }
    }

    private fun fail(reason: SpeechFailure): TtsSynthesisResult {
        failure = reason
        return TtsSynthesisResult(
            status = if (reason == SpeechFailure.TIMEOUT) TtsSynthesisStatus.TIMEOUT else TtsSynthesisStatus.ERROR,
            error = reason.name,
        )
    }

    override fun lastEndpointFailure(): SpeechFailure? = failure

    override fun stop() { inFlight.value.forEach { it.cancel() } }

    override suspend fun release() = Unit
}

/** Why a sentence could not be made: the speech server's own failure when [voiceId] is its voice, else a plain synthesis failure. */
internal fun synthesisFailureReason(voiceId: String?, endpointFailure: SpeechFailure?): com.retro99.reader.ui.navigator.TtsPlaybackFailureReason =
    if (voiceId.isEndpointVoice() && endpointFailure != null) endpointFailure.endpointFailureReason()
    else com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.SYNTHESIS_FAILED
