package com.retro99.home.ui.you

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalListPaneSelection
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.home.ui.navigation.ListDetail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A10 round 1: the You row whose page is open in the side panel is the selected one (rule 4: the selection is Ember). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouSelectedRowTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(selection: String?) = rule.setContent {
        ParrotTheme(EmberMode.Night) {
            CompositionLocalProvider(LocalListPaneSelection provides selection) { YouScreen(onOpenStatistics = {}, onOpenSettings = {}) }
        }
    }

    private fun row(title: String) = rule.onNode(hasClickAction() and hasText(title))

    @Test
    fun theSettingsRowIsSelectedWhileSettingsIsOpen() {
        show(ListDetail.YOU_SETTINGS)
        row("Settings").assertIsSelected()
        row("Statistics").assert(isSelected().not())
    }

    @Test
    fun noRowIsSelectedWithNoPanel() {
        show(null)
        listOf("Statistics", "Settings").forEach { row(it).assert(isSelected().not()) }
    }
}
