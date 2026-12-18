package com.retro99.onboarding.ui

import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.testing.captureWindow
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.StepId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every setup step on a phone, a small phone and a wide window (design: onboarding-thumb-zone-2026-11-30). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class OnboardingThumbScreenshotTest {
    private val phone = "w412dp-h915dp-port-xxhdpi"
    private val small = "w360dp-h740dp-port-xxhdpi"
    private val wide = "w1280dp-h800dp-land-mdpi"

    private fun shot(step: StepId, size: String, name: String, mode: EmberMode) {
        val c = testController().also { it.go(step) }
        val detected = when (mode) {
            EmberMode.Eink -> ModeChoice(OnboardingTheme.Eink, ModeReason.Device)
            EmberMode.Night -> ModeChoice(OnboardingTheme.Night, ModeReason.System)
            EmberMode.Day -> ModeChoice(OnboardingTheme.Day, ModeReason.System)
        }
        c.setMode(OnboardingTheme.entries[mode.ordinal])
        captureWindow("Onboarding${step.name}", name, size, mode) {
            ParrotTheme(mode) {
                OnboardingContent(
                    c, onMode = c::setMode, onOpenLibrary = {}, listenPlayer = { FakeListenPlayer() }, detected = detected,
                    bookStep = { s, k -> BookStepContent(s, k, file = FileStatus.Idle, onAddFile = {}, onChoose = c::chooseBook) },
                )
            }
        }
    }

    private fun every(step: StepId) {
        shot(step, phone, "phone", EmberMode.Day)
        shot(step, small, "small", EmberMode.Day)
        shot(step, wide, "wide", EmberMode.Day)
    }

    @Test fun welcome() {
        every(StepId.Welcome)
        shot(StepId.Welcome, phone, "phone", EmberMode.Night)
        shot(StepId.Welcome, phone, "phone", EmberMode.Eink)
    }
    @Test fun book() = every(StepId.Book)
    @Test fun voice() = every(StepId.Voice)
    @Test fun look() = every(StepId.Look)
    @Test fun done() = every(StepId.Done)
}
