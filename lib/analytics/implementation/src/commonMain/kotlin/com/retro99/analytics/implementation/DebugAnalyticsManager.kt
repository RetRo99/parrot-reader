package com.retro99.analytics.implementation

import co.touchlab.kermit.Logger
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.api.InstallAttribution
import com.retro99.analytics.api.InstallTraits
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey

class DebugAnalyticsManager(
    private val fileLogger: FileLogger,
    private val preferences: Preferences,
) : Analytics {

    private val logger = Logger.withTag("čič")

    init {
        // PostHog never starts in a debug build, so this line is the only place to see what a release build would send.
        logger.d { "PostHog super property is_internal=true (a debug build); this device looks like an emulator or simulator: $isInternalDevice" }
    }

    override fun logException(throwable: Throwable, message: String?) {
        reportException(throwable, sanitizeDiagnosticMessage(message))
    }

    override fun logException(throwable: Throwable, context: DiagnosticContext) {
        reportException(throwable, handledFailureContext(context))
    }

    override fun logBreadcrumb(context: DiagnosticContext) {
        val breadcrumb = sanitizeDiagnosticContext(context) ?: return
        logger.d { "Diagnostic breadcrumb: $breadcrumb" }
        if (shouldLogHandledExceptionsToFile() && shouldPersistDiagnosticBreadcrumbToFile(context)) {
            fileLogger.log("diagnostic", breadcrumb)
        }
    }

    private fun reportException(throwable: Throwable, sanitizedMessage: String?) {
        val sanitizedThrowable = sanitizeDiagnosticThrowable(throwable)
        logger.e(sanitizedThrowable) {
            if (sanitizedMessage.isNullOrEmpty()) {
                "Exception occurred"
            } else {
                "Exception occurred with message: $sanitizedMessage"
            }
        }
        // Also log to file for user sharing (if enabled and not crash-only)
        if (shouldLogHandledExceptionsToFile()) {
            fileLogger.logException(sanitizedThrowable, sanitizedMessage)
        }
    }

    override fun logEvent(event: AnalyticsEvent) {
        val parameters = sanitizeAnalyticsParameters(event.parameters)
        val eventMessage = buildString {
            append("Analytics Event: ${event.name}")
            if (parameters.isNotEmpty()) {
                append(" | Parameters: $parameters")
            }
        }
        logger.d { eventMessage }
    }

    override fun setUserId(userId: String?) {
        logger.d { "Set User ID: ${userId ?: "null (cleared)"}" }
    }

    override fun setInstallTraits(traits: InstallTraits) {
        logger.d { "Install traits: ${traits.toProperties()}" }
    }

    override fun setInstallAttribution(attribution: InstallAttribution): Boolean {
        logger.d { "Analytics Event: ${InstallAttribution.EVENT_NAME} | Parameters: ${attribution.toProperties()}" }
        return true // the log is its only backend
    }

    private fun shouldLogHandledExceptionsToFile(): Boolean =
        preferences.getBoolean(PreferencesKey.FileLoggingEnabled, defaultValue = false) &&
            !preferences.getBoolean(PreferencesKey.FileLoggingCrashesOnly, defaultValue = false)
}
