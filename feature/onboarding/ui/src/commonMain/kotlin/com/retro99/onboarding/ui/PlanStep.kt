package com.retro99.onboarding.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.onboarding.domain.PaywallPlan
import com.retro99.onboarding.domain.PaywallPlans
import com.retro99.onboarding.domain.PurchaseState
import com.retro99.onboarding.domain.StepId
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource
import resources.translations.onboarding_plan_error
import resources.translations.onboarding_plan_free
import resources.translations.onboarding_plan_line
import resources.translations.onboarding_plan_price_not_set
import resources.translations.onboarding_plan_selected
import resources.translations.onboarding_step_plan

/** What the `plan` step needs from outside (spec 9): the plans from config and the purchase in flight. */
class PlanHooks(val plans: List<PaywallPlan>, val purchase: StateFlow<PurchaseState>, val onBuy: (String) -> Unit) {
    companion object {
        val None = PlanHooks(PaywallPlans.withFree(emptyList()), MutableStateFlow(PurchaseState.Idle)) {}
    }
}

@Composable
fun PlanStep(plans: List<PaywallPlan>, selectedId: String, onSelect: (String) -> Unit, purchase: PurchaseState) {
    StepZones(
        top = {
            StepTitle(stringResource(StringRes.onboarding_step_plan), StepId.Plan)
            BodyLine(stringResource(StringRes.onboarding_plan_line))
        },
        // What the chosen plan includes is the middle; the plan cards sit right above the main button.
        preview = {
            OnboardingCard(Modifier.fillMaxSize().testTag("plan-included")) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    plans.firstOrNull { it.id == selectedId }?.let { plan ->
                        Text(plan.name, color = Ember.colors.ink, style = Ember.type.cardTitle.copy(fontSize = 17.sp))
                        plan.points.forEach { BodyLine("• $it") }
                    }
                    if (purchase is PurchaseState.Failed) {
                        Text(
                            stringResource(StringRes.onboarding_plan_error), Modifier.testTag("plan-error").semantics { liveRegion = LiveRegionMode.Polite },
                            color = Ember.colors.error, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
        },
        controls = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                plans.forEach { PlanRow(it, it.id == selectedId, enabled = purchase !is PurchaseState.Pending) { onSelect(it.id) } }
            }
        },
    )
}

@Composable
private fun PlanRow(plan: PaywallPlan, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val price = plan.price ?: stringResource(if (PaywallPlans.isFree(plan.id)) StringRes.onboarding_plan_free else StringRes.onboarding_plan_price_not_set)
    val selectedText = stringResource(StringRes.onboarding_plan_selected)
    OnboardingCard(
        padding = 12.dp,
        modifier = Modifier.testTag("plan-${plan.id}").emberFocusRing(shape)
            .border(if (selected) 3.dp else 0.dp, if (selected) Ember.colors.accent else Ember.colors.line, shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, interactionSource = null, indication = emberIndication(), onClick = onClick)
            .semantics { if (selected) stateDescription = selectedText },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(plan.name, color = Ember.colors.ink, style = Ember.type.cardTitle.copy(fontSize = 17.sp))
            Text(price, color = Ember.colors.ink2, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}
