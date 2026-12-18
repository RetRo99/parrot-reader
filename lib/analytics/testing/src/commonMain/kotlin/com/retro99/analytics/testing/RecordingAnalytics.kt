package com.retro99.analytics.testing

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.InstallTraits

/** Records every call, in order of arrival per kind, for tests to assert on. */
class RecordingAnalytics : Analytics {
    val events = mutableListOf<AnalyticsEvent>()
    val breadcrumbs = mutableListOf<DiagnosticContext>()
    val exceptions = mutableListOf<Pair<Throwable, DiagnosticContext>>()
    val userIds = mutableListOf<String?>()
    val installTraits = mutableListOf<InstallTraits>()

    val exceptionContexts: List<DiagnosticContext> get() = exceptions.map { it.second }

    @Deprecated("Free text is dropped before it is reported.", level = DeprecationLevel.ERROR)
    override fun logException(throwable: Throwable, message: String?) = Unit

    override fun logException(throwable: Throwable, context: DiagnosticContext) {
        exceptions += throwable to context
    }

    override fun logBreadcrumb(context: DiagnosticContext) {
        breadcrumbs += context
    }

    override fun logEvent(event: AnalyticsEvent) {
        events += event
    }

    override fun setUserId(userId: String?) {
        userIds += userId
    }

    override fun setInstallTraits(traits: InstallTraits) {
        installTraits += traits
    }
}
