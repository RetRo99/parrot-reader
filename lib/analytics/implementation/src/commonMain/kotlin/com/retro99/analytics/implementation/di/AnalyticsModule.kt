package com.retro99.analytics.implementation.di

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.api.UsageDataSharing
import com.retro99.analytics.implementation.AnalyticsManager
import com.retro99.analytics.implementation.DebugAnalyticsManager
import com.retro99.analytics.implementation.PostHogClient
import com.retro99.analytics.implementation.appPostHogClient
import com.retro99.analytics.implementation.PostHogSdkFactory
import com.retro99.analytics.implementation.UsageDataSharingManager
import com.retro99.analytics.implementation.applyFirebaseCollection
import com.retro99.analytics.implementation.firebaseAnalyticsOn
import com.retro99.analytics.implementation.isInternalDevice
import com.retro99.analytics.implementation.postHogCollects
import com.retro99.base.AppInitializer
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.analytics.FirebaseAnalytics
import dev.gitlive.firebase.analytics.analytics
import dev.gitlive.firebase.crashlytics.FirebaseCrashlytics
import dev.gitlive.firebase.crashlytics.crashlytics
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Named
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Module(
    includes = [
        PlatformAnalyticsModule::class,
    ],
)
@Configuration
@ComponentScan("com.retro99.analytics.implementation")
class AnalyticsModule {

    @Single
    fun provideFirebaseAnalytics(): FirebaseAnalytics = Firebase.analytics

    @Single
    fun provideCrashlytics(): FirebaseCrashlytics = Firebase.crashlytics

    /** The token comes from the Gradle property parrot.posthogToken; without one PostHog stays off. */
    @Single
    fun providePostHogClient(
        sdkFactory: PostHogSdkFactory,
        @Provided preferences: Preferences,
        buildConfig: BuildConfig,
    ): PostHogClient = appPostHogClient(sdkFactory, preferences) { buildConfig.isDebug }

    @Single
    fun provideAnalytics(
        firebaseAnalytics: FirebaseAnalytics,
        firebaseCrashlytics: FirebaseCrashlytics,
        postHog: PostHogClient,
        fileLogger: FileLogger,
        @Provided preferences: Preferences,
        @Named("isDebug") isDebug: Boolean,
    ): Analytics = if (isDebug) {
        DebugAnalyticsManager(fileLogger, preferences)
    } else {
        AnalyticsManager(
            firebaseAnalytics,
            firebaseCrashlytics,
            postHog,
            fileLogger,
            preferences,
        )
    }

    /**
     * Settings' usage data switch; an initializer, so the saved choice is applied at start-up.
     * Firebase and PostHog collect until the switch is turned off.
     */
    @Single(binds = [UsageDataSharing::class, AppInitializer::class])
    fun provideUsageDataSharing(
        buildConfig: BuildConfig,
        postHog: PostHogClient,
        @Provided preferences: Preferences,
    ): UsageDataSharingManager = UsageDataSharingManager(preferences, { buildConfig.isDebug }) { on ->
        applyFirebaseCollection(
            on,
            { Firebase.analytics.setAnalyticsCollectionEnabled(firebaseAnalyticsOn(it, isInternalDevice)) },
            { Firebase.crashlytics.setCrashlyticsCollectionEnabled(it) },
            { Firebase.crashlytics.deleteUnsentReports() },
        )
        postHog.applyConsent(
            postHogCollects(buildConfig.isDebug, preferences.getStringOrNull(PreferencesKey.UsageDataSharing)),
        )
    }
}
