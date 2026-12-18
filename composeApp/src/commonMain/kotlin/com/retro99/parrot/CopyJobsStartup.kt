package com.retro99.parrot

import com.retro99.base.AppInitializer
import com.retro99.books.domain.copy.AudiobookshelfCopyJobs
import com.retro99.books.domain.copy.CopyJobQueue
import com.retro99.books.domain.copy.ParrotCloudCopyJobs
import com.retro99.books.domain.copy.StorytellerCopyJobs
import com.retro99.parrot.lifecycle.AppVisibilityReporter
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Once at app start, when the first profile is open: runs again every copy into Parrot Cloud,
 * to Storyteller or to Audiobookshelf
 * that a closed or crashed Parrot left unfinished; on Android they wait until Parrot is in
 * front (R2c B1). Runs after the other initializers
 * (orderInitializers).
 */
@Single(binds = [AppInitializer::class])
class CopyJobsStartup(
    private val copyJobs: ParrotCloudCopyJobs,
    private val storytellerCopyJobs: StorytellerCopyJobs,
    private val audiobookshelfCopyJobs: AudiobookshelfCopyJobs,
    private val queue: CopyJobQueue,
    private val visibility: AppVisibilityReporter,
    @Provided private val users: UserRegistry,
) : AppInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun initialize() {
        // Copies start only while Parrot is in front (Android freezes a process it started in the background).
        scope.launch { visibility.inFront.collect { inFront -> queue.setInFront(inFront) } }
        scope.launch {
            users.observeActiveProfile().filterNotNull().first()
            // A copy that cannot be read must not stop the app; the user can retry it.
            runCatching { copyJobs.recoverOnStart() }
            runCatching { storytellerCopyJobs.recoverOnStart() }
            runCatching { audiobookshelfCopyJobs.recoverOnStart() }
        }
    }
}
