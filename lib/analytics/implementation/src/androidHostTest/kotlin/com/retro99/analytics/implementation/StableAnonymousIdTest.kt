package com.retro99.analytics.implementation

import android.app.Application
import android.content.Context
import org.robolectric.RuntimeEnvironment
import com.posthog.PostHog
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** QA-BUG-3340: one phone, one PostHog user, whatever the data wipes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StableAnonymousIdTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val token = "phc_test_token"
    private fun prefs() = app.getSharedPreferences(posthogPreferencesName(token), Context.MODE_PRIVATE)

    @AfterTest
    fun close() = PostHog.close()

    @Test
    fun `the id is a version 5 uuid matching the RFC vector`() {
        // The DNS namespace and "python.org" give 886313e1-3b8a-5372-9b90-0c9aee199e5d (Python's uuid.uuid5 documentation).
        val dns = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8")
        assertEquals("886313e1-3b8a-5372-9b90-0c9aee199e5d", anonymousIdFor("python.org", dns))
        assertEquals(5, UUID.fromString(anonymousIdFor("abc123")).version())
    }

    @Test
    fun `the same android id gives the same id and another gives another`() {
        assertEquals(anonymousIdFor("abc123"), anonymousIdFor("abc123"))
        assertNotEquals(anonymousIdFor("abc123"), anonymousIdFor("abc124"))
        assertFalse(anonymousIdFor("abc123")!!.contains("abc123"))
    }

    @Test
    fun `a blank or missing or the known broken android id gives nothing`() {
        assertNull(anonymousIdFor(null))
        assertNull(anonymousIdFor(""))
        assertNull(anonymousIdFor("   "))
        assertNull(anonymousIdFor("9774d56d682e549c"))
        assertNull(anonymousIdFor("9774D56D682E549C"))
    }

    @Test
    fun `the seed is written when none is there and never over an existing id`() {
        assertTrue(seedAnonymousId(prefs(), "seed-1"))
        assertEquals("seed-1", prefs().getString("anonymousId", null))
        assertFalse(seedAnonymousId(prefs(), "seed-2"))
        assertEquals("seed-1", prefs().getString("anonymousId", null))
        prefs().edit().putString("anonymousId", "existing").commit()
        assertFalse(seedAnonymousId(prefs(), "seed-3"))
        assertEquals("existing", prefs().getString("anonymousId", null))
        assertFalse(seedAnonymousId(app.getSharedPreferences("other", Context.MODE_PRIVATE), null))
    }

    /** Pins the preference file name and key against the real SDK: if a PostHog upgrade moves them, this fails. */
    @Test
    fun `the real SDK uses the seeded id from the pinned preference file and key`() {
        assertTrue(seedAnonymousId(prefs(), "11111111-2222-5333-8444-555555555555"))
        PostHogAndroid.setup(app, config())
        assertEquals("11111111-2222-5333-8444-555555555555", PostHog.distinctId())
        // Reset removes the SDK's ID; the seed goes back in, and the SDK reads it again.
        PostHog.reset()
        assertNotEquals("11111111-2222-5333-8444-555555555555", PostHog.distinctId())
        assertTrue(seedAnonymousId(prefs(), "11111111-2222-5333-8444-555555555555", overwrite = true))
        assertEquals("11111111-2222-5333-8444-555555555555", PostHog.distinctId())
    }

    @Test
    fun `an id the SDK already made is kept`() {
        PostHogAndroid.setup(app, config())
        val random = PostHog.distinctId()
        PostHog.close()
        assertFalse(seedAnonymousId(prefs(), "11111111-2222-5333-8444-555555555555"))
        PostHogAndroid.setup(app, config())
        assertEquals(random, PostHog.distinctId())
    }

    private fun config() = PostHogAndroidConfig(apiKey = token, host = "http://127.0.0.1:1").apply {
        captureApplicationLifecycleEvents = false
        captureScreenViews = false
        captureDeepLinks = false
        remoteConfig = false
        preloadFeatureFlags = false
        sendFeatureFlagEvent = false
        flushAt = 1000
    }
}
