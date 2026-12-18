package com.retro99.onboarding.ui

import com.retro99.analytics.api.Analytics
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.books.domain.StarterLibrary
import com.retro99.onboarding.domain.LibraryCard
import com.retro99.onboarding.domain.shouldResumeVoiceDownload
import com.retro99.onboarding.domain.InMemoryOnboardingFlags
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.NetworkKind
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.PackProgress
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceEngine
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoicePackPort
import com.retro99.onboarding.domain.bookLanguage
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.ReaderSettingsRepository
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val m5 = VoiceId("supertonic:9")

/** The platform pack port after an app start: it holds Kokoro 3 until somebody selects a voice (as the real one does). */
private class RestartedPort(var terms: Boolean) : VoicePackPort {
    var voice = VoiceId("kokoro:3")
    val started = CopyOnWriteArrayList<VoiceId>()
    override val state = MutableStateFlow<PackProgress>(PackProgress.Idle)
    var net = NetworkKind.Unmetered
    override fun network() = net
    override fun select(voice: VoiceId) { this.voice = voice }
    override fun termsAccepted(engine: VoiceEngine) = !engine.needsTerms || terms
    override fun acceptTerms(engine: VoiceEngine) { terms = true }
    override suspend fun totalBytes(): Long? = 145_000_000L
    override suspend fun isInstalled() = false
    val installedThreads = CopyOnWriteArrayList<Thread>()
    var onPhone = false
    /** Set: decides each file check instead of [onPhone] (it may block). */
    var installedHook: (() -> Boolean)? = null
    override fun isInstalled(engine: VoiceEngine): Boolean { installedThreads += Thread.currentThread(); return installedHook?.invoke() ?: onPhone }
    override fun start(): Boolean { started += voice; state.value = PackProgress.Running(0); return true }
}

private inline fun <reified T> stub(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T

private fun until(ms: Long = 3_000, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(25) }
    return cond()
}

