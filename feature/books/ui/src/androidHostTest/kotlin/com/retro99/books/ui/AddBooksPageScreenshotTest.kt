package com.retro99.books.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.base.ui.testing.Shot
import com.retro99.books.ui.list.AddBooksPage
import com.retro99.translations.StringRes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import resources.translations.sources_connected

/** The Add books page (redesign A6) at every window size: online, with a stand-in for the screen's Your sources. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AddBooksPageScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    @Test
    fun addBooksPage() = shot.capture("AddBooksPage") {
        AddBooksPage(
            onBack = {}, onDevice = {}, onAudioFolder = {}, onRead = {}, onClipboard = {}, linksWork = true, offline = false,
            yourSources = {
                EmberGroupCard {
                    EmberSettingRow(title = "Storyteller", subtitle = null, icon = Icons.Outlined.Dns, onClick = {}, trailing = { EmberChevron() })
                    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
                        StatusLine(
                            StatusLineSpec(kind = StatusKind.Done, icon = Icons.Outlined.Info, headline = StatusText(StringRes.sources_connected)),
                            onAction = { _: Unit -> },
                        )
                    }
                }
            },
            onGetBooks = {}, onConnectSource = {},
        )
    }
}
