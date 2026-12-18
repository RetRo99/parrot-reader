package com.retro99.home.ui.appsettings

import com.retro99.base.ui.replay.noSessionReplay
import resources.translations.ask_title
import resources.translations.ask_settings_sub
import resources.translations.ask_settings_off
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import com.retro99.home.ui.navigation.SettingsSection
import com.retro99.home.ui.navigation.BrowserStorage
import com.retro99.home.ui.navigation.LocalHomeFrame
import com.retro99.base.ui.compose.ParrotWebsite
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.InstallDesktop
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import resources.translations.settings_help_centre
import resources.translations.guide_settings_replay
import resources.translations.guide_settings_replay_sub
import resources.translations.guide_settings_reset
import resources.translations.guide_settings_reset_sub
import resources.translations.guide_settings_switch
import resources.translations.guide_settings_switch_sub
import resources.translations.settings_keyboard_shortcuts
import com.retro99.base.ui.compose.LocalGuideSettings
import resources.translations.web_install_button
import resources.translations.web_install_text
import resources.translations.settings_privacy_policy
import resources.translations.web_site_privacy
import resources.translations.settings_storage_may_clear
import resources.translations.settings_storage_note
import resources.translations.settings_terms
import resources.translations.settings_usage_data_subtitle
import resources.translations.settings_usage_data_title
import com.retro99.base.ui.compose.siteLink
import com.retro99.base.ui.compose.PageAddress
import com.retro99.base.ui.platform.isIosPlatform
import com.retro99.base.ui.platform.isWebPlatform
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import com.retro99.base.ui.compose.EmberSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.analytics.api.AppSettingsAnalyticsEvent
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.BoxWithConstraints
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberColors
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberDialogFocus
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.settingStatusSubtitle
import com.retro99.home.ui.navigation.ClearCurrentBookDialog
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.base.ui.compose.colors
import com.retro99.translations.StringRes
import com.retro99.user.api.UserProfile
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.app_settings_clear_current_book
import resources.translations.app_settings_clear_current_book_description
import resources.translations.app_settings_current_book_clear_failed
import resources.translations.app_settings_current_book_cleared
import resources.translations.app_settings_preference_save_failed
import resources.translations.app_settings_profile_active
import resources.translations.app_settings_profile_duplicate_index
import resources.translations.app_settings_profile_operation_failed
import resources.translations.app_settings_theme_day
import resources.translations.app_settings_theme_eink
import resources.translations.app_settings_theme_night
import resources.translations.app_settings_title
import resources.translations.app_settings_version
import resources.translations.settings_app_name
import resources.translations.recap_settings_title
import resources.translations.recap_short_description
import resources.translations.recap_on
import resources.translations.recap_off
import resources.translations.settings_continue_reading_subtitle
import resources.translations.settings_continue_reading_title
import resources.translations.settings_diagnostics_subtitle
import resources.translations.settings_diagnostics_title
import resources.translations.settings_open_last_book_off
import resources.translations.settings_profile_add
import resources.translations.settings_profile_edit_button
import resources.translations.settings_reader_settings_subtitle
import resources.translations.settings_section_appearance
import resources.translations.settings_section_help
import resources.translations.settings_section_library_sync
import resources.translations.settings_section_profile
import resources.translations.settings_section_reading
import resources.translations.settings_status_off
import resources.translations.settings_status_on
import resources.translations.settings_theme_auto
import resources.translations.settings_theme_auto_description
import resources.translations.settings_theme_auto_description_web
import resources.translations.settings_theme_day_description
import resources.translations.settings_theme_eink_description
import resources.translations.settings_theme_night_description
import resources.translations.settings_theme_title
import resources.translations.sources_title
import resources.translations.sources_subtitle
import resources.translations.settings_ios_privacy_status
import resources.translations.settings_external_link
import resources.translations.settings_profile_scope
import resources.translations.settings_scope_device
import resources.translations.settings_scope_browser
import resources.translations.settings_scope_sync
import resources.translations.settings_scope_sync_signed_out
import resources.translations.settings_sources_scope
import resources.translations.settings_privacy_scope_device
import resources.translations.settings_privacy_scope_browser
import resources.translations.settings_open_last_book_on
import resources.translations.settings_continue_reading_off
import resources.translations.settings_ask_profile_scope
import resources.translations.settings_clear_current_book_title_detail
import resources.translations.app_settings_inline_save_failed
import resources.translations.app_settings_open_last_book
import resources.translations.app_settings_reader_settings
import com.retro99.base.ui.compose.clipFill

private val PREVIEW_COVER_COLOR = Color(0xFF3D4A2E)
private val AVATAR_SIZE = 56.dp

