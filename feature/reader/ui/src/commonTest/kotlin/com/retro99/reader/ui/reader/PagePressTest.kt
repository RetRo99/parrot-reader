package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.SavedPageScript
import com.retro99.reader.ui.tts.TtsTrace
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-2700 round 3: what a long press that ended means, asked of the page within a bound. */
@OptIn(ExperimentalCoroutinesApi::class)
class PagePressTest {
    private val blank = PagePress(onInteractive = false, selection = "", selectionAtDown = "")

    @Test
    fun `a selection that was there before the press does not count as started`() {
        assertFalse(PagePress(false, selection = "old words", selectionAtDown = "old words").selectionStarted)
        assertTrue(PagePress(false, selection = "new", selectionAtDown = "old words").selectionStarted)
        assertTrue(PagePress(false, selection = "new", selectionAtDown = "").selectionStarted)
        assertFalse(blank.selectionStarted)
    }

    @Test
    fun `a long press on blank space with an old selection still acts as a tap`() = runTest {
        assertTrue(longPressActsAsTap { PagePress(false, selection = "old", selectionAtDown = "old") })
    }

    @Test
    fun `a long press on blank space acts as a tap`() = runTest {
        assertTrue(longPressActsAsTap { blank })
    }

    @Test
    fun `a long press that started a selection or sits on a link is not a tap`() = runTest {
        assertFalse(longPressActsAsTap { PagePress(false, selection = "word", selectionAtDown = "") })
        assertFalse(longPressActsAsTap { PagePress(true, selection = "", selectionAtDown = "") })
    }

    @Test
    fun `a page that cannot be asked or answers after the bound leaves the long press as no tap`() = runTest {
        assertFalse(longPressActsAsTap { null })
        assertFalse(longPressActsAsTap { awaitCancellation() })
        assertFalse(longPressActsAsTap { delay(SAVED_TAP_CHECK_MS + 50); blank })
    }

    @Test
    fun `an answer just inside the bound counts`() = runTest {
        assertTrue(longPressActsAsTap { delay(SAVED_TAP_CHECK_MS - 1); blank })
    }

    @Test
    fun `the page's press answer decodes in both WebView result formats`() {
        val json = "{\"onInteractive\":true,\"selection\":\"a\",\"selectionAtDown\":\"\"}"
        val expected = PagePress(true, "a", "")
        assertEquals(expected, SavedPageScript.parsePress(json))
        assertEquals(expected, SavedPageScript.parsePress("\"" + json.replace("\"", "\\\"") + "\""))
        for (raw in listOf(null, "null", "\"\"", "undefined", "{", "[1]")) assertNull(SavedPageScript.parsePress(raw), raw.toString())
    }

    @Test
    fun `reading a saved tap does not clear it so a late read from an older tap cannot take a newer tap's mark`() {
        val take = SavedPageScript.selection().substringAfter("P.takeSavedTap = function").substringBefore("};")
        assertFalse(take.contains("savedTap = null"), take)
    }

    @Test
    fun `the long press log carries no text of the page`() {
        val press = PagePress(onInteractive = false, selection = "secret words", selectionAtDown = "older secret")
        val line = TtsTrace.line(0, "tap.longPress", *longPressTraceFields(press, acts = false))
        assertFalse(line.contains("secret"), line)
        assertTrue(line.contains("acts=false"), line)
    }
}
