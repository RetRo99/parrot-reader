package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.testing.Shot
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The dialog and sheet frames, phone upright and desktop, Night (plan 3c, screen 7). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DialogSheetScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    @Test
    fun dialog() = shot.capture("Dialog") {
        Box(Modifier.fillMaxSize().background(Ember.colors.bg))
        EmberDialog(
            onDismissRequest = {},
            title = "Delete profile?",
            body = AnnotatedString("Reading positions, notes and statistics of this profile are removed from this device."),
            actions = listOf(
                EmberDialogAction("Cancel", onClick = {}),
                EmberDialogAction("Delete", EmberDialogActionStyle.Destructive, onClick = {}),
            ),
        )
    }

    @Test
    fun sheet() = shot.capture("Sheet") { sampleSheet() }

    /** Day: the scrim and a hairline edge keep a white sheet apart from the white page (QA-BUG-2321, 2426). */
    @Test
    fun sheetDay() { if (shot == Shot.PhoneNight) Shot.PhoneDay.capture("Sheet") { sampleSheet() } }

    /** The form sheet: sentence-case label, a 52dp action that looks disabled while the input is empty (QA-BUG-2268, 2427, 2280). */
    @Test
    fun formSheet() = shot.capture("FormSheet") { sampleFormSheet() }

    @Test
    fun formSheetDay() { if (shot == Shot.PhoneNight) Shot.PhoneDay.capture("FormSheet") { sampleFormSheet() } }

    @Composable
    private fun sampleFormSheet() {
        Box(Modifier.fillMaxSize().background(Ember.colors.bg))
        EmberFormSheet(
            title = "Add a catalogue",
            onDismiss = {},
            actionLabel = "Add catalogue",
            onAction = {},
            cancelLabel = "Cancel",
            actionEnabled = false,
            body = "Enter the catalogue address.",
        ) {
            EmberSectionLabel("Address")
            Text("https://", style = Ember.type.meta, color = Ember.colors.ink2)
        }
    }

    /** E-ink draws the sheet as its own popup (WindowBottomPositionProvider). */
    @Test
    fun sheetEink() = shot.capture("Sheet", EmberMode.Eink) { sampleSheet() }

    @Composable
    private fun sampleSheet() {
        Box(Modifier.fillMaxSize().background(Ember.colors.bg))
        EmberBottomSheet(onDismiss = {}) {
            EmberSheetTitle("Filters", Modifier.emberSheetPadding().padding(vertical = 12.dp))
            Text("Favourites · In progress · On this device", style = Ember.type.meta, color = Ember.colors.ink2, modifier = Modifier.emberSheetPadding().padding(bottom = 32.dp))
        }
    }
}
