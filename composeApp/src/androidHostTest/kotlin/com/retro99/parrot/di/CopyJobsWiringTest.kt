package com.retro99.parrot.di

import com.retro99.base.AppInitializer
import com.retro99.books.data.copy.DeviceLibraryCopyFiles
import com.retro99.books.data.copy.ServerCopySourceFetcher
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyJobQueue
import com.retro99.books.domain.copy.CopyKeepAlive
import com.retro99.books.domain.copy.CopyJobRepository
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.copy.CopySourceFetcher
import com.retro99.books.domain.copy.CopyJobs
import com.retro99.books.domain.copy.LibraryCopyFiles
import com.retro99.books.domain.copy.ParrotCloudCopyJobs
import com.retro99.books.domain.copy.StorytellerCopyJobs
import com.retro99.books.domain.copy.StorytellerCopies
import com.retro99.books.domain.copy.AudiobookshelfCopies
import com.retro99.books.domain.copy.AudiobookshelfCopyJobs
import com.retro99.books.domain.copy.BookDetailAudiobookshelfCopies
import com.retro99.books.domain.copy.BookDetailStorytellerCopies
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.ui.copy.AndroidCopyKeepAlive
import com.retro99.books.domain.model.links.CopySource
import com.retro99.database.api.ProfileDatabaseSession
import com.retro99.parrot.CopyJobsStartup
import com.retro99.parrot.lifecycle.AppVisibilityReporter
import com.retro99.server.api.AudiobookshelfBookUploader
import com.retro99.server.api.StorytellerBookUploader
import com.retro99.server.audiobookshelf.AudiobookshelfMultipartBookUploader
import com.retro99.server.storyteller.StorytellerTusBookUploader
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The copy into Parrot Cloud as the running app is handed it, from the generated graph. */
class CopyJobsWiringTest {

    @Test
    fun `the app has the copy jobs, and they download with the server download source`() = RealAppGraph().use { graph ->
        val jobs = graph.koin.get<ParrotCloudCopyJobs>()

        assertIs<ServerCopySourceFetcher>(graph.koin.get<CopySourceFetcher>())
        assertSame(graph.koin.get<CopySourceFetcher>(), jobs.privateField("fetcher"))
        assertSame(graph.koin.get<CopyJobRepository>(), jobs.privateField("jobs"))
        assertSame(jobs, graph.koin.get<ParrotCloudCopyJobs>())
    }

    @Test
    fun `book details are handed the same copy jobs`() = RealAppGraph().use { graph ->
        assertSame(graph.koin.get<ParrotCloudCopyJobs>(), graph.koin.get<CopyJobs>())
    }

    @Test
    fun `at app start a copy that was downloading when Parrot closed is run again`() = RealAppGraph().use { graph ->
        runBlocking {
            withTimeout(20_000) {
                // Given: a copy a dead process left downloading, from a server this device no longer has
                val users = graph.koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val jobs = graph.koin.get<CopyJobRepository>()
                graph.koin.get<ProfileDatabaseSession>().withProfile("a") { jobs.save(leftDownloading()) }

                // When: the app's initializers run, with Parrot in front
                graph.koin.get<AppVisibilityReporter>().onActivityStarted()
                assertIs<AppInitializer>(graph.koin.get<CopyJobsStartup>()).initialize()

                // Then: it was downloaded again, and failed because the server is gone
                val job = graph.koin.get<ParrotCloudCopyJobs>().observeJobs()
                    .first { all -> all.any { it.state == CopyJobState.Failed } }
                    .single()
                assertEquals(CopyJobFailure.DownloadFailed, job.failure)
            }
        }
    }

    @Test
    fun `the app has the copy jobs to Storyteller, sharing one queue with the copy into Parrot Cloud`() = RealAppGraph().use { graph ->
        val storyteller = graph.koin.get<StorytellerCopyJobs>()

        assertSame(graph.koin.get<ParrotCloudCopyJobs>().privateField("queue"), storyteller.privateField("queue"))
        assertIs<StorytellerTusBookUploader>(graph.koin.get<StorytellerBookUploader>())
        assertSame(graph.koin.get<StorytellerBookUploader>(), storyteller.privateField("uploader"))
        assertIs<DeviceLibraryCopyFiles>(graph.koin.get<LibraryCopyFiles>())
        assertSame(graph.koin.get<CopySourceFetcher>(), storyteller.privateField("fetcher"))
        assertSame(graph.koin.get<CopyJobRepository>(), storyteller.privateField("jobs"))
    }

    @Test
    fun `the one copy queue keeps Parrot running with Android's copy service`() = RealAppGraph().use { graph ->
        val queue = graph.koin.get<CopyJobQueue>()

        assertIs<AndroidCopyKeepAlive>(graph.koin.get<CopyKeepAlive>())
        assertSame(graph.koin.get<CopyKeepAlive>(), queue.privateField("keepAlive"))
        assertSame(queue, graph.koin.get<StorytellerCopyJobs>().privateField("queue"))
    }

    @Test
    fun `book details are handed the Storyteller copies, on the same runner`() = RealAppGraph().use { graph ->
        val copies = graph.koin.get<StorytellerCopies>()

        assertIs<BookDetailStorytellerCopies>(copies)
        assertSame(graph.koin.get<StorytellerCopyJobs>(), copies.privateField("jobs"))
        assertSame(graph.koin.get<StorytellerBookUploader>(), copies.privateField("uploader"))
    }

