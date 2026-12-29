package com.retro99.reader.ui.tts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Home's Listen dismisses its reader while the engine is still playing. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsLiveSaveWithoutReaderTest {
    @Test
    fun `completed audio is saved with no reader controller`() = checkLiveSave(DeleteAt.NEVER)

    @Test
    fun `deleting a chapter drops already finished audio even while the worker is waiting`() =
        checkLiveSave(DeleteAt.BEFORE_BACKUP)

    @Test
    fun `deleting from a completion observer drops already finished audio`() = checkLiveSave(DeleteAt.ON_COMPLETION)

    private enum class DeleteAt { NEVER, BEFORE_BACKUP, ON_COMPLETION }

    private fun checkLiveSave(deleteAt: DeleteAt) = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = TtsAudioCache(TtsCacheDirectory(context))
        val prepared = TtsPreparedAudioStore(context).store
        val saveScheduler = TestCoroutineScheduler()
        val backupScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(saveScheduler))
        val player = FakeTtsEnginePlayer()
        val source = object : TtsSentenceAudioSource by FakeSentenceAudioSource(checkNotNull(cache.store.fileFor("test").parent)) {
            override fun preparedKeyForPlayback(
                text: String, voiceId: String?, modelVersion: String?, rate: Float, pitch: Float, language: String?,
            ): String = cache.store.key(voiceId.orEmpty(), modelVersion, rate, pitch, text, language)
        }
        val engine = TtsReadAloudEngine(
            FakeTtsSynthesizer(), source, FakeReadAloudMediaSession(),
            FakeTtsEnginePlayerProvider(player), StandardTestDispatcher(testScheduler),
        )
        try {
            val settings = mockk<GetReaderSettingsUseCase>()
            every { settings() } returns flowOf(ReaderSettingsDomainModel(saveAudioWhileListening = true))
            val generator = mockk<TtsAudioGenerator>()
            coEvery { generator.encodeLiveAudio(any()) } coAnswers {
                val encoded = checkNotNull(firstArg<okio.Path>().parent) / "encoded.m4a"
                encoded.writeBytes(ByteArray(64) { 1 })
                PreparedAudioEncoding.Success(encoded, 1_000)
            }
            val backup = TtsPreparedChapterBackupCore(
                directory = TtsModelDirectory(context),
                preparedStore = { prepared },
                audioCache = cache,
                audioGenerator = generator,
                writes = TtsPreparedChapterWriteCoordinator(),
                readAloudEngine = engine,
                getReaderSettingsUseCase = settings,
                transfers = mockk(relaxed = true),
                account = mockk(relaxed = true),
                network = mockk(relaxed = true),
                analytics = RecordingAnalytics(),
                scope = backupScope,
            )
            backup.initialize()
            saveScheduler.runCurrent()
            val id = PreparedChapterId("book", "local", "c.xhtml")
            if (deleteAt == DeleteAt.ON_COMPLETION) {
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    engine.finishedSentences.first()
                    backup.deleteLocal(id)
                }
            }
            val texts = listOf("I heard this sentence.", "I skipped this sentence.")
            val keys = texts.map { source.preparedKeyForPlayback(it, null, null, 1f, 1f, null)!! }
            engine.setPlaybackInfo(TtsPlaybackInfo("local", id.bookId, BookType.EBOOK, "Book", "Chapter", null, id.chapterHref))
            engine.setSentences(texts.mapIndexed { index, text -> TtsSentence(index, "p$index", text) })
            launch { engine.playFrom(0, null, 1f, 1f, showPlaybackNotification = false) }
            runCurrent()
            player.reportPlaylistItem()
            player.reportReady()
            player.reportPlaying(true)
            player.finishCurrentItem()
            runCurrent()
            if (deleteAt == DeleteAt.BEFORE_BACKUP) backup.deleteLocal(id)
            saveScheduler.runCurrent()

            if (deleteAt == DeleteAt.NEVER) {
                assertEquals(1_000L, assertNotNull(prepared.lookup(id, keys[0])).durationMs)
            } else {
                assertNull(prepared.lookup(id, keys[0]))
            }
            assertNull(prepared.lookup(id, keys[1]))
        } finally {
            backupScope.cancel()
            saveScheduler.runCurrent()
            engine.close()
        }
    }
}
