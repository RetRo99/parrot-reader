package com.retro99.onboarding.ui

import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.testing.assertFitsScreen
import com.retro99.base.ui.testing.assertFitsScreenInEveryMode
import com.retro99.base.ui.testing.assertRowsActionable
import com.retro99.onboarding.domain.InMemoryOnboardingFlags
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.PaywallConfig
import com.retro99.onboarding.domain.PaywallPlan
import com.retro99.onboarding.domain.PaywallPlans
import com.retro99.onboarding.domain.PurchaseState
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class NoClipPlayer(private val fake: FakeListenPlayer = FakeListenPlayer()) : ListenPlayer by fake {
    override fun load(uri: String, bytes: ByteArray) = error("no clip")
}

/**
 * G: every setup step fits one phone screen with nothing hidden under the bottom button: the content column does not
 * scroll (the footer sits outside it), and its bottom edge is above the button. Run in Day, Night and E-ink, and in the
 * worst state of each step (mobile-data button, missing voice, file added or failed, every plan with its points).
 */
abstract class StepFitBase(private val scale: Float = 1f) : ListenComposeBase() {
    private val plans = listOf("plus", "pro", "family").map { PaywallPlan(it, "Parrot $it", "9.99 a month", listOf("Everything in Free", "More voices", "Sync across devices")) }

    private fun controllerAt(step: StepId): OnboardingController = OnboardingController(
        store = OnboardingStore(InMemoryPreferences()),
        defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install" }, { Variant.Fr }),
        flags = InMemoryOnboardingFlags(PaywallConfig(enabled = true, plans = plans)),
        voiceSizeMb = { 0 },
        emit = {},
    ).also { it.start(); it.go(step) }

    fun fits(
        step: StepId, mode: EmberMode, voiceStatus: VoiceStatus? = null, file: FileStatus = FileStatus.Idle,
        player: ListenPlayer = fake, withSizes: Boolean = false,
        /** The page itself may scroll above the button: the Ready step at large text keeps three whole passage lines (QA-BUG-2874, ReadyLargeTextComposeTest); at font 1.0 it fits one screen (QA-BUG-2923). */
        pageScrolls: Boolean = false,
    ) {
        val c = controllerAt(step)
        assertFitsScreen(fontScale = scale, bottomActionTag = "onboarding-main", mode = mode, innerScrollTags = setOf("listen-passage", "book-card-viewport", "sample-viewport") + if (pageScrolls) setOf("step-scroll") else emptySet()) {
            ParrotTheme(mode) {
                OnboardingContent(
                    c, onMode = c::setMode, onOpenLibrary = {},
                    voiceStatus = voiceStatus,
                    plan = PlanHooks(PaywallPlans.withFree(plans), MutableStateFlow(PurchaseState.Idle)) {},
                    bookStep = { s, k -> BookStepContent(s, k, file = file, onAddFile = {}, onChoose = c::chooseBook) },
                    listenPlayer = { player },
                    voiceHooks = VoiceHooks.of(c, sizeMb = { if (!withSizes) null else if (it.needsTerms) 145 else 162 }),
                )
            }
        }
    }

    @Test fun theSourcesSheetFitsInEveryMode() {
        assertFitsScreenInEveryMode(fontScale = scale) { SourcesSheetContent {} }
        assertFitsScreen(fontScale = scale) { SourcesSheetContent {} }
    }

    @Test fun everySourceRowIsActionable() {
        compose.setContent { ParrotTheme(EmberMode.Night) { SourcesSheetContent {} } }
        compose.assertRowsActionable("source-rows")
    }

    @Test fun theAllVoicesSheetRowsAreActionable() {
        compose.setContent { ParrotTheme(EmberMode.Night) { AllVoicesSheetContent(com.retro99.onboarding.domain.SetupVoiceCatalog.all, com.retro99.onboarding.domain.VoiceId("supertonic:9"), { 145 }, { false }, {}) } }
        compose.assertRowsActionable("all-voices-rows")
    }

    @Test fun theVoiceTermsFitInEveryMode() {
        assertFitsScreenInEveryMode(fontScale = scale) { VoiceTermsContent(sizeMb = 145, onViewLicense = {}, onAccept = {}, onDecline = {}) }
    }

