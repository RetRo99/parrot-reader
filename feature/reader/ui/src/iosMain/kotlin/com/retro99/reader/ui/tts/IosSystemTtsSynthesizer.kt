@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.retro99.reader.ui.tts

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path
import platform.AVFAudio.AVAudioFile
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesisVoiceQuality
import platform.AVFAudio.AVSpeechSynthesisVoiceQualityEnhanced
import platform.AVFAudio.AVSpeechSynthesisVoiceQualityPremium
import platform.AVFAudio.AVSpeechSynthesisVoiceTraitIsNoveltyVoice
import platform.AVFAudio.AVSpeechSynthesisVoiceTraitIsPersonalVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.AVSpeechUtteranceDefaultSpeechRate
import platform.AVFAudio.AVSpeechUtteranceMaximumSpeechRate
import platform.AVFAudio.AVSpeechUtteranceMinimumSpeechRate
import platform.Foundation.NSLocale
import platform.Foundation.NSLock
import platform.Foundation.NSURL
import platform.Foundation.currentLocale
import platform.Foundation.localizedStringForCountryCode
import platform.Foundation.localizedStringForLanguageCode
import kotlin.coroutines.resume
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsNonInterleaved
import platform.CoreAudioTypes.kAudioFormatLinearPCM

/**
 * The iPhone system voice (AVSpeechSynthesizer), rendered sentence by sentence into the file the
 * engine asks for, as Android's system voice is. `write`, never `speak`: a file can be queued,
 * sought and kept as prepared audio. Each call gets its own synthesizer, so a speak-word request
 * can run beside a read-aloud sentence.
 */
class IosSystemTtsSynthesizer : TtsSynthesizer {

    private val lock = NSLock()
    private val active = mutableSetOf<Render>()
    private var released = false

    override fun isReady(): Boolean = !released

    override suspend fun awaitReady(timeoutMs: Long): Boolean = isReady()

    override fun availableVoices(): List<TtsVoice> =
        offeredVoices()
            .map { voice -> voice.toTtsVoice() }
            .sortedWith(
                compareByDescending<TtsVoice> { voice -> voice.isHighQuality }
                    .thenBy { voice -> voice.name },
            )

    override fun defaultVoice(): TtsVoice? = languageDefaultVoice()?.toTtsVoice()

    /** Validation identity only; it deliberately does not participate in prepared-audio keys. */
    override suspend fun resolveSystemVoiceIdentity(voiceId: String?): TtsSystemVoiceIdentity? {
        if (voiceId.neuralVoicePackage() != null || released) return null
        return exactVoice(voiceId)?.identity()?.takeIf(TtsSystemVoiceIdentity::isUsable)
    }

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = synthesizeFile(text, voiceId, rate, pitch, null, outputFile)

