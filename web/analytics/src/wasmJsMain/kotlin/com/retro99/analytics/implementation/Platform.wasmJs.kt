package com.retro99.analytics.implementation

import com.retro99.analytics.api.FileLogger
import com.retro99.preferences.api.Preferences

internal actual fun SanitizedDiagnosticException.keepStackFramesOf(original: Throwable) = Unit

// The browser reports uncaught errors in its own console.
actual fun installCrashFileLogging(fileLogger: FileLogger, preferences: Preferences) {}

// PostHog sends from a release build only (-Pweb.release, BuildConfig.isDebug false).
internal actual val analyticsPlatform = "web"

internal actual val isInternalDevice: Boolean = isLocalWebHost(pageHostname())

private fun pageHostname(): String = js("window.location.hostname")
