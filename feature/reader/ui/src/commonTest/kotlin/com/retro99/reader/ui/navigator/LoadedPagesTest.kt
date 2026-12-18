package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoadedPagesTest {
    private val base = "https://readium_package/"
    private fun page(path: String, visible: Boolean = false) = LoadedPage(base + path, visible)

    @Test
    fun `two chapters with one file name in different folders are told apart`() {
        val pages = listOf(page("a/ch1.xhtml"), page("b/ch1.xhtml"))

        assertEquals(1, pickLoadedPage(pages, base, "b/ch1.xhtml"))
        assertEquals(0, pickLoadedPage(pages, base, "/a/ch1.xhtml"))
    }

    @Test
    fun `the chapter in the root is not mistaken for one in a folder with the same file name`() {
        val pages = listOf(page("a/ch1.xhtml"), page("ch1.xhtml"))

        assertEquals(1, pickLoadedPage(pages, base, "ch1.xhtml"))
    }

    @Test
    fun `a folder chapter that is the only one loaded is not taken for the root chapter`() {
        assertNull(pickLoadedPage(listOf(page("a/ch1.xhtml")), base, "ch1.xhtml"))
    }

    @Test
    fun `with two pages for one chapter the visible one is taken`() {
        val pages = listOf(page("ch1.xhtml"), page("ch1.xhtml", visible = true))

        assertEquals(1, pickLoadedPage(pages, base, "ch1.xhtml"))
    }

    @Test
    fun `the first of two hidden pages for one chapter is taken`() {
        assertEquals(0, pickLoadedPage(listOf(page("ch1.xhtml"), page("ch1.xhtml")), base, "ch1.xhtml"))
    }

    @Test
    fun `a fragment and percent escapes do not matter`() {
        val pages = listOf(page("OEBPS/Chapter%201.xhtml"))

        assertEquals(0, pickLoadedPage(pages, base, "OEBPS/Chapter 1.xhtml#start"))
    }

    @Test
    fun `without a base the path of the page url is used`() {
        val pages = listOf(LoadedPage("https://readium_package/a/ch1.xhtml", false), LoadedPage("https://readium_package/ch1.xhtml", false))

        assertEquals(1, pickLoadedPage(pages, null, "ch1.xhtml"))
    }

    @Test
    fun `a page without a url never matches`() {
        assertNull(pickLoadedPage(listOf(LoadedPage(null, true)), base, "ch1.xhtml"))
    }

    @Test
    fun `a base URL with a query still finds the chapter`() {
        val pages = listOf(LoadedPage("https://host/pub/ch1.xhtml", true))

        assertEquals(0, pickLoadedPage(pages, "https://host/pub/?t=1", "ch1.xhtml"))
    }
}