@Composable
fun AppSettingsScreen(
    onNavigateToReaderSettings: () -> Unit,
    onNavigateToDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    /** The section an address asked for: wide web shows it in the pane; elsewhere the list scrolls to it. */
    section: SettingsSection? = null,
    onSelectSection: (SettingsSection) -> Unit = {},
    onNavigateToRecaps: () -> Unit = {},
    onNavigateToSources: () -> Unit = {},
    /** Settings is a page inside You: its back arrow. Null where it is a page of its own (wide web's panes). */
    onBack: (() -> Unit)? = null,
    viewModel: AppSettingsViewModel = koinViewModel(),
) {
    BaseScreen(
        modifier = modifier,
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        AppSettingsScreenContent(
            viewState = viewState,
            onNavigateToReaderSettings = onNavigateToReaderSettings,
            onNavigateToDiagnostics = onNavigateToDiagnostics,
            intentDispatcher = intentDispatcher,
            section = section,
            onSelectSection = onSelectSection,
            onNavigateToRecaps = onNavigateToRecaps,
            onNavigateToSources = onNavigateToSources,
            sourcesSummary = com.retro99.home.ui.you.rememberConnectionsSummary(),
            onBack = onBack,
        )
    }
}

@Composable
internal fun AppSettingsScreenContent(
    viewState: AppSettingsViewState,
    onNavigateToReaderSettings: () -> Unit,
    onNavigateToDiagnostics: () -> Unit,
    intentDispatcher: IntentDispatcher<AppSettingsIntent>,
    modifier: Modifier = Modifier,
    buildConfig: BuildConfig = koinInject(),
    section: SettingsSection? = null,
    onSelectSection: (SettingsSection) -> Unit = {},
    onNavigateToRecaps: () -> Unit = {},
    onNavigateToSources: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    sourcesSummary: String? = null,
    /** Opens the keyboard shortcuts list; null hides the row (only the web has one). */
    onShowShortcuts: (() -> Unit)? = LocalHomeFrame.current?.showShortcuts,
    /** Opens the browser's install dialog; null hides the row (only the web, while the browser offers it). */
    onInstallApp: (() -> Unit)? = LocalHomeFrame.current?.installApp(),
    /** The web's note on where books are kept; null off the web. */
    browserStorage: BrowserStorage? = LocalHomeFrame.current?.browserStorage(),
    iosPlatform: Boolean = isIosPlatform(),
) {
    val colors = Ember.colors
    var recapSettingsOpen by remember { mutableStateOf(false) }
    var askSettingsOpen by remember { mutableStateOf(false) }
    var clearCurrentBookOpen by remember { mutableStateOf(false) }
    val clearCurrentBookFocus = remember { FocusRequester() }
    var returnClearBookFocus by remember { mutableStateOf(false) }
    LaunchedEffect(clearCurrentBookOpen) {
        if (!clearCurrentBookOpen && returnClearBookFocus) {
            returnClearBookFocus = false
            if (viewState.hasCurrentlyReadingBook) clearCurrentBookFocus.requestFocus()
        }
    }
    if (askSettingsOpen) com.retro99.reader.ui.ask.AskSettingsSheet(onDismiss = { askSettingsOpen = false })
    if (recapSettingsOpen && viewState.recapsAvailable) {
        com.retro99.reader.ui.recap.RecapSettingsSheet(onDismiss = { recapSettingsOpen = false })
        return
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val currentBookClearedMessage = stringResource(StringRes.app_settings_current_book_cleared)
    val currentBookClearFailedMessage = stringResource(StringRes.app_settings_current_book_clear_failed)
    val profileOperationFailedMessage = stringResource(StringRes.app_settings_profile_operation_failed)
    val preferenceSaveFailedMessage = stringResource(StringRes.app_settings_inline_save_failed)
    val isWeb = isWebPlatform()
    val commonScope = stringResource(if (isWeb) StringRes.settings_scope_browser else StringRes.settings_scope_device)
    val syncedScope = commonScope + " " + stringResource(
        if (viewState.cloudAccountEmail != null) StringRes.settings_scope_sync else StringRes.settings_scope_sync_signed_out,
    )

    // The add dialog, the Edit sheet and the delete dialog cover the snackbar and show the failure themselves.
    LaunchedEffect(
        viewState.showProfileOperationFailedMessage,
        viewState.showAddProfileDialog,
        viewState.selectedProfileForMenu != null,
    ) {
        val dialogVisible = viewState.showAddProfileDialog ||
            viewState.selectedProfileForMenu != null
        if (viewState.showProfileOperationFailedMessage && !dialogVisible) {
            snackbarHostState.showSnackbar(profileOperationFailedMessage)
            intentDispatcher(AppSettingsIntent.OnProfileOperationFailedMessageShown)
        }
    }

    ProfileDialogs(viewState = viewState, intentDispatcher = intentDispatcher)

    val twoPane = isSettingsTwoPane()
    val sectionPages = iosPlatform && LocalWindowWidthClass.current == WindowWidthClass.Compact
    val profileSection = @Composable {
            ProfileCard(viewState = viewState, intentDispatcher = intentDispatcher)
            if (
                viewState.isProfileOperationInProgress &&
                !viewState.showAddProfileDialog &&
                !viewState.showDeleteProfileDialog
            ) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    color = colors.accent,
                    trackColor = colors.track,
                )
            }
            SettingsScope(stringResource(StringRes.settings_profile_scope))
    }
    val appearanceSection = @Composable {
            EmberGroupCard {
                ThemeSelector(
                    selected = viewState.themeMode,
                    onSelected = { themeMode ->
                        intentDispatcher(AppSettingsIntent.OnThemeModeSelected(themeMode))
                    },
                )
            }
            SettingsScope(syncedScope)
    }
    val readingSection = @Composable {
            EmberGroupCard {
                EmberSettingRow(
                    title = stringResource(StringRes.app_settings_reader_settings),
                    subtitle = stringResource(StringRes.settings_reader_settings_subtitle),
                    icon = Icons.Outlined.Tune,
                    onClick = onNavigateToReaderSettings,
                    modifier = Modifier.siteLink(PageAddress.READER_SETTINGS),
                    trailing = { EmberChevron() },
                )
                EmberRowDivider()
                EmberSwitchRow(
                    title = stringResource(StringRes.app_settings_open_last_book),
                    subtitle = settingStatusSubtitle(
                        stringResource(if (viewState.openLastBookOnLaunch) StringRes.settings_status_on else StringRes.settings_status_off),
                        stringResource(if (viewState.openLastBookOnLaunch) StringRes.settings_open_last_book_on else StringRes.settings_open_last_book_off),
                    ),
                    icon = Icons.AutoMirrored.Outlined.MenuBook,
                    checked = viewState.openLastBookOnLaunch,
                    onCheckedChange = { enabled ->
                        intentDispatcher(AppSettingsIntent.OnOpenLastBookToggled(enabled))
                    },
                )
                viewState.failedToggles[AppSettingsAnalyticsEvent.SettingToggle.OpenLastBookOnLaunch]?.let { target ->
                    SettingsRetryMessage(preferenceSaveFailedMessage) {
                        intentDispatcher(AppSettingsIntent.OnOpenLastBookToggled(target))
                    }
                }
                EmberRowDivider()
                EmberSwitchRow(
                    title = stringResource(StringRes.settings_continue_reading_title),
                    subtitle = settingStatusSubtitle(
                        stringResource(if (viewState.showContinueReading) StringRes.settings_status_on else StringRes.settings_status_off),
                        stringResource(if (viewState.showContinueReading) StringRes.settings_continue_reading_subtitle else StringRes.settings_continue_reading_off),
                    ),
                    icon = Icons.Outlined.PlayArrow,
                    checked = viewState.showContinueReading,
                    onCheckedChange = { enabled ->
                        intentDispatcher(AppSettingsIntent.OnShowContinueReadingToggled(enabled))
                    },
                )
                viewState.failedToggles[AppSettingsAnalyticsEvent.SettingToggle.ShowContinueReading]?.let { target ->
                    SettingsRetryMessage(preferenceSaveFailedMessage) {
                        intentDispatcher(AppSettingsIntent.OnShowContinueReadingToggled(target))
                    }
                }
                if (viewState.recapsAvailable) {
                    EmberRowDivider()
                    EmberSettingRow(
                        title = stringResource(StringRes.recap_settings_title),
                        subtitle = settingStatusSubtitle(
                            stringResource(if (viewState.cloudRecapsEnabled) StringRes.recap_on else StringRes.recap_off),
                            stringResource(StringRes.recap_short_description),
                        ),
                        icon = Icons.Outlined.History,
                        onClick = { if (twoPane) onNavigateToRecaps() else recapSettingsOpen = true },
                        trailing = { EmberChevron() },
                    )
                }
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.ask_title),
                    subtitle = settingStatusSubtitle(
                        viewState.askService ?: stringResource(StringRes.ask_settings_off),
                        stringResource(StringRes.ask_settings_sub) + ". " + stringResource(StringRes.settings_ask_profile_scope),
                    ),
                    icon = Icons.Outlined.AutoAwesome,
                    onClick = { askSettingsOpen = true },
                    trailing = { EmberChevron() },
                )
            }
            SettingsScope(syncedScope)
    }
    val librarySection = @Composable {
            EmberGroupCard {
                EmberSettingRow(
                    title = stringResource(StringRes.sources_title),
                    subtitle = sourcesSummary ?: stringResource(StringRes.sources_subtitle),
                    icon = Icons.Outlined.Sync,
                    onClick = onNavigateToSources,
                    modifier = Modifier.siteLink(PageAddress.SERVERS),
                    trailing = { EmberChevron() },
                )
            }
            if (browserStorage != null) {
                val note = stringResource(StringRes.settings_storage_note)
                val mayClear = stringResource(StringRes.settings_storage_may_clear)
                Text(
                    text = if (browserStorage == BrowserStorage.MayBeCleared) "$note $mayClear" else note,
                    style = Ember.type.meta.copy(fontSize = 14.sp),
                    color = colors.ink2,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                )
            } else {
                SettingsScope(stringResource(StringRes.settings_sources_scope))
            }
    }
    val helpSection = @Composable {
        EmberGroupCard(Modifier.testTag("help-rows")) {
            LocalGuideSettings.current?.let { guide ->
                val tipsOn by guide.tipsOn.collectAsState()
                val seen by guide.seen.collectAsState()
                EmberSwitchRow(
                    title = stringResource(StringRes.guide_settings_switch),
                    subtitle = stringResource(StringRes.guide_settings_switch_sub),
                    checked = tipsOn,
                    onCheckedChange = guide::setTipsOn,
                )
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.guide_settings_reset),
                    subtitle = stringResource(StringRes.guide_settings_reset_sub, seen, guide.total),
                    onClick = guide::reset,
                )
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.guide_settings_replay),
                    subtitle = stringResource(StringRes.guide_settings_replay_sub),
                    onClick = guide::replayTour,
                    trailing = { EmberChevron() },
                )
                EmberRowDivider()
            }
            SettingsExternalLink(stringResource(StringRes.settings_help_centre), Icons.AutoMirrored.Outlined.HelpOutline, ParrotWebsite.HELP)
            EmberRowDivider()
            if (onShowShortcuts != null) {
                EmberSettingRow(
                    title = stringResource(StringRes.settings_keyboard_shortcuts),
                    subtitle = null,
                    icon = Icons.Outlined.Keyboard,
                    onClick = onShowShortcuts,
                    trailing = { EmberChevron() },
                )
                EmberRowDivider()
            }
            EmberSettingRow(
                title = stringResource(StringRes.settings_diagnostics_title),
                subtitle = settingStatusSubtitle(
                    stringResource(if (viewState.isLoggingEnabled) StringRes.settings_status_on else StringRes.settings_status_off),
                    stringResource(StringRes.settings_diagnostics_subtitle),
                ),
                icon = Icons.Outlined.Description,
                onClick = onNavigateToDiagnostics,
                modifier = Modifier.siteLink(PageAddress.DIAGNOSTICS),
                trailing = { EmberChevron() },
            )
            EmberRowDivider()
            SettingsExternalLink(stringResource(StringRes.settings_terms), Icons.Outlined.Gavel, ParrotWebsite.TERMS)
            if (onInstallApp != null) {
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.web_install_button),
                    subtitle = stringResource(StringRes.web_install_text),
                    icon = Icons.Outlined.InstallDesktop,
                    onClick = onInstallApp,
                )
            }
        }
    }
    val privacySection = @Composable {
        EmberGroupCard {
            viewState.usageDataSharing?.let { sharing ->
                EmberSwitchRow(
                    title = stringResource(StringRes.settings_usage_data_title),
                    subtitle = stringResource(StringRes.settings_usage_data_subtitle),
                    icon = Icons.Outlined.Insights,
                    checked = sharing,
                    onCheckedChange = { enabled ->
                        intentDispatcher(AppSettingsIntent.OnUsageDataSharingToggled(enabled))
                    },
                )
                viewState.failedUsageDataTarget?.let { target ->
                    SettingsRetryMessage(preferenceSaveFailedMessage) {
                        intentDispatcher(AppSettingsIntent.OnUsageDataSharingToggled(target))
                    }
                }
                EmberRowDivider()
            }
            SettingsExternalLink(stringResource(StringRes.settings_privacy_policy), Icons.Outlined.PrivacyTip, ParrotWebsite.PRIVACY)
        }
        if (viewState.usageDataSharing != null) SettingsScope(
            stringResource(if (isWeb) StringRes.settings_privacy_scope_browser else StringRes.settings_privacy_scope_device),
        )
    }
    val clearSection = @Composable {
        if (viewState.hasCurrentlyReadingBook) {
            EmberGroupCard(Modifier.padding(top = 16.dp)) {
                EmberSettingRow(
                    title = stringResource(StringRes.app_settings_clear_current_book),
                    modifier = Modifier.focusRequester(clearCurrentBookFocus),
                    subtitle = viewState.currentBookTitle?.let { stringResource(StringRes.settings_clear_current_book_title_detail, it) }
                        ?: stringResource(StringRes.app_settings_clear_current_book_description),
                    icon = Icons.Outlined.DeleteSweep,
                    isDestructive = true,
                    onClick = { clearCurrentBookOpen = true },
                )
            }
        }
        if (viewState.showCurrentBookClearFailedMessage) {
            SettingsRetryMessage(currentBookClearFailedMessage) {
                intentDispatcher(AppSettingsIntent.OnClearCurrentBookClicked)
            }
        }
        if (viewState.showCurrentBookClearedMessage) {
            SettingsOutcome(currentBookClearedMessage)
        }
    }
    if (clearCurrentBookOpen) {
        ClearCurrentBookDialog(
            onDismiss = { returnClearBookFocus = true; clearCurrentBookOpen = false },
            onClear = { intentDispatcher(AppSettingsIntent.OnClearCurrentBookClicked) },
            focus = EmberDialogFocus.Title,
        )
    }
    val versionLines = @Composable { versionModifier: Modifier, versionAlignment: Alignment.Horizontal ->
            Column(
                modifier = versionModifier,
                horizontalAlignment = versionAlignment,
            ) {
                Text(
                    text = stringResource(StringRes.settings_app_name),
                    style = Ember.type.author.copy(fontSize = 15.sp),
                    color = colors.ink2,
                )
                Text(
                    text = stringResource(
                        StringRes.app_settings_version,
                        buildConfig.versionName,
                        buildConfig.versionCode,
                    ),
                    style = Ember.type.meta.copy(fontSize = 12.sp),
                    color = colors.ink2,
                )
            }
    }

    val settingsScroll = key(section.takeIf { sectionPages }) { rememberScrollState() }
    // A section's address on one list: scroll once to that section's heading.
    var anchorY by remember(section) { mutableStateOf<Int?>(null) }
    LaunchedEffect(anchorY) { anchorY?.let { settingsScroll.scrollTo(it) } }
    fun Modifier.sectionAnchor(of: SettingsSection): Modifier =
        if (of == section && section != SettingsSection.Profile) onPlaced { if (anchorY == null) anchorY = it.positionInParent().y.toInt() } else this
    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        if (twoPane) {
            val shown = section ?: SettingsSection.Profile
            SettingsTwoPane(
                selected = shown,
                title = stringResource(shown.titleRes),
                onSelect = onSelectSection,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    when (shown) {
                        SettingsSection.Profile -> profileSection()
                        SettingsSection.Appearance -> appearanceSection()
                        SettingsSection.Reading -> {
                            readingSection()
                            clearSection()
                        }
                        SettingsSection.Library -> librarySection()
                        SettingsSection.Privacy -> privacySection()
                        SettingsSection.Help -> helpSection()
                    }
                }
            }
        } else if (sectionPages) {
            Column(Modifier.fillMaxSize().verticalScroll(settingsScroll).padding(bottom = 24.dp)) {
                EmberTopBar(
                    title = stringResource(section?.titleRes ?: StringRes.app_settings_title),
                    onBack = onBack,
                    applyStatusBarInset = false,
                )
                when (section) {
                    null -> {
                        EmberGroupCard {
                            SettingsSection.entries.forEachIndexed { index, item ->
                                if (index > 0) EmberRowDivider()
                                val subtitle = when (item) {
                                    SettingsSection.Library -> sourcesSummary
                                    SettingsSection.Privacy -> viewState.usageDataSharing?.let { enabled ->
                                        val status = stringResource(if (enabled) StringRes.settings_status_on else StringRes.settings_status_off)
                                        stringResource(StringRes.settings_ios_privacy_status, status)
                                    }
                                    else -> null
                                }
                                EmberSettingRow(
                                    title = stringResource(item.titleRes),
                                    subtitle = subtitle,
                                    onClick = {
                                        if (item == SettingsSection.Library) onNavigateToSources() else onSelectSection(item)
                                    },
                                    trailing = { EmberChevron() },
                                )
                            }
                        }
                        versionLines(Modifier.fillMaxWidth().padding(top = 26.dp), Alignment.CenterHorizontally)
                    }
                    SettingsSection.Profile -> profileSection()
                    SettingsSection.Appearance -> appearanceSection()
                    SettingsSection.Reading -> {
                        readingSection()
                        clearSection()
                    }
                    SettingsSection.Library -> librarySection()
                    SettingsSection.Privacy -> privacySection()
                    SettingsSection.Help -> helpSection()
                }
            }
            EmberScrollbar(settingsScroll)
        } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(settingsScroll)
                .padding(bottom = 24.dp)
                // Wide: the scrolling area stays full width, its content centred at the reading-column width.
                .then(if (LocalWindowWidthClass.current != WindowWidthClass.Compact) Modifier.centredMaxWidth(contentMaxWidth) else Modifier),
        ) {
            EmberTopBar(
                title = stringResource(StringRes.app_settings_title),
                onBack = onBack,
                applyStatusBarInset = false,
            )

            EmberSectionHeader(text = stringResource(StringRes.settings_section_profile))
            profileSection()

            EmberSectionHeader(text = stringResource(StringRes.settings_section_appearance), modifier = Modifier.sectionAnchor(SettingsSection.Appearance))
            appearanceSection()

            EmberSectionHeader(text = stringResource(StringRes.settings_section_reading), modifier = Modifier.sectionAnchor(SettingsSection.Reading))
            readingSection()
            clearSection()

            EmberSectionHeader(text = stringResource(StringRes.settings_section_library_sync), modifier = Modifier.sectionAnchor(SettingsSection.Library))
            librarySection()

            EmberSectionHeader(text = stringResource(StringRes.web_site_privacy), modifier = Modifier.sectionAnchor(SettingsSection.Privacy))
            privacySection()

            EmberSectionHeader(text = stringResource(StringRes.settings_section_help), modifier = Modifier.sectionAnchor(SettingsSection.Help))
            helpSection()

            versionLines(Modifier.fillMaxWidth().padding(top = 26.dp), Alignment.CenterHorizontally)
        }
        EmberScrollbar(settingsScroll)
        }

        EmberSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
        )
    }
}

