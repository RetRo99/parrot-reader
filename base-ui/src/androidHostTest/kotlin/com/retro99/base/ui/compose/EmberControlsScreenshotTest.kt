package com.retro99.base.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.testing.Shot
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The shared button styles and states, the stepper and both message boxes, in every mode. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EmberControlsScreenshotTest(private val mode: EmberMode) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun modes() = EmberMode.entries.map { arrayOf<Any>(it) }
    }

    @Test
    fun controls() = Shot.PhoneNight.capture("Controls", mode) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberButton("Download to read · 4 MB", {}, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton("Soft", {}, style = EmberButtonStyle.Soft, compact = true)
                EmberButton("Outline", {}, style = EmberButtonStyle.Outline, compact = true)
                EmberButton("Text link", {}, style = EmberButtonStyle.Text)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton("Remove…", {}, style = EmberButtonStyle.Outline, destructive = true, compact = true)
                EmberButton("Delete…", {}, destructive = true, compact = true)
                EmberButton("Remove…", {}, style = EmberButtonStyle.Text, destructive = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton("Off", {}, enabled = false, compact = true)
                EmberButton("Off", {}, style = EmberButtonStyle.Soft, enabled = false, compact = true)
                EmberButton("Off", {}, style = EmberButtonStyle.Outline, enabled = false, compact = true)
                EmberButton("Off", {}, style = EmberButtonStyle.Text, enabled = false)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EmberStepper("Speed", "1.0×", canDecrease = true, canIncrease = false, onDecrease = {}, onIncrease = {}, modifier = Modifier.weight(1f))
                EmberStepper("Pitch", "Normal", canDecrease = true, canIncrease = true, onDecrease = {}, onIncrease = {}, modifier = Modifier.weight(1f))
            }
            EmberMessageBox("Series from that server may be missing.", title = "Can’t reach Storyteller.", isError = true) {
                EmberButton("Try again", {}, style = EmberButtonStyle.Text)
            }
            EmberMessageBox("Your changes are waiting to go to Parrot Cloud.")
        }
    }
}
