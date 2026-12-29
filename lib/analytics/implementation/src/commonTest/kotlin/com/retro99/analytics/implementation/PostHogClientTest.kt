package com.retro99.analytics.implementation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PostHogClientTest {
    private val sdk = RecordingPostHogSdk()
    private var factoryCalls = 0
    private val identityStore = InMemoryPostHogIdentityStore()

    private fun client(
        token: String = "phc_test",
        sdk: PostHogSdk? = this.sdk,
        platform: String = "android",
        isInternal: Boolean = false,
        appVersion: String = "",
    ) = PostHogClient(token, platform, { factoryCalls++; sdk }, identityStore, { isInternal }, appVersion)

    @Test
    fun nothingStartsOrIsSentBeforeConsent() {
        val client = client()
        client.capture("app_open", mapOf("a" to 1))
        client.captureException(IllegalStateException(), emptyMap())
        assertEquals(0, factoryCalls)
        assertEquals(emptyList(), sdk.calls)
    }

    @Test
    fun collectingFollowsTheLastConsentAndListenersRunOnEveryOn() {
        val client = client(token = "")
        var calls = 0
        client.whenCollecting { calls++ }
        assertEquals(false, client.collecting)
        assertEquals(0, calls)
        client.applyConsent(true) // true even with no token: the switch is on and applied
        assertEquals(true, client.collecting)
        assertEquals(1, calls)
        client.applyConsent(false)
        assertEquals(false, client.collecting)
        assertEquals(1, calls)
        client.applyConsent(true)
        assertEquals(2, calls)
        var late = 0
        client.whenCollecting { late++ } // already collecting: runs at once
        assertEquals(1, late)
    }

    @Test
    fun theFirstOnSetsUpOnceAndRegistersThePlatform() {
        val client = client()
        client.applyConsent(true)
        client.applyConsent(true)
        assertEquals(1, factoryCalls)
        assertEquals(listOf("setup phc_test", "register platform=android", "optIn"), sdk.calls)
    }

    @Test
    fun aBlankTokenNeverStartsPostHog() {
        val client = client(token = " ")
        client.applyConsent(true)
        client.capture("app_open", emptyMap())
        assertEquals(0, factoryCalls)
    }

    @Test
    fun aPlatformWithNoSdkStaysOff() {
        val client = client(sdk = null)
        client.applyConsent(true)
        client.capture("app_open", emptyMap())
        client.applyConsent(false)
        assertEquals(1, factoryCalls)
    }

    @Test
    fun offOptsOutAndStopsSending() {
        val client = client()
        client.applyConsent(true)
        client.applyConsent(false)
        client.capture("app_open", emptyMap())
        assertEquals("optOut", sdk.calls.last())
    }

    @Test
    fun offBeforeAnyOnSetsNothingUp() {
        client().applyConsent(false)
        assertEquals(0, factoryCalls)
    }

    @Test
    fun eventsAndExceptionsGoOutOnceOn() {
        val client = client()
        client.applyConsent(true)
        client.capture("reading_session_summary", mapOf("media_type" to "ebook"))
        client.captureException(IllegalStateException(), mapOf("handled" to true))
        assertEquals(
            listOf("capture reading_session_summary {media_type=ebook}", "exception IllegalStateException {handled=true}"),
            sdk.calls.drop(2),
        )
    }

    @Test
    fun aHandledFailureKeepsItsPropertyNamesOnAndroidAndWeb() {
        val client = client()
        client.applyConsent(true)
        client.captureHandledFailure(IllegalStateException(), "screen=reader")
        client.captureHandledFailure(IllegalStateException(), null)
        client.captureHandledFailure(IllegalStateException(), handledFailureContext(com.retro99.analytics.api.DiagnosticContext()))
        assertEquals(
            listOf(
                "exception IllegalStateException {handled=true, diagnostic_context=screen=reader}",
                "exception IllegalStateException {handled=true}",
                "exception IllegalStateException {handled=true, diagnostic_context=Handled failure; no valid structured context}",
            ),
            sdk.calls.drop(2),
        )
    }

    @Test
    fun screenViewBecomesAPostHogScreen() {
        val client = client()
        client.applyConsent(true)
        client.capture("screen_view", mapOf("screen_name" to "reader", "screen_class" to "Reader"))
        client.capture("screen_view", mapOf("screen_class" to "Reader"))
        assertEquals(listOf("screen reader {screen_class=Reader}"), sdk.calls.drop(2))
    }

    @Test
    fun anInternalDeviceMarksEveryEventAsInternalAndAgainAfterAReset() {
        val client = client(isInternal = true)
        client.applyConsent(true)
        client.identify("uuid-1")
        client.identify(null)
        assertEquals(
            listOf(
                "setup phc_test", "register platform=android", "register is_internal=true", "identify uuid-1",
                "reset", "register platform=android", "register is_internal=true",
            ),
            sdk.calls,
        )
    }

    @Test
    fun everyPlatformRegistersTheBuildsVersionAsAppVersionAndAgainAfterAReset() {
        listOf("android", "ios", "web").forEach { platform ->
            val sdk = RecordingPostHogSdk()
            val client = PostHogClient("phc_test", platform, { sdk }, InMemoryPostHogIdentityStore(), { false }, "1.0.1")
            client.applyConsent(true)
            assertTrue("register \$app_version=1.0.1" in sdk.calls, "$platform ${sdk.calls}")
            client.identify("user-1")
            client.identify(null)
            assertEquals(2, sdk.calls.count { it == "register \$app_version=1.0.1" }, "$platform ${sdk.calls}")
        }
    }

    @Test
    fun theAppVersionIsRegisteredBeforeTheFirstEventOnEveryPlatform() {
        listOf("android", "ios", "web").forEach { platform ->
            val own = RecordingPostHogSdk()
            val client = PostHogClient("phc_test", platform, { own }, InMemoryPostHogIdentityStore(), { false }, "1.0.1")
            client.applyConsent(true)
            client.capture("app_open", emptyMap())
            val version = own.calls.indexOf("register \$app_version=1.0.1")
            val first = own.calls.indexOfFirst { it.startsWith("capture ") }
            assertTrue(version in 0 until first, "$platform ${own.calls}")
        }
    }

    @Test
    fun theAppVersionSurvivesOptOutThenOptIn() {
        val client = client(appVersion = "1.0.1")
        client.applyConsent(true)
        client.applyConsent(false)
        client.applyConsent(true)
        assertEquals(1, sdk.calls.count { it == "register \$app_version=1.0.1" }, "${sdk.calls}")
        assertFalse("reset" in sdk.calls, "${sdk.calls}")
        assertEquals(listOf("optOut", "optIn"), sdk.calls.filter { it == "optOut" || it == "optIn" })
    }

    @Test
    fun aRealDeviceNeverSendsIsInternal() {
        val client = client()
        client.applyConsent(true)
        assertTrue(sdk.calls.none { "is_internal" in it }, sdk.calls.toString())
    }

    @Test
    fun theWebSendsAPageviewWithTheScreenNameOnEveryScreen() {
        val client = client(platform = "web")
        client.applyConsent(true)
        client.capture("screen_view", mapOf("screen_name" to "reader", "screen_class" to "Reader"))
        assertEquals(
            listOf(
                "screen reader {screen_class=Reader}",
                "capture \$pageview {screen_name=reader, screen_class=Reader}",
            ),
            sdk.calls.drop(2),
        )
    }

    @Test
    fun androidAndIphoneSendNoPageview() {
        listOf("android", "ios").forEach { platform ->
            val own = RecordingPostHogSdk()
            val client = client(sdk = own, platform = platform)
            client.applyConsent(true)
            client.capture("screen_view", mapOf("screen_name" to "reader"))
            assertTrue(own.calls.none { "pageview" in it }, own.calls.toString())
        }
    }

    @Test
    fun `a firebase test lab run is internal and nothing else is`() {
        assertTrue(isTestLabRun("true"))
        assertFalse(isTestLabRun(null))
        assertFalse(isTestLabRun(""))
        assertFalse(isTestLabRun("false"))
    }

    @Test
    fun `a test lab flag in any settings table makes the run internal`() {
        assertTrue(isTestLabRun(null, null, "true"))
        assertTrue(isTestLabRun(null, "true", null))
        assertFalse(isTestLabRun(null, "false", ""))
        assertFalse(isTestLabRun())
    }

    @Test
    fun `firebase analytics is off on an internal device and follows the switch elsewhere`() {
        assertFalse(firebaseAnalyticsOn(on = true, internalDevice = true))
        assertFalse(firebaseAnalyticsOn(on = false, internalDevice = false))
        assertTrue(firebaseAnalyticsOn(on = true, internalDevice = false))
    }

    @Test
    fun emulatorsAreRecognisedByTheirBuildFields() {
        assertTrue(looksLikeEmulator("google/sdk_gphone64_arm64/emu64a:17/CP21/1:userdebug/dev-keys", "sdk_gphone64_arm64", "Google", "ranchu", "sdk_gphone64_arm64"))
        assertTrue(looksLikeEmulator("generic/vbox86p/vbox86p:9/PI/1:userdebug/test-keys", "Custom Phone", "unknown", "vbox86", "vbox86p"))
        assertTrue(looksLikeEmulator("x", "Android SDK built for x86", "Google", "goldfish", "sdk"))
        assertFalse(looksLikeEmulator("samsung/e1sxeea/e1s:16/BP2A/1:user/release-keys", "SM-S921B", "samsung", "exynos2400", "e1sxeea"))
        assertFalse(looksLikeEmulator("Xiaomi/pyxis/pyxis:12/SKQ1/1:user/release-keys", "2109119DG", "Xiaomi", "qcom", "renoir_eea"))
    }

    @Test
    fun aRealPhoneOnAGsiOrCustomRomIsNotAnEmulator() {
        assertFalse(looksLikeEmulator("generic/gsi_gms_arm64/gsi_arm64:14/UP1A/1:userdebug/dev-keys", "Pixel 7", "Google", "tensor", "gsi_gms_arm64"))
        assertFalse(looksLikeEmulator("generic/aosp_arm64/generic_arm64:13/TQ3A/1:userdebug/test-keys", "Redmi Note 9", "Xiaomi", "mt6785", "lineage_merlin"))
    }

    @Test
    fun theQemuKernelFlagMarksAnEmulatorWhateverItsFields() {
        assertTrue(looksLikeEmulator("brand/model/device:14/X/1:user/release-keys", "Pixel", "Google", "custom", "model", qemu = true))
    }

    @Test
    fun onlyAddressesOfThisMachineAreLocalWebHosts() {
        listOf("localhost", "127.0.0.1", "[::1]", "app.localhost").forEach { assertTrue(isLocalWebHost(it), it) }
        listOf("parrotapp.dev", "www.parrotapp.dev", "localhost.evil.com", "").forEach { assertFalse(isLocalWebHost(it), it) }
    }

    @Test
    fun aFailingSdkNeverThrows() {
        val client = client(sdk = RecordingPostHogSdk(fail = true))
        client.applyConsent(true)
        client.capture("app_open", emptyMap())
        client.captureException(IllegalStateException(), emptyMap())
    }

    @Test
    fun releaseBuildsCollectUntilTheSwitchIsTurnedOff() {
        assertTrue(postHogCollects(isDebug = false, savedAnswer = null))
        assertTrue(postHogCollects(isDebug = false, savedAnswer = "true"))
        assertFalse(postHogCollects(isDebug = false, savedAnswer = "false"))
    }

    @Test
    fun debugBuildsNeverCollect() {
        listOf(null, "true", "false").forEach { assertFalse(postHogCollects(isDebug = true, savedAnswer = it), it) }
    }

    @Test
    fun aSignedInAccountIsIdentifiedOnceWhileCollecting() {
        val client = client()
        client.applyConsent(true)
        client.identify("uuid-1")
        client.identify("uuid-1")
        assertEquals(listOf("identify uuid-1"), sdk.calls.drop(2))
        assertEquals("uuid-1", identityStore.identifiedUserId)
    }

    @Test
    fun signingOutResetsAndRegistersThePlatformAndTraitsAgain() {
        val client = client()
        client.setTraits(mapOf("tts_enabled" to true))
        client.applyConsent(true)
        client.identify("uuid-1")
        client.identify(null)
        client.identify(null)
        assertEquals(
            listOf("identify uuid-1", "reset", "register platform=android", "register tts_enabled=true"),
            sdk.calls.drop(3),
        )
        assertEquals(null, identityStore.identifiedUserId)
    }

    @Test
    fun anotherAccountResetsBeforeIdentifying() {
        val client = client()
        client.applyConsent(true)
        client.identify("uuid-1")
        client.identify("uuid-2")
        assertEquals(listOf("identify uuid-1", "reset", "register platform=android", "identify uuid-2"), sdk.calls.drop(2))
    }

    @Test
    fun anAnonymousInstallIsNeverIdentifiedOrReset() {
        val client = client()
        client.identify(null)
        client.applyConsent(true)
        client.identify(null)
        assertEquals(listOf("setup phc_test", "register platform=android"), sdk.calls)
    }

    @Test
    fun noIdentifyWhileUsageDataIsOff() {
        val client = client()
        client.applyConsent(true)
        client.applyConsent(false)
        client.identify("uuid-1")
        assertEquals("optOut", sdk.calls.last())
        assertEquals(null, identityStore.identifiedUserId)
    }

    @Test
    fun aRememberedAccountIsAppliedWhenUsageDataComesOn() {
        val client = client()
        client.identify("uuid-1")
        assertEquals(0, factoryCalls)
        client.applyConsent(true)
        assertEquals(listOf("setup phc_test", "register platform=android", "identify uuid-1"), sdk.calls)
    }

    @Test
    fun aSignOutWhileParrotWasClosedResetsAtTheNextStart() {
        identityStore.identifiedUserId = "uuid-1"
        val client = client()
        client.identify(null)
        client.applyConsent(true)
        assertEquals(
            listOf("setup phc_test", "register platform=android", "reset", "register platform=android"),
            sdk.calls,
        )
        assertEquals(null, identityStore.identifiedUserId)
    }

    @Test
    fun aRememberedAccountIsNotResetBeforeItsSignInStateIsKnown() {
        identityStore.identifiedUserId = "uuid-1"
        val client = client()
        client.applyConsent(true)
        assertEquals(listOf("setup phc_test", "register platform=android"), sdk.calls)
        assertEquals("uuid-1", identityStore.identifiedUserId)
        client.identify("uuid-1")
        assertEquals(listOf("setup phc_test", "register platform=android"), sdk.calls)
        assertEquals("uuid-1", identityStore.identifiedUserId)
    }

    @Test
    fun theCloudAccountTraitChangesWithTheAccount() {
        val client = client()
        client.setTraits(mapOf("has_cloud_account" to false, "tts_enabled" to true))
        client.applyConsent(true)
        client.identify("uuid-1")
        client.identify(null)
        client.setTraits(mapOf("has_cloud_account" to false, "tts_enabled" to true))
        assertEquals(
            listOf(
                "register has_cloud_account=true",
                "identify uuid-1",
                "register has_cloud_account=false",
                "reset",
                "register platform=android",
                "register has_cloud_account=false",
                "register tts_enabled=true",
            ),
            sdk.calls.drop(4),
        )
    }

    @Test
    fun traitsWaitForSetupAndAreRegisteredWithThePlatform() {
        val client = client()
        client.setTraits(mapOf("media_mix" to "both"))
        assertEquals(0, factoryCalls)
        client.applyConsent(true)
        assertEquals(listOf("setup phc_test", "register platform=android", "register media_mix=both"), sdk.calls)
    }

    @Test
    fun changedTraitsAreRegisteredAndMissingOnesUnregistered() {
        val client = client()
        client.applyConsent(true)
        client.setTraits(mapOf("media_mix" to "both", "tts_enabled" to false))
        client.setTraits(mapOf("media_mix" to "both", "tts_enabled" to true))
        client.setTraits(mapOf("tts_enabled" to true))
        assertEquals(
            listOf(
                "register media_mix=both",
                "register tts_enabled=false",
                "register tts_enabled=true",
                "unregister media_mix",
            ),
            sdk.calls.drop(2),
        )
    }

    @Test
    fun anUnhandledCrashLosesItsMessageButKeepsItsTypeAndStack() {
        val frames = listOf(mapOf("function" to "open"))
        val scrubbed = scrubExceptionProperties(
            "\$exception",
            mapOf(
                "\$exception_message" to "Cannot open /storage/My Secret Book.epub",
                "\$exception_list" to listOf(
                    mapOf("type" to "FileNotFoundException", "value" to "/storage/My Secret Book.epub", "stacktrace" to frames),
                ),
                "\$exception_level" to "fatal",
            ),
        )
        assertEquals(
            mapOf(
                "\$exception_list" to listOf(
                    mapOf("type" to "FileNotFoundException", "value" to "Failure (FileNotFoundException)", "stacktrace" to frames),
                ),
                "\$exception_level" to "fatal",
            ),
            scrubbed,
        )
    }

    @Test
    fun aHandledFailureKeepsItsSanitizedText() {
        val properties = mapOf(
            "\$exception_message" to "Handled failure (IOException)",
            "\$exception_list" to listOf(
                mapOf("type" to "SanitizedDiagnosticException", "value" to "Handled failure (IOException)"),
                mapOf("type" to "SanitizedDiagnosticException", "value" to "Handled failure (CauseChainTruncated)"),
            ),
            "handled" to true,
        )
        assertEquals(properties, scrubExceptionProperties("\$exception", properties))
    }

    @Test
    fun otherEventsAreLeftAlone() {
        val properties = mapOf("\$exception_message" to "not an exception event")
        assertEquals(properties, scrubExceptionProperties("app_open", properties))
    }
}

internal class RecordingPostHogSdk(private val fail: Boolean = false) : PostHogSdk {
    val calls = mutableListOf<String>()

    private fun record(call: String) {
        if (fail) error("SDK failure")
        calls += call
    }

    override fun setup(projectToken: String) = record("setup $projectToken")
    override fun optIn() = record("optIn")
    override fun optOut() = record("optOut")
    override fun register(key: String, value: Any) = record("register $key=$value")
    override fun unregister(key: String) = record("unregister $key")
    override fun identify(distinctId: String) = record("identify $distinctId")
    override fun reset() = record("reset")
    override fun capture(name: String, properties: Map<String, Any>) = record("capture $name $properties")
    override fun screen(screenName: String, properties: Map<String, Any>) = record("screen $screenName $properties")
    override fun captureException(throwable: Throwable, properties: Map<String, Any>) =
        record("exception ${throwable::class.simpleName} $properties")
}