    @Test
    fun `at app start a copy to Storyteller that was downloading when Parrot closed is run again`() = RealAppGraph().use { graph ->
        runBlocking {
            withTimeout(20_000) {
                val users = graph.koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val jobs = graph.koin.get<CopyJobRepository>()
                val left = leftDownloading().let { job ->
                    job.copy(
                        request = job.request.copy(
                            source = CopyKey(CopySource.Audiobookshelf, "abs-1"),
                            target = CopySource.Storyteller,
                            targetServerId = "st-gone",
                        ),
                        targetKey = CopyKey(CopySource.Storyteller, "new-uuid"),
                    )
                }
                graph.koin.get<ProfileDatabaseSession>().withProfile("a") { jobs.save(left) }

                graph.koin.get<AppVisibilityReporter>().onActivityStarted()
                assertIs<AppInitializer>(graph.koin.get<CopyJobsStartup>()).initialize()

                val job = graph.koin.get<StorytellerCopyJobs>().observeJobs()
                    .first { all -> all.any { it.state == CopyJobState.Failed } }
                    .single()
                assertEquals(CopyJobFailure.DownloadFailed, job.failure)
            }
        }
    }

    @Test
    fun `at app start in a process Android started in the background a copy waits until Parrot comes to the front`() = RealAppGraph().use { graph ->
        runBlocking {
            withTimeout(20_000) {
                val users = graph.koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val jobs = graph.koin.get<CopyJobRepository>()
                graph.koin.get<ProfileDatabaseSession>().withProfile("a") { jobs.save(leftDownloading()) }
                val copies = graph.koin.get<ParrotCloudCopyJobs>()

                // When: the initializers run in a process no Activity started (WorkManager's)
                assertIs<AppInitializer>(graph.koin.get<CopyJobsStartup>()).initialize()
                delay(1_000)

                // Then: nothing ran; the job is as the dead process left it
                assertEquals(CopyJobState.Downloading, copies.observeJobs().first().single().state, "no copy from the background")
                assertTrue(graph.koin.get<CopyJobQueue>().pending.value.isEmpty())

                // When: Parrot comes to the front; then: the copy runs (and fails: its server is gone)
                graph.koin.get<AppVisibilityReporter>().onActivityStarted()
                val job = copies.observeJobs().first { all -> all.any { it.state == CopyJobState.Failed } }.single()
                assertEquals(CopyJobFailure.DownloadFailed, job.failure)
            }
        }
    }

    @Test
    fun `the app has the copy jobs to Audiobookshelf, on the one queue, and book details is handed them`() = RealAppGraph().use { graph ->
        val abs = graph.koin.get<AudiobookshelfCopyJobs>()

        assertSame(graph.koin.get<CopyJobQueue>(), abs.privateField("queue"))
        assertIs<AudiobookshelfMultipartBookUploader>(graph.koin.get<AudiobookshelfBookUploader>())
        assertSame(graph.koin.get<AudiobookshelfBookUploader>(), abs.privateField("uploader"))
        assertSame(graph.koin.get<CopySourceFetcher>(), abs.privateField("fetcher"))
        assertSame(graph.koin.get<CopyJobRepository>(), abs.privateField("jobs"))
        val copies = graph.koin.get<AudiobookshelfCopies>()
        assertIs<BookDetailAudiobookshelfCopies>(copies)
        assertSame(abs, copies.privateField("jobs"))
    }

    @Test
    fun `at app start a copy to Audiobookshelf that was downloading when Parrot closed is run again`() = RealAppGraph().use { graph ->
        runBlocking {
            withTimeout(20_000) {
                val users = graph.koin.get<UserRegistry>()
                users.createProfile("a", "A", null)
                users.setActiveProfile("a")
                val jobs = graph.koin.get<CopyJobRepository>()
                val left = leftDownloading().let { job ->
                    job.copy(request = job.request.copy(target = CopySource.Audiobookshelf, targetServerId = "abs-gone"))
                }
                graph.koin.get<ProfileDatabaseSession>().withProfile("a") { jobs.save(left) }

                graph.koin.get<AppVisibilityReporter>().onActivityStarted()
                assertIs<AppInitializer>(graph.koin.get<CopyJobsStartup>()).initialize()

                // Its server is gone: the library folder can't be read.
                val job = graph.koin.get<AudiobookshelfCopyJobs>().observeJobs()
                    .first { all -> all.any { it.state == CopyJobState.Failed } }
                    .single()
                assertEquals(CopyJobFailure.ServerOffline, job.failure)
            }
        }
    }

    private fun leftDownloading() = CopyJob(
        jobId = "left-running",
        request = CopyRequest(
            source = CopyKey(CopySource.Storyteller, "b1"),
            sourceServerId = "gone",
            sourceFilePath = "/api/v2/books/b1/files",
            mediaType = "ebook",
            title = "Book",
            sizeBytes = null,
            localProfileId = "a",
        ),
        state = CopyJobState.Downloading,
        createdAt = "2026-10-16T00:00:00Z",
        updatedAt = "2026-10-16T00:00:00Z",
    )
}