    override suspend fun synthesizeExactSystem(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedIdentity: TtsSystemVoiceIdentity,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = synthesizeFile(text, voiceId, rate, pitch, expectedIdentity, outputFile)

    private suspend fun synthesizeFile(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedIdentity: TtsSystemVoiceIdentity?,
        outputFile: Path,
    ): TtsSynthesisResult {
        if (released) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "TTS engine not available")
        val voice = if (expectedIdentity == null) {
            exactVoice(voiceId) ?: languageDefaultVoice()
                ?: return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "No system voice installed")
        } else {
            exactVoice(voiceId)?.takeIf { voice -> expectedIdentity.matches(voice.identity()) }
                ?: return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "System voice identity changed")
        }
        val utterance = AVSpeechUtterance(string = text).apply {
            this.voice = voice
            this.rate = speechRate(rate)
            pitchMultiplier = pitch.coerceIn(MIN_PITCH, MAX_PITCH)
        }
        outputFile.parent?.let(FileSystem.SYSTEM::createDirectories)
        FileSystem.SYSTEM.delete(outputFile)

        val render = Render(outputFile)
        lock.locked { active += render }
        try {
            return withTimeoutOrNull(CALLBACK_TIMEOUT_MS) { render.run(utterance) }
                ?: render.cancel(TtsSynthesisStatus.TIMEOUT, "TTS synthesis timed out")
        } catch (error: CancellationException) {
            render.cancel(TtsSynthesisStatus.CANCELLED, error.message ?: "TTS synthesis cancelled")
            throw error
        } finally {
            lock.locked { active -= render }
        }
    }

    override fun stop() {
        lock.locked { active.toList() }.forEach { render -> render.cancel(TtsSynthesisStatus.CANCELLED, "TTS stopped") }
    }

    override suspend fun release() {
        released = true
        stop()
    }

    /** One `write` into one file. Buffers arrive on the synthesizer's own queue. */
    private class Render(private val path: Path) {
        private val synthesizer = AVSpeechSynthesizer()
        private val lock = NSLock()
        private var file: AVAudioFile? = null
        private var frames = 0L
        private var sampleRate = 0.0
        private var finish: ((TtsSynthesisResult) -> Unit)? = null

        suspend fun run(utterance: AVSpeechUtterance): TtsSynthesisResult =
            suspendCancellableCoroutine { continuation ->
                lock.locked { finish = { result -> if (continuation.isActive) continuation.resume(result) } }
                synthesizer.writeUtterance(utterance) { buffer -> onBuffer(buffer as? AVAudioPCMBuffer) }
            }

        private fun onBuffer(buffer: AVAudioPCMBuffer?) {
            val result = lock.locked {
                if (finish == null) return
                // The call ends with an empty buffer.
                if (buffer == null || buffer.frameLength == 0u) return@locked complete()
                val target = file ?: AVAudioFile(
                    forWriting = NSURL.fileURLWithPath(path.toString()),
                    // 16-bit integer PCM in the file, as Android's TTS and Kokoro write it: the
                    // prepared-audio encoder and the silence trimmer read only that. AVAudioFile
                    // converts from the buffers' own (Float32) processing format.
                    settings = pcm16FileSettings(buffer.format),
                    commonFormat = buffer.format.commonFormat,
                    interleaved = buffer.format.isInterleaved(),
                    error = null,
                ).also { created ->
                    file = created
                    sampleRate = buffer.format.sampleRate
                }
                if (!target.writeFromBuffer(buffer, error = null)) return@locked fail("Could not write the audio file")
                frames += buffer.frameLength.toLong()
                null
            } ?: return
            result.second(result.first)
        }

        /** Must hold [lock]. */
        private fun complete(): Pair<TtsSynthesisResult, (TtsSynthesisResult) -> Unit>? {
            file?.close()
            if (frames == 0L || sampleRate <= 0.0) return fail("TTS produced an empty file")
            val done = finish ?: return null
            finish = null
            return TtsSynthesisResult(
                status = TtsSynthesisStatus.SUCCESS,
                file = path,
                durationMs = (frames * 1_000L / sampleRate).toLong(),
            ) to done
        }

        /** Must hold [lock]. */
        private fun fail(message: String): Pair<TtsSynthesisResult, (TtsSynthesisResult) -> Unit>? {
            file?.close()
            FileSystem.SYSTEM.delete(path)
            val done = finish ?: return null
            finish = null
            return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = message) to done
        }

        /** Stops the render, deletes its partial file and completes it with [status]. */
        fun cancel(status: TtsSynthesisStatus, message: String): TtsSynthesisResult {
            // Take the completion first, so a final buffer the stop may send cannot report success.
            val done = lock.locked { finish.also { finish = null } }
            synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
            lock.locked {
                file?.close()
                FileSystem.SYSTEM.delete(path)
            }
            val result = TtsSynthesisResult(status, error = message)
            done?.invoke(result)
            return result
        }
    }

    private companion object {
        const val CALLBACK_TIMEOUT_MS = 30_000L
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
        const val ENGINE = "com.apple.AVSpeechSynthesizer"
    }

    private fun AVSpeechSynthesisVoice.identity() =
        TtsSystemVoiceIdentity(engine = ENGINE, voiceName = identifier, locale = language)
}

/**
 * Parrot's speed (0.5x-2x) onto iOS's non-linear rate, so 1.5x sounds 1.5 times as fast.
 * Measured on the simulator (2026-10-16, en-US Samantha): iOS rate 0 is 0.5x, 0.5 is 1x,
 * 0.6 is 1.6x, 0.7 is 2.1x, 1.0 is 4x.
 */
