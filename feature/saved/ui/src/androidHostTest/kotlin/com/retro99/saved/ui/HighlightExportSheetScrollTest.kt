package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.saved.domain.HighlightExportFormat
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.anki.AnkiDeckCheck
import com.retro99.saved.domain.anki.AnkiDeckMaker
import com.retro99.saved.domain.anki.AnkiDeckProgress
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.readwise.ReadwiseApi
import com.retro99.saved.domain.readwise.ReadwiseHighlight
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.domain.readwise.ReadwiseResult
import com.retro99.saved.domain.readwise.ReadwiseService
import com.retro99.saved.domain.readwise.ReadwiseStore
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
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

/**
 * QA-BUG-0440: on the Fold 3's outer screen (320 dp) at 1.3x text the export sheet
 * is taller than the window, and what lay below the fold (the deck's states, Save, Share) could not
 * be reached. Every state must be reachable by scrolling.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h480dp-port-xhdpi")
class HighlightExportSheetScrollTest {

    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val preferences = InMemoryPreferences().apply { rememberExportFormat(HighlightExportFormat.AnkiDeck) }
    private var check: AnkiDeckCheck = AnkiDeckCheck.Ready("Heart", words = 3, sentences = 2)

    private val maker = object : AnkiDeckMaker {
        override suspend fun check(books: List<SavedItemsExport.BookNotes>) = check
        override fun make(books: List<SavedItemsExport.BookNotes>, fileName: String): Flow<AnkiDeckProgress> = emptyFlow()
    }

    private val readwise = ReadwiseService(
        api = object : ReadwiseApi {
            override suspend fun checkToken(token: String) = ReadwiseResult.Ok
            override suspend fun send(token: String, highlights: List<ReadwiseHighlight>) = ReadwiseResult.Ok
        },
        store = object : ReadwiseStore {
            override val local: Flow<ReadwiseLocal> = MutableStateFlow(ReadwiseLocal())
            override suspend fun token(): String? = null
            override suspend fun saveToken(token: String) = Unit
            override suspend fun forget() = Unit
            override suspend fun setExpired() = Unit
            override suspend fun acceptNotice() = Unit
            override suspend fun markSent(highlights: List<ReadwiseHighlight>, at: Instant) = Unit
            override suspend fun setLastSent(at: Instant, count: Int) = Unit
        },
        repository = object : SavedItemsRepository {
            override fun observeForBook(bookKeys: Set<String>, bookUuids: Set<String>): Flow<List<SavedItem>> = emptyFlow()
            override fun observeAll(): Flow<List<SavedItem>> = emptyFlow()
            override suspend fun get(id: String): SavedItem? = null
            override suspend fun save(items: List<SavedItem>) = Unit
            override suspend fun delete(id: String): SavedItem? = null
            override suspend fun addTag(itemId: String, tag: String) = Unit
            override suspend fun removeTag(itemId: String, tag: String) = Unit
            override suspend fun getSnippetPending(bookUuid: String): List<SavedItem> = emptyList()
            override fun observePendingSyncCount(): Flow<Long> = emptyFlow()
        },
    )

    @Before
    fun openKoin() {
        startKoin {
            modules(
                module {
                    single<Analytics> { RecordingAnalytics() }
                    single<Preferences> { preferences }
                    single<AnkiDeckMaker> { maker }
                    single { readwise }
                    single<FileSharer> {
                        object : FileSharer {
                            override fun shareFile(filePath: String, mimeType: String, title: String?) = Unit
                            override fun shareText(text: String, title: String?) = Unit
                            override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) = Unit
                            override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
                            override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
                        }
                    }
                },
            )
        }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun show() {
        val book = SavedItemsExport.BookNotes("A Very Long Book Title For A Narrow Screen", null, emptyList())
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                // The sheet reads the deck maker through getKoin(), which keeps the first test's stopped Koin unless it is given this one.
                org.koin.compose.KoinContext(org.koin.mp.KoinPlatform.getKoin()) {
                    ParrotTheme(EmberMode.Day) { HighlightExportSheet(thisBook = book, allBooks = null, onExport = { _, _ -> }, onDismiss = {}) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun collapsed() = androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "collapsed")

    @Test
    fun `the sheet opens on the three action cards with More formats folded`() {
        show()
        rule.onNode(collapsed()).assertExists()
        rule.onNodeWithText("Share as text").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Copy everything").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save as Markdown file").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("More formats").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("Save to file").assertCountEquals(0)
        rule.onAllNodesWithText("Connect").assertCountEquals(0)
    }

    @Test
    fun `More formats opens the format list and a second tap folds it again`() {
        show()
        rule.onNodeWithText("More formats").performScrollTo().performClick()
        rule.onNodeWithText("Save to file").performScrollTo().assertIsDisplayed()
        rule.onNode(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "expanded")).assertExists()
        rule.onNodeWithText("More formats").performScrollTo().performClick()
        rule.onNode(collapsed()).assertExists()
        rule.onAllNodesWithText("Save to file").assertCountEquals(0)
    }

    @Test
    fun `the sheet scrolls on a 320 dp screen at 1,3x text so the deck's buttons and the Readwise row can be reached`() {
        show()
        rule.onNodeWithText("More formats").performScrollTo().performClick()
        rule.onNodeWithText("Share").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save to file").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Connect").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the voice not ready state and its Words only button can be reached too`() {
        check = AnkiDeckCheck.VoiceNotReady("Bella", com.retro99.saved.domain.anki.AnkiVoiceProblem.NotDownloaded)
        show()
        rule.onNodeWithText("More formats").performScrollTo().performClick()
        rule.onNodeWithText("Anki deck with audio").performScrollTo().performClick()
        rule.onNodeWithText("Words only").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Connect").performScrollTo().assertIsDisplayed()
    }
}
