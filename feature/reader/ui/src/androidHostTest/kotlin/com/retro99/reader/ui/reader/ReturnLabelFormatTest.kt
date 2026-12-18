package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import resources.translations.reader_return_back_percent
import resources.translations.reader_return_forward_percent

/**
 * R3 round 3, item 4: the percent labels. Compose Resources fills only `%N$d` and `%N$s` and passes any other `%` through,
 * so the bare `%` after the number is right and `%%` would show two signs. These pin the text the reader sees.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReturnLabelFormatTest {
    @Test fun backPercentReadsBackTo40Percent() = runBlocking {
        assertEquals("Back to 40%", getString(StringRes.reader_return_back_percent, 40))
    }

    @Test fun forwardPercentReadsForwardTo7Percent() = runBlocking {
        assertEquals("Forward to 7%", getString(StringRes.reader_return_forward_percent, 7))
    }
}
