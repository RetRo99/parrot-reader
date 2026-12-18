package com.retro99.reader.ui.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.PreparedChapterClaimResult
import com.retro99.books.domain.PreparedChapterClaims
import com.retro99.database.api.tts.PrepareActivityDatabase
import com.retro99.database.api.tts.PrepareActivityEntity
import com.retro99.database.api.tts.TtsAutomaticPreparationDatabase
import com.retro99.database.api.tts.TtsAutomaticPreparationSkip
import com.retro99.database.api.tts.TtsAutomaticPreparationSummary
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.SourceDeviceIdentity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okio.Path
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * A speech-server voice ([ENDPOINT_VOICE_ID]) never gets automatic (charging-time) preparation:
 * every chapter would be one request to the reader's own server. The guard is in
 * [TtsChapterAudioQueue.refreshAutomaticQueue], so this runs the real queue and watches the one
 * thing it does right after the guard, looking for the book file ([cachedEbookPath]).
 *
 * The server's voice is listed and the setup is otherwise identical to the control case, so
 * without the guard the loop would carry on to the book file; the control shows it does for
 * a voice that is allowed. Needs Robolectric only for the real model/cache directories.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsAutomaticQueueSpeechServerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val systemIdentity = TtsSystemVoiceIdentity(engine = "engine", voiceName = "voice", locale = "en-US")

    @Test
    fun `automatic refresh never looks for a book file when the voice is the speech server`() = runTest {
        val looked = refreshWith(voiceId = ENDPOINT_VOICE_ID)

        assertEquals(emptyList(), looked, "a speech-server voice must be skipped before any book is opened")
    }

    @Test
    fun `control - the same setup with the system voice does look for the book file`() = runTest {
        val looked = refreshWith(voiceId = null)

        assertEquals(listOf(BOOK), looked, "the setup must reach the book lookup, or the case above proves nothing")
    }

    /** Runs one refresh with the given voice chosen; returns the books whose file the queue looked for. */
    private suspend fun refreshWith(voiceId: String?): List<String> {
        val now = Clock.System.now().toEpochMilliseconds()
        val settings = ReaderSettingsDomainModel(
            ttsVoiceId = voiceId,
            prepareUpcomingWhileCharging = true,
            deviceVoiceListenedHere = true,
        )
        val looked = mutableListOf<String>()
        val writes = TtsPreparedChapterWriteCoordinator()
        val directory = TtsModelDirectory(context)
        val prepared = TtsPreparedAudioStore(context)
        val synthesizer = ServerListingSynthesizer(systemIdentity)
        val generator = TtsAudioGenerator(synthesizer, TtsAudioCache(TtsCacheDirectory(context)), prepared, null, writes)
        val engine = unused<TtsReadAloudEngine>()
        val analytics = RecordingAnalytics()
        val queue = TtsChapterAudioQueue(
            analytics = analytics,
            jobs = TtsPreparationQueueRunnerTest.FakeJobs(),
            history = unused(),
            automaticPreparation = NoSkips,
            libraryBooks = unused(),
            books = unused(),
            deviceFiles = unused(), // its failure is swallowed by cachedBookPath
            activity = OneRow(
                PrepareActivityEntity(
                    deviceId = DEVICE, bookId = BOOK, serverId = "", chapterHref = "c1.xhtml",
                    lastActiveAtMs = now, lastListenedAtMs = now,
                ),
            ),
            deviceIdentity = InstallationDeviceIdentity { SourceDeviceIdentity(DEVICE) },
            backupAccount = object : com.retro99.reader.ui.tts.PreparedBackupAccount {
                override suspend fun snapshot(): PreparedBackupAccountSnapshot? = null
            },
            preparation = TtsChapterPreparationJob(directory, analytics, generator, { prepared.store }, writes, engine),
            preparedChapterBackup = TtsPreparedChapterBackupCore(
                directory = directory,
                preparedStore = { prepared.store },
                audioCache = unused(),
                audioGenerator = unused(),
                writes = writes,
                readAloudEngine = engine,
                getReaderSettingsUseCase = unused(),
                transfers = unused(),
                account = unused(),
                network = unused(),
                analytics = analytics,
            ),
            readAloudEngine = engine,
            preparedStore = { prepared.store },
            synthesizer = synthesizer,
            modelManager = unused(),
            getReaderSettingsUseCase = GetReaderSettingsUseCase(readerSettings(settings)),
            saveReaderSettingsUseCase = unused(),
            publicationService = unused(),
            cachedEbookPath = { bookId -> looked += bookId; null },
            chapterClaims = NoClaims,
            chapterText = { unused() },
            chapterTitles = { emptyMap() },
            lastRunWhen = { "" },
            keepAlive = object : PreparationKeepAlive {
                override fun start() = Unit
                override fun update(state: TtsChapterPreparationState) = Unit
                override fun stop(state: TtsChapterPreparationState) = Unit
            },
        )

        // The queue takes its terms store from Koin (not started here) when it checks a voice pack.
        TtsChapterAudioQueue::class.java.getDeclaredField("supertonicTermsStore\$delegate")
            .apply { isAccessible = true }.set(queue, lazyOf(unused<SupertonicTermsStore>()))

        queue.refreshAutomaticQueue()
        assertTrue(synthesizer.availableVoices().any { it.id == ENDPOINT_VOICE_ID }, "setup: the server voice is listed")
        return looked
    }

    /** Only getReaderSettings is read; any other call fails loudly. */
    private fun readerSettings(settings: ReaderSettingsDomainModel): ReaderSettingsRepository =
        Proxy.newProxyInstance(
            ReaderSettingsRepository::class.java.classLoader, arrayOf(ReaderSettingsRepository::class.java),
        ) { _, method, _ ->
            if (method.name == "getReaderSettings") flowOf(settings) else error("unexpected call ${method.name}")
        } as ReaderSettingsRepository

    /** Interface: a proxy that fails on any call. Class: allocated without its constructor. */
    private inline fun <reified T : Any> unused(): T {
        val type = T::class.java
        if (type.isInterface) {
            return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> error("unexpected call ${method.name}") } as T
        }
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type) as T
    }

    /** Lists the speech-server voice and one system voice whose identity matches, so neither check is what stops a candidate. */
    private class ServerListingSynthesizer(private val system: TtsSystemVoiceIdentity) : TtsSynthesizer {
        private val server = TtsVoice(id = ENDPOINT_VOICE_ID, name = "Server", locale = "en-US", isNeural = true)
        override fun isReady() = true
        override suspend fun awaitReady(timeoutMs: Long) = true
        override fun availableVoices(): List<TtsVoice> = listOf(server)
        override fun defaultVoice(): TtsVoice = server
        override suspend fun resolveSystemVoiceIdentity(voiceId: String?) = system
        override suspend fun synthesize(
            text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?,
        ) = TtsSynthesisResult(status = TtsSynthesisStatus.ERROR)
        override fun stop() = Unit
        override suspend fun release() = Unit
    }

    private class OneRow(private val row: PrepareActivityEntity) : PrepareActivityDatabase {
        override fun observeAll(): Flow<List<PrepareActivityEntity>> = flowOf(listOf(row))
        override suspend fun getAll() = listOf(row)
        override suspend fun get(deviceId: String, bookId: String, serverId: String) = null
        override suspend fun upsert(activity: PrepareActivityEntity) = Unit
        override suspend fun upsertIfNewer(activity: PrepareActivityEntity) = false
        override suspend fun setRemoteRevision(deviceId: String, bookId: String, serverId: String, revision: Long) = Unit
        override suspend fun purgeOlderThan(cutoffMs: Long) = Unit
    }

    private object NoSkips : TtsAutomaticPreparationDatabase {
        override fun observeSkips(): Flow<List<TtsAutomaticPreparationSkip>> = flowOf(emptyList())
        override suspend fun suppress(skip: TtsAutomaticPreparationSkip) = Unit
        override suspend fun clearSuppression(bookId: String, serverId: String?, chapterHref: String) = Unit
        override fun observeSummary(): Flow<TtsAutomaticPreparationSummary?> = flowOf(null)
        override suspend fun recordSuccessfulChapter(
            completedAtMs: Long, localNightKey: String, bookId: String, fromCloud: Boolean,
        ) = Unit
    }

    private object NoClaims : PreparedChapterClaims {
        override suspend fun claim(libraryBookId: String, relativePath: String, deviceId: String, deviceKind: String?) =
            PreparedChapterClaimResult.Unreachable
        override suspend fun release(libraryBookId: String, relativePath: String, deviceId: String) = false
        override suspend fun heldByOthers(libraryBookId: String, deviceId: String) = null
    }

    private companion object {
        const val BOOK = "book-1"
        const val DEVICE = "this-phone"
    }
}
