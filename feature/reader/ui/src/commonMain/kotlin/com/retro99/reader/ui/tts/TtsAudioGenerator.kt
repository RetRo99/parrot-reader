package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.base.file.systemFileSystem
import okio.FileSystem
import okio.Path
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single

internal class TtsAutomaticStorageBudgetReached : Exception()

/** RA-42 round 5: the run's write was fenced, so its book was deleted; the run ends as cancelled. */
internal class TtsPreparedBookDeleted : Exception()

/**
 * The one synthesis call read-aloud makes. Lets a host test drive synthesis outcomes:
 * [TtsAudioGenerator] itself needs [TtsAudioCache], which needs the platform cache folder.
 */
interface TtsSentenceAudioSource {

    /** [language] is the book's BCP 47 language, null when unknown; it reaches Supertonic and its keys (RA-62). */
    suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): TtsSynthesisResult

    /** Uses the playback-settings key without changing the pitch sent to synthesis. */
    suspend fun synthesizeForPlayback(
        text: String,
        voiceId: String?,
        rate: Float,
        synthesisPitch: Float,
        preparedPitch: Float,
        language: String?,
        offlineOnly: Boolean = false,
    ): TtsSynthesisResult = synthesize(text, voiceId, rate, synthesisPitch, language)

    /** Whether the whole [text] is already in the sentence cache (made earlier): such a sentence is played as it is, never cut into parts. */
    suspend fun isCached(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, preparedPitch: Float = pitch): Boolean = false

    fun preparedKeyOrNull(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): String? = null

    /** A file the engine wrote into the sentence cache itself (a joined cast sentence): counted toward its size cap. */
    fun fileStored(file: Path) {}

    /** Holds [file] out of cache trims while it is queued or playing; every pin is released with [unpinFile]. */
    fun pinFile(file: Path) {}

    fun unpinFile(file: Path) {}

    fun preparedKeyForPlayback(
        text: String,
        voiceId: String?,
        modelVersion: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): String? = null

    suspend fun preparedChapterForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        texts: List<String>,
        language: String?,
    ): TtsPreparedChapterPlayback? = null

    suspend fun preparedAudioForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        key: String,
    ): TtsSynthesisResult? = null
}

data class TtsPreparedChapterPlayback(
    val bookId: String,
    val serverId: String?,
    val chapterHref: String,
    val voiceId: String?,
    val modelVersion: String?,
    val rate: Float,
    val pitch: Float,
    /** One per reader sentence; null where the chapter's sentences changed since it was prepared (RA-15). */
    val keys: List<String?>,
    /** One per reader sentence; 0 where [keys] has no prepared audio. */
    val durationsMs: List<Long>,
    val readLive: Boolean,
    /** The rate its audio was made at: under [rate] for Supertonic prepared above its cap (RA-56). */
    val synthesisRate: Float = rate,
) {
    /** Reader sentences with no prepared audio: read live (RA-15). */
    val unmatched: Int get() = keys.count { key -> key == null }
}

/** An AAC file made for an export: [temporary] when the caller made it by this call and must delete it. */
internal class ExportedSentenceAudio(val file: Path, val temporary: Boolean)

