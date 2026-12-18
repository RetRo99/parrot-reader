package com.retro99.home.ui.appsettings

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.home.ui.navigation.SettingsSection
import com.retro99.user.api.UserProfile
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.koin.core.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatformTools

/** Settings > Library & sync says where a server is added (owner: "i honestly dont even know where to add one"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSettingsAddServerTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    // The wide layout's section list takes BuildConfig from Koin; started by reflection as in HomeScreenshotTest.
    @Before
    fun provideBuildConfig() {
        val app = KoinApplication.Companion::class.java.getMethod("init")
            .invoke(KoinApplication.Companion) as KoinApplication
        KoinPlatformTools.defaultContext().startKoin(app)
        app.koin.declare<BuildConfig>(TestBuildConfig)
    }

    @After
    fun closeKoin() = stopKoin()

    private val dispatched = mutableListOf<AppSettingsIntent>()
    private var openedSources = false

    private fun show(section: SettingsSection? = null, wide: Boolean = false, viewState: AppSettingsViewState = AppSettingsViewState(), onBack: (() -> Unit)? = null) {
        compose.setContent {
            CompositionLocalProvider(
                LocalWebPointerLayout provides wide,
                LocalWindowWidthClass provides if (wide) WindowWidthClass.Expanded else WindowWidthClass.Compact,
            ) {
                ParrotTheme(EmberMode.Night) {
                    AppSettingsScreenContent(
                        viewState = viewState,
                        section = section,
                        onNavigateToReaderSettings = {},
                        onNavigateToDiagnostics = {},
                        onNavigateToSources = { openedSources = true },
                        sourcesSummary = "Parrot Cloud: Signed out · Nothing else connected",
                        onBack = onBack,
                        intentDispatcher = IntentDispatcher { dispatched += it },
                        buildConfig = TestBuildConfig,
                    )
                }
            }
        }
    }

    private fun row(text: String) = compose.onNode(hasText(text) and hasClickAction()).performScrollTo()

    @Test
    fun `Library and sync shows live connection status and opens sources`() {
        show()
        row("Sync & sources").performClick()
        assertTrue(openedSources)
        compose.onNode(hasText("Add a server")).assertDoesNotExist()
        compose.onNode(hasText("Hardcover")).assertDoesNotExist()
        compose.onNode(hasText("Saved") and hasClickAction()).assertDoesNotExist()
        compose.onNode(hasText("Nothing else connected", substring = true)).assertExists()
    }

    @Test
    fun `Clear current book asks before it clears`() {
        show(viewState = AppSettingsViewState(hasCurrentlyReadingBook = true))
        row("Clear current book…").performClick()
        assertTrue("nothing clears before the dialog is answered", dispatched.none { it == AppSettingsIntent.OnClearCurrentBookClicked })
        compose.onNode(hasText("Clear current book?")).assertExists()
        compose.onNode(hasText("Clear") and hasClickAction()).performClick()
        assertTrue(dispatched.contains(AppSettingsIntent.OnClearCurrentBookClicked))
    }

    @Test
    fun `Edit and Back are 48dp targets`() {
        val profiles = listOf(UserProfile(id = "p1", name = "Default", createdAt = 0L))
        show(viewState = AppSettingsViewState(userProfiles = profiles, activeProfile = profiles[0]), onBack = {})
        for (node in listOf(
            compose.onNode(hasText("Edit") and hasClickAction()),
            compose.onNode(hasContentDescription("Back") and hasClickAction()),
        )) {
            node.assertExists()
            val b = node.getUnclippedBoundsInRoot()
            assertTrue("target ${b.width} x ${b.height} dp is under 48", b.height.value >= 48f && b.width.value >= 48f)
        }
    }

    private object TestBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }
}
