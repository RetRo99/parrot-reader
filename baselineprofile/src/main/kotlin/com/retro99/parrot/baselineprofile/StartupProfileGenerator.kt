package com.retro99.parrot.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Cold start, the library shelf, a book, the Listening sheet with the device voice, and back.
 * Whatever the device's library holds is used: the first book on the shelf. Each step after the
 * start is best effort, so a library with no book still records the start-up path.
 */
@RunWith(AndroidJUnit4::class)
class StartupProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    private val packageName
        get() = InstrumentationRegistry.getArguments().getString("targetAppId")
            ?: "com.lunariastudios.retro99.parrot"

    /** Only the cold start (app start to the library shown): this is what startup-prof.txt (dex layout) holds. */
    @Test
    fun generateStartup() {
        rule.collect(packageName = packageName, includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait()
            device.waitFor("Library", 20_000)
        }
    }

    /** The wider flow: goes into the baseline profile only, not the startup profile. */
    @Test
    fun generate() {
        rule.collect(packageName = packageName, includeInStartupProfile = false) {
            pressHome()
            startActivityAndWait()
            device.waitFor("Library", 20_000)
            device.tap(Pattern.compile(".*(On this phone|Finished|\\d+%).*"), 8_000)
            device.waitFor("Listen", 20_000)
            if (device.tap(Pattern.compile("Listen"), 2_000)) {
                device.tap(Pattern.compile("Play"), 10_000)
                device.waitFor("Pause", 15_000)
                device.tap(Pattern.compile("Pause"), 2_000)
                device.tap(Pattern.compile("Close"), 2_000)
            }
            device.pressBack()
            device.waitFor("Library", 10_000)
            // Four tabs: Library (its Series view), Saved, You (Statistics and Settings), back to Library.
            for (step in listOf("Library", "Series", "Saved", "You", "Statistics", "Back", "Settings", "Back", "Library")) {
                if (step == "Back") device.pressBack() else device.tap(Pattern.compile(step), 3_000)
                device.waitForIdle()
            }
        }
    }
}

private fun UiDevice.waitFor(text: String, timeoutMs: Long): Boolean =
    wait(Until.hasObject(By.text(text)), timeoutMs) == true

private fun UiDevice.tap(text: Pattern, timeoutMs: Long): Boolean {
    val target = wait(Until.findObject(By.text(text)), timeoutMs) ?: return false
    target.click()
    waitForIdle()
    return true
}
