package com.retro99.onboarding.ui

import com.retro99.analytics.api.Analytics
import com.retro99.onboarding.domain.guide.GuideEngine
import com.retro99.onboarding.domain.guide.GuideStore
import com.retro99.preferences.api.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The app-wide first-time guide: one engine for every screen, with its state in this install's preferences. */
@Single
class GuideHub(
    @Provided preferences: Preferences,
    @Provided analytics: Analytics,
) {
    val engine = GuideEngine(GuideStore(preferences), analytics, CoroutineScope(SupervisorJob() + Dispatchers.Main))
}
