package com.retro99.parrot

import com.retro99.base.AppInitializer
import com.retro99.cloudaccount.domain.usecase.AutoLinkCloudAccountUseCase
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single

/**
 * At app start, connects a restored Parrot Cloud session to a profile that has no link, when that
 * is safe ([AutoLinkCloudAccountUseCase]). Only at start: a sign-in made in Settings still asks.
 * The startup sync has already stopped at "not linked" by then, so this one sends the first.
 */
@Single(binds = [AppInitializer::class])
class CloudAutoLinkInitializer(
    private val autoLinkCloudAccountUseCase: AutoLinkCloudAccountUseCase,
    private val syncNowUseCase: SyncNowUseCase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AppInitializer {

    override fun initialize() {
        scope.launch {
            // A failure leaves the profile as it was; Connect in Settings, or the next start, can do it.
            val link = runCatching { autoLinkCloudAccountUseCase() }.getOrNull()
            if (link?.syncEnabled == true) syncNowUseCase(SyncRequest(reason = SyncTriggerReason.STARTUP))
        }
    }
}
