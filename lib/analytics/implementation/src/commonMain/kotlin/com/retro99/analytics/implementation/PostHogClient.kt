package com.retro99.analytics.implementation

import co.touchlab.kermit.Logger
import com.retro99.analytics.api.InstallTraits
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.Clock

/** The PostHog calls Parrot uses, so the client can be tested without the SDK. */
interface PostHogSdk {
    fun setup(projectToken: String)
    fun optIn()
    fun optOut()
    fun register(key: String, value: Any)
    fun unregister(key: String)
    fun identify(distinctId: String)
    fun reset()
    fun capture(name: String, properties: Map<String, Any>)
    fun screen(screenName: String, properties: Map<String, Any>)
    fun captureException(throwable: Throwable, properties: Map<String, Any>)
}

/** Builds the SDK when PostHog first starts; null where the platform has no PostHog yet. */
fun interface PostHogSdkFactory {
    fun create(): PostHogSdk?
}

/**
 * Which Parrot Cloud account PostHog was last identified with, kept across launches: a sign-out
 * while Parrot was closed, or while usage data was off, still resets PostHog the next time.
 */
interface PostHogIdentityStore {
    var identifiedUserId: String?
}

class PreferencesPostHogIdentityStore(private val preferences: Preferences) : PostHogIdentityStore {
    override var identifiedUserId: String?
        get() = preferences.getStringOrNull(PreferencesKey.PostHogIdentifiedUser)
        set(value) {
            if (value == null) {
                preferences.remove(PreferencesKey.PostHogIdentifiedUser)
            } else {
                preferences.putString(PreferencesKey.PostHogIdentifiedUser, value)
            }
        }
}

class InMemoryPostHogIdentityStore : PostHogIdentityStore {
    override var identifiedUserId: String? = null
}

/** `android`, `ios` or `web`: the `platform` super property on every PostHog event. */
internal expect val analyticsPlatform: String

/** This device is the owner's or a tester's, not a reader: an emulator or simulator, or the web app on localhost. */
internal expect val isInternalDevice: Boolean

/** The apps' PostHog client: the build's token, this platform, the account remembered in [preferences]. */
fun appPostHogClient(sdkFactory: PostHogSdkFactory, preferences: Preferences, isDebug: () -> Boolean): PostHogClient =
    PostHogClient(
        POSTHOG_PROJECT_TOKEN, analyticsPlatform, sdkFactory, PreferencesPostHogIdentityStore(preferences),
        isInternal = { isDebug() || isInternalDevice },
        appVersion = APP_VERSION,
    )

/**
 * Whether PostHog collects (owner, 2026-10-21): release builds collect without a question until
 * the user turns usage data off in Settings. Debug builds never do.
 */
fun postHogCollects(isDebug: Boolean, savedAnswer: String?): Boolean =
    !isDebug && savedAnswer?.toBooleanStrictOrNull() != false

/**
 * Parrot's only door to PostHog. Nothing starts until [applyConsent] says on: the first "on" sets
 * PostHog up, later calls opt it in or out. A blank token (forks, CI, local builds) or a platform
 * with no SDK keeps it off for good. A PostHog failure is logged, never thrown.
 *
 * The account ([identify]) and the install traits ([setTraits]) are remembered whatever the
 * consent: traits are registered once PostHog is set up, the account is applied only while it
 * collects. Until the first [identify] the account is unknown, not signed out: nothing is reset
 * or identified, so a remembered account is not reset at every start before its sign-in state is
 * read. PostHog's reset clears super properties, so the platform and the traits are registered
 * again after every reset.
 *
 * An [isInternal] install (a debug build, an emulator, the web app on localhost) registers
 * `is_internal = true`, which the PostHog project's internal-traffic filter reads.
 */