@Composable
private fun SettingsExternalLink(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, address: String) {
    val uriHandler = LocalUriHandler.current
    val externalDescription = stringResource(StringRes.settings_external_link)
    EmberSettingRow(
        title = title,
        subtitle = null,
        icon = icon,
        onClick = { uriHandler.openUri(address) },
        modifier = Modifier.siteLink(address).semantics { stateDescription = externalDescription },
        trailing = {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Ember.colors.ink2, modifier = Modifier.size(18.dp))
        },
    )
}

@Composable
private fun ProfileDialogs(
    viewState: AppSettingsViewState,
    intentDispatcher: IntentDispatcher<AppSettingsIntent>,
) {
    if (viewState.showAddProfileDialog) {
        AddProfileDialog(
            onDismissRequest = {
                intentDispatcher(AppSettingsIntent.OnAddProfileDismissed("dismiss_request"))
            },
            onCancel = {
                intentDispatcher(AppSettingsIntent.OnAddProfileDismissed("cancel_button"))
            },
            onConfirm = { name -> intentDispatcher(AppSettingsIntent.OnAddProfileConfirmed(name)) },
            onNameChanged = { intentDispatcher(AppSettingsIntent.OnProfileNameEdited) },
            showError = viewState.showProfileOperationFailedMessage,
            showDuplicateNameError = viewState.showDuplicateProfileNameError,
            isOperationInProgress = viewState.isProfileOperationInProgress,
        )
    }

    val selectedProfile = viewState.selectedProfileForMenu
    if (selectedProfile != null) {
        ProfileEditSheet(
            profile = selectedProfile,
            canDelete = viewState.canDeleteSelectedProfile,
            showDuplicateNameError = viewState.showDuplicateProfileNameError,
            showError = viewState.showProfileOperationFailedMessage && !viewState.showDeleteProfileDialog,
            isBusy = viewState.isProfileOperationInProgress,
            onSave = { name, colorIndex ->
                intentDispatcher(AppSettingsIntent.OnEditProfileSaved(name, colorIndex))
            },
            onNameChanged = { intentDispatcher(AppSettingsIntent.OnProfileNameEdited) },
            onDelete = { intentDispatcher(AppSettingsIntent.OnDeleteProfileClicked) },
            onDismiss = {
                intentDispatcher(AppSettingsIntent.OnProfileMenuDismissed("dismiss_request"))
            },
        )
    }

    if (viewState.showDeleteProfileDialog && selectedProfile != null) {
        DeleteProfileConfirmationDialog(
            profileName = selectedProfile.name,
            onDismissRequest = {
                intentDispatcher(AppSettingsIntent.OnDeleteProfileDismissed("dismiss_request"))
            },
            onCancel = {
                intentDispatcher(AppSettingsIntent.OnDeleteProfileDismissed("cancel_button"))
            },
            onConfirm = { intentDispatcher(AppSettingsIntent.OnDeleteProfileConfirmed) },
            showError = viewState.showProfileOperationFailedMessage,
            isOperationInProgress = viewState.isProfileOperationInProgress,
        )
    }
}

