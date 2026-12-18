package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ReaderTextAlignUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0166: Center and End were drawn as Start. */
class ReaderAlignTest {
    @Test
    fun `center sets the pages alignment to center`() {
        val script = alignPageScript(ReaderTextAlignUi.CENTER)
        assertTrue("--USER__textAlign" in script && "'center'" in script, script)
    }

    @Test
    fun `end sets the pages alignment to end`() {
        val script = alignPageScript(ReaderTextAlignUi.END)
        assertTrue("--USER__textAlign" in script && "'end'" in script, script)
    }

    @Test
    fun `start and justify only take back a centre or end that was put there`() {
        for (align in listOf(ReaderTextAlignUi.START, ReaderTextAlignUi.JUSTIFY)) {
            val script = alignPageScript(align)
            assertTrue("--USER__textAlign" in script && "'start'" in script, script)
            assertFalse("setProperty('--USER__textAlign', 'center')" in script, script)
        }
    }
}

/** QA-BUG-0166 on iPhone: the Swift bridge hands the setting's name, not the enum. */
class ReaderAlignByNameTest {
    @Test
    fun `the swift bridge gets the same script by the settings name`() {
        assertEquals(alignPageScript(ReaderTextAlignUi.CENTER), alignPageScriptNamed("CENTER"))
        assertEquals(alignPageScript(ReaderTextAlignUi.END), alignPageScriptNamed("END"))
        assertEquals(alignPageScript(ReaderTextAlignUi.JUSTIFY), alignPageScriptNamed("JUSTIFY"))
    }

    @Test
    fun `a name the app does not know is start`() {
        assertEquals(alignPageScript(ReaderTextAlignUi.START), alignPageScriptNamed("nonsense"))
    }
}

/** QA-BUG-0166 on iPhone: Readium Swift writes its own alignment into the page after the page loaded, so the script stays on the page. */
class ReaderAlignKeepTest {
    @Test
    fun `the page keeps the chosen alignment when the engine rewrites its style`() {
        val script = alignKeepScriptNamed("CENTER")
        assertTrue("MutationObserver" in script && "--USER__textAlign" in script, script)
        assertTrue("window.__parrotAlign = 'center'" in script, script)
    }

    @Test
    fun `the observer is installed once and a later call only changes the value`() {
        val script = alignKeepScriptNamed("END")
        assertTrue("if (!window.__parrotAlignKeep)" in script, script)
        assertTrue("window.__parrotAlign = 'end'" in script, script)
    }

    @Test
    fun `start and justify put start back only over a centre or end`() {
        for (name in listOf("START", "JUSTIFY", "nonsense")) {
            val script = alignKeepScriptNamed(name)
            assertTrue("window.__parrotAlign = 'start'" in script, script)
            assertFalse("setProperty('--USER__textAlign', 'center')" in script, script)
        }
    }

    @Test
    fun `the book's own alignment is left alone when the engine writes none`() {
        // Only an existing --USER__textAlign is changed: with the book's formatting kept there is none.
        assertTrue("if (n && n !== v)" in alignKeepScriptNamed("CENTER"))
    }

    @Test
    fun `the value is written with the priority the engine wrote its own with`() {
        // Seen on the simulator: the page's style held "--USER__textAlign: start !important", and a plain setProperty did not replace it.
        assertTrue("s.setProperty('--USER__textAlign', v, 'important')" in alignKeepScriptNamed("CENTER"))
    }
    @Test
    fun `phone hyphenation gets a scoped rule even when publisher styles are on`() {
        val enabled = alignKeepScriptNamed("START", hyphenateProse = true)
        assertTrue(":where(p, li)" in enabled && "-webkit-hyphens: auto" in enabled)
        assertFalse("!important" in enabled.substringAfter(":where(p, li)").substringBefore("}"))
        val disabled = alignKeepScriptNamed("START", hyphenateProse = false)
        assertTrue("parrot-phone-hyphens" in disabled && ".remove()" in disabled)
    }

}
