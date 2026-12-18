package com.retro99.onboarding.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn as sentenceHeightIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.retro99.onboarding.domain.StarterBooks
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.literataFamily
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.preferences.api.Preferences
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import org.koin.core.parameter.parametersOf
import resources.translations.onboarding_back
import resources.translations.onboarding_tip_cloud_line
import resources.translations.onboarding_tip_cloud_sign_in
import resources.translations.onboarding_tip_got_it
import resources.translations.onboarding_tip_label
import resources.translations.onboarding_tip_not_now
import resources.translations.onboarding_tip_notes_body
import resources.translations.onboarding_tip_notes_done
import resources.translations.onboarding_tip_notes_highlight
import resources.translations.onboarding_preview
import resources.translations.onboarding_tip_tour_home
import resources.translations.onboarding_tip_tour_library
import resources.translations.onboarding_tip_tour_saved
import resources.translations.onboarding_tip_tour_you
import resources.translations.home_tab_home
import resources.translations.home_tab_library
import resources.translations.home_tab_saved
import resources.translations.home_tab_you

/** Opening a tip marks it seen (so the card shows its check); the saved starter book gives the notes tip its sample. */
@KoinViewModel
class TipViewModel(@Provided preferences: Preferences, @InjectedParam tip: StepId) : ViewModel() {
    private val store = OnboardingStore(preferences)
    val variant: Variant? = store.peekTips()?.variant

    init { store.markTipSeen(tip) }
}

/** A tip opened from the library. Back and the main button return there. */
@Composable
fun TipScreen(
    tip: StepId,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TipViewModel = koinViewModel(key = tip.id) { parametersOf(tip) },
) = TipContent(tip, viewModel.variant ?: Variant.Fr, onBack, onSignIn, modifier)

@Composable
fun TipContent(tip: StepId, variant: Variant, onBack: () -> Unit, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().background(Ember.colors.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    EmberButton(stringResource(StringRes.onboarding_back), onBack, Modifier.testTag("tip-back"), style = EmberButtonStyle.Text, compact = true)
                }
                Text(
                    stringResource(StringRes.onboarding_tip_label),
                    color = Ember.colors.ink2, style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1,
                )
                Box(Modifier.weight(1f))
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StepTitle(tipTitle(tip), tip)
                    TipBody(tip, variant)
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (tip == StepId.Cloud) {
                    EmberButton(stringResource(StringRes.onboarding_tip_cloud_sign_in), onSignIn, Modifier.fillMaxWidth().widthIn(max = 560.dp).testTag("tip-main"))
                    EmberButton(stringResource(StringRes.onboarding_tip_not_now), onBack, Modifier.testTag("tip-not-now"), style = EmberButtonStyle.Text)
                } else {
                    EmberButton(stringResource(StringRes.onboarding_tip_got_it), onBack, Modifier.fillMaxWidth().widthIn(max = 560.dp).testTag("tip-main"))
                }
            }
        }
    }
}

@Composable
private fun TipBody(tip: StepId, variant: Variant) {
    when (tip) {
        StepId.Notes -> {
            BodyLine(stringResource(StringRes.onboarding_tip_notes_body))
            TryHighlightPage(variant, sizeSp = 17)
        }
        StepId.Tour -> {
            TourRow(stringResource(StringRes.home_tab_home), stringResource(StringRes.onboarding_tip_tour_home))
            TourRow(stringResource(StringRes.home_tab_library), stringResource(StringRes.onboarding_tip_tour_library))
            TourRow(stringResource(StringRes.home_tab_saved), stringResource(StringRes.onboarding_tip_tour_saved))
            TourRow(stringResource(StringRes.home_tab_you), stringResource(StringRes.onboarding_tip_tour_you))
        }
        else -> {
            BodyLine(stringResource(StringRes.onboarding_tip_cloud_line))
        }
    }
}

@Composable
private fun TourRow(name: String, line: String) {
    OnboardingCard(Modifier.testTag("tour-$name")) {
        Text(name, color = Ember.colors.ink, style = Ember.type.cardTitle.copy(fontSize = 17.sp))
        BodyLine(line)
    }
}

/**
 * The Highlights tip's preview as a try-it: press and hold a sentence to highlight it (a screen reader gets a "Highlight" action).
 * E-ink underlines instead of filling, and nothing moves. Each sentence is a target of at least 44 dp.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TryHighlightPage(variant: Variant, sizeSp: Int) {
    val book = StarterBooks.of(variant)
    val colors = Ember.colors
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    val highlightLabel = stringResource(StringRes.onboarding_tip_notes_highlight)
    OnboardingCard {
        SmallLabel(stringResource(StringRes.onboarding_preview), bold = true)
        Text(book.title, color = colors.ink, style = Ember.type.bookTitle)
        book.text.take(2).forEachIndexed { index, sentence ->
            val on = picked == index
            val styled: AnnotatedString = buildAnnotatedString {
                val style = when {
                    !on -> SpanStyle()
                    Ember.style.isEink -> SpanStyle(textDecoration = TextDecoration.Underline)
                    else -> SpanStyle(background = colors.welcomeHighlight, color = colors.welcomePageInk)
                }
                withStyle(style) { append(sentence) }
            }
            Box(
                Modifier.fillMaxWidth().sentenceHeightIn(min = 44.dp).testTag("tip-sentence-$index")
                    .combinedClickable(onClick = {}, onLongClick = { picked = index })
                    .semantics(mergeDescendants = true) {
                        selected = on
                        customActions = listOf(CustomAccessibilityAction(highlightLabel) { picked = index; true })
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(styled, color = colors.ink, fontFamily = literataFamily(), fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.5f).sp)
            }
        }
    }
    if (picked != null) BodyLine(stringResource(StringRes.onboarding_tip_notes_done), Modifier.testTag("tip-notes-done"))
}
