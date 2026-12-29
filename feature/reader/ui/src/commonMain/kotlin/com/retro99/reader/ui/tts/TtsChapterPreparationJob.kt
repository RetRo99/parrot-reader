package com.retro99.reader.ui.tts

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ReaderAnalyticsEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

/**
 * The one chapter preparation, app-wide: it must outlive the reader screen, so it is a
 * single with its own scope rather than anything reader-scoped. A [PreparationKeepAlive]
 * only keeps the process alive and shows the progress; the work runs here.
 *
 * Open so each platform's Koin single can supply [directory] (Android: `filesDir`).
 */
open class TtsChapterPreparationJob internal constructor(
    private val directory: TtsModelDirectory,
    private val analytics: Analytics,
    private val generator: TtsAudioGenerator,
    /** Android: `TtsPreparedAudioStore.store`, which the shared expect class does not name. */
    private val preparedStore: () -> TtsPreparedStore,
    private val writes: TtsPreparedChapterWriteCoordinator,
    private val readAloudEngine: TtsReadAloudEngine,
    /** Waits before each sentence; iPhone holds a neural voice off while live reading uses the other engine. */
    private val beforeSentence: suspend (voiceId: String?) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Where a finished chapter is offered for backup. Set by
     * `TtsPreparedChapterBackup`, which is created at app start; nothing else
     * reads it, and preparation works exactly as before when it is null.
     */
    internal var onPrepared: ((PreparedChapterId, PreparedVoiceSettings) -> Unit)? = null

    /**
     * This device's measured preparation speed, voice by voice. Its own file beside the
     * prepared store, never inside it and never in a chapter's manifest.
     */
    private val speedFile = TtsPreparationSpeedFile(directory.path / PREPARATION_SPEED_FILE)

    private val core = TtsChapterPreparationCore(
        sentences = GeneratorSentences(generator, readAloudEngine, beforeSentence),
        chapters = StoreChapters(preparedStore, writes, readAloudEngine::currentlyPlayingChapter) { id, settings -> onPrepared?.invoke(id, settings) },
        scope = scope,
        analytics = AnalyticsLog(analytics),
        usableBytes = { directory.availableBytes() },
        speed = speedFile,
        liveReading = generator.liveSynthesisActive,
    )

    /** What has been measured so far; an empty record when nothing has, or it cannot be read. */
    internal fun measuredSpeed(): TtsPreparationSpeedRecord = speedFile.read()

    val state: StateFlow<TtsChapterPreparationState> = core.state

    init {
        // RA-42: a book deleted under a run that has not stopped gets nothing more written.
        writes.runningBook = { (core.state.value as? TtsChapterPreparationState.Running)?.bookId }
        writes.runningRun = core::runningRun
    }

    internal fun start(input: TtsChapterPreparationInput): TtsChapterPreparationRequest =
        core.start(input)

    internal fun hasRoomFor(sentenceCount: Int): Boolean = core.storageShortfall(sentenceCount) == 0L

    fun cancel() = core.cancel()

    /**
     * The one preparation as the queue runner sees it. An adapter rather than this class
     * implementing the seam directly: the seam is internal and this class is public, and
     * making its members public to satisfy that would widen the job's API for nobody.
     */
    internal fun asQueueExecutor(): TtsPreparationQueueExecutor = object : TtsPreparationQueueExecutor {
        override val state: StateFlow<TtsChapterPreparationState> get() = this@TtsChapterPreparationJob.state
        override fun bookGeneration(bookId: String): Long = writes.bookGeneration(bookId)
        override fun start(input: TtsChapterPreparationInput) = this@TtsChapterPreparationJob.start(input)
        override fun cancel(id: PreparedChapterId?) = this@TtsChapterPreparationJob.core.cancel(id)
        override suspend fun runAutomaticSlice(
            input: TtsChapterPreparationInput,
            deadlineMillis: Long,
            checkpointHref: String,
        ) = this@TtsChapterPreparationJob.runAutomaticSlice(input, deadlineMillis, checkpointHref)
    }

    internal fun key(text: String, settings: PreparedVoiceSettings, language: String?): String =
        core.key(text, settings, language)

    internal suspend fun runAutomaticSlice(
        input: TtsChapterPreparationInput,
        deadlineMillis: Long,
        checkpointHref: String,
    ): TtsAutomaticSliceResult = core.runAutomaticSlice(input, deadlineMillis, checkpointHref)
}

