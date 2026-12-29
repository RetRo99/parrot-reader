package com.retro99.reader.ui.tts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.retro99.analytics.api.Analytics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File
import okio.Path
import okio.Path.Companion.toOkioPath
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@Single
class AndroidSystemTtsSynthesizer(
    @Provided private val context: Context,
    @Provided private val analytics: Analytics,
) : TtsSynthesizer {

    /** Android broadcasts are hints. Only PackageManager and the bound engine determine which voices can play. */
    val voiceInventoryChanges: Flow<Unit> = callbackFlow {
        var engines = enabledEnginePackages()
        fun refresh(replacedEngine: String? = null) {
            val lostEngine = boundEngine != null && (boundEngine !in engines || boundEngine == replacedEngine)
            if (textToSpeech != null && (lostEngine || engines.isEmpty() || (!initialized && initDeferred?.isCompleted == true))) {
                closeEngine()
            }
            trySend(Unit)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == TextToSpeech.Engine.ACTION_TTS_DATA_INSTALLED) {
                    if (engines.isNotEmpty()) refresh()
                    return
                }
                val pkg = intent.data?.schemeSpecificPart ?: return
                val before = engines
                engines = enabledEnginePackages()
                if (pkg in before || pkg in engines) refresh(pkg.takeIf { intent.action == Intent.ACTION_PACKAGE_REPLACED })
            }
        }
        val packages = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, packages, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(context, receiver, IntentFilter(TextToSpeech.Engine.ACTION_TTS_DATA_INSTALLED), ContextCompat.RECEIVER_EXPORTED)
        refresh()
        awaitClose { context.unregisterReceiver(receiver) }
    }.flowOn(Dispatchers.Main.immediate)

    @Suppress("DEPRECATION")
    private fun enabledEnginePackages(): Set<String> = context.packageManager
        .queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
        .mapNotNullTo(mutableSetOf()) { it.serviceInfo?.packageName }

    @Volatile private var textToSpeech: TextToSpeech? = null
    private var initDeferred: CompletableDeferred<Boolean>? = null
    private var boundEngine: String? = null
    @Volatile private var initialized = false
    @Volatile private var released = false

    private val utteranceCounter = AtomicInteger(0)
    private val stopGeneration = AtomicInteger(0)
    private val pendingResults =
        ConcurrentHashMap<String, CompletableDeferred<TtsSynthesisResult>>()
    private val pendingFiles = ConcurrentHashMap<String, File>()

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            val id = utteranceId ?: return
            val deferred = pendingResults.remove(id) ?: return
            val file = pendingFiles.remove(id)
            if (file != null && file.exists() && file.length() > 0L) {
                deferred.complete(TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, file.toOkioPath()))
            } else {
                file?.delete()
                deferred.complete(
                    TtsSynthesisResult(
                        status = TtsSynthesisStatus.ERROR,
                        error = "TTS produced an empty file",
                    ),
                )
            }
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) {
            fail(utteranceId, "TTS synthesis error")
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            fail(utteranceId, "TTS synthesis error ($errorCode)")
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            cancelUtterance(utteranceId, "TTS stopped")
        }
    }

    /** Completes one utterance as cancelled without touching the other pending requests. */
    private fun cancelUtterance(utteranceId: String?, reason: String) {
        val id = utteranceId ?: return
        pendingResults.remove(id)?.let { deferred ->
            pendingFiles.remove(id)?.delete()
            deferred.complete(
                TtsSynthesisResult(status = TtsSynthesisStatus.CANCELLED, error = reason),
            )
        }
    }

    override fun isReady(): Boolean = initialized && !released

    override suspend fun awaitReady(timeoutMs: Long): Boolean {
        if (isReady()) return true
        return withContext(Dispatchers.Main.immediate) {
            if (released) return@withContext false
            if (isReady()) return@withContext true

            val deferred = initDeferred ?: CompletableDeferred<Boolean>().also { initDeferred = it }

            if (textToSpeech == null) {
                textToSpeech = TextToSpeech(context) { status ->
                    // An engine can synchronously reject initialization or finish after a replacement was installed.
                    Handler(Looper.getMainLooper()).post {
                        if (initDeferred !== deferred) return@post
                        if (status == TextToSpeech.SUCCESS) {
                            initialized = true
                            boundEngine = textToSpeech?.defaultEngine ?: enabledEnginePackages().singleOrNull()
                            textToSpeech?.setOnUtteranceProgressListener(progressListener)
                        }
                        deferred.complete(status == TextToSpeech.SUCCESS)
                    }
                }
            }

            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        }
    }

    override fun availableVoices(): List<TtsVoice> {
        val voices = textToSpeech?.voices ?: return emptyList()
        return voices
            .filter { voice -> !voice.isNetworkConnectionRequired }
            .map { voice ->
                val locale = voice.locale
                TtsVoice(
                    id = voice.name,
                    name = buildVoiceName(voice),
                    locale = locale?.toLanguageTag().orEmpty(),
                    isDownloaded = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty(),
                    quality = voice.quality,
                    latency = voice.latency,
                    requiresNetwork = voice.isNetworkConnectionRequired,
                    regionLabel = locale?.displayCountry.orEmpty(),
                )
            }
            .sortedWith(
                compareByDescending<TtsVoice> { voice -> voice.isHighQuality }
                    .thenBy { voice -> voice.latency }
                    .thenBy { voice -> voice.name },
            )
    }

    override fun defaultVoice(): TtsVoice? {
        val engine = textToSpeech ?: return null
        val voice = resolveOfflineVoice(engine) ?: return null
        return TtsVoice(
            id = voice.name,
            name = buildVoiceName(voice),
            locale = voice.locale?.toLanguageTag().orEmpty(),
            quality = voice.quality,
            latency = voice.latency,
            requiresNetwork = voice.isNetworkConnectionRequired,
            regionLabel = voice.locale?.displayCountry.orEmpty(),
        )
    }

    /** Validation identity only; it deliberately does not participate in prepared-audio keys. */
    override suspend fun resolveSystemVoiceIdentity(voiceId: String?): TtsSystemVoiceIdentity? {
        if (voiceId.neuralVoicePackage() != null) return null
        if (!awaitReady()) return null
        val engine = textToSpeech ?: return null
        return withContext(Dispatchers.IO) {
            val voice = resolveExactVoice(engine, voiceId) ?: return@withContext null
            if (textToSpeech !== engine) return@withContext null
            TtsSystemVoiceIdentity(
                engine = engine.defaultEngine.orEmpty(),
                voiceName = voice.name,
                locale = voice.locale?.toLanguageTag().orEmpty(),
            ).takeIf(TtsSystemVoiceIdentity::isUsable)
        }
    }

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = synthesizeFile(text, voiceId, rate, pitch, null, outputFile.toFile())

    override suspend fun synthesizeExactSystem(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedIdentity: TtsSystemVoiceIdentity,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = synthesizeFile(text, voiceId, rate, pitch, expectedIdentity, outputFile.toFile())

    private suspend fun synthesizeFile(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedIdentity: TtsSystemVoiceIdentity?,
        outputFile: File,
    ): TtsSynthesisResult {
        val generation = stopGeneration.get()
        if (!awaitReady()) {
            return TtsSynthesisResult(
                status = TtsSynthesisStatus.ERROR,
                error = "TTS engine not available",
            )
        }
        val engine = textToSpeech ?: return TtsSynthesisResult(
            status = TtsSynthesisStatus.ERROR,
            error = "TTS engine not available",
        )

        // The catalog methods can block on several service calls. Keep the mutable engine
        // settings and submission together on Main once the selected voice is known.
        val voice = withContext(Dispatchers.IO) {
            resolveExactVoice(engine, voiceId)
                ?: if (expectedIdentity == null && !voiceId.isNullOrBlank()) resolveOfflineVoice(engine) else null
        }

        return withContext(Dispatchers.Main.immediate) {
            if (stopGeneration.get() != generation || textToSpeech !== engine) {
                return@withContext TtsSynthesisResult(TtsSynthesisStatus.CANCELLED, error = "TTS stopped")
            }

            if (expectedIdentity == null) {
                voice?.let(engine::setVoice)
            } else {
                if (voice == null) return@withContext voiceChanged()
                val actualIdentity = TtsSystemVoiceIdentity(
                    engine = engine.defaultEngine.orEmpty(),
                    voiceName = voice.name,
                    locale = voice.locale?.toLanguageTag().orEmpty(),
                )
                if (!expectedIdentity.matches(actualIdentity) || engine.setVoice(voice) == TextToSpeech.ERROR) {
                    return@withContext voiceChanged()
                }
            }
            engine.setSpeechRate(rate.coerceIn(MIN_RATE, MAX_RATE))
            engine.setPitch(pitch.coerceIn(MIN_PITCH, MAX_PITCH))

            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()

            val utteranceId = "tts-${utteranceCounter.incrementAndGet()}"
            val deferred = CompletableDeferred<TtsSynthesisResult>()
            pendingResults[utteranceId] = deferred
            pendingFiles[utteranceId] = outputFile

            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }

            val result = engine.synthesizeToFile(text, params, outputFile, utteranceId)
            if (result == TextToSpeech.ERROR) {
                pendingResults.remove(utteranceId)
                pendingFiles.remove(utteranceId)
                outputFile.delete()
                return@withContext TtsSynthesisResult(
                    status = TtsSynthesisStatus.ERROR,
                    error = "synthesizeToFile rejected the request",
                )
            }

            try {
                withTimeoutOrNull(CALLBACK_TIMEOUT_MS) { deferred.await() } ?: run {
                    // Wedged-engine recovery: only a global stop gets the platform unstuck.
                    stop()
                    TtsSynthesisResult(
                        status = TtsSynthesisStatus.TIMEOUT,
                        error = "TTS synthesis timed out",
                    )
                }
            } catch (error: CancellationException) {
                // Per-utterance cancel only: a cancelled word request must not complete the
                // read-aloud sentence synthesizing beside it as CANCELLED (speak-word path).
                cancelUtterance(utteranceId, error.message ?: "TTS synthesis cancelled")
                throw error
            }
        }
    }

    override fun stop() {
        stopGeneration.incrementAndGet()
        textToSpeech?.stop()
        pendingFiles.values.forEach { file -> file.delete() }
        pendingResults.values.forEach { deferred ->
            deferred.complete(
                TtsSynthesisResult(status = TtsSynthesisStatus.CANCELLED, error = "TTS stopped"),
            )
        }
        pendingResults.clear()
        pendingFiles.clear()
    }

    override suspend fun release() = withContext(Dispatchers.Main.immediate) {
        released = true
        closeEngine()
    }

    private fun closeEngine() {
        initialized = false
        boundEngine = null
        initDeferred?.complete(false)
        stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        initDeferred = null
    }

    private fun resolveExactVoice(engine: TextToSpeech, voiceId: String?): android.speech.tts.Voice? =
        if (voiceId.isNullOrBlank()) {
            resolveOfflineVoice(engine)
        } else {
            engine.voices?.firstOrNull { candidate ->
                candidate.name == voiceId && !candidate.isNetworkConnectionRequired
            }
        }

    private fun voiceChanged() = TtsSynthesisResult(
        status = TtsSynthesisStatus.ERROR,
        error = "System voice identity changed",
    )

    private fun resolveOfflineVoice(engine: TextToSpeech): android.speech.tts.Voice? {
        return engine.defaultVoice?.takeUnless { voice -> voice.isNetworkConnectionRequired }
            ?: engine.voices?.firstOrNull { voice -> !voice.isNetworkConnectionRequired }
    }

    private fun buildVoiceName(voice: android.speech.tts.Voice): String {
        val language = voice.locale?.displayLanguage ?: voice.locale?.toLanguageTag() ?: "Unknown"
        val region = voice.locale?.displayCountry.orEmpty()
        val label = if (region.isBlank()) language else "$language ($region)"
        val distinctLabel = voice.name.takeIf { name -> name.isNotBlank() }
            ?.let { name -> "$label · $name" }
            ?: label
        val qualityTag = when {
            voice.quality >= QUALITY_VERY_HIGH -> "Excellent"
            voice.quality >= QUALITY_HIGH -> "High"
            else -> null
        }
        return if (qualityTag == null) distinctLabel else "$distinctLabel - $qualityTag"
    }

    private fun fail(utteranceId: String?, message: String) {
        val id = utteranceId ?: return
        val deferred = pendingResults.remove(id) ?: return
        pendingFiles.remove(id)?.delete()
        deferred.complete(TtsSynthesisResult(status = TtsSynthesisStatus.ERROR, error = message))
    }

    private companion object {
        const val CALLBACK_TIMEOUT_MS = 30_000L
        const val MIN_RATE = TtsSpeechRate.MIN
        const val MAX_RATE = TtsSpeechRate.MAX
        const val MIN_PITCH = 0.25f
        const val MAX_PITCH = 4.0f
        const val QUALITY_VERY_HIGH = 500
        const val QUALITY_HIGH = 400
    }
}
