package com.retro99.home.ui.navigation

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.navigation3.runtime.NavEntry
import com.retro99.base.ui.compose.ParrotTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.model.BookType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SetupReaderHandoffTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val reader = HomeDestination.Reader(LOCAL_SERVER_ID, "frankenstein", BookType.EBOOK)

    @Test
    fun firstVisibleDestinationIsTheSelectedReaderAndBackRevealsHome() {
        lateinit var navigation: HomeNavigationStateHolder
        var pending by mutableStateOf<String?>(reader.bookUuid)
        val requested = mutableListOf<String>()
        val visible = mutableListOf<HomeDestination>()
        compose.setContent {
            navigation = rememberHomeNavigationState(startTab = HomeTab.Home)
            val opening = awaitingSetupReader(pending, navigation.currentDestination, null, { requested += it }, { pending = null })
            if (!opening) {
                ParrotTheme {
                    HomeTabNavDisplay(
                        navigation, onBack = { navigation.goBack() },
                        entryProvider = { page -> NavEntry(page) { SideEffect { visible += page } } },
                    )
                }
            }
        }
        compose.runOnIdle {
            assertTrue("Home became visible before the delayed book lookup completed: $visible", visible.isEmpty())
            assertEquals(listOf(reader.bookUuid), requested)
            assertEquals(reader.bookUuid, pending)
            navigation.navigateTo(reader)
        }
        compose.runOnIdle {
            assertEquals(reader, visible.first())
            assertEquals(null, pending)
            assertTrue(navigation.goBack())
        }
        compose.runOnIdle {
            assertEquals(HomeDestination.HomeScreen, visible.last())
            assertEquals(listOf(reader.bookUuid), requested)
        }
    }

    @Test
    fun restoredReaderOrExistingPlaybackConflictCompletesWithoutRequestingTheBookAgain() {
        val requested = mutableListOf<String>()
        var consumed = 0
        compose.setContent {
            assertFalse(awaitingSetupReader(reader.bookUuid, reader, null, { requested += it }, { consumed++ }))
            assertFalse(awaitingSetupReader(reader.bookUuid, HomeDestination.HomeScreen, reader.bookUuid, { requested += it }, { consumed++ }))
            assertFalse(awaitingSetupReader(null, HomeDestination.BooksList, null, { requested += it }, { consumed++ }))
        }
        compose.runOnIdle {
            assertEquals(emptyList<String>(), requested)
            assertEquals(2, consumed)
        }
    }
}