internal fun speechRate(rate: Float): Float {
    val speed = TtsSpeechRate.coerce(rate)
    val iosRate = if (speed <= 1f) {
        AVSpeechUtteranceDefaultSpeechRate - (1f - speed)
    } else {
        AVSpeechUtteranceDefaultSpeechRate + (speed - 1f) / FAST_RATE_SLOPE
    }
    return iosRate.coerceIn(AVSpeechUtteranceMinimumSpeechRate, AVSpeechUtteranceMaximumSpeechRate)
}

/** Above the default, each 0.1 of iOS rate adds about 0.55x of speed. */
private const val FAST_RATE_SLOPE = 5.5f

/** Personal Voice needs its own authorization (not in v1); novelty voices are not for books. */
private fun AVSpeechSynthesisVoice.isOffered(): Boolean =
    (voiceTraits and (AVSpeechSynthesisVoiceTraitIsNoveltyVoice or AVSpeechSynthesisVoiceTraitIsPersonalVoice)) == 0uL

private fun offeredVoices(): List<AVSpeechSynthesisVoice> =
    AVSpeechSynthesisVoice.speechVoices()
        .filterIsInstance<AVSpeechSynthesisVoice>()
        .filter(AVSpeechSynthesisVoice::isOffered)

private fun exactVoice(voiceId: String?): AVSpeechSynthesisVoice? =
    voiceId?.takeIf(String::isNotBlank)
        ?.let { id -> AVSpeechSynthesisVoice.voiceWithIdentifier(id) }
        ?.takeIf(AVSpeechSynthesisVoice::isOffered)

/** The default voice for the phone's language: what a book's synced "system" voice means here. */
private fun languageDefaultVoice(): AVSpeechSynthesisVoice? =
    AVSpeechSynthesisVoice.voiceWithLanguage(AVSpeechSynthesisVoice.currentLanguageCode())
        ?: offeredVoices().firstOrNull()

private fun AVSpeechSynthesisVoice.toTtsVoice(): TtsVoice {
    val locale = NSLocale.currentLocale
    val languageCode = language.substringBefore('-')
    val regionCode = language.substringAfter('-', missingDelimiterValue = "")
    val languageLabel = locale.localizedStringForLanguageCode(languageCode) ?: language
    val regionLabel = regionCode.takeIf(String::isNotBlank)?.let(locale::localizedStringForCountryCode).orEmpty()
    // Named as Android and the web name a system voice: "Language (Region) · voice - quality".
    val label = if (regionLabel.isBlank()) languageLabel else "$languageLabel ($regionLabel)"
    val quality = parrotQuality(quality)
    val qualityTag = when {
        quality >= QUALITY_VERY_HIGH -> " - Excellent"
        quality >= QUALITY_HIGH -> " - High"
        else -> ""
    }
    return TtsVoice(
        id = identifier,
        name = "$label · $name$qualityTag",
        locale = language,
        quality = quality,
        regionLabel = regionLabel,
        ownName = name,
    )
}

/** iOS default / enhanced / premium onto Android's quality scale (400 high, 500 very high). */
internal fun parrotQuality(quality: AVSpeechSynthesisVoiceQuality): Int = when (quality) {
    AVSpeechSynthesisVoiceQualityPremium -> QUALITY_VERY_HIGH
    AVSpeechSynthesisVoiceQualityEnhanced -> QUALITY_HIGH
    else -> QUALITY_NORMAL
}

private const val QUALITY_NORMAL = 300
private const val QUALITY_HIGH = 400
private const val QUALITY_VERY_HIGH = 500

internal inline fun <T> NSLock.locked(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}

private fun pcm16FileSettings(format: AVAudioFormat): Map<Any?, *> = mapOf(
    AVFormatIDKey to kAudioFormatLinearPCM,
    AVSampleRateKey to format.sampleRate,
    AVNumberOfChannelsKey to format.channelCount,
    AVLinearPCMBitDepthKey to 16,
    AVLinearPCMIsFloatKey to false,
    AVLinearPCMIsBigEndianKey to false,
    AVLinearPCMIsNonInterleaved to false,
)
