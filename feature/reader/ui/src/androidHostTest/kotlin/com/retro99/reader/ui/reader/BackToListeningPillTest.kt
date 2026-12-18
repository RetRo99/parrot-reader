package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Shot
import com.retro99.reader.ui.model.PositionUiModel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Back to listening": the pill in light, dark and e-ink, and above "Back to where I was" when both show. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BackToListeningPillTest {
    private val origin = PositionUiModel(
        createdAt = null, href = "c3.xhtml", type = "application/xhtml+xml", title = null, progression = 0.1,
        position = null, totalProgression = 0.34, chapterIndex = 2, totalChapters = 9,
    )

    @Test fun day() = Shot.PhoneDay.capture("BackToListening") { pills(withOrigin = false) }

    @Test fun night() = Shot.PhoneNight.capture("BackToListening") { pills(withOrigin = false) }

    @Test fun eink() = Shot.PhoneNight.capture("BackToListening", mode = EmberMode.Eink) { pills(withOrigin = false) }

    /** Both pills: listening above, where I was at the bottom. */
    @Test fun stackedDay() = Shot.PhoneDay.capture("BackToListeningStacked") { pills(withOrigin = true) }

    @androidx.compose.runtime.Composable
    private fun pills(withOrigin: Boolean) = Box(Modifier.fillMaxSize().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BackToListeningPill(onClick = {})
            if (withOrigin) BackToOriginPill(origin = origin, onClick = {}, onDismiss = {})
        }
    }
}
