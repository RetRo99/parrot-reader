package com.retro99.analytics.implementation

import co.touchlab.kermit.Logger
import com.posthog.kmp.ErrorTrackingConfig
import com.posthog.kmp.PersonProfiles
import com.posthog.kmp.PostHog
import com.posthog.kmp.PostHogBeforeSend
import com.posthog.kmp.PostHogConfig
import com.posthog.kmp.PostHogContext
import com.posthog.kmp.SessionRecordingConfig

/**
 * [PostHogSdk] on posthog-kmp, the same on Android, iPhone and the
 * web (web/analytics compiles this directory too): EU cloud, only what Parrot sends plus unhandled
 * crashes, a person profile only for a signed-in Parrot Cloud account, session replay only where
 * [recordsSessions] says so (Android only, owner, 2026-11-18): every text and image is masked and the reader and its
 * sheets are covered ([ReplayPolicy]); on the web PostHogJsLockDown keeps replay off.
 */
class PostHogKmpSdk(
    private val context: PostHogContext,
    /** Run after PostHog's own optOut and optIn: Android stops the replay and drops its queued frames (QA-BUG-1180). */
    private val afterOptOut: () -> Unit = {},
    private val afterOptIn: () -> Unit = {},
    /** Android: runs first in optOut, before PostHog's own, so the replay upload gate is shut before anything else happens (QA-BUG-1180 round 6). */
    private val beforeOptOut: () -> Unit = {},
    /** Android: runs after every setup, the first and each reopen, to put the replay upload gate in the new SDK instance. */
    private val afterSetup: () -> Unit = {},
    /** Android: gets the project token before each setup (keeps an ID already there) and after each reset (the SDK has made a random one by then: overwrite it), to put the device-stable anonymous ID in the SDK's preferences (QA-BUG-3340). */
    private val seedAnonymousId: (token: String, overwrite: Boolean) -> Unit = { _, _ -> },
) : PostHogSdk {

    private var token: String? = null

    /** Sets the SDK up again and opts in, after the Android opt-out had to close it (QA-BUG-1180 round 4, its instance was unreachable). */
    fun reopen() {
        token?.let { setup(it) }
        PostHog.optIn()
    }

    override fun setup(projectToken: String) {
        seedAnonymousId(projectToken, false)
        startPostHog(projectToken)
    }

    private fun startPostHog(projectToken: String) = PostHog.setup(
        PostHogConfig(
            projectToken = projectToken,
            host = PostHogConfig.HOST_EU,
            captureApplicationLifecycleEvents = false, // the plan has its own lifecycle events
            captureScreenViews = false, // screen_view is sent by hand; on the web no pageview or pageleave
            captureDeepLinks = false, // a deep link can hold a server address
            sendFeatureFlagEvent = false,
            preloadFeatureFlags = false, // no flags request on every launch
            // Anonymous installs make no person; identify (a Parrot Cloud account UUID) does.
            personProfiles = PersonProfiles.IDENTIFIED_ONLY,
            // Android replay (owner, 2026-11-15, all text and images masked since 2026-11-18); what it captures is [ReplayPolicy].
            sessionRecording = if (recordsSessions(analyticsPlatform, isInternalDevice)) {
                val policy = ReplayPolicy()
                SessionRecordingConfig(
                    maskAllTextInputs = policy.maskAllTextInputs,
                    maskAllImages = policy.maskAllImages,
                    captureNetworkTelemetry = policy.captureNetwork,
                    captureLogs = false,
                    screenshot = policy.screenshot,
                    captureLogcat = policy.captureLogcat,
                )
            } else {
                null
            },
            autocapture = false,
            beforeSend = listOf(
                PostHogBeforeSend { event ->
                    event.copy(properties = scrubExceptionProperties(event.event, event.properties))
                },
            ),
            errorTracking = ErrorTrackingConfig(autoCapture = true, inAppIncludes = listOf("com.retro99")),
        ),
        context,
    ).also {
        token = projectToken
        afterSetup()
        Logger.d("PostHog") { "setup done, distinctId=${PostHog.getDistinctId()}" }
    }

    override fun optIn() {
        PostHog.optIn()
        afterOptIn()
        Logger.d("PostHog") { "optIn" }
    }

    override fun optOut() {
        beforeOptOut()
        PostHog.optOut()
        afterOptOut()
        Logger.d("PostHog") { "optOut" }
    }

    override fun register(key: String, value: Any) = PostHog.register(key, value)

    override fun unregister(key: String) = PostHog.unregister(key)

    override fun identify(distinctId: String) = PostHog.identify(distinctId)

    override fun reset() {
        PostHog.reset()
        token?.let { seedAnonymousId(it, true) }
    }

    override fun capture(name: String, properties: Map<String, Any>) {
        Logger.d("PostHog") { "capture $name" }
        PostHog.capture(name, properties)
    }

    override fun screen(screenName: String, properties: Map<String, Any>) {
        Logger.d("PostHog") { "screen $screenName" }
        PostHog.screen(screenName, properties)
    }

    override fun captureException(throwable: Throwable, properties: Map<String, Any>) {
        Logger.d("PostHog") { "captureException ${throwable::class.simpleName}" }
        PostHog.captureException(throwable, properties)
    }
}