private class GeneratorSentences(
    private val generator: TtsAudioGenerator,
    private val readAloudEngine: TtsReadAloudEngine,
    private val beforeSentence: suspend (voiceId: String?) -> Unit,
    private val sinceBook: Long? = null,
    private val language: String? = null,
) : TtsPreparationSentenceSource {
    override fun since(sinceBook: Long?) = GeneratorSentences(generator, readAloudEngine, beforeSentence, sinceBook, language)

    override fun forBookLanguage(language: String?) =
        GeneratorSentences(generator, readAloudEngine, beforeSentence, sinceBook, language)

    override fun key(text: String, settings: PreparedVoiceSettings): String =
        generator.preparedKey(text, settings.voiceId, settings.rate, settings.pitch, language)

    override suspend fun prepare(
        id: PreparedChapterId,
        text: String,
        settings: PreparedVoiceSettings,
    ): PreparedAudioEncoding {
        beforeSentence(settings.voiceId)
        return generator.prepareSentence(id, text, settings.voiceId, settings.rate, settings.pitch, language, sinceBook)
    }

    override suspend fun prepareMeasured(
        id: PreparedChapterId,
        text: String,
        settings: PreparedVoiceSettings,
    ): PreparedSentenceWork {
        beforeSentence(settings.voiceId)
        return generator.prepareSentenceMeasured(id, text, settings.voiceId, settings.rate, settings.pitch, language, sinceBook)
    }

    override suspend fun prepareAutomaticMeasured(
        id: PreparedChapterId,
        text: String,
        settings: PreparedVoiceSettings,
        checkpointHref: String,
        systemVoiceIdentity: TtsSystemVoiceIdentity?,
    ): PreparedSentenceWork {
        beforeSentence(settings.voiceId)
        return generator.prepareAutomaticSentenceMeasured(
            id, text, settings.voiceId, settings.rate, settings.pitch,
            readAloudEngine.currentlyPlayingChapter(), checkpointHref, systemVoiceIdentity, sinceBook, language,
        )
    }
}

private const val PREPARATION_SPEED_FILE = "tts-preparation-speed.txt"

internal class StoreChapters(
    /** Android: `TtsPreparedAudioStore.store`, which the shared expect class does not name. */
    private val preparedStore: () -> TtsPreparedStore,
    private val writes: TtsPreparedChapterWriteCoordinator,
    private val currentlyPlaying: () -> PreparedChapterId?,
    private val sinceBook: Long? = null,
    private val onPrepared: (PreparedChapterId, PreparedVoiceSettings) -> Unit,
) : TtsPreparationChapterStore {
    override fun since(sinceBook: Long?) = StoreChapters(preparedStore, writes, currentlyPlaying, sinceBook, onPrepared)

    override fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>) {
        fenced(writes.replace(id, sinceBook) { preparedStore().begin(id, settings, keys) })
    }

    override fun beginAutomatic(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        distanceFromCheckpoint: Int,
    ) {
        fenced(writes.replace(id, sinceBook) {
            preparedStore().beginAutomatic(id, settings, keys, distanceFromCheckpoint, whileCharging = true)
        })
    }

    override fun markAutomaticComplete(id: PreparedChapterId, distanceFromCheckpoint: Int) {
        fenced(writes.replace(id, sinceBook) {
            preparedStore().markWhileChargingComplete(id, distanceFromCheckpoint)
        })
    }

    override fun isPrepared(id: PreparedChapterId, key: String): Boolean =
        preparedStore().lookup(id, key) != null

    override fun preparedKeys(id: PreparedChapterId, keys: List<String>): Set<String> =
        preparedStore().preparedKeys(id)

    override fun markComplete(id: PreparedChapterId) {
        fenced(writes.replace(id, sinceBook) { preparedStore().markComplete(id) })
    }

    override fun enforceLimit(active: PreparedChapterId) {
        fenced(writes.replace(active, sinceBook) {
            preparedStore().enforceLimit(active, currentlyPlaying = currentlyPlaying())
        })
    }

    override fun prepared(id: PreparedChapterId, settings: PreparedVoiceSettings) =
        onPrepared(id, settings)

    // RA-53: a write the fence skipped means the book was deleted; the run ends as a cancel, as a sentence's does.
    private fun fenced(written: Boolean) {
        if (!written) throw TtsPreparedBookDeleted()
    }
}

/** Two events per preparation, with no text, no titles and no identifiers. */
private class AnalyticsLog(private val analytics: Analytics) : TtsChapterPreparationAnalytics {
    override fun log(event: TtsChapterPreparationAnalyticsEvent) {
        when (event) {
            is TtsChapterPreparationAnalyticsEvent.Started -> analytics.logEvent(
                ReaderAnalyticsEvent.TtsChapterPreparationStarted(
                    voiceKind = event.voiceKind.analyticsValue,
                    sentenceCount = event.sentenceCount.toLong(),
                ),
            )

            is TtsChapterPreparationAnalyticsEvent.Ended -> analytics.logEvent(
                ReaderAnalyticsEvent.TtsChapterPreparationEnded(
                    voiceKind = event.voiceKind.analyticsValue,
                    sentenceCount = event.sentenceCount.toLong(),
                    outcome = event.outcome,
                    durationMs = event.durationMs,
                ),
            )
        }
    }
}
