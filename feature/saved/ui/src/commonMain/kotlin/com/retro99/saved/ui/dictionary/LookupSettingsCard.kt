package com.retro99.saved.ui.dictionary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberSwitch
import com.retro99.base.ui.lookup.LookupApp
import com.retro99.base.ui.lookup.LookupChoice
import com.retro99.base.ui.lookup.TextHandoff
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.RoundedCornerShape
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSheetTitle

/** One choice in the "Look up words with" or "Translate with" sheet. */
internal data class LookupOption(
    val key: String,
    val label: String,
    val help: String? = null,
    /** The target's id when this row is an app or site: it gets that app's icon and sits in the apps card. */
    val iconId: String? = null,
    /** What the Settings row shows as the current value; the row's [label] is the action and can be short. */
    val summary: String = label,
)

/** The options the lookup sheet lists: Parrot's dictionary, "ask each time" where the platform has it, then every target. */
internal fun lookupOptions(canAsk: Boolean, targets: List<LookupApp>, parrot: LookupOption, ask: LookupOption): List<LookupOption> =
    listOf(parrot) + (if (canAsk) listOf(ask) else emptyList()) + targets.map {
        val text = lookupRowText(it.app ?: it.label, it.action)
        LookupOption(LookupChoice.Target(it.id).key, text.title, text.subtitle, iconId = it.id, summary = it.label)
    }

/** The choice a stored key shows as: an app that is gone, or one this platform does not list, reads as the platform's default. */
internal fun shownLookupKey(stored: LookupChoice, options: List<LookupOption>): String =
    options.firstOrNull { it.key == stored.key }?.key ?: options.first().key

/** Reader settings, Text tab, under the Dictionary card: where "Look up in..." goes and whether Translate is offered. */
@Composable
fun LookupSettingsCard(settings: LookupSettings = koinInject(), platform: LookupPlatform = koinInject()) {
    val handoff = platform.handoff
    val choice by settings.observeChoice().collectAsState(settings.choice)
    val translateOn by settings.observeTranslateEnabled().collectAsState(settings.translateEnabled)
    val translator by settings.observeWebTranslator().collectAsState(settings.webTranslator)
    var picker by remember { mutableStateOf<Boolean?>(null) } // true: lookup, false: translator
    // Installed apps can change while Settings is open only by leaving it, so read them once per visit.
    val targets = remember { handoff.lookupTargets() }
    val translators = remember { handoff.translators() }
    val parrot = LookupOption(LookupChoice.Parrot.key, stringResource(StringRes.lookup_choice_parrot), stringResource(StringRes.lookup_choice_parrot_help))
    val ask = LookupOption(LookupChoice.Ask.key, stringResource(StringRes.lookup_choice_ask), stringResource(StringRes.lookup_choice_ask_help))
    val options = lookupOptions(handoff.canAsk, targets, parrot, ask)
    val shown = shownLookupKey(choice, options)

    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(StringRes.lookup_settings_title), style = Ember.type.cardTitle, color = Ember.colors.ink, modifier = Modifier.semantics { heading() })
        Text(stringResource(StringRes.lookup_settings_help), color = Ember.colors.ink2, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        ValueRow(stringResource(StringRes.lookup_with), options.first { it.key == shown }.summary) { picker = true }
        if (isWebPlatform()) {
            val site = options.firstOrNull { it.key == shown && it.key != LookupChoice.Parrot.key }?.label ?: targets.first().label
            Text(stringResource(StringRes.lookup_with_web_help, site), color = Ember.colors.ink2, fontSize = 13.sp)
        }
        if (translators.size > 1) {
            val current = translators.firstOrNull { it.id == translator } ?: translators.first()
            ValueRow(stringResource(StringRes.lookup_translate_with), current.label) { picker = false }
        }
        if (handoff.canTranslate) Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .toggleable(translateOn, role = Role.Switch) { settings.translateEnabled = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(stringResource(StringRes.lookup_translate_switch), color = Ember.colors.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(StringRes.lookup_translate_switch_help), color = Ember.colors.ink2, fontSize = 13.sp)
            }
            EmberSwitch(translateOn)
        }
        if (targets.isEmpty() && !handoff.canAsk) Unit
        else if (targets.isEmpty()) Text(stringResource(StringRes.lookup_choice_none_found), color = Ember.colors.ink2, fontSize = 13.sp)
    }

    when (picker) {
        true -> OptionSheet(stringResource(StringRes.lookup_with), options, shown) { settings.choice = LookupChoice.parse(it); picker = null }
        false -> OptionSheet(
            stringResource(StringRes.lookup_translate_with),
            translators.map { LookupOption(it.id, it.label) },
            (translators.firstOrNull { it.id == translator } ?: translators.first()).id,
        ) { settings.webTranslator = it; picker = null }
        null -> Unit
    }
}

