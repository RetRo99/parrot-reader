package com.retro99.books.data.copy

import com.retro99.books.domain.copy.AudiobookshelfCopyJobs
import com.retro99.books.domain.copy.ParrotCloudCopyJobs
import com.retro99.books.domain.copy.StorytellerCopyJobs
import com.retro99.database.api.DataClearable
import kotlin.coroutines.cancellation.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Signing out of everything stops the copies into Parrot Cloud, to Storyteller and to Audiobookshelf and removes them with their
 * staged files; signing out of one server does the same for the copies that use it. Bound on its own, not in the database module's list: the files are not the
 * database's, and the app's cleaner is handed what is bound as [DataClearable].
 */
@Single(binds = [DataClearable::class])
class CopyJobsClearer(
    @Provided private val copyJobs: ParrotCloudCopyJobs,
    @Provided private val storytellerCopyJobs: StorytellerCopyJobs,
    @Provided private val audiobookshelfCopyJobs: AudiobookshelfCopyJobs,
) : DataClearable {
    override suspend fun clearAllData() = clearEach(
        { storytellerCopyJobs.clearAll() },
        { audiobookshelfCopyJobs.clearAll() },
        { copyJobs.clearAll() },
    )

    override suspend fun clearDataForServer(serverId: String) = clearEach(
        { storytellerCopyJobs.clearServer(serverId) },
        { audiobookshelfCopyJobs.clearServer(serverId) },
        { copyJobs.clearServer(serverId) },
    )
}

/** Runs every clear, so one that throws skips none of the others, then throws the first failure. */
internal suspend fun clearEach(vararg clears: suspend () -> Unit) {
    var failure: Exception? = null
    clears.forEach { clear ->
        try {
            clear()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            failure = failure ?: exception
        }
    }
    failure?.let { exception -> throw exception }
}
