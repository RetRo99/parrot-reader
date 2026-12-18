package com.retro99.reader.ui.reader.comic

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import com.retro99.reader.ui.reader.comicKey
import kotlin.test.Test
import kotlin.test.assertEquals

class ComicKeysTest {
    private fun actionFor(key: Key, rightToLeft: Boolean): ComicAction? {
        var sent: ComicAction? = null
        comicKey(KeyEventType.KeyDown, key, ComicUiState(pages = List(4) { "$it.png" }, page = 1, rightToLeft = rightToLeft), { sent = it }) {}
        return sent
    }

    @Test
    fun `arrow keys follow the reading direction`() {
        assertEquals(ComicAction.Next, actionFor(Key.DirectionRight, rightToLeft = false))
        assertEquals(ComicAction.Previous, actionFor(Key.DirectionLeft, rightToLeft = false))
        assertEquals(ComicAction.Previous, actionFor(Key.DirectionRight, rightToLeft = true))
        assertEquals(ComicAction.Next, actionFor(Key.DirectionLeft, rightToLeft = true))
    }
}
