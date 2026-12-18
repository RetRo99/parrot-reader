package com.retro99.analytics.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.InstallAttribution
import com.retro99.base.AppInitializer
import com.retro99.preferences.api.Preferences
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The web's first visit: posthog-js records the referrer and UTM on its own but not our list of ad click IDs, so the landing
 * address's query is read once per browser with the same parser as the apps (only the listed keys are kept; the rest of the
 * address never leaves) and sent when usage sharing is on, as `install_source` `web`.
 */
@Single(binds = [AppInitializer::class])
class WebInstallAttributionInitializer(
    @Provided private val preferences: Preferences,
    @Provided private val analytics: Analytics,
    private val postHog: PostHogClient,
) : AppInitializer {
    override fun initialize() {
        runCatching {
            val query = landingQuery().removePrefix("?")
            InstallAttributionReporter(preferences, analytics, { it(ReferrerResult.Found(query)) }, postHog::whenCollecting) {
                InstallAttribution.parse(it, "web")
            }.reportOnce()
        }
    }
}

private fun landingQuery(): String = js("window.location.search")
