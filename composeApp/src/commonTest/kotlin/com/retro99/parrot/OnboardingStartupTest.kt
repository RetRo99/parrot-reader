package com.retro99.parrot

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.onboarding.domain.guide.GuideRegistry
import com.retro99.onboarding.domain.guide.GuideStore
import com.retro99.onboarding.domain.guide.Seen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val LOCAL_ONLY = """[{"id":"local","name":"Local Files","type":"local","baseUrl":"local:","addedAt":1}]"""

class OnboardingStartupTest {
    /** What every start writes before the first screen, so a fresh install is not empty. */
    private fun fresh() = InMemoryPreferences().also {
        it.putString(PreferencesKey.UserScoped("default", "RegisteredServers"), LOCAL_ONLY)
    }

    @Test
    fun `a fresh install starts in onboarding`() = assertTrue(shouldShowOnboarding(fresh(), openLibrary = false, debugForce = false))

    @Test
    fun `a finished setup goes straight on`() {
        val prefs = fresh().also { it.putString(PreferencesKey.OnboardingState, """{"stepId":"home","finished":true}""") }
        assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `an unfinished setup resumes`() {
        val prefs = fresh().also { it.putString(PreferencesKey.OnboardingState, """{"stepId":"look"}""") }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `an existing install with books or a server never sees it`() =
        assertFalse(shouldShowOnboarding(fresh(), openLibrary = true, debugForce = false))

    @Test
    fun `an existing install with used keys never sees it`() {
        val prefs = fresh().also { it.putString(PreferencesKey.UserScoped("abc", "CurrentlyReading"), "x") }
        assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `the debug force shows it on any install`() {
        val prefs = fresh().also { it.putString(PreferencesKey.OnboardingState, """{"stepId":"home","finished":true}""") }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = true, debugForce = true))
    }

    @Test
    fun `an install with a server added by hand counts as used`() {
        val prefs = InMemoryPreferences().also {
            it.putString(PreferencesKey.UserScoped("default", "RegisteredServers"), """[{"id":"local","type":"local"},{"id":"a","type":"storyteller"}]""")
        }
        assertEquals(false, shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `saved state without a finished flag never shows setup to a used install`() {
        val prefs = fresh().also {
            it.putString(PreferencesKey.OnboardingState, """{"stepId":"book"}""")
            it.putString(PreferencesKey.UserScoped("abc", "CurrentlyReading"), "x")
        }
        assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
        assertFalse(shouldShowOnboarding(fresh().also { it.putString(PreferencesKey.OnboardingState, "{}") }, openLibrary = true, debugForce = false))
    }

    @Test
    fun `a fresh user who added a book mid-setup resumes setup on relaunch`() {
        val prefs = fresh().also {
            it.putString(PreferencesKey.OnboardingState, """{"stepId":"book","finished":false}""")
            it.putString(PreferencesKey.UserScoped("abc", "CurrentlyReading"), "x")
        }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = true, debugForce = false))
    }

    @Test
    fun `corrupt saved state on a used install never shows setup`() {
        for (raw in listOf("not json", "{}", """{"stepId":"book"}""")) {
            val prefs = fresh().also {
                it.putString(PreferencesKey.OnboardingState, raw)
                it.putString(PreferencesKey.UserScoped("abc", "CurrentlyReading"), "x")
            }
            assertFalse(shouldShowOnboarding(prefs, openLibrary = true, debugForce = false), raw)
        }
    }

    /**
     * The keys a fresh launch writes, typed out by hand from the key dumps (docs/onboarding/r2-plan.md, "Per platform"), NOT read from
     * FreshLaunchKeys: a wrong entry in the production list must fail a test (QA-BUG-2645).
     */
    private val measuredWebKeys = setOf(
        "ActiveProfileId", "AnalyticsFirstLaunch", "ThemeMode", "UserProfiles", "app_preference_sync_provenance", "InstallationDeviceId",
        // install-referrer run, 2026-11-28: written a moment after first launch, once the install's source was sent.
        "InstallAttributionDone",
        // POCO X8 Pro, 2026-12-10: the launch's sync run stores its day's totals before the gate reads the keys (QA-BUG-NEW-onboarding-skip-1).
        "SyncDailyTotals",
        "user_default_DatabaseSchemaVersion", "user_default_RegisteredServers", "user_default_ServerCredentials",
    )
    private val measuredAndroidKeys = measuredWebKeys + "UsageDataSharing"

    private fun measured(platform: FreshKeyPlatform) = if (platform == FreshKeyPlatform.Web) measuredWebKeys else measuredAndroidKeys

    /** Values: the fresh theme seed and a local-only server list. */
    private fun freshLaunch(platform: FreshKeyPlatform = FreshKeyPlatform.Android) = InMemoryPreferences().also { prefs ->
        measured(platform).forEach { name ->
            prefs.putString(PreferencesKey.Named(name), when (name) { "ThemeMode" -> "system"; "user_default_RegisteredServers" -> LOCAL_ONLY; else -> "x" })
        }
    }

    @Test
    fun `the production fresh lists are the measured ones`() {
        for (platform in FreshKeyPlatform.entries) {
            val production = FreshLaunchKeys.of(platform).map { if (it in FreshLaunchKeys.profileScoped) "user_default_$it" else it }.toSet()
            assertEquals(measured(platform), production, platform.name)
        }
    }

    @Test
    fun `a truly fresh launch shows setup`() = assertTrue(shouldShowOnboarding(freshLaunch(), openLibrary = false, debugForce = false, platform = FreshKeyPlatform.Android))

    @Test
    fun `a fresh launch whose first sync stored its daily totals shows setup`() {
        // The POCO's first launch (2026-12-10): these keys and nothing else, and it opened the old Welcome.
        val prefs = InMemoryPreferences().also { p ->
            listOf(
                "ActiveProfileId", "AnalyticsFirstLaunch", "InstallAttributionDone", "SyncDailyTotals", "UsageDataSharing", "UserProfiles",
                "app_preference_sync_provenance", "user_default_DatabaseSchemaVersion", "user_default_ServerCredentials",
            ).forEach { p.putString(PreferencesKey.Named(it), "x") }
            p.putString(PreferencesKey.Named("ThemeMode"), "system")
            p.putString(PreferencesKey.Named("user_default_RegisteredServers"), LOCAL_ONLY)
        }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false, platform = FreshKeyPlatform.Android))
    }

    @Test
    fun `onboarding's own keys alone do not make an install used`() {
        val prefs = freshLaunch().also {
            it.putString(PreferencesKey.Named("DebugOnboarding"), "force")
        }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `an existing install with only a Readwise config never sees setup`() {
        val prefs = freshLaunch().also { it.putString(PreferencesKey.UserScoped("default", "Readwise"), "{}") }
        assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `an existing install with only some settings key never sees setup`() {
        for (name in listOf("ReaderSettings", "AppSettings", "ListenSettings", "SomeFutureKey")) {
            val prefs = freshLaunch().also { it.putString(PreferencesKey.Named(name), "x") }
            assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false), name)
        }
    }

    @Test
    fun `an existing install with only a cloud account key never sees setup`() {
        val prefs = freshLaunch().also { it.putString(PreferencesKey.CloudSessionAccount("default"), "u") }
        assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
        val other = freshLaunch().also { it.putString(PreferencesKey.Named("CloudProfileLinks"), "{}") }
        assertFalse(shouldShowOnboarding(other, openLibrary = false, debugForce = false))
    }

    @Test
    fun `a changed theme means the install is used`() {
        for (mode in listOf("night", "day", "eink")) {
            val prefs = freshLaunch().also { it.putString(PreferencesKey.ThemeMode, mode) }
            assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false), mode)
        }
    }

    @Test
    fun `a second profile means the install is used`() {
        val prefs = freshLaunch().also { it.putString(PreferencesKey.UserScoped("p2", "CurrentlyReading"), "x") }
        assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `every platform's fresh set shows setup`() {
        for (platform in FreshKeyPlatform.entries) {
            assertTrue(shouldShowOnboarding(freshLaunch(platform), openLibrary = false, debugForce = false, platform = platform), platform.name)
        }
    }

    @Test
    fun `a missing theme key with the fresh keys still shows setup`() {
        val prefs = freshLaunch().also { it.remove(PreferencesKey.ThemeMode) }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false, platform = FreshKeyPlatform.Android))
    }

    @Test
    fun `web keys with the sealed prefix count as the same fresh keys`() {
        val prefs = InMemoryPreferences().also {
            it.putString(PreferencesKey.ActiveProfileId, "default")
            it.putString(PreferencesKey.Named("parrot.sealed.v1:user_default_RegisteredServers"), LOCAL_ONLY)
            it.putString(PreferencesKey.Named("parrot.sealed.v1:user_default_ServerCredentials"), "{}")
            it.putString(PreferencesKey.ThemeMode, "system")
        }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false, platform = FreshKeyPlatform.Web))
    }

    @Test
    fun `a sealed prefix on an Android or iPhone key does not make it a fresh key`() {
        // Only the web writes `parrot.sealed.v1:`; a key with that prefix elsewhere is not one of the measured fresh keys.
        for (platform in listOf(FreshKeyPlatform.Android, FreshKeyPlatform.Ios)) {
            val prefs = freshLaunch(platform).also { it.putString(PreferencesKey.Named("parrot.sealed.v1:UserProfiles"), "x") }
            assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false, platform = platform), platform.name)
        }
    }

    @Test
    fun `the web list is the measured one and has no usage sharing key`() {
        assertFalse("UsageDataSharing" in FreshLaunchKeys.of(FreshKeyPlatform.Web))
        assertTrue("UsageDataSharing" in FreshLaunchKeys.of(FreshKeyPlatform.Android))
    }

    @Test
    fun `iPhone is not measured and uses the Android list`() = assertEquals(FreshLaunchKeys.of(FreshKeyPlatform.Android), FreshLaunchKeys.of(FreshKeyPlatform.Ios))

    @Test
    fun `a cloud account key is never in a fresh list`() {
        for (platform in FreshKeyPlatform.entries) {
            assertFalse(FreshLaunchKeys.of(platform).any { it.startsWith("cloud_") || it.startsWith("sync_") || "Cloud" in it }, platform.name)
        }
    }

    @Test
    fun `the real theme seed and default profile writes leave the install fresh`() {
        val prefs = InMemoryPreferences()
        seedThemeMode(prefs)
        assertEquals("system", prefs.getStringOrNull(PreferencesKey.ThemeMode))
        assertTrue(prefs.keyNames().all { it in FreshLaunchKeys.of(FreshKeyPlatform.Android) }, "seed wrote ${prefs.keyNames()}")
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false, platform = FreshKeyPlatform.Android))
    }

    @Test
    fun `the named startup writers are in the fresh list`() {
        val written = listOf(
            PreferencesKey.ActiveProfileId, PreferencesKey.UserProfiles, PreferencesKey.ThemeMode,
            PreferencesKey.Named("AnalyticsFirstLaunch"), PreferencesKey.Named("app_preference_sync_provenance"),
        ).map { it.name }
        for (platform in FreshKeyPlatform.entries) assertTrue(FreshLaunchKeys.of(platform).containsAll(written), platform.name)
    }

    @Test
    fun `a fresh set plus the installation id shows setup on every platform`() {
        for (platform in FreshKeyPlatform.entries) {
            val prefs = freshLaunch(platform).also { it.putString(PreferencesKey.InstallationDeviceId, "id") }
            assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false, platform = platform), platform.name)
        }
    }

    @Test
    fun `the launch InitialThemeModeTest calls fresh is inside every fresh list`() {
        val theirs = setOf("RegisteredServers", "AnalyticsFirstLaunch", "InstallationDeviceId")
        for (platform in FreshKeyPlatform.entries) assertTrue(FreshLaunchKeys.of(platform).containsAll(theirs), platform.name)
    }

    // R7: the removed `listen` step is still a real setup in progress; after a book was added during setup it resumes (on Your first book).
    @Test
    fun `a setup saved on the removed listen step resumes after an update even with a book added`() {
        val prefs = fresh().also { it.putString(PreferencesKey.OnboardingState, """{"stepId":"listen","finished":false}""") }
        assertTrue(shouldShowOnboarding(prefs, openLibrary = true, debugForce = false))
    }

    // R7: the existing-user gate is unchanged: an install used before with no saved setup never sees the new flow.
    @Test
    fun `an existing library with no saved setup still never sees the new setup after the update`() {
        val prefs = fresh().also { it.putString(PreferencesKey.ThemeMode, "night") }
        assertFalse(shouldShowOnboarding(prefs, openLibrary = true, debugForce = false))
        assertFalse(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
    }

    @Test
    fun `an upgraded install gets every tip marked seen at its first launch`() {
        val prefs = fresh().also { it.putString(PreferencesKey.UserScoped("abc", "CurrentlyReading"), "x") }
        shouldShowOnboarding(prefs, openLibrary = false, debugForce = false)
        assertEquals(GuideRegistry.ids, GuideStore(prefs).load().seen.keys)
        assertEquals(Seen.DidIt, GuideStore(prefs).load().seen["lib-add"])
    }

    @Test
    fun `an install with a library counts as upgraded for the guide`() {
        val prefs = fresh()
        shouldShowOnboarding(prefs, openLibrary = true, debugForce = false)
        assertEquals(GuideRegistry.ids.size, GuideStore(prefs).load().seen.size)
    }

    @Test
    fun `a brand new install starts the guide empty and is still new on the next launch`() {
        val prefs = fresh()
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
        assertTrue(GuideStore(prefs).exists())
        assertEquals(emptyMap(), GuideStore(prefs).load().seen)
        assertTrue(shouldShowOnboarding(prefs, openLibrary = false, debugForce = false))
        assertEquals(emptyMap(), GuideStore(prefs).load().seen)
    }
}
