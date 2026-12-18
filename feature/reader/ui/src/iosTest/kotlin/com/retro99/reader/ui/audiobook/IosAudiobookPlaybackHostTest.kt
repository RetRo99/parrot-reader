package com.retro99.reader.ui.audiobook

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.ui.playback.AudioExtrasSettings
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.NowPlayingOwnership
import com.retro99.reader.ui.playback.NowPlayingOwnership.Owner
import com.retro99.reader.ui.tts.IosReadAloudMediaSession
import com.retro99.reader.ui.tts.ReadAloudNowPlaying
import com.retro99.reader.ui.tts.ReadAloudRemoteCommands
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.statistics.domain.StatisticsRepository
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import com.retro99.statistics.domain.model.ReadingStreakDomainModel
import com.retro99.statistics.domain.usecase.SaveReadingSessionUseCase
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import platform.Foundation.NSData
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

// runBlocking, not runTest: the track player's own loops would keep runTest's virtual clock running forever.
/**
 * QA-BUG-1206 and QA-BUG-1209 on the audiobook side: the iPhone's one lock screen and one audio session
 * belong to whoever plays now, and the other player must not overwrite, clear or switch them off.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IosAudiobookPlaybackHostTest {
    private class FakeAudiobookBridge : AudiobookNowPlaying {
        var shows = 0
        var artworks = 0
        var updates = 0
        var clears = 0
        override fun show(title: String, author: String?, commands: AudiobookRemoteCommands) {
            shows++
        }
        override fun showArtwork(png: NSData) {
            artworks++
        }
        override fun update(durationSeconds: Double, elapsedSeconds: Double, rate: Double, trackIndex: Int, trackCount: Int) {
            updates++
        }
        override fun clear() {
            clears++
        }
    }

    private class FakeReadAloudBridge : ReadAloudNowPlaying {
        var shows = 0
        var updates = 0
        var clears = 0
        override fun show(title: String, artist: String, commands: ReadAloudRemoteCommands) {
            shows++
        }
        override fun showArtwork(image: NSData) = Unit
        override fun update(durationSeconds: Double, elapsedSeconds: Double, rate: Double) {
            updates++
        }
        override fun clear() {
            clears++
        }
    }

    private val audiobookBridge = FakeAudiobookBridge()
    private val readAloudBridge = FakeReadAloudBridge()
    private val ownership = NowPlayingOwnership()
    private lateinit var host: IosAudiobookPlaybackHost
    private var sessionOffs = 0

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AudiobookNowPlayingRegistry.register(audiobookBridge)
        host = newHost()
        host.ownership = ownership
        host.deactivateSession = { sessionOffs++ }
    }

    @AfterTest
    fun tearDown() {
        host.release()
        NowPlayingOwnership.shared.release(Owner.READ_ALOUD)
        NowPlayingOwnership.shared.release(Owner.AUDIOBOOK)
        NowPlayingOwnership.shared.endSessionUse(Owner.READ_ALOUD)
        Dispatchers.resetMain()
    }

    private fun newHost() = IosAudiobookPlaybackHost(
        IosNowPlayingProvider(),
        OpenReadingSession(InMemoryPreferences(), SaveReadingSessionUseCase(Rows()), Profiles()),
        AudioExtrasSettings(InMemoryPreferences()),
    )

    private fun readAloud(owner: NowPlayingOwnership = ownership) =
        IosReadAloudMediaSession(ownership = owner, nowPlaying = { readAloudBridge }, deactivateSession = { sessionOffs++ })

    @Test
    fun `the audiobook's periodic updates leave the lock screen alone while read aloud owns it`() = runBlocking {
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        host.showOnLockScreen(10.0, 1.0, 1.0)
        assertEquals(1, audiobookBridge.updates)

        ownership.claim(Owner.READ_ALOUD)
        host.showOnLockScreen(10.0, 2.0, 1.0)

        assertEquals(1, audiobookBridge.updates)
    }

    @Test
    fun `a metadata refresh does not take the lock screen back from read aloud`() = runBlocking {
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        ownership.claim(Owner.READ_ALOUD)

        host.updateNowPlayingBookInfo("b", "Book renamed", null, null)

        assertEquals(1, audiobookBridge.shows)
        assertTrue(ownership.owns(Owner.READ_ALOUD))
    }

    @Test
    fun `a metadata refresh keeps showing the book while the audiobook owns the lock screen`() = runBlocking {
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)

        host.updateNowPlayingBookInfo("b", "Book renamed", null, null)

        assertEquals(2, audiobookBridge.shows)
        assertTrue(ownership.owns(Owner.AUDIOBOOK))
    }

    @Test
    fun `a cover that arrives after read aloud took over is dropped`() = runBlocking {
        val cover = CompletableDeferred<NSData?>()
        host.coverLoader = { cover.await() }
        host.start()
        host.setCurrentBook("s", "b", "Book", "https://example.test/c.png", null)
        ownership.claim(Owner.READ_ALOUD)

        cover.complete(NSData())

        assertEquals(0, audiobookBridge.artworks)
    }

    @Test
    fun `a cover that arrives while the audiobook still owns the lock screen is shown`() = runBlocking {
        val cover = CompletableDeferred<NSData?>()
        host.coverLoader = { cover.await() }
        host.start()
        host.setCurrentBook("s", "b", "Book", "https://example.test/c.png", null)

        cover.complete(NSData())

        assertEquals(1, audiobookBridge.artworks)
    }

    @Test
    fun `an audiobook still playing gets its lock screen back when read aloud stops`() = runBlocking {
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        host.showOnLockScreen(10.0, 1.0, 1.0)
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)

        session.stop()

        assertEquals(1, readAloudBridge.clears)
        assertEquals(2, audiobookBridge.shows)
        assertTrue(ownership.owns(Owner.AUDIOBOOK))
    }

    @Test
    fun `a paused audiobook is not put back on the lock screen when read aloud stops`() = runBlocking {
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        host.showOnLockScreen(10.0, 1.0, 0.0)
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)

        session.stop()

        assertEquals(1, audiobookBridge.shows)
        assertEquals(false, ownership.owns(Owner.AUDIOBOOK))
    }

    @Test
    fun `releasing the audiobook keeps the audio session on while read aloud uses it for QA-BUG-1209`() = runBlocking {
        host.start()
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)

        host.release()

        assertEquals(0, sessionOffs)
    }

    @Test
    fun `the last player out switches the audio session off when read aloud stops after the audiobook`() = runBlocking {
        host.start()
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)
        host.release()

        session.stop()

        assertEquals(1, sessionOffs)
    }

    @Test
    fun `read aloud stopping leaves the audio session on while the audiobook still uses it`() = runBlocking {
        host.start()
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)

        session.stop()

        assertEquals(0, sessionOffs)
    }

    @Test
    fun `read aloud gets its lock screen back when the audiobook that took it is released`() = runBlocking {
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        assertTrue(ownership.owns(Owner.AUDIOBOOK))

        host.release()

        assertTrue(ownership.owns(Owner.READ_ALOUD))
        assertEquals(2, readAloudBridge.shows)
        session.stop()
    }

    @Test
    fun `a stopped read aloud does not take the lock screen when the audiobook is released`() = runBlocking {
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        session.stop()

        host.release()

        assertEquals(1, readAloudBridge.shows)
        assertEquals(false, ownership.owns(Owner.READ_ALOUD))
    }

    @Test
    fun `a finished audiobook does not take the lock screen back when read aloud stops`() = runBlocking {
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        host.showOnLockScreen(10.0, 1.0, 1.0)
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)
        host.bookEnded()

        session.stop()

        assertEquals(1, audiobookBridge.shows)
        assertEquals(false, ownership.owns(Owner.AUDIOBOOK))
    }

    // Round 4: the resumers hop to the main thread, so a claim can land before they run. Held hops run only on runHops(),
    // which is the real order.
    private val hops = mutableListOf<() -> Unit>()

    private fun holdHops(session: IosReadAloudMediaSession? = null) {
        host.onMain = { hops += it }
        session?.onMain = { hops += it }
    }

    private fun runHops() {
        val due = hops.toList()
        hops.clear()
        due.forEach { it() }
    }

    @Test
    fun `read aloud takes the lock screen back after the queued hop when nobody claimed it`() = runBlocking {
        val session = readAloud()
        holdHops(session)
        session.prepare("Read book", "Chapter", null)
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        host.release()
        assertEquals(1, readAloudBridge.shows)

        runHops()

        assertEquals(2, readAloudBridge.shows)
        assertTrue(ownership.owns(Owner.READ_ALOUD))
        session.stop()
    }

    @Test
    fun `read aloud does not steal the lock screen from the next audiobook that claims before its hop runs`() = runBlocking {
        val session = readAloud()
        holdHops(session)
        session.prepare("Read book", "Chapter", null)
        host.start()
        host.setCurrentBook("s", "a", "Book A", null, null)
        host.release()
        host.start()
        host.setCurrentBook("s", "b", "Book B", null, null)

        runHops()

        assertTrue(ownership.owns(Owner.AUDIOBOOK))
        assertEquals(1, readAloudBridge.shows)
        session.stop()
    }

    @Test
    fun `the audiobook does not steal the lock screen from a read aloud that claims before its hop runs`() = runBlocking {
        holdHops()
        host.start()
        host.setCurrentBook("s", "b", "Book", null, null)
        host.showOnLockScreen(10.0, 1.0, 1.0)
        val first = readAloud()
        first.prepare("Read book", "Chapter", null)
        first.stop()
        val second = readAloud()
        holdHops(second)
        second.prepare("Read book 2", "Chapter", null)

        runHops()

        assertTrue(ownership.owns(Owner.READ_ALOUD))
        assertEquals(1, audiobookBridge.shows)
        second.stop()
    }

    @Test
    fun `read aloud stopping leaves the audio session on while the media overlay player uses it`() = runBlocking {
        val session = readAloud()
        session.prepare("Read book", "Chapter", null)
        ownership.beginSessionUse(Owner.MEDIA_OVERLAY)

        session.stop()

        assertEquals(0, sessionOffs)
        ownership.endSessionUse(Owner.MEDIA_OVERLAY)
        assertEquals(false, ownership.sessionUsedByOther(Owner.MEDIA_OVERLAY))
    }

    @Test
    fun `releasing the audiobook leaves the audio session on while the media overlay player uses it`() = runBlocking {
        host.start()
        ownership.beginSessionUse(Owner.MEDIA_OVERLAY)

        host.release()

        assertEquals(0, sessionOffs)
        ownership.endSessionUse(Owner.MEDIA_OVERLAY)
    }

    @Test
    fun `read aloud and the audiobook host share one ownership by default`() = runBlocking {
        val fresh = newHost()
        assertSame(NowPlayingOwnership.shared, fresh.ownership)
        fresh.start()
        fresh.setCurrentBook("s", "b", "Book", null, null)
        val session = IosReadAloudMediaSession(nowPlaying = { readAloudBridge })
        session.prepare("Read book", "Chapter", null)
        val before = audiobookBridge.updates

        fresh.showOnLockScreen(10.0, 1.0, 1.0)

        assertEquals(before, audiobookBridge.updates)
        session.stop()
        fresh.release()
    }

    private class Rows : StatisticsRepository {
        override suspend fun saveReadingSession(session: ReadingSessionDomainModel): CompletableResult = Ok(Unit)
        override suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>> = Ok(emptyList())
        override suspend fun getSessionsByBook(bookUuid: String): AppResult<List<ReadingSessionDomainModel>> = unused()
        override suspend fun getReadingTotals(): AppResult<ReadingStatisticsDomainModel> = unused()
        override suspend fun getMostReadBooks(limit: Int): AppResult<List<BookReadingStatsDomainModel>> = unused()
        override suspend fun getMostReadBooksInDateRange(
            startTime: Long,
            endTime: Long,
            limit: Int,
        ): AppResult<List<BookReadingStatsDomainModel>> = unused()
        override suspend fun getReadingStreak(): AppResult<ReadingStreakDomainModel> = unused()
        override suspend fun clearAllSessions(): CompletableResult = unused()
        private fun unused(): Nothing = error("not used here")
    }

    private class Profiles : UserRegistry {
        override fun getActiveProfileId(): String = "P"
        override fun observeActiveProfile(): Flow<UserProfile?> = unused()
        override fun observeAllProfiles(): Flow<List<UserProfile>> = unused()
        override suspend fun getAllProfiles(): List<UserProfile> = unused()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = unused()
        override suspend fun updateProfile(profile: UserProfile) = unused()
        override suspend fun deleteProfile(profileId: String) = unused()
        override suspend fun getProfile(profileId: String): UserProfile? = unused()
        override suspend fun getActiveProfile(): UserProfile? = unused()
        override suspend fun setActiveProfile(profileId: String) = unused()
        override suspend fun clearActiveProfile() = unused()
        override suspend fun hasProfiles(): Boolean = unused()
        override fun isProfileActive(): Boolean = true
        private fun unused(): Nothing = error("not used here")
    }
}
