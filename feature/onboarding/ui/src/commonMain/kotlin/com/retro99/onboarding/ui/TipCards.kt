package com.retro99.onboarding.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.retro99.base.ui.compose.emberFocusRing
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberCard
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTips
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.TipCard
import com.retro99.preferences.api.Preferences
import com.retro99.translations.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import resources.translations.onboarding_tip_cloud_line
import resources.translations.onboarding_tip_cloud_title
import resources.translations.onboarding_tip_notes_line
import resources.translations.onboarding_tip_notes_title
import resources.translations.onboarding_tip_seen
import resources.translations.onboarding_tip_tour_line
import resources.translations.onboarding_tip_tour_title
import resources.translations.onboarding_tips_title

/** The cards Home shows: read from the saved setup when created and each time Home comes back to the front. */
@KoinViewModel
class TipCardsViewModel(@Provided private val preferences: Preferences) : ViewModel() {
    private val _cards = MutableStateFlow(read())
    val cards: StateFlow<List<TipCard>> get() = _cards

    fun refresh() { _cards.value = read() }

    private fun read() = OnboardingTips.cards(OnboardingStore(preferences).peekTips())
}

/** The "Quick tips" block for Home: nothing at all for anyone who did not go through setup. */
@Composable
fun TipCardsSection(onOpenTip: (StepId) -> Unit, modifier: Modifier = Modifier, viewModel: TipCardsViewModel = koinViewModel()) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val cards by viewModel.cards.collectAsState()
    TipCards(cards, onOpenTip, modifier)
}

@Composable
fun TipCards(cards: List<TipCard>, onOpen: (StepId) -> Unit, modifier: Modifier = Modifier) {
    if (cards.isEmpty()) return
    Column(modifier.testTag("tip-cards"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Eyebrow(stringResource(StringRes.onboarding_tips_title))
        cards.forEach { TipCardRow(it, onOpen) }
    }
}

@Composable
private fun TipCardRow(card: TipCard, onOpen: (StepId) -> Unit) {
    val title = tipTitle(card.tip)
    val line = tipLine(card.tip)
    val seen = stringResource(StringRes.onboarding_tip_seen)
    val shape = RoundedCornerShape(20.dp)
    // Not EmberCard's own onClick: that one ripples in E-ink, where there is no motion.
    EmberCard(
        Modifier.testTag("tip-${card.tip.id}").emberFocusRing(shape).clip(shape)
            .clickable(interactionSource = null, indication = emberIndication(), role = Role.Button) { onOpen(card.tip) }
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(title, line, seen.takeIf { card.seen }).joinToString(". ")
            },
        contentPadding = 16.dp,
    ) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Ember.colors.ink, style = Ember.type.cardTitle.copy(fontSize = 17.sp))
                SmallLabel(line)
            }
            if (card.seen) Text("✓", Modifier.testTag("tip-seen-${card.tip.id}").padding(4.dp), color = Ember.colors.accentText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun tipTitle(tip: StepId): String = stringResource(
    when (tip) {
        StepId.Notes -> StringRes.onboarding_tip_notes_title
        StepId.Tour -> StringRes.onboarding_tip_tour_title
        else -> StringRes.onboarding_tip_cloud_title
    },
)

@Composable
private fun tipLine(tip: StepId): String = stringResource(
    when (tip) {
        StepId.Notes -> StringRes.onboarding_tip_notes_line
        StepId.Tour -> StringRes.onboarding_tip_tour_line
        else -> StringRes.onboarding_tip_cloud_line
    },
)
