package com.retro99.catalogue.ui.browse

import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.captureWindow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Loading and browsing at each supported window size, including the text-only E-ink state. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CatalogueFirstLoadScreenshotTest(private val width: String, private val qualifiers: String, private val mode: EmberMode) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{2}")
        fun sizes() = listOf(
            arrayOf<Any>("phone", "w411dp-h891dp-port-xxhdpi", EmberMode.Day),
            arrayOf<Any>("phone", "w411dp-h891dp-port-xxhdpi", EmberMode.Eink),
            arrayOf<Any>("phoneLand", "w832dp-h384dp-land-xxhdpi", EmberMode.Day),
            arrayOf<Any>("tablet", "w800dp-h1280dp-port-xhdpi", EmberMode.Day),
            arrayOf<Any>("desktop1280", "w1280dp-h800dp-land-mdpi", EmberMode.Day),
        )
    }

    @Test
    fun firstLoad() = captureWindow("CatalogueFirstLoad", width, qualifiers, mode) {
        CatalogueBrowseContentScreen(CatalogueBrowseState(catalogueName = GUTENBERG), CatalogueBrowseActions(), deviceName = "this phone")
    }

    @Test
    fun loaded() = captureWindow("CatalogueLoaded", width, qualifiers, mode) {
        CatalogueBrowseContentScreen(
            CatalogueBrowseState(catalogueName = GUTENBERG, searchAvailable = true, content = loadedPage),
            CatalogueBrowseActions(),
            nowEpochMillis = 0,
            deviceName = "this phone",
        )
    }
}

private const val GUTENBERG = "Project Gutenberg"

private fun book(title: String, author: String) = CatalogueBookRow(key = title, title = title, author = author, cover = null, inLibrary = false, telling = null)

private val loadedPage = CatalogueBrowseContent.Loaded(
    shelves = listOf(
        CatalogueShelf(
            key = "popular",
            title = "Popular this week",
            hasSeeAll = true,
            books = listOf(book("Frankenstein", "Mary Shelley"), book("Pride and Prejudice", "Jane Austen"), book("Moby Dick", "Herman Melville"), book("Dracula", "Bram Stoker")),
        ),
    ),
    folders = listOf(
        CatalogueFolderRow("latest", "Latest additions", null),
        CatalogueFolderRow("popular-folder", "Most popular", null),
        CatalogueFolderRow("subject", "By subject", "Adventure, History, Poetry…"),
        CatalogueFolderRow("language", "By language", null),
        CatalogueFolderRow("author", "By author", null),
    ),
)
