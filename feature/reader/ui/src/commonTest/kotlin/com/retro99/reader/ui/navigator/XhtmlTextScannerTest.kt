package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

class XhtmlTextScannerTest {
    @Test
    fun firstOfARepeatedAttributeWins() {
        val dom = scanXhtml("""<body><p id="a.xhtml-sentence-1" ID="b.xhtml-sentence-2">Hi</p></body>""")
        assertEquals(listOf("a.xhtml-sentence-1"), dom.sentenceElements.map { it.id })
    }

    @Test
    fun valuelessAttributeIsKeptAndNotOverwrittenByALaterValue() {
        val dom = scanXhtml("""<body><p id id="a.xhtml-sentence-1">Hi</p><p class="parrot-sentence" id="x&amp;y">Yo</p></body>""")
        assertEquals(listOf("x&y"), dom.sentenceElements.map { it.id })
    }
}
