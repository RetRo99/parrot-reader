package com.retro99.mobi.implementation

import com.retro99.mobi.api.MobiConversion
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What a pasted or shared text becomes through the TXT import (the file name is the text's first line). */
class PastedTextTest {
    private fun textOf(text: String, name: String = "Pasted.txt"): String {
        val epub = TestEpub(assertIs<MobiConversion.Converted>(convertDocument(text.encodeToByteArray(), name)).epub)
        return epub.names.filter { it.endsWith(".xhtml") }.joinToString(" ") { epub.text(it) }
    }

    @Test
    fun `lines broken at odd places read as whole sentences`() {
        val text = textOf("The harbour was quiet\r\nthat morning, and the boats\r\nlay still.\r\n\r\nA gull walked\r\nthe quay.\r\n")
        assertContains(text, "The harbour was quiet that morning, and the boats lay still.")
        assertContains(text, "A gull walked the quay.")
    }

    @Test
    fun `a very long paste becomes a book that keeps its last paragraph`() {
        val long = (1..60_000).joinToString("\n\n") { "Paragraph number $it says something short." }
        assertTrue(long.length > 2_000_000)
        assertContains(textOf(long), "Paragraph number 60000 says something short.")
    }

    @Test
    fun `a text of blanks is refused and not turned into an empty book`() {
        assertIs<MobiConversion.Failed>(convertDocument("   \n\n \t ".encodeToByteArray(), "Pasted.txt"))
    }
}
