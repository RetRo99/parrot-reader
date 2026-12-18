package com.retro99.analytics.implementation.di

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.api.UsageDataSharing
import com.retro99.analytics.implementation.DebugAnalyticsManager
import com.retro99.analytics.implementation.PostHogClient
import com.retro99.analytics.implementation.appPostHogClient
import com.retro99.analytics.implementation.PostHogSdkFactory
import com.retro99.analytics.implementation.WebAnalyticsManager
import com.retro99.analytics.implementation.WebUsageDataSharing
import com.retro99.base.AppInitializer
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.preferences.api.Preferences
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

// Web stand-in for the Firebase-backed module: the browser has no Firebase, so only PostHog sends,
// and only in a release build (-Pweb.release) while the usage data switch is on.
@Module(includes = [PlatformAnalyticsModule::class])
@Configuration
@ComponentScan("com.retro99.analytics.implementation")
class AnalyticsModule {

    /** The token comes from the Gradle property parrot.posthogToken; without one PostHog stays off. */
    @Single
    fun providePostHogClient(
        sdkFactory: PostHogSdkFactory,
        @Provided preferences: Preferences,
        buildConfig: BuildConfig,
    ): PostHogClient = appPostHogClient(sdkFactory, preferences) { buildConfig.isDebug }

    @Single
    fun provideAnalytics(fileLogger: FileLogger, postHog: PostHogClient, @Provided preferences: Preferences): Analytics =
        WebAnalyticsManager(DebugAnalyticsManager(fileLogger, preferences), postHog)

    /** Settings' usage data switch; an initializer, so the saved choice is applied at start-up. */
    @Single(binds = [UsageDataSharing::class, AppInitializer::class])
    fun provideUsageDataSharing(
        buildConfig: BuildConfig,
        postHog: PostHogClient,
        @Provided preferences: Preferences,
    ): WebUsageDataSharing = WebUsageDataSharing(preferences, buildConfig.isDebug, postHog)
}