class PostHogClient(
    private val projectToken: String,
    private val platform: String,
    private val sdkFactory: PostHogSdkFactory,
    private val identityStore: PostHogIdentityStore = InMemoryPostHogIdentityStore(),
    /** Asked when PostHog starts, not when the client is built: the build config needs a Context. */
    private val isInternal: () -> Boolean = { false },
    /** Registered as `$app_version` on every platform: web and iPhone have no SDK that sends it (QA-BUG-2080). */
    private val appVersion: String = "",
    nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val policy = PostHogEventPolicy(nowMs)
    private val lock = SynchronizedObject()
    @Volatile private var sdk: PostHogSdk? = null
    @Volatile private var sending = false
    private var userId: String? = null
    private var userKnown = false
    private var traits: Map<String, Any> = emptyMap()

    /** True once [applyConsent] last said on: the usage data switch is on and applied (also with no token, when nothing is sent). */
    @Volatile var collecting = false
        private set
    private val collectingListeners = mutableListOf<() -> Unit>()

    /** Calls [listener] after every [applyConsent] that says on, so a caller that held something back sends it. */
    fun whenCollecting(listener: () -> Unit) {
        synchronized(lock) { collectingListeners += listener }
        if (collecting) guard("listener") { listener() }
    }

    fun applyConsent(on: Boolean) {
        applyConsentToSdk(on)
        if (on) synchronized(lock) { collectingListeners.toList() }.forEach { guard("listener") { it() } }
    }

    private fun applyConsentToSdk(on: Boolean) = guard("consent") {
        collecting = on
        if (projectToken.isBlank()) return@guard
        synchronized(lock) {
            val started = sdk
            if (!on) policy.reset()
            when {
                on && started == null -> sdk = sdkFactory.create()?.apply {
                    setup(projectToken)
                    registerSuperProperties(this)
                }
                on -> started?.optIn()
                else -> started?.optOut()
            }
            sending = on && sdk != null
            sdk?.takeIf { sending }?.let(::syncIdentity)
        }
    }

    /** The Parrot Cloud account UUID, or null when signed out; see [com.retro99.analytics.api.Analytics.setUserId]. */
    fun identify(userId: String?) = guard("identify") {
        synchronized(lock) {
            this.userId = userId
            userKnown = true
            // The traits arrive a moment later; meanwhile the reset or identify below would re-register
            // the old has_cloud_account, so it changes here with the account.
            val hasAccount = userId != null
            val staleTrait = traits[HAS_CLOUD_ACCOUNT].let { it != null && it != hasAccount }
            if (staleTrait) traits = traits + (HAS_CLOUD_ACCOUNT to hasAccount)
            val sdk = sdk ?: return@synchronized
            if (staleTrait) sdk.register(HAS_CLOUD_ACCOUNT, hasAccount)
            if (sending) syncIdentity(sdk)
        }
    }

    /** The full set of install traits: a key missing from [traits] is unregistered. */
    fun setTraits(traits: Map<String, Any>) = guard("traits") {
        synchronized(lock) {
            val previous = this.traits
            this.traits = traits
            val sdk = sdk ?: return@synchronized
            (previous.keys - traits.keys).forEach(sdk::unregister)
            traits.forEach { (key, value) -> if (previous[key] != value) sdk.register(key, value) }
        }
    }

    fun capture(name: String, allProperties: Map<String, Any>) = whenSending("capture") { sdk ->
        val properties = synchronized(lock) { policy.filter(name, allProperties) } ?: return@whenSending
        if (name == SCREEN_VIEW) {
            val screenName = properties[SCREEN_NAME] as? String ?: return@whenSending
            sdk.screen(screenName, properties - SCREEN_NAME)
            // The web's page views are Parrot's own screens: posthog-js's address has book and server IDs, so the
            // automatic $pageview is off and this one carries the screen name instead (no address, no book text).
            if (platform == WEB) sdk.capture(PAGEVIEW, properties)
        } else {
            sdk.capture(name, properties)
        }
    }

    fun captureException(throwable: Throwable, properties: Map<String, Any>) = whenSending("exception") { sdk ->
        sdk.captureException(throwable, properties)
    }

    /** A handled failure, already cleaned, with its validated context (Android and web alike). */
    fun captureHandledFailure(sanitizedThrowable: Throwable, sanitizedMessage: String?) = captureException(
        sanitizedThrowable,
        buildMap {
            put("handled", true)
            sanitizedMessage?.let { put("diagnostic_context", it) }
        },
    )

    /** Called under [lock] while sending: tells PostHog about a new account, or resets after one. */
    private fun syncIdentity(sdk: PostHogSdk) {
        if (!userKnown) return
        val wanted = userId
        val told = identityStore.identifiedUserId
        if (wanted == told) return
        // Signed out, or another account: a fresh anonymous ID, so the next person is not joined to the last.
        if (told != null) {
            sdk.reset()
            policy.reset()
            registerSuperProperties(sdk)
        }
        // The install's anonymous events so far join the account's person.
        if (wanted != null) sdk.identify(wanted)
        identityStore.identifiedUserId = wanted
    }

    private fun registerSuperProperties(sdk: PostHogSdk) {
        sdk.register(PLATFORM, platform)
        if (appVersion.isNotBlank()) sdk.register(APP_VERSION_KEY, appVersion)
        if (isInternal()) sdk.register(IS_INTERNAL, true)
        traits.forEach { (key, value) -> sdk.register(key, value) }
    }

    private inline fun whenSending(what: String, block: (PostHogSdk) -> Unit) {
        val sdk = sdk
        if (sending && sdk != null) guard(what) { block(sdk) }
    }

    private inline fun guard(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            Logger.w("PostHog") { "$what failed (${e::class.simpleName})" }
        }
    }

    private companion object {
        const val PLATFORM = "platform"
        const val WEB = "web"
        const val APP_VERSION_KEY = "\$app_version"
        const val IS_INTERNAL = "is_internal"
        const val PAGEVIEW = "\$pageview"
        const val HAS_CLOUD_ACCOUNT = InstallTraits.HAS_CLOUD_ACCOUNT
        const val SCREEN_VIEW = "screen_view"
        const val SCREEN_NAME = "screen_name"
    }
}

/**
 * Unhandled crashes reach PostHog with their raw message, which can hold a book title, a file path
 * or a server address: keep each exception's type and stack, replace its message. Handled ones were
 * already cleaned by [sanitizeDiagnosticThrowable] and keep their "Handled failure (Type)" text.
 */
fun scrubExceptionProperties(event: String, properties: Map<String, Any?>): Map<String, Any?> {
    if (event != EXCEPTION_EVENT) return properties
    val list = properties[EXCEPTION_LIST] as? List<*> ?: return properties - EXCEPTION_MESSAGE
    if (list.all { (it as? Map<*, *>)?.get("value")?.isSanitizedMessage() == true }) return properties
    val scrubbed = list.map { entry ->
        val exception = entry as? Map<*, *> ?: return@map entry
        if (exception["value"]?.isSanitizedMessage() == true) return@map exception
        buildMap {
            exception.forEach { (key, value) -> put(key.toString(), value) }
            put("value", "Failure (${exception["type"] ?: "unknown"})")
        }
    }
    return properties - EXCEPTION_MESSAGE + (EXCEPTION_LIST to scrubbed)
}

private fun Any.isSanitizedMessage() = this is String && sanitizedMessage.matches(this)

private val sanitizedMessage = Regex("""Handled failure \([A-Za-z0-9_.$]*\)""")
private const val EXCEPTION_EVENT = "\$exception"
private const val EXCEPTION_LIST = "\$exception_list"
private const val EXCEPTION_MESSAGE = "\$exception_message"
