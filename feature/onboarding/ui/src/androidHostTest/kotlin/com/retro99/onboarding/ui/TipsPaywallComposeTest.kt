package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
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
import com.retro99.onboarding.domain.TipCard
import com.retro99.onboarding.domain.Variant
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class CountingIndication : IndicationNodeFactory {
    var created = 0
    override fun create(interactionSource: InteractionSource): DelegatableNode {
        created++
        return object : Modifier.Node(), DrawModifierNode {
            override fun ContentDrawScope.draw() = drawContent()
        }
    }
    override fun equals(other: Any?) = other === this
    override fun hashCode() = System.identityHashCode(this)
}

/** Tip cards, the tip screens and the paywall `plan` step on a 360x640 phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class TipsPaywallComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val plus = PaywallPlan("plus", "Parrot Plus")

    private fun paywallController(): OnboardingController = OnboardingController(
        store = OnboardingStore(InMemoryPreferences()),
        defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install" }, { Variant.Fr }),
        flags = InMemoryOnboardingFlags(PaywallConfig(enabled = true, plans = listOf(plus))),
        voiceSizeMb = { 0 },
        emit = {},
    ).also { it.start(); it.go(StepId.Plan) }

    private fun showPlan(controller: OnboardingController, purchase: MutableStateFlow<PurchaseState>, bought: MutableList<String> = mutableListOf(), mode: EmberMode = EmberMode.Night) =
        compose.setContent {
            ParrotTheme(mode) {
                OnboardingContent(
                    controller, onMode = controller::setMode, onOpenLibrary = {},
                    plan = PlanHooks(PaywallPlans.withFree(listOf(plus)), purchase) { bought += it },
                    bookStep = { _, _ -> },
                )
            }
        }

    @Test
    fun seenTipCardsShowACheckAndUnseenDoNot() {
        compose.setContent { ParrotTheme(EmberMode.Day) { TipCards(listOf(TipCard(StepId.Notes, true), TipCard(StepId.Tour, false), TipCard(StepId.Cloud, false)), onOpen = {}) } }
        compose.onNodeWithText("Highlights and notes").assertIsDisplayed()
        compose.onNodeWithTag("tip-seen-notes", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("tip-seen-tour", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun noCardsShowsNothing() {
        compose.setContent { ParrotTheme(EmberMode.Day) { TipCards(emptyList(), onOpen = {}) } }
        compose.onNodeWithTag("tip-cards").assertDoesNotExist()
        compose.onNodeWithText("Quick tips").assertDoesNotExist()
    }

    @Test
    fun tappingACardOpensThatTip() {
        val opened = mutableListOf<StepId>()
        compose.setContent { ParrotTheme(EmberMode.Day) { TipCards(listOf(TipCard(StepId.Notes, false), TipCard(StepId.Tour, false)), onOpen = { opened += it }) } }
        compose.onNodeWithTag("tip-tour").performClick()
        assertEquals(listOf(StepId.Tour), opened)
    }

    @Test
    fun theHighlightsTipShowsQuickTipAndGotItReturns() {
        var back = 0
        compose.setContent { ParrotTheme(EmberMode.Day) { TipContent(StepId.Notes, Variant.Fr, onBack = { back++ }, onSignIn = {}) } }
        compose.onNodeWithText("Quick tip").assertIsDisplayed()
        compose.onNodeWithText("Highlights and notes").assertIsDisplayed()
        compose.onNodeWithText("Skip setup").assertDoesNotExist()
        compose.onNodeWithTag("tip-main").performClick()
        compose.onNodeWithTag("tip-back").performClick()
        assertEquals(2, back)
    }

    @Test
    fun theTourNamesTheAppsTabs() {
        compose.setContent { ParrotTheme(EmberMode.Day) { TipContent(StepId.Tour, Variant.Fr, onBack = {}, onSignIn = {}) } }
        listOf("Home", "Library", "Saved", "You").forEach { compose.onNodeWithTag("tour-$it").performScrollTo().assertIsDisplayed() }
    }

    @Test
    fun theCloudTipSignsInOrReturnsOnNotNow() {
        var back = 0
        var signIn = 0
        compose.setContent { ParrotTheme(EmberMode.Day) { TipContent(StepId.Cloud, Variant.Fr, onBack = { back++ }, onSignIn = { signIn++ }) } }
        compose.onNodeWithTag("tip-main").performClick()
        compose.onNodeWithTag("tip-not-now").performClick()
        assertEquals(1, signIn)
        assertEquals(1, back)
    }

    @Test
    fun theTipStaysUsableAt200PercentFontScale() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ParrotTheme(EmberMode.Day) { TipContent(StepId.Notes, Variant.Fr, onBack = {}, onSignIn = {}) }
            }
        }
        compose.onNodeWithTag("tip-main").assertIsDisplayed()
        compose.onNodeWithTag("tip-back").assertIsDisplayed()
    }

    @Test
    fun einkTipCardsAndPlanRowsMakeNoIndication() {
        val probe = CountingIndication()
        compose.setContent {
            ParrotTheme(EmberMode.Eink) {
                CompositionLocalProvider(LocalIndication provides probe) {
                    androidx.compose.foundation.layout.Column {
                        TipCards(listOf(TipCard(StepId.Notes, false)), onOpen = {})
                        PlanStep(PaywallPlans.withFree(listOf(plus)), "free", onSelect = {}, purchase = PurchaseState.Idle)
                    }
                }
            }
        }
        compose.onNodeWithTag("tip-notes").performClick()
        compose.onNodeWithTag("plan-plus").performClick()
        compose.waitForIdle()
        assertEquals(0, probe.created)
    }

    @Test
    fun theProbeSeesTheCardsInDay() {
        val probe = CountingIndication()
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalIndication provides probe) {
                    androidx.compose.foundation.layout.Column {
                        TipCards(listOf(TipCard(StepId.Notes, false)), onOpen = {})
                        PlanStep(PaywallPlans.withFree(listOf(plus)), "free", onSelect = {}, purchase = PurchaseState.Idle)
                    }
                }
            }
        }
        compose.onNodeWithTag("tip-notes").performClick()
        compose.onNodeWithTag("plan-plus").performClick()
        compose.waitForIdle()
        assertTrue("the probe must see the rows in Day or the E-ink result proves nothing", probe.created >= 2)
    }

    @Test
    fun theFreePlanContinuesAndNotNowPicksFree() {
        val c = paywallController()
        showPlan(c, MutableStateFlow(PurchaseState.Idle))
        compose.onNodeWithText("Your plan").assertIsDisplayed()
        compose.onNodeWithText("Price not set").assertIsDisplayed()
        compose.onNodeWithTag("plan-not-now").performClick()
        assertEquals("free", c.state.value.plan)
        assertEquals(StepId.Done, c.state.value.stepId)
    }

    @Test
    fun aPaidPlanCallsThePurchaseHookNotTheFlow() {
        val c = paywallController()
        val bought = mutableListOf<String>()
        showPlan(c, MutableStateFlow(PurchaseState.Idle), bought)
        compose.onNodeWithTag("plan-plus").performClick()
        compose.onNodeWithText("Get Parrot Plus").assertIsDisplayed()
        compose.onNodeWithTag("onboarding-main").performClick()
        assertEquals(listOf("plus"), bought)
        assertEquals(StepId.Plan, c.state.value.stepId)
    }

    @Test
    fun pendingDisablesTheMainButtonAndShowsProgress() {
        showPlan(paywallController(), MutableStateFlow(PurchaseState.Pending("plus")))
        compose.onNodeWithText("Working…").assertIsDisplayed()
        compose.onNodeWithTag("onboarding-main").assertIsNotEnabled()
        compose.onNodeWithTag("onboarding-skip").assertIsNotEnabled()
    }

    @Test
    fun aRejectionShowsAnInlineErrorAndKeepsTheButtonUsable() {
        val c = paywallController()
        showPlan(c, MutableStateFlow(PurchaseState.Failed("plus")))
        compose.onNodeWithTag("plan-error").assertIsDisplayed()
        compose.onNodeWithTag("onboarding-main").assertIsEnabled()
        compose.onNodeWithTag("onboarding-skip").assertIsEnabled()
        assertEquals(StepId.Plan, c.state.value.stepId)
    }

    @Test
    fun cancellingShowsNoError() {
        showPlan(paywallController(), MutableStateFlow(PurchaseState.Idle))
        compose.onNodeWithTag("plan-error").assertDoesNotExist()
    }

    @Test
    fun theSkipRouteLandsOnPlanThenTheLibrary() {
        val c = paywallController().also { it.go(StepId.Welcome) }
        showPlan(c, MutableStateFlow(PurchaseState.Idle))
        compose.onNodeWithText("Skip setup").performClick()
        compose.onNodeWithText("Skip", substring = false).performClick()
        compose.onNodeWithText("Your plan").assertIsDisplayed()
        compose.onNodeWithTag("onboarding-main").performClick()
        assertEquals(StepId.Home, c.state.value.stepId)
        assertTrue(c.state.value.finished)
    }

    @Test
    fun thePlanStepFitsAt200PercentFontScale() {
        val c = paywallController()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ParrotTheme(EmberMode.Night) {
                    OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, plan = PlanHooks(PaywallPlans.withFree(listOf(plus)), MutableStateFlow(PurchaseState.Idle)) {}, bookStep = { _, _ -> })
                }
            }
        }
        compose.onNodeWithTag("onboarding-main").assertIsDisplayed()
        compose.onNodeWithTag("plan-plus").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun leavingPlanWhilePendingLeavesContinueEnabledOnTheNextStep() {
        val c = paywallController()
        showPlan(c, MutableStateFlow(PurchaseState.Pending("plus")))
        compose.onNodeWithTag("onboarding-main").assertIsNotEnabled()
        compose.runOnIdle { c.go(StepId.Look) }
        compose.onNodeWithTag("onboarding-main").assertIsEnabled()
    }
}