@Single(binds = [TtsAudioGenerator::class, TtsSentenceAudioSource::class])
class TtsAudioGenerator(
    synthesizer: TtsSynthesizer,
    cache: TtsAudioCache,
    prepared: TtsPreparedAudioStore,
    /** Null where nothing prepares chapters (iPhone v1 only plays prepared audio). */
    encoder: TtsPreparedAudioEncoder?,
    writes: TtsPreparedChapterWriteCoordinator,
) : TtsSentenceAudioSource {

    private val store = cache.store
    override fun fileStored(file: Path) = store.onStored(file)
    override fun pinFile(file: Path) = store.pin(file)
    override fun unpinFile(file: Path) = store.unpin(file)

    private val core = TtsAudioGeneratorCore(synthesizer, cache.store, prepared.files, encoder).apply { this.writes = writes }

    /** RA-37: true while live reading uses the voice, which slows preparing. */
    internal val liveSynthesisActive: kotlinx.coroutines.flow.StateFlow<Boolean> get() = core.liveSynthesisActive

    internal suspend fun prepareSentence(
        id: PreparedChapterId, text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, sinceBook: Long? = null,
    ): PreparedAudioEncoding = core.prepareSentence(id, text, voiceId, rate, pitch, language, sinceBook)

    internal suspend fun saveLiveAudio(id: PreparedChapterId, key: String, wav: Path): PreparedAudioEncoding =
        core.saveLiveAudio(id, key, wav)

    /** One sentence as an AAC file for an export (an Anki deck); see [TtsAudioGeneratorCore.exportSentenceAudio]. */
    internal suspend fun exportSentenceAudio(
        text: String, voiceId: String?, rate: Float, pitch: Float, language: String?,
    ): ExportedSentenceAudio? = core.exportSentenceAudio(text, voiceId, rate, pitch, language)

    internal suspend fun writeChapterExportWav(
        sentences: List<String>, voice: TtsVoice, rate: Float, pitch: Float, language: String?,
        output: Path, onProgress: (Int, Int) -> Unit,
    ) = core.writeChapterExportWav(sentences, voice, rate, pitch, language, output, onProgress)

    /** Encodes the supplied live WAV; the caller owns and must delete a successful output file. */
    internal suspend fun encodeLiveAudio(wav: Path): PreparedAudioEncoding = core.encodeLiveAudio(wav)

    internal suspend fun prepareSentenceMeasured(
        id: PreparedChapterId, text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, sinceBook: Long? = null,
    ): PreparedSentenceWork = core.prepareSentenceMeasured(id, text, voiceId, rate, pitch, language, sinceBook)

    internal suspend fun prepareAutomaticSentenceMeasured(
        id: PreparedChapterId,
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        currentlyPlaying: PreparedChapterId?,
        checkpointHref: String,
        expectedSystemVoiceIdentity: TtsSystemVoiceIdentity? = null,
        sinceBook: Long? = null,
        language: String?,
    ): PreparedSentenceWork = core.prepareAutomaticSentenceMeasured(
        id, text, voiceId, rate, pitch, currentlyPlaying, checkpointHref, expectedSystemVoiceIdentity, sinceBook, language,
    )

    /** The prepared-store key for one sentence, so a chapter's order can be planned up front. */
    internal fun preparedKey(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): String =
        checkNotNull(core.preparedKeyOrNull(text, voiceId, rate, pitch, language))

    internal fun preparedKeyFor(text: String, settings: PreparedVoiceSettings, language: String?): String =
        core.preparedKeyFor(text, settings, language)

    override fun preparedKeyOrNull(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): String =
        preparedKey(text, voiceId, rate, pitch, language)

    override fun preparedKeyForPlayback(
        text: String,
        voiceId: String?,
        modelVersion: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): String = core.preparedKeyFor(text, PreparedVoiceSettings(voiceId, modelVersion, rate, pitch), language)

    override suspend fun preparedChapterForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        texts: List<String>,
        language: String?,
    ): TtsPreparedChapterPlayback? = core.preparedChapterForPlayback(bookId, serverId, chapterHref, texts, language)

    override suspend fun preparedAudioForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        key: String,
    ): TtsSynthesisResult? = core.preparedAudioForPlayback(bookId, serverId, chapterHref, key)

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): TtsSynthesisResult = core.synthesize(text = text, voiceId = voiceId, rate = rate, pitch = pitch, language = language)

    override suspend fun synthesizeForPlayback(
        text: String,
        voiceId: String?,
        rate: Float,
        synthesisPitch: Float,
        preparedPitch: Float,
        language: String?,
        offlineOnly: Boolean,
    ): TtsSynthesisResult = core.synthesizeForPlayback(
        text = text,
        voiceId = voiceId,
        rate = rate,
        synthesisPitch = synthesisPitch,
        preparedPitch = preparedPitch,
        language = language,
        offlineOnly = offlineOnly,
    )

    override suspend fun isCached(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, preparedPitch: Float): Boolean =
        core.isCached(text, voiceId, rate, pitch, language, preparedPitch)

    /** Waits for any writer of this cache key without taking the synthesis permit. */
    suspend fun findCached(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
    ): Path? = core.findCached(text = text, voiceId = voiceId, rate = rate, pitch = pitch)
}

