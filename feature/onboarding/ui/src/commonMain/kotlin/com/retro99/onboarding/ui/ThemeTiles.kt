package com.retro99.onboarding.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.colors
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.StarterBook
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.onboarding_mode_day
import resources.translations.onboarding_mode_eink
import resources.translations.onboarding_mode_group
import resources.translations.onboarding_mode_night
import resources.translations.onboarding_mode_tag_device
import resources.translations.onboarding_mode_tag_system

/**
 * The mode that was picked for the user (the system light or dark setting, or an e-ink screen), kept even after they choose
 * another, so its tile can say so and the way back stays easy to find. Null when [detected] is unknown and the user has
 * already chosen (a screen opened from elsewhere).
 */
internal fun suggestedMode(state: OnboardingState, detected: ModeChoice?): ModeChoice? =
    detected ?: if (state.modeReason == ModeReason.User) null else ModeChoice(state.theme, state.modeReason)

private fun OnboardingTheme.ember(): EmberMode = when (this) {
    OnboardingTheme.Night -> EmberMode.Night
    OnboardingTheme.Day -> EmberMode.Day
    OnboardingTheme.Eink -> EmberMode.Eink
}

/** Variant A of the design: three tall tiles in one row, each a tiny screen in its own mode, picked with the thumb. */
@Composable
internal fun ThemeTiles(selected: OnboardingTheme, suggested: ModeChoice?, onSelect: (OnboardingTheme) -> Unit, modifier: Modifier = Modifier) {
    val group = stringResource(StringRes.onboarding_mode_group)
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Max).selectableGroup().semantics { contentDescription = group }.testTag("theme-tiles"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OnboardingTheme.entries.forEach { theme ->
            ThemeTile(
                theme, theme == selected,
                tag = suggested?.takeIf { it.theme == theme }?.let { if (it.reason == ModeReason.Device) StringRes.onboarding_mode_tag_device else StringRes.onboarding_mode_tag_system },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) { onSelect(theme) }
        }
    }
}

@Composable
private fun ThemeTile(
    theme: OnboardingTheme, selected: Boolean, tag: org.jetbrains.compose.resources.StringResource?,
    modifier: Modifier, onClick: () -> Unit,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(16.dp)
    val mine = theme.ember().colors()
    val shortScreen = isShortScreen()
    val border = when { selected -> colors.accent; eink -> colors.line; else -> colors.chipBorder }
    Column(
        modifier.heightIn(min = 48.dp).clip(shape).background(if (selected && !eink) colors.navActive else colors.surface, shape)
            .border(if (selected && eink) 4.dp else if (selected || eink) 2.dp else 1.dp, border, shape)
            .emberFocusRing(shape)
            .selectable(selected, interactionSource = null, indication = emberIndication(), role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(8.dp).testTag("theme-${theme.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A tiny screen drawn in the tile's own mode (never the current one).
        ThemeSwatch(theme, Modifier.fillMaxWidth().height(if (shortScreen) 48.dp else 64.dp), compact = shortScreen)
        val name: @Composable (Modifier) -> Unit = { m ->
            Text(
                stringResource(
                    when (theme) {
                        OnboardingTheme.Night -> StringRes.onboarding_mode_night
                        OnboardingTheme.Day -> StringRes.onboarding_mode_day
                        OnboardingTheme.Eink -> StringRes.onboarding_mode_eink
                    },
                ),
                color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = m,
            )
        }
        // Never colour alone: the picked tile has a filled ring with a tick, the others an empty ring.
        val mark: @Composable () -> Unit = { CheckRing(selected) }
        // At large text the name takes the whole tile width and the ring goes under it.
        if (isLargeText()) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { name(Modifier); mark() }
        } else {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { name(Modifier.weight(1f)); mark() }
        }
        if (tag != null) Text(stringResource(tag), color = colors.ink2, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun Bar(widthFraction: Float, heightDp: Int, color: androidx.compose.ui.graphics.Color) {
    Box(Modifier.fillMaxWidth(widthFraction).height(heightDp.dp).clipFill(color, RoundedCornerShape(50)))
}

/**
 * The sample page's mini player: cover, title, the clip's progress and a real play button (the compact [ListenPlayCircle]) that plays or
 * pauses the default voice's clip.
 */
@Composable
internal fun MiniPlayer(book: StarterBook, voiceName: String, view: ListenView?, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    Row(modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StarterCover(book, width = 28.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(book.title, color = colors.ink, style = Ember.type.bookTitle.copy(fontSize = 15.sp, lineHeight = 19.sp), maxLines = 1)
            Text(book.author, color = colors.ink2, fontSize = 13.sp, maxLines = 1)
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(Ember.style.progressHeightSmall).background(colors.track)) {
                Box(Modifier.fillMaxWidth((view?.fraction ?: 0f).coerceAtLeast(0.02f)).fillMaxHeight().background(colors.accent))
            }
        }
        ListenPlayCircle(voiceName, view?.status, onToggle)
    }
}

/** A 24dp ring: filled with a tick when [selected], empty otherwise; never colour alone. */
@Composable
internal fun CheckRing(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    Box(
        modifier.size(24.dp).clip(CircleShape).then(
            if (selected) Modifier.background(colors.accent, CircleShape) else Modifier.border(if (Ember.style.isEink) 2.dp else 1.dp, colors.chipBorder, CircleShape),
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(16.dp))
    }
}

/** A tiny screen in [theme]'s own colours: a title bar, text bars and an accent bar. [compact] drops one text bar and some padding. */
@Composable
internal fun ThemeSwatch(theme: OnboardingTheme, modifier: Modifier, compact: Boolean) {
    val mine = theme.ember().colors()
    val eink = theme == OnboardingTheme.Eink
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.clip(shape).background(mine.bg, shape)
            .border(if (eink) 2.dp else 1.dp, if (eink) mine.ink else mine.chipBorder, shape)
            .padding(if (compact) 8.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        Bar(0.6f, 7, mine.ink)
        Bar(0.92f, 5, if (eink) mine.ink else mine.ink2)
        if (!compact) Bar(0.74f, 5, if (eink) mine.ink else mine.ink2)
        Spacer(Modifier.weight(1f))
        Bar(0.58f, 10, mine.accent)
    }
}
