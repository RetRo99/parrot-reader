package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.testing.Shot
import com.retro99.reader.ui.tts.BilingualHint
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Listen sheet's language-mode rows (feat-langmode): the switch, the language picker and the bilingual switch, with a hint. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LanguageModeRowsScreenshotTest {
    @Test fun rowsNight() = Shot.PhoneNight.capture("ListenLanguageRows") { rows() }

    @Test fun rowsDay() = Shot.PhoneDay.capture("ListenLanguageRows") { rows() }

    /** Listen translated on: its switch is on, bilingual off, and the hint says the book is read in its own language. */
    @Test fun listenNight() = Shot.PhoneNight.capture("ListenLanguageRowsListen") { listenRows() }

    @Test fun listenDay() = Shot.PhoneDay.capture("ListenLanguageRowsListen") { listenRows() }

    /** The longest languages at font scale 1.3: nothing may be cut off (quality bar 2). */
    @Test fun germanLargeText() = largeText("de")

    @Test fun portugueseLargeText() = largeText("pt")

    private fun largeText(language: String) {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag(language))
        com.retro99.base.ui.testing.captureWindow("ListenLanguageRows_${language}_scale13", "phone", "$language-w411dp-h891dp-port-xxhdpi",
            com.retro99.base.ui.compose.EmberMode.Night) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                LanguageModeRows(on = true, target = "de", bilingual = false, hint = BilingualHint.NoModel, onToggle = {}, onTarget = {}, onBilingual = {}, listen = true, onListen = {})
            }
        }
        java.util.Locale.setDefault(java.util.Locale.ENGLISH)
    }

    @androidx.compose.runtime.Composable
    private fun listenRows() = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        LanguageModeRows(on = true, target = "de", bilingual = false, hint = BilingualHint.NoVoice, onToggle = {}, onTarget = {}, onBilingual = {}, listen = true, onListen = {})
    }

    @androidx.compose.runtime.Composable
    private fun rows() = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        LanguageModeRows(on = true, target = "de", bilingual = true, hint = BilingualHint.NoVoice, onToggle = {}, onTarget = {}, onBilingual = {})
    }
}
