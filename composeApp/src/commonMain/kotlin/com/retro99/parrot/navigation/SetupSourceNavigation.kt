package com.retro99.parrot.navigation

import com.retro99.home.ui.navigation.SetupSourceRoute
import com.retro99.home.ui.navigation.setupSourceRoute
import com.retro99.onboarding.domain.SetupSource

/**
 * A source picked on setup step 2: its connect screen opens over setup, which stays in the stack (QA-BUG-2890). A server source
 * uses the app's own add-a-server login (marked [RootDestination.Login.forSetup]); a catalogue or Dropbox uses [RootDestination.SetupSource].
 */
internal fun List<RootDestination>.openSetupSource(source: SetupSource): List<RootDestination> = this + when (val route = setupSourceRoute(source)) {
    is SetupSourceRoute.Server -> RootDestination.Login(
        initial = false,
        sourceScreen = "onboarding",
        entryPoint = route.entry.entryPoint,
        initialServerType = route.entry.serverType,
        forSetup = true,
    )
    is SetupSourceRoute.Page -> RootDestination.SetupSource(source.id)
    null -> return this
}

/** True when the top of the stack is a source screen opened over setup (by the marker, not by what is under it). */
internal fun List<RootDestination>.setupSourceOnTop(): Boolean {
    if (size < 2 || this[size - 2] != RootDestination.Onboarding) return false
    val top = last()
    return top is RootDestination.SetupSource || (top is RootDestination.Login && top.forSetup)
}

/** Back (or a finished connect) from a source's screen: the setup under it is shown again; null when no setup is under it. */
internal fun List<RootDestination>.closeSetupSource(): List<RootDestination>? = if (setupSourceOnTop()) dropLast(1) else null

/** The source's screen closes and step 2 shows again (its rows come from the sources connected now). No setup under it: nothing changes. */
internal fun RootNavigationState.afterSetupSourceClosed(): RootNavigationState =
    backStack.closeSetupSource()?.let { copy(backStack = it) } ?: this
