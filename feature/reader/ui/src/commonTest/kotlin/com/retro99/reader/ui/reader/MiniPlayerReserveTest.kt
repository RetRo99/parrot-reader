package com.retro99.reader.ui.reader

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

// The reader's bottom reserve must not change when the bars toggle: a reserve that follows the
// bars changes a frame before the measured bottom bar does, and the page jumps for that frame.
class MiniPlayerReserveTest {
    @Test
    fun withACardTheReserveIsTheCardHeightWhetherTheBarsShowOrNot() {
        // The reserve takes no controlsVisible input any more, so it cannot follow the bars.
        assertEquals(60.dp, miniPlayerReserve(hasCard = true))
    }

    @Test
    fun withoutACardNothingIsReserved() {
        assertEquals(0.dp, miniPlayerReserve(hasCard = false))
    }
}