/**
 * The generation logic, with the cache as the Context-free [TtsAudioCacheStore], so a host
 * test can drive synthesis outcomes against a real cache directory.
 */
internal class TtsAudioGeneratorCore(
    private val synthesizer: TtsSynthesizer,
    private val cache: TtsAudioCacheStore,
    private val prepared: TtsPreparedAudioFiles? = null,
    private val encoder: TtsPreparedAudioEncoder? = null,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val lockRegistryMutex: Mutex = Mutex(),
    private val nanoTime: () -> Long = monotonicNanos,
) : TtsSentenceAudioSource {

    internal var writes = TtsPreparedChapterWriteCoordinator()

    suspend fun prepareSentence(
        id: PreparedChapterId, text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, sinceBook: Long? = null,
    ): PreparedAudioEncoding = prepareSentenceMeasured(id, text, voiceId, rate, pitch, language, sinceBook).encoding

    suspend fun saveLiveAudio(id: PreparedChapterId, key: String, wav: Path): PreparedAudioEncoding {
        val store = prepared ?: return PreparedAudioEncoding.Failure
        val encoder = encoder ?: return PreparedAudioEncoding.Failure
        return withContext(ioContext) {
            store.findAudio(id, key)?.let { cached ->
                return@withContext PreparedAudioEncoding.Success(cached.file, cached.durationMs)
            }
            if (!wav.isNonEmptyFile()) return@withContext PreparedAudioEncoding.Failure
            val output = createTempFile("live-encode-", ".$PREPARED_AUDIO_EXTENSION", checkNotNull(wav.parent))
            try {
                check(output.deleteQuietly())
                when (val encoded = encoder.encode(wav, output)) {
                    PreparedAudioEncoding.Failure -> PreparedAudioEncoding.Failure
                    is PreparedAudioEncoding.Success -> {
                        writes.replace(id) { store.add(id, key, encoded.file, encoded.durationMs, encoded.encoder, encoded.primingUs) }
                        store.findAudio(id, key)?.let { saved ->
                            PreparedAudioEncoding.Success(saved.file, saved.durationMs)
                        } ?: PreparedAudioEncoding.Failure
                    }
                }
            } finally {
                output.deleteQuietly()
            }
        }
    }

    suspend fun encodeLiveAudio(wav: Path): PreparedAudioEncoding {
        val encoder = encoder ?: return PreparedAudioEncoding.Failure
        return withContext(ioContext) {
            if (!wav.isNonEmptyFile()) return@withContext PreparedAudioEncoding.Failure
            val output = createTempFile("live-encode-", ".$PREPARED_AUDIO_EXTENSION", checkNotNull(wav.parent))
            val traced = TtsTrace.enabled
            val startedMs = if (traced) TtsTrace.clock() else 0L
            val cpuStartMs = if (traced) TtsTrace.threadCpuMs() else 0L
            if (traced) TtsTrace.Encode.begin()
            try {
                check(output.deleteQuietly())
                encoder.encode(wav, output).also { result ->
                    if (result is PreparedAudioEncoding.Failure) output.deleteQuietly()
                }
            } catch (cancelled: CancellationException) {
                output.deleteQuietly()
                throw cancelled
            } catch (error: Exception) {
                output.deleteQuietly()
                throw error
            } finally {
                if (traced) {
                    TtsTrace.Encode.end()
                    TtsTrace.log("encode.job", "wallMs" to TtsTrace.clock() - startedMs, "threadCpuMs" to TtsTrace.threadCpuMs() - cpuStartMs)
                }
            }
        }
    }

    /**
     * The sentence's audio as an AAC file, for a file that leaves the app (an Anki deck): the
     * prepared audio of the same sentence and voice when any chapter holds it (not temporary, and
     * the store keeps it), else made now as a background job (it yields to live reading), with
     * its silence trimmed and encoded (temporary: the caller deletes it). Neither path writes the
     * prepared store, so exporting leaves what the reader prepared as it was. Null when the voice
     * could not speak it, there is no encoder, or the run was cancelled mid-way (which rethrows).
     */
    suspend fun exportSentenceAudio(
        text: String, voiceId: String?, rate: Float, pitch: Float, language: String?,
    ): ExportedSentenceAudio? {
        val encoder = encoder ?: return null
        val effectiveRate = TtsSpeechRate.synthesisRate(voiceId, rate)
        val key = cacheKey(text, voiceId, effectiveRate, pitch, language)
        return withContext(ioContext) {
            prepared?.findAudio(key, markUsed = false)?.let { return@withContext ExportedSentenceAudio(it.file, temporary = false) }
            val generated = generate(text, voiceId, effectiveRate, pitch, preparation = true, language = language)
            var output: Path? = null
            try {
                val wav = generated.result.file
                if (generated.result.status != TtsSynthesisStatus.SUCCESS || wav == null) return@withContext null
                // Only a WAV made for this export is trimmed: a cached one is read-aloud's own.
                val source = if (generated.privateWav != null) trimWavSilence(wav) else wav
                val target = createTempFile("anki-encode-", ".$PREPARED_AUDIO_EXTENSION", checkNotNull(wav.parent))
                output = target
                check(target.deleteQuietly()) // The atomic encoder never overwrites an existing destination.
                when (val encoded = encoder.encode(source, target)) {
                    PreparedAudioEncoding.Failure -> null
                    is PreparedAudioEncoding.Success -> ExportedSentenceAudio(encoded.file, temporary = true).also { output = null }
                }
            } finally {
                generated.privateWav?.deleteQuietly()
                output?.deleteQuietly()
            }
        }
    }

    suspend fun writeChapterExportWav(
        sentences: List<String>, voice: TtsVoice, rate: Float, pitch: Float, language: String?,
        output: Path, onProgress: (Int, Int) -> Unit,
    ) = withContext(ioContext) {
        val systemIdentity = if (voice.isNeural) null else checkNotNull(synthesizer.resolveSystemVoiceIdentity(voice.id))
        writeChapterExportWav(output, sentences, onProgress) { text, consume ->
            val generated = generate(
                text, voice.id, rate, pitch, preparation = true, language = language,
                exactSystemVoice = systemIdentity != null, automaticVoice = true,
                expectedSystemVoiceIdentity = systemIdentity,
            )
            try {
                check(generated.result.status == TtsSynthesisStatus.SUCCESS) { "Voice could not speak the sentence" }
                val wav = checkNotNull(generated.result.file)
                if (generated.privateWav != null) {
                    consume(trimWavSilence(wav))
                } else {
                    cache.pin(wav)
                    try {
                        consume(wav)
                    } finally {
                        cache.unpin(wav)
                    }
                }
            } finally {
                generated.privateWav?.deleteQuietly()
            }
        }
    }

    /**
     * As [prepareSentence], with the time synthesis and encoding took when this call did
     * both. The wait for the synthesis turn is outside the measurement, so a preparation
     * held up by live listening does not look like a slow voice.
     */
    suspend fun prepareSentenceMeasured(
        id: PreparedChapterId, text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, sinceBook: Long? = null,
    ): PreparedSentenceWork {
        var workMs: Long? = null
        var speechFailure: SpeechFailure? = null
        val encoding = prepareSentence(
            id, text, voiceId, rate, pitch, onWork = { measured -> workMs = measured },
            sinceBook = sinceBook, language = language, onSpeechFailure = { speechFailure = it },
        )
        return PreparedSentenceWork(encoding, workMs.takeIf { encoding is PreparedAudioEncoding.Success }, speechFailure)
    }

    suspend fun prepareAutomaticSentenceMeasured(
        id: PreparedChapterId,
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        currentlyPlaying: PreparedChapterId?,
        checkpointHref: String,
        expectedSystemVoiceIdentity: TtsSystemVoiceIdentity? = null,
        sinceBook: Long? = null,
        language: String?,
    ): PreparedSentenceWork {
        var workMs: Long? = null
        val encoding = prepareSentence(
            id, text, voiceId, rate, pitch, { measured -> workMs = measured }, true,
            currentlyPlaying, checkpointHref, expectedSystemVoiceIdentity, sinceBook, language,
        )
        return PreparedSentenceWork(encoding, workMs.takeIf { encoding is PreparedAudioEncoding.Success })
    }

    private suspend fun prepareSentence(
        id: PreparedChapterId,
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        onWork: (Long) -> Unit,
        automatic: Boolean = false,
        currentlyPlaying: PreparedChapterId? = null,
        checkpointHref: String = id.chapterHref,
        expectedSystemVoiceIdentity: TtsSystemVoiceIdentity? = null,
        /** RA-42 round 4: the run's book generation; a write after its book's delete is skipped. */
        sinceBook: Long? = null,
        language: String?,
        onSpeechFailure: (SpeechFailure) -> Unit = {},
    ): PreparedAudioEncoding {
        val store = prepared ?: return PreparedAudioEncoding.Failure
        val encoder = encoder ?: return PreparedAudioEncoding.Failure
        val effectiveRate = TtsSpeechRate.synthesisRate(voiceId, rate)
        val key = cacheKey(text, voiceId, effectiveRate, pitch, language)
        val exactSystemVoice = automatic && voiceId.neuralVoicePackage() == null
        return withContext(ioContext) {
            store.findAudio(id, key)?.let { return@withContext PreparedAudioEncoding.Success(it.file, it.durationMs) }
            if (!exactSystemVoice) store.findAudio(key, markUsed = false)?.let { existing ->
                // Each chapter must remain independently packageable/deletable, even for repeated text.
                if (automatic) {
                    var admitted = false
                    val written = writes.replace(id, sinceBook) {
                        admitted = store.addAutomatically(
                            id, key, existing.file, existing.durationMs, currentlyPlaying, checkpointHref,
                            existing.encoder, existing.primingUs,
                        )
                    }
                    if (!written) throw TtsPreparedBookDeleted()
                    if (!admitted) {
                        if (automatic) throw TtsAutomaticStorageBudgetReached()
                        return@withContext PreparedAudioEncoding.Failure
                    }
                } else {
                    if (!writes.replace(id, sinceBook) {
                            store.add(id, key, existing.file, existing.durationMs, existing.encoder, existing.primingUs)
                        }
                    ) {
                        throw TtsPreparedBookDeleted()
                    }
                }
                val copied = checkNotNull(store.findAudio(id, key))
                return@withContext PreparedAudioEncoding.Success(copied.file, copied.durationMs)
            }
            val generated = generate(
                text, voiceId, effectiveRate, pitch, preparation = true,
                language = language,
                exactSystemVoice = exactSystemVoice,
                automaticVoice = automatic,
                expectedSystemVoiceIdentity = expectedSystemVoiceIdentity,
            )
            val wav = generated.result.file
            if (generated.result.status != TtsSynthesisStatus.SUCCESS || wav == null) {
                if (voiceId.isEndpointVoice()) {
                    SpeechFailure.entries.firstOrNull { it.name == generated.result.error }?.let(onSpeechFailure)
                }
                return@withContext PreparedAudioEncoding.Failure
            }
            var temporary: Path? = null
            try {
                val output = createTempFile("prepared-encode-", ".$PREPARED_AUDIO_EXTENSION", checkNotNull(wav.parent))
                temporary = output
                check(output.deleteQuietly()) // The atomic encoder never overwrites an existing destination.
                val encodeStartedAt = nanoTime()
                val encoded = encoder.encode(wav, output)
                generated.synthesisMs?.let { synthesisMs ->
                    onWork(synthesisMs + (nanoTime() - encodeStartedAt) / NANOS_PER_MS)
                }
                when (encoded) {
                    PreparedAudioEncoding.Failure -> PreparedAudioEncoding.Failure
                    is PreparedAudioEncoding.Success -> {
                        if (exactSystemVoice) {
                            val current = expectedSystemVoiceIdentity?.let { synthesizer.resolveSystemVoiceIdentity(voiceId) }
                            if (expectedSystemVoiceIdentity?.matches(current) != true) {
                                return@withContext PreparedAudioEncoding.Failure
                            }
                        }
                        if (automatic) {
                            var admitted = false
                            val written = writes.replace(id, sinceBook) {
                                admitted = store.addAutomatically(
                                    id, key, encoded.file, encoded.durationMs, currentlyPlaying, checkpointHref,
                                    encoded.encoder, encoded.primingUs,
                                )
                            }
                            if (!written) throw TtsPreparedBookDeleted()
                            if (!admitted) {
                                if (automatic) throw TtsAutomaticStorageBudgetReached()
                                return@withContext PreparedAudioEncoding.Failure
                            }
                        } else {
                            if (!writes.replace(id, sinceBook) {
                                    store.add(id, key, encoded.file, encoded.durationMs, encoded.encoder, encoded.primingUs)
                                }
                            ) {
                                throw TtsPreparedBookDeleted()
                            }
                        }
                        val stored = checkNotNull(store.findAudio(id, key))
                        generated.privateWav?.let { privateWav ->
                            withSynthesisLock(key) {
                                if (cache.get(key) == null) {
                                    // The optional ordinary-cache copy is published only after encoding
                                    // succeeds. A failed background encode can never delete a live file.
                                    runCatching {
                                        systemFileSystem.atomicMove(privateWav, cache.fileFor(key))
                                        cache.onStored(cache.fileFor(key))
                                    }
                                }
                            }
                        }
                        PreparedAudioEncoding.Success(stored.file, stored.durationMs)
                    }
                }
            } finally {
                temporary?.deleteQuietly()
                generated.privateWav?.deleteQuietly()
            }
        }
    }

    internal fun preparedKey(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): String =
        cacheKey(text, voiceId, TtsSpeechRate.synthesisRate(voiceId, rate), pitch, language)

    internal fun preparedKeyFor(text: String, settings: PreparedVoiceSettings, language: String?): String =
        preparedKeyAt(text, settings, TtsSpeechRate.synthesisRate(settings.voiceId, settings.rate), language)

    private fun preparedKeyAt(text: String, settings: PreparedVoiceSettings, synthesisRate: Float, language: String?): String =
        cache.key(
            voiceId = settings.voiceId.orEmpty(),
            modelVersion = settings.modelVersion,
            rate = synthesisRate,
            pitch = settings.pitch,
            text = text,
            language = supertonicKeyLanguage(settings.voiceId, language),
        )

    override fun preparedKeyOrNull(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?): String =
        preparedKey(text, voiceId, rate, pitch, language)

    override fun preparedKeyForPlayback(
        text: String,
        voiceId: String?,
        modelVersion: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): String = preparedKeyFor(text, PreparedVoiceSettings(voiceId, modelVersion, rate, pitch), language)

    override suspend fun preparedChapterForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        texts: List<String>,
        language: String?,
    ): TtsPreparedChapterPlayback? = withContext(ioContext) {
        val store = prepared ?: return@withContext null
        val id = PreparedChapterId(bookId, serverId, chapterHref)
        val manifest = store.playableChapter(id) ?: return@withContext null
        val settings = PreparedVoiceSettings(
            manifest.voiceId, manifest.modelVersion, manifest.rate, manifest.pitch, manifest.language,
        )
        // RA-15: matched sentence by sentence, so a small change in how the chapter splits
        // still plays the prepared audio of every sentence that did not change.
        // Played after its known priming, so each sentence is that much shorter (RA-25).
        val prepared = manifest.sentences.associate { entry ->
            entry.key to preparedPlaybackDurationMs(checkNotNull(entry.durationMs), entry.primingUs)
        }
        // RA-56: a chapter prepared above Supertonic's cap before it existed holds audio made at
        // the rate it names, hashed so; tried when the capped keys find nothing.
        val synthesisRate = preparedSynthesisRate(settings.voiceId, settings.rate) { rate ->
            texts.any { text -> preparedKeyAt(text, settings, rate, language) in prepared }
        }
        val keys = texts.map { text -> preparedKeyAt(text, settings, synthesisRate, language).takeIf { key -> key in prepared } }
        // Every sentence changed is still returned: the reader then says the chapter is read live (RA-15).
        TtsPreparedChapterPlayback(
            bookId = bookId,
            serverId = serverId,
            chapterHref = chapterHref,
            voiceId = settings.voiceId,
            modelVersion = settings.modelVersion,
            rate = settings.rate,
            pitch = settings.pitch,
            keys = keys,
            durationsMs = keys.map { key -> key?.let(prepared::getValue) ?: 0L },
            readLive = store.readLive(id),
            synthesisRate = synthesisRate,
        )
    }

    override suspend fun preparedAudioForPlayback(
        bookId: String,
        serverId: String?,
        chapterHref: String,
        key: String,
    ): TtsSynthesisResult? = withContext(ioContext) {
        val audio = prepared?.findAudio(PreparedChapterId(bookId, serverId, chapterHref), key, markUsed = true)
            ?: return@withContext null
        audio.playbackResult()
    }

    private val synthesisLocks = mutableMapOf<String, LockEntry>()
    private val synthesisGate = TtsSynthesisPriorityGate()
    internal val liveSynthesisActive get() = synthesisGate.liveActive
    private data class GeneratedAudio(
        val result: TtsSynthesisResult,
        val privateWav: Path? = null,
        /** Time inside the synthesis turn; null when nothing was synthesized. */
        val synthesisMs: Long? = null,
    )

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        language: String?,
    ): TtsSynthesisResult = generate(text, voiceId, rate, pitch, preparation = false, language = language).result

    override suspend fun synthesizeForPlayback(
        text: String,
        voiceId: String?,
        rate: Float,
        synthesisPitch: Float,
        preparedPitch: Float,
        language: String?,
        offlineOnly: Boolean,
    ): TtsSynthesisResult = generate(
        text = text,
        voiceId = voiceId,
        rate = rate,
        pitch = synthesisPitch,
        preparation = false,
        language = language,
        preparedPitch = preparedPitch,
        offlineOnly = offlineOnly,
    ).result

    private suspend fun generate(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        preparation: Boolean,
        language: String?,
        preparedPitch: Float = pitch,
        exactSystemVoice: Boolean = false,
        automaticVoice: Boolean = false,
        offlineOnly: Boolean = false,
        expectedSystemVoiceIdentity: TtsSystemVoiceIdentity? = null,
    ): GeneratedAudio {
        val effectiveRate = TtsSpeechRate.synthesisRate(voiceId, rate)
        return withContext(ioContext) {
            val modelVersion = synthesizer.activeModelVersion(voiceId)
            val key = cacheKey(text, voiceId, effectiveRate, pitch, language, modelVersion)
            if (!preparation && prepared != null) {
                val preparedKey = if (preparedPitch == pitch) key
                else cacheKey(text, voiceId, effectiveRate, preparedPitch, language, modelVersion)
                prepared.findAudio(preparedKey)?.let { audio ->
                    return@withContext GeneratedAudio(audio.playbackResult())
                }
            }
            // A preparation holds the key's lock only for the cache check: it writes to a private
            // file, so a live request for the same sentence must not queue behind its whole
            // synthesis (dfix-play-stuck). The priority gate then preempts it like any other.
            suspend fun synthesizeNow(): GeneratedAudio {
                val outputFile = if (preparation) {
                    // Android trims the cache directory away when the disk is nearly full.
                    val directory = checkNotNull(cache.fileFor(key).parent).also { systemFileSystem.createDirectories(it) }
                    createTempFile("prepared-synthesis-", ".wav", directory)
                } else cache.fileFor(key)
                var synthesisMs: Long? = null
                val result = try {
                    synthesisGate.run(preparation) {
                        val startedAt = nanoTime()
                        val result = if (offlineOnly) {
                            synthesizer.synthesizeOffline(text, voiceId, effectiveRate, pitch, outputFile, language)
                        } else if (automaticVoice) {
                            synthesizer.synthesizeAutomatic(
                                text, voiceId, effectiveRate, pitch, expectedSystemVoiceIdentity, outputFile, language,
                            )
                        } else synthesizer.synthesize(text, voiceId, effectiveRate, pitch, outputFile, language)
                        result.also { synthesisMs = (nanoTime() - startedAt) / NANOS_PER_MS }
                    }.also {
                        // A voice that finished although its preparation was cancelled: the
                        // private WAV has no owner any more, so it goes like any failure's.
                        if (preparation) currentCoroutineContext().ensureActive()
                    }
                } catch (error: Throwable) {
                    outputFile.deleteQuietly()
                    throw error
                }
                val resultFile = result.file
                if (
                    result.status == TtsSynthesisStatus.SUCCESS &&
                    resultFile != null &&
                    systemFileSystem.exists(resultFile)
                ) {
                    if (!preparation) cache.onStored(resultFile)
                    return GeneratedAudio(result.copy(
                        durationMs = result.durationMs ?: cache.durationMs(resultFile),
                    ), if (preparation) resultFile else null, synthesisMs)
                }
                // TTS-F03: the output file is the cache entry, so anything a failed or
                // cancelled synthesis left there would be served as a valid hit forever.
                // The rule holds here for every synthesizer, whatever each one deletes.
                outputFile.deleteQuietly()
                return GeneratedAudio(result)
            }
            suspend fun cacheHit(): GeneratedAudio? =
                if (exactSystemVoice) null else cachedAudio(key, text, voiceId)?.let { cachedFile ->
                    GeneratedAudio(TtsSynthesisResult(
                        status = TtsSynthesisStatus.SUCCESS,
                        file = cachedFile,
                        durationMs = cache.durationMs(cachedFile),
                        cached = true,
                    ))
                }
            if (preparation) withSynthesisLock(key) { cacheHit() } ?: synthesizeNow()
            else withSynthesisLock(key) { cacheHit() ?: synthesizeNow() }
        }
    }

    /** Answered without synthesis: the cache or the prepared store holds it (what [generate] would return flagged cached). */
    override suspend fun isCached(text: String, voiceId: String?, rate: Float, pitch: Float, language: String?, preparedPitch: Float): Boolean =
        // The store reads manifests from disk: off the caller's (main) thread, as generate() does.
        withContext(ioContext) {
            val preparedKey = cacheKey(text, voiceId, TtsSpeechRate.synthesisRate(voiceId, rate), preparedPitch, language)
            prepared?.findAudio(preparedKey, markUsed = false) != null || findCached(text, voiceId, rate, pitch, language) != null
        }

    suspend fun findCached(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        language: String? = null,
    ): Path? {
        val key = cacheKey(text, voiceId, TtsSpeechRate.synthesisRate(voiceId, rate), pitch, language = language)
        return withSynthesisLock(key) { cachedAudio(key, text, voiceId, delete = false) }
    }

    /**
     * The cached file, unless it is the full-length silence a build before the NaN fix saved for a
     * neural voice: that one goes, so the sentence is made again. A sentence with nothing to say
     * is silent on purpose, and so is the short silence a text with no tokens gets. The caller
     * holds the key's lock because live synthesis writes directly to this path. [findCached]
     * reports a miss for stale silence and leaves removal to the next synthesis.
     */
    private fun cachedAudio(key: String, text: String, voiceId: String?, delete: Boolean = true): Path? {
        val file = cache.get(key) ?: return null
        if (voiceId.neuralVoicePackage() == null || !hasSomethingToSay(text) || !cache.isSilent(file)) return file
        if ((cache.durationMs(file) ?: 0L) <= NOTHING_TO_SAY_SILENCE_SECONDS * 1000) return file
        if (delete) file.deleteQuietly()
        return null
    }

    private fun cacheKey(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        language: String?,
        modelVersion: String? = synthesizer.activeModelVersion(voiceId),
    ): String =
        cache.key(
            voiceId = voiceId.orEmpty(),
            modelVersion = modelVersion,
            rate = rate,
            pitch = pitch,
            text = text,
            language = supertonicKeyLanguage(voiceId, language),
        )

    private suspend fun <T> withSynthesisLock(key: String, block: suspend () -> T): T {
        val entry = lockRegistryMutex.withLock {
            synthesisLocks.getOrPut(key) { LockEntry(Mutex()) }.also { lockEntry ->
                lockEntry.users++
            }
        }

        return try {
            entry.mutex.withLock { block() }
        } finally {
            // A cancelled waiter still owns its registry reference until it is decremented.
            withContext(NonCancellable) {
                lockRegistryMutex.withLock {
                    entry.users--
                    if (entry.users == 0) {
                        synthesisLocks.remove(key)
                    }
                }
            }
        }
    }

    private data class LockEntry(
        val mutex: Mutex,
        var users: Int = 0,
    )

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
        private val clockStart = TimeSource.Monotonic.markNow()
        /** Only differences are used, like `System.nanoTime`. */
        val monotonicNanos: () -> Long = { clockStart.elapsedNow().inWholeNanoseconds }
    }

}