    @Test fun welcomeFitsInNight() = fits(StepId.Welcome, EmberMode.Night)
    @Test fun welcomeFitsInDay() = fits(StepId.Welcome, EmberMode.Day)
    @Test fun welcomeFitsInEink() = fits(StepId.Welcome, EmberMode.Eink)
    @Test fun bookFitsInNight() = fits(StepId.Book, EmberMode.Night)
    @Test fun bookFitsInDay() = fits(StepId.Book, EmberMode.Day)
    @Test fun bookFitsInEink() = fits(StepId.Book, EmberMode.Eink)
    @Test fun bookWithTheFileAddedLineFitsInNight() = fits(StepId.Book, EmberMode.Night, file = FileStatus.Added)
    @Test fun bookWithTheFileAddedLineFitsInDay() = fits(StepId.Book, EmberMode.Day, file = FileStatus.Added)
    @Test fun bookWithTheFileAddedLineFitsInEink() = fits(StepId.Book, EmberMode.Eink, file = FileStatus.Added)
    @Test fun bookWithTheFileFailedLineFitsInNight() = fits(StepId.Book, EmberMode.Night, file = FileStatus.Failed)
    @Test fun bookWithTheFileFailedLineFitsInDay() = fits(StepId.Book, EmberMode.Day, file = FileStatus.Failed)
    @Test fun bookWithTheFileFailedLineFitsInEink() = fits(StepId.Book, EmberMode.Eink, file = FileStatus.Failed)
    @Test fun lookFitsInNight() = fits(StepId.Look, EmberMode.Night)
    @Test fun lookFitsInDay() = fits(StepId.Look, EmberMode.Day)
    @Test fun lookFitsInEink() = fits(StepId.Look, EmberMode.Eink)
    @Test fun voiceFitsInNight() = fits(StepId.Voice, EmberMode.Night)
    @Test fun voiceFitsInDay() = fits(StepId.Voice, EmberMode.Day)
    @Test fun voiceFitsInEink() = fits(StepId.Voice, EmberMode.Eink)
    // Sizes known: the Heart and Michael cards put "162 MB" on its own line instead of wrapping it.
    @Test fun voiceWithSizesFitsInNight() = fits(StepId.Voice, EmberMode.Night, withSizes = true)
    @Test fun voiceWithSizesFitsInDay() = fits(StepId.Voice, EmberMode.Day, withSizes = true)
    @Test fun voiceWithSizesFitsInEink() = fits(StepId.Voice, EmberMode.Eink, withSizes = true)
    @Test fun voiceWithTheMobileDataButtonFitsInNight() = fits(StepId.Voice, EmberMode.Night, voiceStatus = VoiceStatus.MobileData(VoiceId.Ava, 120))
    @Test fun voiceWithTheMobileDataButtonFitsInDay() = fits(StepId.Voice, EmberMode.Day, voiceStatus = VoiceStatus.MobileData(VoiceId.Ava, 120))
    @Test fun voiceWithTheMobileDataButtonFitsInEink() = fits(StepId.Voice, EmberMode.Eink, voiceStatus = VoiceStatus.MobileData(VoiceId.Ava, 120))
    @Test fun voiceWithTheMissingVoiceMessageFitsInNight() = fits(StepId.Voice, EmberMode.Night, voiceStatus = VoiceStatus.Failed(VoiceId.Ava), player = NoClipPlayer())
    @Test fun voiceWithTheMissingVoiceMessageFitsInDay() = fits(StepId.Voice, EmberMode.Day, voiceStatus = VoiceStatus.Failed(VoiceId.Ava), player = NoClipPlayer())
    @Test fun voiceWithTheMissingVoiceMessageFitsInEink() = fits(StepId.Voice, EmberMode.Eink, voiceStatus = VoiceStatus.Failed(VoiceId.Ava), player = NoClipPlayer())
    @Test fun planWithEveryPlanFitsInNight() = fits(StepId.Plan, EmberMode.Night)
    @Test fun planWithEveryPlanFitsInDay() = fits(StepId.Plan, EmberMode.Day)
    @Test fun planWithEveryPlanFitsInEink() = fits(StepId.Plan, EmberMode.Eink)
    @Test fun doneFitsInNight() = fits(StepId.Done, EmberMode.Night, pageScrolls = scale > 1.05f)
    @Test fun doneFitsInDay() = fits(StepId.Done, EmberMode.Day, pageScrolls = scale > 1.05f)
    @Test fun doneFitsInEink() = fits(StepId.Done, EmberMode.Eink, pageScrolls = scale > 1.05f)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class StepFitComposeTest : StepFitBase()

/** The same at the largest font scale the rule covers (1.3). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi", fontScale = 1.3f)
class StepFitLargeFontComposeTest : StepFitBase(1.3f)
