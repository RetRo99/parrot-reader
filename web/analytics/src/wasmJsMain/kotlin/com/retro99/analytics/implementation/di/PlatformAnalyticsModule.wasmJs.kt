package com.retro99.analytics.implementation.di

import com.posthog.kmp.PostHogContext
import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.api.SavedLogInfo
import kotlin.time.Clock
import com.retro99.analytics.implementation.PostHogKmpSdk
import com.retro99.analytics.implementation.PostHogSdkFactory
import com.retro99.analytics.implementation.lockDownPostHogJs
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
actual class PlatformAnalyticsModule {
    /** posthog-js through posthog-kmp, set up as on Android (PostHogKmpSdk), replay and the rest locked off. */
    @Single
    fun providePostHogSdkFactory(): PostHogSdkFactory = PostHogSdkFactory {
        lockDownPostHogJs()
        PostHogKmpSdk(PostHogContext())
    }

    // spike stub: the log lives in memory and in the browser console.
    @Single
    fun provideFileLogger(): FileLogger = object : FileLogger {
        private val lines = ArrayDeque<String>()
        private var lastSavedAtMillis: Long? = null
        private fun add(line: String) {
            println(line)
            lines.addLast(line)
            if (lines.size > 500) lines.removeFirst()
            lastSavedAtMillis = Clock.System.now().toEpochMilliseconds()
        }
        override fun logException(throwable: Throwable, message: String?) = add("E ${message.orEmpty()} $throwable")
        override fun log(tag: String, message: String) = add("$tag $message")
        // There is no file: the "path" is an address of the lines as they are now, named after
        // the "#", which the web FileSharer fetches (shell.js).
        override fun getLogFilePath(): String = jsTextAddress(getLogContents()) + "#" + FileLogger.LOG_FILE_NAME
        override fun clearLogs() {
            lines.clear()
            lastSavedAtMillis = null
        }
        override fun getLogInfo(): SavedLogInfo? =
            super.getLogInfo()?.copy(lastSavedAtMillis = lastSavedAtMillis)
        override fun getLogContents(): String = lines.joinToString("\n")
    }
}

private var lastAddress: String? = null
private fun jsRevoke(address: String) {
    js("URL.revokeObjectURL(address)")
}
private fun jsBlobAddress(text: String): String = js("URL.createObjectURL(new Blob([text], { type: 'text/plain' }))")
private fun jsTextAddress(text: String): String {
    lastAddress?.let(::jsRevoke)
    return jsBlobAddress(text).also { lastAddress = it }
}
