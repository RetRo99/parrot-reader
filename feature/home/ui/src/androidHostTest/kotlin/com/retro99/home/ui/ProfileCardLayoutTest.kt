package com.retro99.home.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.State
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import com.retro99.home.ui.appsettings.AppSettingsIntent
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.home.ui.appsettings.AppSettingsScreenContent
import com.retro99.home.ui.appsettings.DeleteProfileConfirmationDialog
import com.retro99.home.ui.appsettings.themeTileColumns
import com.retro99.home.ui.appsettings.AppSettingsViewState
import com.retro99.user.api.UserProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings profile row at phone widths: every avatar and Add shows whole, wrapping into more rows, and the Edit chip covers none. */
@RunWith(RobolectricTestRunner::class)
// Native graphics measures text as a device does, so the Edit chip has its real width.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-port-xxhdpi")
class ProfileCardLayoutTest {
    // A library module has no manifest entry for ComponentActivity; register it before the compose rule starts it.
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun profileRemovalConfirmationNamesTheSelectedProfile() {
        var canceled = false
        var confirmed = false
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                DeleteProfileConfirmationDialog(
                    profileName = "Evening",
                    onDismissRequest = {},
                    onCancel = { canceled = true },
                    onConfirm = { confirmed = true },
                    showError = false,
                    isOperationInProgress = false,
                )
            }
        }
        compose.onNodeWithText("Delete “Evening”?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(canceled)
        assertFalse(confirmed)
    }

    @Test
    @Config(qualifiers = PHONE_320)
    fun oneProfileWholeAt320() = checkAllWhole(1)

    @Test
    @Config(qualifiers = PHONE_320)
    fun threeProfilesWholeAt320() = checkAllWhole(3)

    @Test
    @Config(qualifiers = PHONE_320)
    fun fiveProfilesWholeAt320() = checkAllWhole(5)

    @Test
    @Config(qualifiers = PHONE_320)
    fun eightProfilesWholeAt320() = checkAllWhole(8)

    @Test
    fun oneProfileWholeAt360() = checkRow(1)

    @Test
    fun threeProfilesWholeAt360() = checkRow(3)

    @Test
    fun fiveProfilesWholeAt360() = checkRow(5)

    @Test
    fun eightProfilesWholeAt360() = checkRow(8)

    @Test
    @Config(qualifiers = PHONE_411)
    fun oneProfileWholeAt411() = checkAllWhole(1)

    @Test
    @Config(qualifiers = PHONE_411)
    fun threeProfilesWholeAt411() = checkAllWhole(3)

    @Test
    @Config(qualifiers = PHONE_411)
    fun fiveProfilesWholeAt411() = checkAllWhole(5)

    @Test
    @Config(qualifiers = PHONE_411)
    fun eightProfilesWholeAt411() = checkAllWhole(8)

    @Test
    fun addingAProfileExplainsTheSwitchAndSampleBooks() {
        showRow(mutableStateOf(rowState(1, active = 1).copy(showAddProfileDialog = true)), mutableListOf())
        compose.onNode(hasText("Parrot switches to the new profile. Its separate library may start with sample books."))
            .assertIsDisplayed()
    }

    /** The row is on screen when a new profile is made and becomes active: it shows whole, with every other one. */
    @Test
    @Config(qualifiers = PHONE_320)
    fun newActiveProfileShowsWhole() {
        val state = mutableStateOf(rowState(7, active = 1))
        showRow(state, mutableListOf())
        state.value = rowState(8, active = 8)
        checkWhole((1..8).map { "Profile$it" })
    }

    /** At Android's largest font (200%, here scaled linearly) on the narrowest phone, Edit widens yet every profile shows whole. */
    @Test
    @Config(qualifiers = PHONE_320)
    fun threeProfilesWholeAt320LargestFont() {
        showRow(mutableStateOf(rowState(3, active = 1)), mutableListOf(), fontScale = 2f)
        checkWhole((1..3).map { "Profile$it" })
    }

    /** QA-BUG-0147: text is never capped; theme tiles and profile names stay whole at every size, whatever the width. */
    private fun checkLargeText(fontScale: Float) {
        showRow(mutableStateOf(rowState(1, active = 1)), mutableListOf(), fontScale = fontScale)
        for (label in listOf("Night", "Day", "E-ink", "Auto", "Profile1")) {
            val node = compose.onAllNodes(hasText(label), useUnmergedTree = true).onFirst()
            node.performScrollTo()
            val layouts = mutableListOf<TextLayoutResult>()
            node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertEquals("$label lines at $fontScale", 1, layout.lineCount)
            assertFalse("$label is cut off at $fontScale", layout.isLineEllipsized(0))
        }
    }

    @Test @Config(qualifiers = PHONE_320) fun tilesAndNamesWholeAt100Percent() = checkLargeText(1f)
    @Test @Config(qualifiers = PHONE_320) fun tilesAndNamesWholeAt130Percent() = checkLargeText(1.3f)
    @Test @Config(qualifiers = PHONE_320) fun tilesAndNamesWholeAt150Percent() = checkLargeText(1.5f)
    @Test @Config(qualifiers = PHONE_320) fun tilesAndNamesWholeAt200Percent() = checkLargeText(2f)
    @Test @Config(qualifiers = PHONE_320) fun tilesAndNamesWholeAtIosLargestText() = checkLargeText(3f)
    @Test @Config(qualifiers = "w800dp-h1280dp-xxhdpi") fun tilesAndNamesWholeOnATabletAtIosLargestText() = checkLargeText(3f)
    @Test @Config(qualifiers = "w800dp-h1280dp-xxhdpi") fun tilesAndNamesWholeOnATabletAt100Percent() = checkLargeText(1f)

    @Test
    fun themeTilesPerRowFollowTheWidthNotTheTextSize() {
        // Tiles of at least 60 px with 8 px gaps: 2 need 128 px, 3 need 196, 4 need 264. A row may be short (3 + 1).
        val columns = { width: Int -> themeTileColumns(availablePx = width, tileMinPx = 60, gapPx = 8, count = 4) }
        assertEquals(4, columns(264))
        assertEquals(3, columns(263))
        assertEquals(3, columns(196))
        assertEquals(2, columns(195))
        assertEquals(2, columns(128))
        assertEquals(1, columns(127))
        assertEquals(1, columns(10))
        // Wider screens take more per row at the same label size, and never more than there are tiles.
        assertEquals(4, themeTileColumns(availablePx = 2000, tileMinPx = 400, gapPx = 8, count = 4))
        assertEquals(4, themeTileColumns(availablePx = 20000, tileMinPx = 60, gapPx = 8, count = 4))
    }

    private fun checkAllWhole(count: Int) {
        checkWhole(showRow(count, mutableListOf()).map { it.name })
    }

    /** Every avatar and Add shows whole inside the card, none on another, and nothing under Edit. */
    private fun checkWhole(names: List<String>) {
        checkNoOverlap(names)
        val screen = compose.onRoot().getBoundsInRoot().toRect()
        // The card sits 20 dp in from each side of the screen.
        val card = Rect(screen.left + 20f, screen.top, screen.right - 20f, screen.bottom)
        val tiles = (names + "Add").map { name ->
            val nodes = compose.onAllNodes(hasText(name) and hasClickAction()).fetchSemanticsNodes()
            assertEquals("$name avatars", 1, nodes.size)
            // boundsInRoot is clipped by ancestors, so a cut avatar is narrower than 76 dp.
            val tile = compose.onNode(hasText(name) and hasClickAction()).getBoundsInRoot().toRect()
            assertTrue("$name $tile is cut, need 76 dp", tile.width >= 75.5f)
            assertTrue("$name $tile lies outside the card $card", tile.left >= card.left && tile.right <= card.right)
            name to tile
        }
        tiles.forEachIndexed { i, (name, tile) ->
            tiles.drop(i + 1).forEach { (other, otherTile) ->
                assertFalse("$name $tile overlaps $other $otherTile", tile.overlaps(otherTile))
            }
        }
    }

    private fun rowState(count: Int, active: Int): AppSettingsViewState {
        val profiles = (1..count).map { UserProfile(id = "p$it", name = "Profile$it", createdAt = 0L) }
        return AppSettingsViewState(userProfiles = profiles, activeProfile = profiles[active - 1])
    }

    private fun showRow(count: Int, intents: MutableList<AppSettingsIntent>): List<UserProfile> {
        val state = rowState(count, active = 1)
        showRow(mutableStateOf(state), intents)
        return state.userProfiles
    }

    private fun showRow(state: State<AppSettingsViewState>, intents: MutableList<AppSettingsIntent>, fontScale: Float = 1f) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            ParrotTheme(EmberMode.Night) {
                AppSettingsScreenContent(
                    viewState = state.value,
                    onNavigateToReaderSettings = {},
                    onNavigateToDiagnostics = {},
                    intentDispatcher = IntentDispatcher { intents += it },
                    buildConfig = TestBuildConfig,
                )
            }
            }
        }
    }

    private fun checkRow(count: Int) {
        val intents = mutableListOf<AppSettingsIntent>()
        val profiles = showRow(count, intents)

        checkWhole(profiles.map { it.name })

        // The Edit pill is itself 48 dp tall (QA-BUG 2329 design), so a tap 3 dp inside its top edge must hit it.
        compose.onNode(hasText("Edit") and hasClickAction()).performTouchInput {
            click(Offset(centerX, with(density) { 3.dp.toPx() }))
        }
        compose.runOnIdle {
            assertEquals(listOf(AppSettingsIntent.OnProfileLongPressed("p1", "edit_button")), intents)
        }
    }

    private fun checkNoOverlap(names: List<String>) {
        val edit = compose.onNode(hasText("Edit") and hasClickAction()).assertIsDisplayed().getBoundsInRoot()
        val add = compose.onNode(hasText("Add") and hasClickAction()).assertIsDisplayed()
            .getBoundsInRoot()
        val editRect = edit.toRect()

        assertFalse("Edit $edit overlaps Add $add", editRect.overlaps(add.toRect()))
        names.forEach { name ->
            val avatars = compose.onAllNodes(hasText(name) and hasClickAction())
            repeat(avatars.fetchSemanticsNodes().size) { i ->
                val avatar = avatars[i].getBoundsInRoot().toRect()
                assertFalse("Edit $edit overlaps $name $avatar", editRect.overlaps(avatar))
            }
        }
    }

    private fun DpRect.toRect() = Rect(left.value, top.value, right.value, bottom.value)

    private companion object {
        const val PHONE_411 = "w411dp-h891dp-port-xxhdpi"
        const val PHONE_320 = "w320dp-h872dp-port-xxhdpi"
    }

    private object TestBuildConfig : BuildConfig {
        override val isDebug = false
        override val versionName = "1.0"
        override val versionCode = 1
    }
}
