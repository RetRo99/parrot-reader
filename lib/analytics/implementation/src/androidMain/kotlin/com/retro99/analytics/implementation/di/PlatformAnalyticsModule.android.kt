package com.retro99.analytics.implementation.di

import android.app.Application
import android.content.Context
import android.util.Log
import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.implementation.DiagnosticFileLogger
import com.retro99.analytics.implementation.PostHogSdkFactory
import com.retro99.analytics.implementation.productionPostHogSdk
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/**
 * Android implementation of platform-specific Analytics module.
 * The diagnostic log lives in the app's files directory.
 *
 * Context is automatically provided by Koin when using androidContext(this) in Koin initialization.
 */
@Module
actual class PlatformAnalyticsModule {

    @Single
    fun provideFileLogger(context: Context): FileLogger = DiagnosticFileLogger(
        context.filesDir.toOkioPath(),
        FileSystem.SYSTEM,
        reportWriteFailure = { error -> Log.w("DiagnosticFileLogger", "Diagnostic log write failed", error) },
    )

    /** posthog-android needs the Application; built only when PostHog first starts. */
    @Single
    fun providePostHogSdkFactory(context: Context): PostHogSdkFactory = PostHogSdkFactory {
        productionPostHogSdk(context.applicationContext as Application)
    }
}
