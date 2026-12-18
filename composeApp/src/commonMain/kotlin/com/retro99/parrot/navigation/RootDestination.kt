package com.retro99.parrot.navigation

import com.retro99.base.server.ServerType
import kotlinx.serialization.Serializable

sealed interface RootDestination {

    @Serializable
    data object Splash : RootDestination

    @Serializable
    data class Login(
        val initial: Boolean,
        val existingServerId: String? = null,
        val isRetryOrigin: Boolean = false,
        val sourceScreen: String? = null,
        val entryPoint: String? = null,
        val initialServerType: ServerType? = null,
        /** Opened from setup step 2 (a server source): closing it returns to setup. */
        val forSetup: Boolean = false,
    ) : RootDestination

    @Serializable
    data object Home : RootDestination

    /** First-run setup, shown instead of the welcome login screen on a fresh install. */
    @Serializable
    data object Onboarding : RootDestination

    /** One of the three tips ("notes", "tour", "cloud"), opened over Home from its tip cards. */
    @Serializable
    data class OnboardingTip(val tip: String) : RootDestination

    /** A catalogue or Dropbox connect screen opened over setup step 2 (the id of its `SetupSource`). */
    @Serializable
    data class SetupSource(val sourceId: String) : RootDestination

    @Serializable
    data class CloudAccount(val createAccount: Boolean) : RootDestination

    /** Parrot Cloud → Prepared audio, opened from the storage card before the home screen exists. */
    @Serializable
    data object CloudPreparedAudio : RootDestination
}

/** Back from a Parrot Cloud page opened over the welcome flow, or from an onboarding tip; null when there is nothing to go back to. */
internal fun List<RootDestination>.backFromCloudPage(): List<RootDestination>? =
    if ((lastOrNull() is RootDestination.CloudAccount || lastOrNull() == RootDestination.CloudPreparedAudio || lastOrNull() is RootDestination.OnboardingTip) && size > 1) dropLast(1) else null
