package com.retro99.analytics.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.api.InstallAttribution
import com.retro99.analytics.api.InstallTraits
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import dev.gitlive.firebase.analytics.FirebaseAnalytics
import dev.gitlive.firebase.crashlytics.FirebaseCrashlytics
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

class AnalyticsManager(
    private val firebaseAnalytics: FirebaseAnalytics,
    private val firebaseCrashlytics: FirebaseCrashlytics,
    private val postHog: PostHogClient,
    private val fileLogger: FileLogger,
    private val preferences: Preferences,
) : Analytics {

    init {
        // Firebase keeps the user ID across launches, and an older Parrot set other IDs: clear it at
        // once. The Parrot Cloud account's ID follows when its sign-in state is known. PostHog is not
        // told: it keeps its remembered account until then (PostHogClient).
        firebaseAnalytics.setUserId(null)
        firebaseCrashlytics.setUserId("")
    }

    override fun logException(throwable: Throwable, message: String?) {
        reportException(throwable, sanitizeDiagnosticMessage(message))
    }

    override fun logException(throwable: Throwable, context: DiagnosticContext) {
        reportException(throwable, handledFailureContext(context))
    }

    // posthog-kmp has no breadcrumbs yet, so they stay Crashlytics-only.
    override fun logBreadcrumb(context: DiagnosticContext) {
        val breadcrumb = sanitizeDiagnosticContext(context) ?: return
        firebaseCrashlytics.log(breadcrumb)
        if (shouldLogHandledExceptionsToFile() && shouldPersistDiagnosticBreadcrumbToFile(context)) {
            fileLogger.log("diagnostic", breadcrumb)
        }
    }

    private fun reportException(throwable: Throwable, sanitizedMessage: String?) {
        val sanitizedThrowable = sanitizeDiagnosticThrowable(throwable)
        // Log to Crashlytics
        sanitizedMessage?.let { firebaseCrashlytics.log(it) }
        firebaseCrashlytics.recordException(sanitizedThrowable)

        // The same failure to PostHog error tracking, with the same validated context
        postHog.captureHandledFailure(sanitizedThrowable, sanitizedMessage)

        // Also log to file for user sharing (if enabled and not crash-only)
        if (shouldLogHandledExceptionsToFile()) {
            fileLogger.logException(sanitizedThrowable, sanitizedMessage)
        }
    }

    override fun logEvent(event: AnalyticsEvent) {
        val parameters = sanitizeAnalyticsParameters(event.parameters)
        firebaseAnalytics.logEvent(event.name, parameters.takeIf { it.isNotEmpty() })
        postHog.capture(event.name, parameters)
    }

    override fun setUserId(userId: String?) {
        firebaseAnalytics.setUserId(userId)
        firebaseCrashlytics.setUserId(userId ?: "")
        // identify while collecting, reset after a sign-out (PostHogClient keeps it to one call each).
        postHog.identify(userId)
    }

    private val firebaseTraitsLock = SynchronizedObject()
    private var firebaseTraits: Map<String, String> = emptyMap()

    override fun setInstallTraits(traits: InstallTraits) {
        val properties = traits.toProperties()
        postHog.setTraits(properties)
        // Firebase user properties: values up to 36 characters, so a long source list reads "many".
        val values = properties.mapValues { (_, value) -> value.toString().takeIf { it.length <= 36 } ?: "many" }
        val changed = synchronized(firebaseTraitsLock) {
            val previous = firebaseTraits
            firebaseTraits = values
            values.filter { (name, value) -> previous[name] != value }
        }
        changed.forEach { (name, value) -> firebaseAnalytics.setUserProperty(name, value) }
    }

    override fun setInstallAttribution(attribution: InstallAttribution): Boolean {
        // Not collecting yet (or any more): the caller keeps it and asks again when sharing turns on.
        if (!postHog.collecting) return false
        val properties = attribution.toProperties()
        // PostHog: the event carries the values and asks for them as set-once person properties. They are
        // already cleaned by InstallAttribution.parse, so they skip the event sanitizer's fixed schema.
        postHog.capture(InstallAttribution.EVENT_NAME, properties + ("\$set_once" to properties))
        firebaseAnalytics.logEvent(InstallAttribution.EVENT_NAME, attribution.firebaseEventParameters())
        attribution.firebaseUserProperties().forEach { (name, value) -> firebaseAnalytics.setUserProperty(name, value) }
        return true
    }

    private fun shouldLogHandledExceptionsToFile(): Boolean =
        preferences.getBoolean(PreferencesKey.FileLoggingEnabled, defaultValue = false) &&
            !preferences.getBoolean(PreferencesKey.FileLoggingCrashesOnly, defaultValue = false)
}
