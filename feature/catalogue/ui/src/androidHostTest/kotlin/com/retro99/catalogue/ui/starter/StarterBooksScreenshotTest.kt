package com.retro99.catalogue.ui.starter

import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.captureWindow
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The free books an empty library offers, at every window size. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StarterBooksScreenshotTest(private val width: String, private val qualifiers: String, private val mode: EmberMode) {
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
    fun starterBooks() = captureWindow("StarterBooks", width, qualifiers, mode) {
        StarterBooksRowContent(shippedStarterBooksState(), onOpen = {})
    }
}

internal fun shippedStarterBooksState(): StarterBooksViewState {
    val index = File("src/commonMain/composeResources/files/starter-books.json")
    return StarterBooksViewState(books = parseStarterBooks(index.readText()).books)
}
