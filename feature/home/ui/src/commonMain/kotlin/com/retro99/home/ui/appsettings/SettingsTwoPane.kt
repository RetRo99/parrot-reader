package com.retro99.home.ui.appsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.LocalPageScroll
import com.retro99.base.ui.compose.PageScroll
import com.retro99.base.ui.compose.pageScrolls
import com.retro99.base.ui.compose.siteColumn
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.siteLink
import com.retro99.home.ui.navigation.HomeDestination
import com.retro99.home.ui.navigation.SettingsSection
import com.retro99.home.ui.navigation.settingsAddress
import com.retro99.home.ui.navigation.settingsSection
import com.retro99.home.ui.navigation.settingsTitleRes
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.translations.StringRes
import org.koin.compose.koinInject
import resources.translations.app_settings_version
import resources.translations.settings_app_name
import org.jetbrains.compose.resources.stringResource
import resources.translations.app_settings_title
import resources.translations.settings_back_to_section
import resources.translations.settings_sections_label
import resources.translations.sources_title
import com.retro99.home.ui.navigation.isSyncSourceDetail
import com.retro99.base.ui.compose.clipFill

/** Settings as a section list and a pane: wide web with a mouse, from 840 (design/WEB_WIDE_LAYOUTS_DESIGN.md §1). */
@Composable
fun isSettingsTwoPane(): Boolean =
    LocalWebPointerLayout.current && LocalWindowWidthClass.current == WindowWidthClass.Expanded

private val LIST_WIDTH = 240.dp
private val LIST_GAP = 40.dp
private val PANE_WIDTH = 720.dp
private val RowShape = RoundedCornerShape(50)

/**
 * The two panes: the sticky [SettingsSection] list on the left with [selected] chosen, and the
 * pane with [title] as its heading. A subscreen passes [onBack] ("‹ Reading" over its heading)
 * and scrolls itself in the pane's height; a section's [content] scrolls with the whole window.
 */
@Composable
fun SettingsTwoPane(
    selected: SettingsSection,
    title: String,
    onSelect: (SettingsSection) -> Unit,
    onBack: (() -> Unit)? = null,
    backTitle: String? = null,
    content: @Composable () -> Unit,
) {
    val subscreen = onBack != null
    val scroll = rememberScrollState()
    // A subscreen scrolls itself in the pane: its scroller's wheel and bar belong to the whole page (QA-BUG-3211).
    val pageScroll = remember { PageScroll() }
    Box(Modifier.fillMaxSize().background(Ember.colors.bg).then(if (subscreen) Modifier.pageScrolls { pageScroll.state } else Modifier)) {
      CompositionLocalProvider(LocalPageScroll provides if (subscreen) pageScroll else null) {
        Box(Modifier.fillMaxSize().then(if (subscreen) Modifier else Modifier.verticalScroll(scroll))) {
            Row(
                Modifier.fillMaxWidth().siteColumn().then(if (subscreen) Modifier.fillMaxHeight() else Modifier)
                    .padding(start = 24.dp, end = 24.dp, top = 32.dp),
            ) {
                SectionList(
                    selected = selected,
                    onSelect = onSelect,
                    // Sticky: the list stays put while the window scrolls the pane.
                    modifier = Modifier.width(LIST_WIDTH).offset { IntOffset(0, scroll.value) },
                )
                Spacer(Modifier.width(LIST_GAP))
                // The pane centres in the space beside the list (owner, 2026-11-03).
                Box(Modifier.weight(1f).then(if (subscreen) Modifier.fillMaxHeight() else Modifier), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = PANE_WIDTH).fillMaxWidth()
                            .then(if (subscreen) Modifier.fillMaxHeight() else Modifier.padding(bottom = 24.dp))
                            .semantics { isTraversalGroup = true },
                    ) {
                        // Over the cards, which sit 20 in (EmberGroupCard).
                        if (onBack != null) Box(Modifier.padding(start = 20.dp)) { BackToSection(backTitle ?: stringResource(selected.titleRes), onBack) }
                        Box(Modifier.padding(start = 20.dp)) { PaneHeading(title) }
                        Spacer(Modifier.height(16.dp))
                        if (subscreen) Box(Modifier.weight(1f).fillMaxWidth()) { content() } else content()
                    }
                }
            }
        }
      }
        if (subscreen) pageScroll.state?.let { EmberScrollbar(it) } else EmberScrollbar(scroll)
    }
}

