package com.retro99.analytics.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.InstallAttribution
import com.retro99.analytics.api.InstallTraits

/**
 * The web's [Analytics]: the browser has no Firebase, so it keeps [local]'s console and in-memory
 * log and sends events and handled failures to PostHog, cleaned the same way as on Android
 * ([AnalyticsManager]). [PostHogClient] sends nothing in a dev build or with usage data off.
 */
class WebAnalyticsManager(
    private val local: Analytics,
    private val postHog: PostHogClient,
) : Analytics {

    @Suppress("DEPRECATION_ERROR") // passes the deprecated call on unchanged
    override fun logException(throwable: Throwable, message: String?) {
        local.logException(throwable, message)
        reportException(throwable, sanitizeDiagnosticMessage(message))
    }

    override fun logException(throwable: Throwable, context: DiagnosticContext) {
        local.logException(throwable, context)
        reportException(throwable, handledFailureContext(context))
    }

    // posthog-kmp has no breadcrumbs: they stay in the local log.
    override fun logBreadcrumb(context: DiagnosticContext) = local.logBreadcrumb(context)

    override fun logEvent(event: AnalyticsEvent) {
        local.logEvent(event)
        postHog.capture(event.name, sanitizeAnalyticsParameters(event.parameters))
    }

    override fun setUserId(userId: String?) {
        local.setUserId(userId)
        postHog.identify(userId)
    }

    override fun setInstallTraits(traits: InstallTraits) {
        local.setInstallTraits(traits)
        postHog.setTraits(traits.toProperties())
    }

    override fun setInstallAttribution(attribution: InstallAttribution): Boolean {
        // Not collecting (switch off, or a dev build): the reporter keeps it for when sharing turns on.
        if (!postHog.collecting) return false
        local.setInstallAttribution(attribution)
        val properties = attribution.toProperties()
        postHog.capture(InstallAttribution.EVENT_NAME, properties + ("\$set_once" to properties))
        return true
    }

    private fun reportException(throwable: Throwable, sanitizedMessage: String?) =
        postHog.captureHandledFailure(sanitizeDiagnosticThrowable(throwable), sanitizedMessage)
}
