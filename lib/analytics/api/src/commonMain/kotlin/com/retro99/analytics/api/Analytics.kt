package com.retro99.analytics.api

interface Analytics {
    /**
     * Logs an exception to crashlytics with an optional context message.
     * Also writes to the local log file for user sharing.
     */
    @Deprecated(
        "Free text is dropped before it is reported, so the failure arrives with no context. Pass a DiagnosticContext.",
        level = DeprecationLevel.ERROR,
    )
    fun logException(throwable: Throwable, message: String?)

    /** Adds a bounded, non-fatal operation breadcrumb to the configured diagnostic provider. */
    fun logBreadcrumb(context: DiagnosticContext) {
        // Preserve source compatibility. Production and debug providers override this method.
    }

    /** Reports an unexpected failure with structured, bounded context in diagnostic breadcrumbs. */
    fun logException(throwable: Throwable, context: DiagnosticContext) {
        // Preserve source compatibility for alternate providers. Production/debug providers
        // override this overload so the typed context is validated and retained.
        @Suppress("DEPRECATION_ERROR")
        logException(throwable, null)
    }

    /**
     * Logs an analytics event for tracking user behavior and app usage.
     *
     * @param event The analytics event to log
     */
    fun logEvent(event: AnalyticsEvent)

    /**
     * Joins this install's events to a signed-in Parrot Cloud account, or null to go back to
     * anonymous (sign-out, account deletion, a profile without an account).
     *
     * The only ID allowed is the Parrot Cloud (Supabase auth) user UUID: random, and meaningless
     * outside Parrot. Never an email, a name, a server account (Storyteller, Audiobookshelf, OPDS
     * and the rest are never identities) or anything derived from one; an unkeyed hash of an
     * identifier is not anonymous either. Firebase Analytics and Crashlytics get it as their user ID;
     * PostHog identifies with it while it collects and resets on null.
     */
    fun setUserId(userId: String?)

    /**
     * Bounded install facts that every later event carries (PostHog super properties, Firebase user
     * properties). Call it again whenever one changes; a backend skips what did not change.
     */
    fun setInstallTraits(traits: InstallTraits) {
        // Source compatibility for test doubles; production and debug providers override it.
    }

    /**
     * Where this install came from, once per install: PostHog person properties set once plus one
     * `install_attributed` event; Firebase gets an event and a few user properties.
     *
     * Returns true when it was handed to a backend that is collecting, false when usage sharing is off or not yet
     * applied: the caller then keeps it and tries again when sharing turns on.
     */
    fun setInstallAttribution(attribution: InstallAttribution): Boolean = true // test doubles; providers override it
}

/** Clears any previously persisted provider identity when no approved anonymous ID is available. */
fun Analytics.clearUserIdentity() {
    setUserId(null)
}