@Composable
private fun SectionList(
    selected: SettingsSection,
    onSelect: (SettingsSection) -> Unit,
    modifier: Modifier,
    buildConfig: BuildConfig = koinInject(),
) {
    val colors = Ember.colors
    val label = stringResource(StringRes.settings_sections_label)
    Column(modifier) {
        Text(
            text = stringResource(StringRes.app_settings_title),
            style = Ember.type.screenTitle.copy(fontSize = 28.sp, lineHeight = 34.sp),
            color = colors.ink,
            modifier = Modifier.padding(start = 14.dp).semantics { heading() },
        )
        Spacer(Modifier.height(16.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            // A list to the web's screen-reader bridge (screen-reader.mjs): Up and Down move between its rows.
            modifier = Modifier.semantics {
                collectionInfo = CollectionInfo(rowCount = SettingsSection.entries.size, columnCount = 1)
                contentDescription = label
            },
        ) {
            SettingsSection.entries.forEach { section ->
                val chosen = section == selected
                val content = when {
                    chosen && Ember.style.isEink -> Color.White
                    chosen -> colors.navActiveContent
                    else -> colors.ink
                }
                Row(
                    Modifier.fillMaxWidth().height(44.dp)
                        .emberFocusRing(RowShape)
                        .clipFill(
                            when {
                                chosen && Ember.style.isEink -> Color.Black
                                chosen -> colors.navActive
                                else -> Color.Transparent
                            },
                            RowShape,
                        )
                        .siteLink(HomeDestination.SettingsSectionPage(section).settingsAddress())
                        .clickable(role = Role.Tab) { if (!chosen) onSelect(section) }
                        .semantics { this.selected = chosen }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(section.icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
                    Text(
                        text = stringResource(section.titleRes),
                        color = content,
                        style = Ember.type.label.copy(fontSize = 15.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.SemiBold),
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 16.dp), thickness = Ember.style.border, color = colors.line)
        // Moved here from the bottom of the one list.
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(StringRes.settings_app_name), style = Ember.type.author.copy(fontSize = 15.sp), color = colors.ink2)
            Text(
                stringResource(StringRes.app_settings_version, buildConfig.versionName, buildConfig.versionCode),
                style = Ember.type.meta.copy(fontSize = 12.sp),
                color = colors.ink2,
            )
        }
    }
}

@Composable
private fun BackToSection(name: String, onBack: () -> Unit) {
    val description = stringResource(StringRes.settings_back_to_section, name)
    Box(
        Modifier.height(40.dp)
            .emberFocusRing(RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onBack)
            .semantics { contentDescription = description }
            .padding(end = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = "‹ $name",
            color = Ember.colors.accentText,
            style = Ember.type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun PaneHeading(title: String) {
    Text(
        text = title,
        style = Ember.type.screenTitle.copy(fontSize = 28.sp, lineHeight = 34.sp),
        color = Ember.colors.ink,
        modifier = Modifier.semantics { heading() },
    )
}

private val SettingsSection.icon
    get() = when (this) {
        SettingsSection.Profile -> Icons.Outlined.Person
        SettingsSection.Appearance -> Icons.Outlined.Palette
        SettingsSection.Reading -> Icons.AutoMirrored.Outlined.MenuBook
        SettingsSection.Library -> Icons.AutoMirrored.Outlined.LibraryBooks
        SettingsSection.Privacy -> Icons.Outlined.PrivacyTip
        SettingsSection.Help -> Icons.AutoMirrored.Outlined.HelpOutline
    }

/** A Settings subscreen [page]: in the pane on wide web when opened in the Settings tab, else as before (inPane false). */
@Composable
fun SettingsSubscreen(
    page: HomeDestination,
    inSettingsTab: Boolean,
    onSelect: (SettingsSection) -> Unit,
    onBackToSection: (SettingsSection) -> Unit,
    fromSources: Boolean = false,
    onBackToSources: () -> Unit = {},
    content: @Composable (inPane: Boolean) -> Unit,
) {
    val section = page.settingsSection
    val title = page.settingsTitleRes
    if (inSettingsTab && section != null && title != null && isSettingsTwoPane()) {
        val backToSources = fromSources && page.isSyncSourceDetail
        SettingsTwoPane(
            section, stringResource(title), onSelect,
            onBack = if (backToSources) onBackToSources else ({ onBackToSection(section) }),
            backTitle = if (backToSources) stringResource(StringRes.sources_title) else null,
        ) { content(true) }
    } else {
        content(false)
    }
}
