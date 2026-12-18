package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.sharing.FileShareChoice
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the sheet does with its controls: format, edit, the audio clip's every state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuoteCardSheetBehaviourTest {

    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val preferences = InMemoryPreferences()
    private val sharer = Sharer()
    private var clips: QuoteAudioClips? = null

    private class Sharer : FileSharer {
        val files = mutableListOf<Triple<String, String, String?>>()
        val choice = CompletableDeferred<FileShareChoice>()
        var wait = false
        override fun shareFile(filePath: String, mimeType: String, title: String?) { files += Triple(filePath, mimeType, title) }
        override suspend fun shareFileAwaitingChoice(filePath: String, mimeType: String, title: String?, onLaunched: () -> Unit): FileShareChoice {
            shareFile(filePath, mimeType, title)
            onLaunched()
            return if (wait) choice.await() else FileShareChoice.Unknown
        }
        override fun shareText(text: String, title: String?) = Unit
        override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) = Unit
        override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
        override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
    }

    private class FakeClips(
        val availability: QuoteClipAvailability,
        val gate: CompletableDeferred<QuoteClipResult> = CompletableDeferred(),
        val availabilityGate: CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { it.complete(Unit) },
        val progress: Pair<Int, Int>? = null,
    ) : QuoteAudioClips {
        val requests = mutableListOf<QuoteClipRequest>()
        val cleanUps = mutableListOf<Long>()
        var cancelled = false
        override suspend fun availability(request: QuoteClipRequest): QuoteClipAvailability { availabilityGate.await(); return availability }
        override suspend fun render(request: QuoteClipRequest, onProgress: (Int, Int) -> Unit): QuoteClipResult {
            requests += request
            progress?.let { onProgress(it.first, it.second) }
            return try { gate.await() } catch (cancel: kotlinx.coroutines.CancellationException) { cancelled = true; throw cancel }
        }
        override fun cleanUp(keepNewerThanMs: Long) { cleanUps += keepNewerThanMs }
    }

    @Before fun openKoin() {
        val maker = clips
        startKoin { modules(module {
            single<Analytics> { RecordingAnalytics() }
            single<Preferences> { preferences }
            single<FileSharer> { sharer }
            if (maker != null) single<QuoteAudioClips> { maker }
        }) }
    }

    @After fun closeKoin() = stopKoin()

    private val shown = mutableStateOf(true)

    private fun show(
        request: QuoteClipRequest? = QuoteClipRequest(text = "", voiceId = "v1", rate = 1.1f, language = "en"),
        quote: String = "It is a truth universally acknowledged.",
    ) {
        // Koin starts before each test body; modules read `clips` lazily, so set it before show().
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                if (shown.value) QuoteCardSheet(quote, "Pride and Prejudice", "Jane Austen", null, null, {}, clipRequest = request)
            }
        }
        rule.waitForIdle()
        // The controls fold behind Customise (QA-BUG-2424).
        rule.onNodeWithText("Customise").performClick()
        rule.waitForIdle()
    }

    private fun withClips(fake: FakeClips?) {
        stopKoin()
        clips = fake
        openKoin()
    }

    @Test
    fun `the clip button makes the clip from the shown text and shares it as audio`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false))
        withClips(fake)
        show()
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Making the clip…").assertExists()
        assertEquals("It is a truth universally acknowledged.", fake.requests.single().text)
        assertEquals("v1", fake.requests.single().voiceId)
        fake.gate.complete(QuoteClipResult.Ready("/files/quote-clips/Pride and Prejudice quote.m4a", 4_000, limited = true))
        rule.waitForIdle()
        assertEquals(Triple("/files/quote-clips/Pride and Prejudice quote.m4a", "audio/mp4", "Pride and Prejudice quote"), sharer.files.single())
        rule.onNodeWithText("The clip stops after 60 seconds.").assertExists()
    }

    @Test
    fun `a clip that cannot be made says so and the button comes back`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false))
        withClips(fake)
        show()
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        fake.gate.complete(QuoteClipResult.Failed)
        rule.waitForIdle()
        rule.onNodeWithText("Couldn’t make the clip. Try again.").assertExists()
        rule.onNodeWithText("Share audio clip").assertExists()
        assertTrue(sharer.files.isEmpty())
    }

    @Test
    fun `a narrated book says the clip is the narrator's own recording`() {
        withClips(FakeClips(QuoteClipAvailability.Available(narrator = true)))
        show()
        rule.onNodeWithText("The narrator’s own recording", substring = true).assertExists()
    }

    @Test
    fun `no voice on this device gives the reason and no button`() {
        withClips(FakeClips(QuoteClipAvailability.Unavailable(QuoteClipReason.NoVoice)))
        show()
        rule.onNodeWithText("Audio clips need a voice on this device. Choose one in Listening.").assertExists()
        rule.onAllNodesWithText("Share audio clip").assertCountEquals(0)
    }

    @Test
    fun `where the app has no clip maker the sheet says clips are not available`() {
        withClips(null)
        show()
        rule.onNodeWithText("Audio clips are not available here yet.").assertExists()
        rule.onAllNodesWithText("Share audio clip").assertCountEquals(0)
    }

    @Test
    fun `without a book to read from there is no clip button`() {
        withClips(FakeClips(QuoteClipAvailability.Available(narrator = false)))
        show(request = null)
        rule.onAllNodesWithText("Share audio clip").assertCountEquals(0)
    }

    @Test
    fun `choosing Story changes the preview and is remembered`() {
        withClips(null)
        show()
        rule.onNodeWithText("Story").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Paper, Story", substring = true)).assertExists()
        assertEquals(QuoteCardFormat.Story, preferences.lastQuoteCardFormat())
    }

    @Test
    fun `edited text goes on the card and into the clip`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false))
        withClips(fake)
        show()
        rule.onNodeWithText("Edit text").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performTextInput(" Truly.")
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Truly.", substring = true)).assertExists()
        rule.onNodeWithText("Done").performScrollTo().performClick()
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(fake.requests.single().text.contains("Truly."), fake.requests.single().text)
    }

    @Test
    fun `making the clip shows sentence n of m and a Cancel that stops it`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false), progress = 2 to 5)
        withClips(fake)
        show()
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Making the clip: sentence 2 of 5").assertExists()
        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(fake.cancelled, "the render was not cancelled")
        rule.onAllNodesWithText("Cancel").assertCountEquals(0)
        rule.onNodeWithText("Share audio clip").assertExists()
        assertTrue(sharer.files.isEmpty())
    }

    @Test
    fun `while the voice is being checked a row says so`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false), availabilityGate = CompletableDeferred())
        withClips(fake)
        show()
        rule.onNodeWithText("Checking voice…").assertExists()
        rule.onAllNodesWithText("Share audio clip").assertCountEquals(0)
        fake.availabilityGate.complete(Unit)
        rule.waitForIdle()
        rule.onAllNodesWithText("Checking voice…").assertCountEquals(0)
        rule.onNodeWithText("Share audio clip").assertExists()
    }

    @Test
    fun `a long quote offers the card's text for a shorter clip and uses it when chosen`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false))
        withClips(fake)
        val long = "word ".repeat(200).trim() + "."
        show(quote = long)
        rule.onNodeWithText("Use the card’s text for a shorter clip").performScrollTo().performClick()
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        rule.waitForIdle()
        val sent = fake.requests.single().text
        assertTrue(sent.length < long.length && !sent.endsWith("…"), "sent ${sent.length} of ${long.length}")
    }

    @Test
    fun `a quote the card shows whole has no card text switch and the clip reads all of it`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false))
        withClips(fake)
        show()
        rule.onAllNodesWithText("Use the card’s text for a shorter clip").assertCountEquals(0)
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("It is a truth universally acknowledged.", fake.requests.single().text)
    }

    @Test
    fun `the clip file is deleted when the share sheet closed unused and never while sharing`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false))
        withClips(fake)
        sharer.wait = true
        show()
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        fake.gate.complete(QuoteClipResult.Ready("/files/quote-clips/x.m4a", 4_000, limited = false))
        rule.waitForIdle()
        assertEquals(1, sharer.files.size)
        assertTrue(fake.cleanUps.isEmpty(), "cleaned while the share sheet was open: ${fake.cleanUps}")
        sharer.choice.complete(FileShareChoice.ClosedWithoutChoosing)
        rule.waitForIdle()
        assertEquals(listOf(0L), fake.cleanUps)
    }

    @Test
    fun `a clip sent to an app is kept for a while after the sheet closes`() {
        val fake = FakeClips(QuoteClipAvailability.Available(narrator = false))
        withClips(fake)
        sharer.wait = true
        show()
        rule.onNodeWithText("Share audio clip").performScrollTo().performClick()
        fake.gate.complete(QuoteClipResult.Ready("/files/quote-clips/x.m4a", 4_000, limited = false))
        sharer.choice.complete(FileShareChoice.AppChosen)
        rule.waitForIdle()
        assertTrue(fake.cleanUps.isEmpty(), "${fake.cleanUps}")
        shown.value = false
        rule.waitForIdle()
        assertEquals(1, fake.cleanUps.size)
        assertTrue(fake.cleanUps.single() >= 60_000L, "kept for ${fake.cleanUps.single()} ms")
    }
}
