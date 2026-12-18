package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.translate.NoSentenceTranslator
import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.saved.ui.dictionary.TranslationLanguagesCard
import com.retro99.saved.ui.dictionary.TranslationPlatform
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Deleting a translation language asks first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TranslationLanguagesDeleteTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private class Fake : SentenceTranslator by NoSentenceTranslator {
        val have = mutableSetOf("de")
        override val available = true
        override fun modelSizeMb(language: String): Int? = 30
        override suspend fun downloaded(): Set<String> = have.toSet()
        override suspend fun delete(language: String) { have -= language }
    }

    private fun show(fake: Fake) = rule.setContent { ParrotTheme(EmberMode.Day) { TranslationLanguagesCard(TranslationPlatform(fake)) } }

    @Test
    fun deleteAsksFirstAndDoesNotDelete() {
        val fake = Fake(); show(fake)
        rule.onNodeWithText("Delete…").performClick()
        rule.onNodeWithText("Delete Deutsch?").assertExists()
        rule.onNodeWithText("About 30 MB. You can download it again later.").assertExists()
        assertEquals(setOf("de"), fake.have)
    }

    @Test
    fun cancelKeepsTheLanguage() {
        val fake = Fake(); show(fake)
        rule.onNodeWithText("Delete…").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Delete Deutsch?").assertDoesNotExist()
        assertEquals(setOf("de"), fake.have)
    }

    @Test
    fun confirmDeletes() {
        val fake = Fake(); show(fake)
        rule.onNodeWithText("Delete…").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(2000) { fake.have.isEmpty() }
        assertEquals(emptySet<String>(), fake.have)
    }
}
