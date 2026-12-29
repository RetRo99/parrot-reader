package com.retro99.parrot.navigation

/**
 * Setup is on screen (its start, a step, or a source's connect screen over it) and the library is not. A book opened from
 * another app now ends setup and opens in the reader (owner, 2026-12-10): only Home listened for it, so during setup the
 * book was imported and then waited, unseen, until setup was over (QA-BUG-NEW-setup-open-1).
 */
internal fun List<RootDestination>.setupShowing(): Boolean =
    RootDestination.Home !in this && any { it == RootDestination.Onboarding || it is RootDestination.SetupSource }