private val PROFILE_ITEM_WIDTH = 76.dp

private val PROFILE_ITEM_MAX_WIDTH = 190.dp
private val THEME_TILE_GAP = 8.dp

/** What a tile's label needs besides its text: the check mark, its gap and some air. */
private val THEME_TILE_LABEL_EXTRA = 16.dp

/**
 * How many theme tiles go in a row: the most (up to [count]) whose tiles, each at least [tileMinPx] wide with
 * [gapPx] between, fit [availablePx]; one at the least. The last row may be short (3 + 1).
 */
internal fun themeTileColumns(availablePx: Int, tileMinPx: Int, gapPx: Int, count: Int): Int {
    for (columns in count downTo 2) {
        if (columns * tileMinPx + (columns - 1) * gapPx <= availablePx) return columns
    }
    return 1
}
private val PROFILE_ITEM_SPACING = 12.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileCard(
    viewState: AppSettingsViewState,
    intentDispatcher: IntentDispatcher<AppSettingsIntent>,
) {
    val duplicateOrdinals = remember(viewState.userProfiles) {
        duplicateProfileOrdinals(viewState.userProfiles)
    }
    val enabled = !viewState.isProfileOperationInProgress
    val activeProfileId = viewState.activeProfile?.id

    EmberGroupCard {
        // Edit sits beside the avatars, not over them; avatars and Add wrap into more rows, so every profile shows.
        // At large text Edit goes under them instead: the avatars need the width.
        val stackEdit = LocalDensity.current.fontScale > 1.3f
        val avatars: @Composable (Modifier) -> Unit = { flowModifier ->
                FlowRow(
                    modifier = flowModifier
                        // A 4 dp end gap, not 12: it keeps two avatars a row beside Edit on a 320 dp phone.
                        // The start puts the first avatar circle (centred in its wider item) on the rows' 16 dp line.
                        .padding(start = 16.dp - (PROFILE_ITEM_WIDTH - AVATAR_SIZE) / 2, top = 16.dp, bottom = 16.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(PROFILE_ITEM_SPACING),
                    verticalArrangement = Arrangement.spacedBy(PROFILE_ITEM_SPACING),
                ) {
                    viewState.userProfiles.forEach { profile ->
                        key(profile.id) {
                            val isActive = profile.id == activeProfileId
                            ProfileAvatar(
                                profile = profile,
                                duplicateOrdinal = duplicateOrdinals[profile.id],
                                isActive = isActive,
                                enabled = enabled,
                                onClick = {
                                    if (isActive) {
                                        intentDispatcher(AppSettingsIntent.OnProfileLongPressed(profile.id, "active_avatar"))
                                    } else {
                                        intentDispatcher(AppSettingsIntent.OnProfileSelected(profile.id))
                                    }
                                },
                                onLongClick = {
                                    intentDispatcher(AppSettingsIntent.OnProfileLongPressed(profile.id, "long_press"))
                                },
                            )
                        }
                    }
                    AddProfileAvatar(
                        enabled = enabled,
                        onClick = { intentDispatcher(AppSettingsIntent.OnAddProfileClicked) },
                    )
                }
        }
        val edit: @Composable (Modifier) -> Unit = { editModifier ->
            if (activeProfileId != null) {
                EditProfileButton(
                    enabled = enabled,
                    onClick = {
                        intentDispatcher(AppSettingsIntent.OnProfileLongPressed(activeProfileId, "edit_button"))
                    },
                    modifier = editModifier,
                )
            }
        }
        if (stackEdit) {
            Column(modifier = Modifier.fillMaxWidth()) {
                avatars(Modifier.fillMaxWidth())
                edit(Modifier.align(Alignment.End).padding(end = 16.dp, bottom = 16.dp))
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth()) {
                avatars(Modifier.weight(1f))
                edit(Modifier.padding(top = 16.dp, end = 16.dp))
            }
        }
    }
}

@Composable
private fun EditProfileButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .border(style.border, colors.chipBorder, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = colors.accentText,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(StringRes.settings_profile_edit_button),
            style = Ember.type.label.copy(fontSize = 14.sp),
            color = colors.accentText,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProfileAvatar(
    profile: UserProfile,
    duplicateOrdinal: Int?,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = Ember.colors
    val activeLabel = stringResource(StringRes.app_settings_profile_active)
    val editLabel = stringResource(StringRes.settings_profile_edit_button)

    Column(
        modifier = Modifier
            .widthIn(min = PROFILE_ITEM_WIDTH, max = PROFILE_ITEM_MAX_WIDTH)
            .width(IntrinsicSize.Max)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClickLabel = editLabel, // TalkBack: "double tap and hold to Edit"
                onLongClick = onLongClick,
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size(AVATAR_SIZE)) {
            Box(
                modifier = Modifier
                    .size(AVATAR_SIZE)
                    .clipFill(profileAvatarColor(profile.avatarId), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = profile.name.firstOrNull()?.uppercase().orEmpty(),
                    style = Ember.type.cardTitle.copy(fontSize = 22.sp),
                    color = ProfileAvatarContentColor,
                    modifier = Modifier.noSessionReplay().clearAndSetSemantics {}, // initial of the name read below it
                )
            }
            if (isActive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .size(22.dp)
                        .border(2.dp, colors.surface, CircleShape)
                        .padding(2.dp)
                        .background(colors.accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = activeLabel,
                        modifier = Modifier.size(12.dp),
                        tint = colors.onAccent,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = profile.name,
            style = Ember.type.meta.copy(
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            ),
            color = if (isActive) colors.ink else colors.ink2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        duplicateOrdinal?.let { ordinal ->
            Text(
                text = stringResource(StringRes.app_settings_profile_duplicate_index, ordinal),
                style = Ember.type.meta.copy(fontSize = 11.sp),
                color = colors.ink2,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AddProfileAvatar(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val label = stringResource(StringRes.settings_profile_add)

    Column(
        modifier = modifier
            .width(76.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(AVATAR_SIZE)
                .drawBehind {
                    drawCircle(
                        color = colors.ink2,
                        style = Stroke(
                            width = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                        ),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = null, // the label below names the button
                modifier = Modifier.size(22.dp),
                tint = colors.ink2,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            style = Ember.type.meta,
            color = colors.ink2,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** Four preview tiles (Night, Day, E-ink, Auto) with a description of the selected one. */
@Composable
private fun ThemeSelector(
    selected: ThemeMode,
    onSelected: (ThemeMode) -> Unit,
) {
    val colors = Ember.colors
    val tiles = listOf(ThemeMode.Night, ThemeMode.Day, ThemeMode.Eink, ThemeMode.System)

    Column(modifier = Modifier.padding(16.dp)) {
        Text(
            text = stringResource(StringRes.settings_theme_title),
            style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
            color = colors.ink,
        )
        // As many to a row as the width holds: four on a phone at normal text, fewer as labels grow.
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val labelStyle = Ember.type.meta.copy(fontWeight = FontWeight.Bold)
        val labels = tiles.map { stringResource(it.labelRes()) }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            val perRow = remember(labels, maxWidth, density, labelStyle) {
                val labelPx = labels.maxOf { measurer.measure(it, labelStyle, maxLines = 1, softWrap = false, density = density).size.width }
                with(density) {
                    themeTileColumns(
                        availablePx = maxWidth.roundToPx(),
                        tileMinPx = labelPx + (THEME_TILE_LABEL_EXTRA).roundToPx(),
                        gapPx = THEME_TILE_GAP.roundToPx(),
                        count = tiles.size,
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                tiles.chunked(perRow).forEach { rowTiles ->
                    Row(horizontalArrangement = Arrangement.spacedBy(THEME_TILE_GAP)) {
                        rowTiles.forEach { themeMode ->
                            ThemeTile(
                                themeMode = themeMode,
                                selected = themeMode == selected,
                                onClick = { onSelected(themeMode) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(perRow - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Text(
            text = stringResource(selected.descriptionRes()),
            style = Ember.type.meta,
            color = colors.ink2,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun ThemeTile(
    themeMode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style
    val shape = RoundedCornerShape(14.dp)
    val borderWidth = when {
        selected && style.isEink -> 4.dp
        selected -> 2.5.dp
        style.isEink -> style.border
        else -> 1.dp
    }
    val borderColor = if (selected) colors.accent else colors.line

    Column(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .clip(shape)
                .border(borderWidth, borderColor, shape)
                .drawBehind { drawThemePreview(themeMode) },
        )
        Row(
            modifier = Modifier.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = colors.ink,
                )
                Spacer(modifier = Modifier.width(2.dp))
            }
            Text(
                text = stringResource(themeMode.labelRes()),
                style = Ember.type.meta.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                ),
                color = if (selected) colors.ink else colors.ink2,
            )
        }
    }
}

private fun ThemeMode.labelRes(): StringResource = when (this) {
    ThemeMode.Night -> StringRes.app_settings_theme_night
    ThemeMode.Day -> StringRes.app_settings_theme_day
    ThemeMode.Eink -> StringRes.app_settings_theme_eink
    ThemeMode.System -> StringRes.settings_theme_auto
}

private fun ThemeMode.descriptionRes(): StringResource = when (this) {
    ThemeMode.Night -> StringRes.settings_theme_night_description
    ThemeMode.Day -> StringRes.settings_theme_day_description
    ThemeMode.Eink -> StringRes.settings_theme_eink_description
    ThemeMode.System -> if (isWebPlatform()) StringRes.settings_theme_auto_description_web else StringRes.settings_theme_auto_description
}

/** Draws a tiny library screen in the previewed theme. Auto splits Day and Night diagonally. */
private fun DrawScope.drawThemePreview(themeMode: ThemeMode) {
    when (themeMode) {
        ThemeMode.Night -> drawLibraryPreview(EmberMode.Night.colors())
        ThemeMode.Day -> drawLibraryPreview(EmberMode.Day.colors())
        ThemeMode.Eink -> drawLibraryPreview(EmberMode.Eink.colors())
        ThemeMode.System -> {
            drawLibraryPreview(EmberMode.Day.colors())
            val night = Path().apply {
                moveTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            clipPath(night) { drawLibraryPreview(EmberMode.Night.colors()) }
        }
    }
}

private fun DrawScope.drawLibraryPreview(colors: EmberColors) {
    val w = size.width
    val h = size.height
    val eink = colors.accent == Color.Black
    if (isWebPlatform()) {
        // The web renderer can skip a full rectangular fill inside the first clipped preview.
        drawRoundRect(color = colors.bg, cornerRadius = CornerRadius(1f))
    } else {
        drawRect(color = colors.bg)
    }

    // Title bar
    drawRoundRect(
        color = colors.ink,
        topLeft = Offset(w * 0.14f, h * 0.13f),
        size = Size(w * 0.38f, h * 0.08f),
        cornerRadius = CornerRadius(h * 0.04f),
    )
    // Cover
    val coverTopLeft = Offset(w * 0.14f, h * 0.30f)
    val coverSize = Size(w * 0.24f, h * 0.36f)
    if (eink) {
        drawRoundRect(color = colors.bg, topLeft = coverTopLeft, size = coverSize, cornerRadius = CornerRadius(4f))
        drawRoundRect(
            color = colors.ink,
            topLeft = coverTopLeft,
            size = coverSize,
            cornerRadius = CornerRadius(4f),
            style = Stroke(width = 3f),
        )
    } else {
        drawRoundRect(color = PREVIEW_COVER_COLOR, topLeft = coverTopLeft, size = coverSize, cornerRadius = CornerRadius(4f))
    }
    // Text lines beside the cover
    drawRoundRect(
        color = colors.ink,
        topLeft = Offset(w * 0.44f, h * 0.31f),
        size = Size(w * 0.42f, h * 0.06f),
        cornerRadius = CornerRadius(h * 0.03f),
    )
    drawRoundRect(
        color = colors.ink2,
        topLeft = Offset(w * 0.44f, h * 0.43f),
        size = Size(w * 0.28f, h * 0.05f),
        cornerRadius = CornerRadius(h * 0.025f),
    )
    drawRoundRect(
        color = colors.accent,
        topLeft = Offset(w * 0.44f, h * 0.55f),
        size = Size(w * 0.34f, h * 0.05f),
        cornerRadius = CornerRadius(h * 0.025f),
    )
    // List rows
    drawRoundRect(
        color = colors.ink2.copy(alpha = 0.7f),
        topLeft = Offset(w * 0.14f, h * 0.76f),
        size = Size(w * 0.72f, h * 0.05f),
        cornerRadius = CornerRadius(h * 0.025f),
    )
    drawRoundRect(
        color = colors.ink2.copy(alpha = 0.5f),
        topLeft = Offset(w * 0.14f, h * 0.86f),
        size = Size(w * 0.5f, h * 0.05f),
        cornerRadius = CornerRadius(h * 0.025f),
    )
}
