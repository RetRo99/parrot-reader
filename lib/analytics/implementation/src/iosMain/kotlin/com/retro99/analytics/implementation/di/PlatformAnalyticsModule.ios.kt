package com.retro99.analytics.implementation.di

import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.implementation.DiagnosticFileLogger
import com.retro99.analytics.implementation.PostHogSdkFactory
import com.retro99.analytics.implementation.iosPostHogSdkFactory
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSLog
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

/**
 * iOS implementation of platform-specific Analytics module.
 * The diagnostic log lives in the app's Documents folder.
 */
@Module
actual class PlatformAnalyticsModule {

    @Single
    fun provideFileLogger(): FileLogger = DiagnosticFileLogger(
        (NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull()?.toString() ?: "").toPath(),
        FileSystem.SYSTEM,
        reportWriteFailure = { NSLog("Diagnostic log write failed") },
    )

    /** PostHog on iPhone only when built with -Pparrot.posthogIos=true; otherwise null (off). */
    @Single
    fun providePostHogSdkFactory(): PostHogSdkFactory = iosPostHogSdkFactory()
}
