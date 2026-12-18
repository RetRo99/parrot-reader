package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import kotlin.test.assertEquals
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

/** The language pills and hints name a language in the app's language, in each of the six UI languages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LanguageNameInUiTest {
    val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private fun names(): List<String> {
        val tags = listOf("en", "de", "es", "fr", "pt", "it", "sl")
        compose.setContent {
            Column { tags.forEach { tag -> Text(languageNameInUi(tag), Modifier.testTag(tag)) } }
        }
        return tags.map { tag ->
            compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
        }
    }

    @Config(sdk = [34], qualifiers = "en")
    @Test fun english() = assertEquals(listOf("English", "German", "Spanish", "French", "Portuguese", "Italian", "Slovenian"), names())

    @Config(sdk = [34], qualifiers = "de")
    @Test fun german() = assertEquals(listOf("Englisch", "Deutsch", "Spanisch", "Französisch", "Portugiesisch", "Italienisch", "Slowenisch"), names())

    @Config(sdk = [34], qualifiers = "es")
    @Test fun spanish() = assertEquals(listOf("inglés", "alemán", "español", "francés", "portugués", "italiano", "esloveno"), names())

    @Config(sdk = [34], qualifiers = "fr")
    @Test fun french() = assertEquals(listOf("anglais", "allemand", "espagnol", "français", "portugais", "italien", "slovène"), names())

    @Config(sdk = [34], qualifiers = "pt")
    @Test fun portuguese() = assertEquals(listOf("inglês", "alemão", "espanhol", "francês", "português", "italiano", "esloveno"), names())

    @Config(sdk = [34], qualifiers = "it")
    @Test fun italian() = assertEquals(listOf("inglese", "tedesco", "spagnolo", "francese", "portoghese", "italiano", "sloveno"), names())
}
