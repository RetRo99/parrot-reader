package com.retro99.parrot.navigation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AuthAnalyticsEvent
import com.retro99.onboarding.domain.OnboardingEvent
import com.retro99.onboarding.domain.OnboardingEventMapper

/**
 * The screen a launch opens: setup when its gate says so, else the library, even an empty one. The old sign-in welcome is never a
 * launch screen: setup replaced it for new installs, and an install setup keeps out was used, so it gets its library (QA-BUG-NEW-old-welcome-1).
 */
internal fun launchDestination(onboarding: Boolean): RootDestination = if (onboarding) RootDestination.Onboarding else RootDestination.Home

/** `screen` of `app_launch_route_resolved`: the screen the launch opens. */
internal fun launchRouteScreen(onboarding: Boolean): String = if (onboarding) "onboarding" else "home"

/**
 * A cloud sign-in or sign-up succeeded over [backStack]: Welcome ends with `welcome_action_completed`, onboarding with
 * `onboarding_finish(exit = signed_in)`. Other places (Settings, a server card) send neither.
 */
internal fun logLeftStartByCloudAuth(analytics: Analytics, backStack: List<RootDestination>) {
    if (RootDestination.Onboarding in backStack) {
        analytics.logEvent(OnboardingEventMapper.toAnalytics(OnboardingEvent.Finish(OnboardingEvent.Finish.EXIT_SIGNED_IN)))
    } else if (backStack.any { it is RootDestination.Login && it.initial }) {
        val create = (backStack.lastOrNull() as? RootDestination.CloudAccount)?.createAccount
        analytics.logEvent(
            AuthAnalyticsEvent.WelcomeActionCompleted(
                action = if (create == true) "create_account" else "sign_in",
                outcome = "succeeded",
            ),
        )
    }
}
