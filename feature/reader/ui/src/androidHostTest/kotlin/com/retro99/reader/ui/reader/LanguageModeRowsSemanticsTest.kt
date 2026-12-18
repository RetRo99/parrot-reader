package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** TalkBack hears which language is the one picked: each pill says selected or not. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LanguageModeRowsSemanticsTest {
    val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private fun selected(label: String): Boolean? {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                LanguageModeRows(on = true, target = "de", bilingual = false, hint = null, onToggle = {}, onTarget = {}, onBilingual = {})
            }
        }
        return compose.onNode(hasText(label)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected)
    }

    private fun rows(listen: Boolean = false, readsTranslations: Boolean = true, onListen: (Boolean) -> Unit = {}) = compose.setContent {
        ParrotTheme(EmberMode.Day) {
            LanguageModeRows(on = true, target = "de", bilingual = false, hint = null, onToggle = {}, onTarget = {}, onBilingual = {},
                listen = listen, onListen = onListen, readsTranslations = readsTranslations)
        }
    }

    @Test fun listenTranslatedIsASwitchThatSaysWhetherItIsOn() {
        rows(listen = true)
        compose.onNodeWithText("Listen to the translation only").assertIsOn()
    }

    @Test fun tappingListenTranslatedAsksToTurnItOn() {
        var asked: Boolean? = null
        rows(onListen = { asked = it })
        compose.onNodeWithText("Listen to the translation only").performClick()
        assertEquals(true, asked)
    }

    @Test fun theNoModelHintOffersTheDownload() {
        var asked = 0
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                LanguageModeRows(on = true, target = "de", bilingual = false, hint = com.retro99.reader.ui.tts.BilingualHint.NoModel, onToggle = {}, onTarget = {}, onBilingual = {},
                    listen = true, onListen = {}, onDownloadModels = { asked++ })
            }
        }
        compose.onNodeWithText("Download").performClick()
        assertEquals(1, asked)
    }

    @Test fun otherHintsOfferNoDownload() {
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                LanguageModeRows(on = true, target = "de", bilingual = false, hint = com.retro99.reader.ui.tts.BilingualHint.NoVoice, onToggle = {}, onTarget = {}, onBilingual = {}, listen = true)
            }
        }
        compose.onNodeWithText("Download").assertDoesNotExist()
    }

    @Test fun whereReadAloudCannotTranslateNeitherChoiceIsShown() {
        rows(readsTranslations = false)
        compose.onNodeWithText("Listen to the translation only").assertDoesNotExist()
        compose.onNodeWithText("Read the translation after each sentence").assertDoesNotExist()
    }

    @Test fun thePickedLanguageIsSelected() = assertEquals(true, selected("Deutsch"))

    @Test fun anotherLanguageIsNotSelected() = assertEquals(false, selected("English"))
}