/** Setup finished on Elliot with its download unfinished, then the app was restarted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceDownloadHubTest {
    private val prefs = InMemoryPreferences()

    private fun savedSetupOnElliot(termsAccepted: Boolean = true) {
        val c = OnboardingController(
            store = OnboardingStore(prefs),
            defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install" }, { Variant.Fr }, voice = m5),
            flags = InMemoryOnboardingFlags(), voiceSizeMb = { 145 }, emit = {}, termsAccepted = { termsAccepted },
        )
        c.start(); c.go(StepId.Voice); c.chooseVoice(m5); c.commitVoice(); c.finish()
    }

    /** Setup saved the download as active (terms were accepted then); the terms are no longer accepted when the app comes back. */
    private fun savedDownloadingThenTermsLost() { savedSetupOnElliot(termsAccepted = true) }

    private fun hub(port: RestartedPort, preferences: Preferences = prefs) = VoiceDownloadHub(
        port, preferences, object : BuildConfig { override val isDebug = false; override val versionName = "t"; override val versionCode = 1 },
        stub<Analytics>(), stub<ReaderSettingsRepository>(),
    )

    @Test
    fun `asking whether a pack is installed never checks the files on the calling thread`() {
        val port = RestartedPort(terms = true).also { it.onPhone = true }
        val hub = hub(port)
        repeat(50) { VoiceEngine.entries.forEach { e -> hub.installed(e) } }
        assertTrue(until { VoiceEngine.entries.all { hub.installed(it) } })
        assertTrue("file checks ran on the caller: ${port.installedThreads.count { it === Thread.currentThread() }}", port.installedThreads.none { it === Thread.currentThread() })
    }

    @Test
    fun `a fast Use with the pack installed on mobile data asks nothing`() {
        val port = RestartedPort(terms = true).also { it.onPhone = true; it.net = NetworkKind.Metered }
        // No wait for the first background check: Use is pressed the moment the step opens.
        assertFalse(kotlinx.coroutines.runBlocking { hub(port).asksMobileData(m5) })
    }

    @Test
    fun `an older installed check finishing late never overwrites the newer answer`() {
        val port = RestartedPort(terms = true)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        // The first check ever made is slow and answers "not installed"; every later one answers "installed".
        port.installedHook = { if (calls.incrementAndGet() == 1) { release.await(5, java.util.concurrent.TimeUnit.SECONDS); false } else true }
        val hub = hub(port)
        until { calls.get() >= 1 }
        hub.refreshInstalled()
        assertTrue(until { VoiceEngine.entries.all { hub.installed(it) } })
        release.countDown()
        Thread.sleep(300)
        assertTrue("stale answer won: ${hub.installedPacks.value}", VoiceEngine.entries.all { hub.installed(it) })
    }

    @Test
    fun `a pack deleted elsewhere shows as not installed after the step refreshes`() {
        val port = RestartedPort(terms = true).also { it.onPhone = true }
        val hub = hub(port)
        assertTrue(until { VoiceEngine.entries.all { hub.installed(it) } })
        port.onPhone = false
        hub.refreshInstalled()
        assertTrue(until { VoiceEngine.entries.none { hub.installed(it) } })
    }

    @Test
    fun `after a restart the unfinished Elliot download resumes the Supertonic pack not Kokoro`() {
        savedSetupOnElliot()
        val port = RestartedPort(terms = true)
        hub(port).resumeOnLaunch()
        assertTrue(until { port.started.isNotEmpty() })
        assertEquals(listOf(m5), port.started.toList())
    }

    @Test
    fun `Home's card wanting the download after a restart also wants the saved voice's pack`() {
        savedSetupOnElliot()
        val port = RestartedPort(terms = true)
        hub(port).want()
        assertTrue(until { port.started.isNotEmpty() })
        assertEquals(m5, port.started.first())
    }

    @Test
    fun `no start path downloads the Supertonic pack before its terms are accepted`() {
        savedSetupOnElliot(termsAccepted = false)
        val port = RestartedPort(terms = false)
        val hub = hub(port)
        hub.resumeOnLaunch(); hub.want(); hub.downloadNow()
        Thread.sleep(400)
        assertTrue(port.started.isEmpty())
        hub.acceptTerms(VoiceEngine.Supertonic)
        hub.want()
        assertTrue(until { port.started.isNotEmpty() })
        assertEquals(m5, port.started.first())
    }

    @Test
    fun `the Home card asks for the terms instead of starting an unaccepted download`() {
        savedSetupOnElliot(termsAccepted = false)
        val port = RestartedPort(terms = false)
        val card = LibraryVoiceCardViewModel(prefs, hub(port), stub<ReaderSettingsRepository>(), stub<StarterLibrary>())
        assertNull(card.termsFor.value)
        card.downloadVoice()
        assertEquals(VoiceEngine.Supertonic, card.termsFor.value)
        Thread.sleep(300)
        assertTrue(port.started.isEmpty())
        card.declineTerms()
        assertNull(card.termsFor.value)
        card.downloadVoice()
        card.acceptTerms()
        assertTrue(until { port.started.isNotEmpty() })
        assertEquals(m5, port.started.first())
    }

    @Test
    fun `a refused start for terms records the download as not started so the card offers the button`() {
        savedDownloadingThenTermsLost()
        val port = RestartedPort(terms = false)
        val card = LibraryVoiceCardViewModel(prefs, hub(port), stub<ReaderSettingsRepository>(), stub<StarterLibrary>())
        assertTrue(until { org.robolectric.shadows.ShadowLooper.idleMainLooper(); card.card.value is LibraryCard.NotStarted })
        val saved = OnboardingStore(prefs).load(OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "t" }, { Variant.Fr }))
        assertTrue("${saved.voiceDownloads} finished=${saved.finished} step=${saved.stepId}", !shouldResumeVoiceDownload(saved, false))
        card.downloadVoice()
        assertEquals(VoiceEngine.Supertonic, card.termsFor.value)
        card.acceptTerms()
        assertTrue(until { port.started.isNotEmpty() })
    }

    @Test
    fun `the card's download selects its own voice on the hub first`() {
        savedSetupOnElliot()
        val port = RestartedPort(terms = true)
        val card = LibraryVoiceCardViewModel(prefs, hub(port), stub<ReaderSettingsRepository>(), stub<StarterLibrary>())
        port.voice = VoiceId("kokoro:3")
        card.downloadVoice()
        assertEquals(m5, port.voice)
    }

    @Test
    fun `the setup book's language reaches the voice lists`() {
        val c = OnboardingController(
            store = OnboardingStore(InMemoryPreferences()),
            defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "i" }, { Variant.Fr }, voice = m5),
            flags = InMemoryOnboardingFlags(), voiceSizeMb = { 0 }, emit = {}, termsAccepted = { true },
        )
        c.start()
        assertEquals("en", c.state.value.bookLanguage)
        // A book that is not English leaves out the English-only Kokoro voices.
        val hooks = VoiceHooks.of(c, language = "de")
        assertTrue(hooks.voices.isNotEmpty() && hooks.voices.none { it.engine == VoiceEngine.Kokoro })
        assertTrue(VoiceHooks.of(c, language = c.state.value.bookLanguage).voices.any { it.engine == VoiceEngine.Kokoro })
    }
}
