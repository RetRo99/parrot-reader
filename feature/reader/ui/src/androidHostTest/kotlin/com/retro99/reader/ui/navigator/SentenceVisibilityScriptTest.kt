package com.retro99.reader.ui.navigator

import org.junit.Assert.assertTrue
import org.junit.Test

/** The page's visibility script, run in node on stub line boxes ([runInNode]). */
class SentenceVisibilityScriptTest {

    @Test
    fun `scroll mode - a sentence that runs on below the screen has its timed turn`() {
        // One line at the screen's bottom, the next one below it (a screen 800 high).
        val result = visibility("[{left:10,right:390,top:740,bottom:780,width:380},{left:10,right:390,top:810,bottom:850,width:380}]")

        assertTrue("half of it is off the screen: $result", result.needsPageTurn)
        assertTrue("the rest is further down this chapter: $result", result.continuesOnLaterPage)
    }

    @Test
    fun `paged - a sentence that goes on in the next column has its timed turn`() {
        val result = visibility("[{left:10,right:390,top:740,bottom:780,width:380},{left:410,right:790,top:0,bottom:40,width:380}]")

        assertTrue(result.needsPageTurn)
        assertTrue(result.continuesOnLaterPage)
    }

    private fun visibility(rects: String): SentenceVisibilityResult {
        val program = """
            globalThis.window = { innerWidth: 400, innerHeight: 800 };
            globalThis.document = { getElementById: () => ({ getClientRects: () => $rects }) };
            console.log(${SentenceVisibilityChecker.getVisibilityCheckScript("s1")});
        """.trimIndent()
        return SentenceVisibilityChecker.parseVisibilityResult(runInNode(program), "s1")
    }
}