@Composable
private fun ValueRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Ember.colors.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(value, color = Ember.colors.ink2, fontSize = 14.sp)
        }
        EmberChevron()
    }
}

@Composable
internal fun OptionSheet(title: String, options: List<LookupOption>, selected: String, onPick: (String) -> Unit) {
    val inParrot = options.filter { it.iconId == null }
    val apps = options.filter { it.iconId != null }
    EmberBottomSheet(onDismiss = { onPick(selected) }) {
        // The title stays put; only the cards scroll.
        EmberSheetTitle(title, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup().padding(bottom = 16.dp)) {
            if (inParrot.isNotEmpty() && apps.isNotEmpty()) EmberSectionHeader(stringResource(StringRes.lookup_group_parrot), topPadding = 8.dp)
            OptionCard(inParrot, selected, onPick)
            if (apps.isNotEmpty()) {
                val web = isWebPlatform()
                EmberSectionHeader(stringResource(if (web) StringRes.lookup_group_sites else StringRes.lookup_group_apps))
                OptionCard(apps, selected, onPick)
                Text(
                    stringResource(if (web) StringRes.lookup_choice_target_help_web else StringRes.lookup_choice_target_help),
                    color = Ember.colors.ink2, fontSize = 13.sp, lineHeight = 19.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun OptionCard(options: List<LookupOption>, selected: String, onPick: (String) -> Unit) {
    if (options.isEmpty()) return
    // The sheet is the card's own colour, so an outline is what makes it read as a card; e-ink's EmberCard already draws its own.
    val edge = if (Ember.style.isEink) Modifier else Modifier.border(1.5.dp, Ember.colors.chipBorder, RoundedCornerShape(20.dp))
    EmberCard(Modifier.padding(horizontal = 20.dp).then(edge), contentPadding = 0.dp) {
        options.forEachIndexed { index, option ->
            if (index > 0) EmberRowDivider()
            OptionRow(option, option.key == selected) { onPick(option.key) }
        }
    }
}

@Composable
private fun OptionRow(option: LookupOption, isSelected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .background(if (isSelected) Ember.colors.surfaceSelected else Color.Transparent)
            .selectable(isSelected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmberRadioMark(isSelected)
        Spacer(Modifier.width(14.dp))
        option.iconId?.let { LookupAppIcon(it, Modifier.size(28.dp)); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(
                option.label, color = if (isSelected) Ember.colors.accentText else Ember.colors.ink, fontSize = 16.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
            )
            option.help?.let { Text(it, color = Ember.colors.ink2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** A 22dp radio: an accent ring, with an accent dot when chosen; the row carries the semantics. */
@Composable
private fun EmberRadioMark(selected: Boolean) {
    val ring = if (selected) Ember.colors.accent else Ember.colors.ink2
    Box(Modifier.size(22.dp).border(2.dp, ring, CircleShape), contentAlignment = Alignment.Center) {
        if (selected) Box(Modifier.size(10.dp).background(Ember.colors.accent, CircleShape))
    }
}
