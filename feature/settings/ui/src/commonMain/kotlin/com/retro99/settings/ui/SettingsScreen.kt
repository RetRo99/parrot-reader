package com.retro99.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import com.retro99.base.ui.compose.EmberSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.BoxWithConstraints
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.widthClassFor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.reader.domain.model.ReadAloudSettingsRequest
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.settings.ui.model.toDomainModel
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.dialogs.FileKitType
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.general_close
import resources.translations.reader_overlay_display
import resources.translations.reader_tab_listen
import resources.translations.reader_tab_words
import resources.translations.reader_tab_controls
import resources.translations.reader_tab_page
import resources.translations.reader_tab_progress
import resources.translations.reader_tab_read_aloud
import resources.translations.reader_tab_text
import resources.translations.settings_changed
import resources.translations.settings_retry
import resources.translations.settings_save_failed
import resources.translations.settings_undo

/** Share of the screen height used by the live preview at the top. */
private const val PREVIEW_WEIGHT = 0.4f

/** Widest the tabbed panel gets beside the preview on Expanded windows. */
private val READER_PANEL_MAX_WIDTH = 560.dp

/** Remembers the last tab across openings of the sheet within one app run. */
private object ReaderSettingsTabMemory {
    var lastTab: ReaderSettingsTab = ReaderSettingsTab.TEXT
}

/**
 * Reader settings sheet: five tabs (Text, Page, Progress, Controls, Read aloud). The book page
 * stays visible above the sheet and updates live, so the sheet has no preview of its own.
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    preview: @Composable (
        settings: ReaderSettingsDomainModel,
        showReadAloudHighlight: Boolean,
        modifier: Modifier,
    ) -> Unit = { _, _, _ -> },
    /** False in wide web Settings' pane, which draws the heading itself. */
    showTitle: Boolean = true,
    pageTitle: String = stringResource(StringRes.reader_overlay_display),
    viewModel: SettingsViewModel = koinViewModel(),
) {
    BaseScreen(
        modifier = modifier,
        viewModel = viewModel,
    ) { viewState, intentDispatcher ->
        val fontPickerLauncher = rememberFilePickerLauncher(
            type = FileKitType.File(extensions = listOf("ttf", "otf", "woff", "woff2")),
        ) { file ->
            if (file == null) {
                intentDispatcher(SettingsIntent.OnCustomFontImportCancelled)
            } else {
                intentDispatcher(SettingsIntent.OnCustomFontSelected(file))
            }
        }

        SettingsScreenContent(
            viewState = viewState,
            intentDispatcher = intentDispatcher,
            onClose = onClose,
            preview = preview,
            showTitle = showTitle,
            pageTitle = pageTitle,
            onImportFont = { fontPickerLauncher.launch() },
            modifier = modifier,
        )
    }
}

@Composable
internal fun SettingsScreenContent(
    viewState: SettingsViewState,
    intentDispatcher: IntentDispatcher<SettingsIntent>,
    onClose: (() -> Unit)?,
    preview: @Composable (
        settings: ReaderSettingsDomainModel,
        showReadAloudHighlight: Boolean,
        modifier: Modifier,
    ) -> Unit,
    showTitle: Boolean,
    pageTitle: String,
    onImportFont: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val snackbarHostState = remember { SnackbarHostState() }
    val undoMessage = stringResource(StringRes.settings_changed)
    val undoLabel = stringResource(StringRes.settings_undo)
    val saveFailureMessage = stringResource(StringRes.settings_save_failed)
    val retryLabel = stringResource(StringRes.settings_retry)
    var selectedTab by remember {
        // The Listening sheet's one-time line asks for Read aloud once.
        val tab = if (ReadAloudSettingsRequest.pending) ReaderSettingsTab.READ_ALOUD else ReaderSettingsTabMemory.lastTab
        ReadAloudSettingsRequest.pending = false
        mutableStateOf(tab)
    }
    LaunchedEffect(viewState.undoRequestId) {
        if (viewState.undoReaderSettings != null) {
            val result = snackbarHostState.showSnackbar(
                message = undoMessage,
                actionLabel = undoLabel,
                duration = SnackbarDuration.Short,
            )
            when (result) {
                SnackbarResult.ActionPerformed ->
                    intentDispatcher(SettingsIntent.OnUndoSettingsChange)

                SnackbarResult.Dismissed ->
                    intentDispatcher(SettingsIntent.OnDismissSettingsUndo)
            }
        }
    }

    LaunchedEffect(viewState.settingSaveFailureRequestId) {
        if (viewState.settingSaveFailureRequestId != null) {
            val result = snackbarHostState.showSnackbar(
                message = saveFailureMessage,
                actionLabel = retryLabel,
                duration = SnackbarDuration.Indefinite,
            )
            when (result) {
                SnackbarResult.ActionPerformed ->
                    intentDispatcher(SettingsIntent.OnRetrySettingsSave)

                SnackbarResult.Dismissed ->
                    intentDispatcher(SettingsIntent.OnDismissSettingsSaveFailure)
            }
        }
    }

    // Wide web with a mouse: every Controls setting is for touch or a phone's buttons; a click turns pages as the < > buttons do.
    val webPointer = LocalWebPointerLayout.current
    val tabs = listOf(
        ReaderSettingsTab.TEXT to stringResource(StringRes.reader_tab_text),
        ReaderSettingsTab.PAGE to stringResource(StringRes.reader_tab_page),
        ReaderSettingsTab.READ_ALOUD to stringResource(StringRes.reader_tab_listen),
        ReaderSettingsTab.WORDS to stringResource(StringRes.reader_tab_words),
    )

    val previewPane = @Composable { paneModifier: Modifier ->
        // Live preview of the sample page; not interactive.
        Box(modifier = paneModifier) {
            preview(
                viewState.readerSettings.toDomainModel(),
                selectedTab == ReaderSettingsTab.READ_ALOUD,
                Modifier.fillMaxSize(),
            )
        }
    }

    val tabContent = @Composable { tab: ReaderSettingsTab ->
        when (tab) {
            ReaderSettingsTab.TEXT -> TextTab(
                viewState = viewState,
                intentDispatcher = intentDispatcher,
                onAddFont = onImportFont,
            )

            // Progress and Controls follow the page settings under their own headings.
            ReaderSettingsTab.PAGE -> {
                PageTab(viewState, intentDispatcher)
                TabSectionHeading(stringResource(StringRes.reader_tab_progress))
                ProgressTab(viewState, intentDispatcher)
                // Wide web with a mouse: every Controls setting is for touch or a phone's buttons.
                if (!webPointer) {
                    TabSectionHeading(stringResource(StringRes.reader_tab_controls))
                    ControlsTab(viewState, intentDispatcher)
                }
            }
            ReaderSettingsTab.READ_ALOUD -> ReadAloudTab(viewState, intentDispatcher)
            ReaderSettingsTab.WORDS -> WordsTab()
        }
    }

    val panel = @Composable { panelModifier: Modifier ->
        Column(
            modifier = panelModifier
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                // Wide web with a mouse: a page of cards on the background.
                .background(if (webPointer) colors.bg else colors.surface)
                .then(
                    if (Ember.style.isEink) {
                        Modifier.border(2.dp, colors.line, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    } else {
                        Modifier
                    },
                ),
        ) {
        if (showTitle) Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = pageTitle,
                style = Ember.type.screenTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
                color = colors.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (onClose != null) {
                val closeLabel = stringResource(StringRes.general_close)
                EmberTooltip(closeLabel) {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = closeLabel,
                            tint = colors.ink,
                        )
                    }
                }
            }
        }

        // Wide web with a mouse: no tabs. The sections follow each other in one scroll, each a
        // heading over a card, as Settings' own sections are.
        if (webPointer) {
            val pageScroll = rememberScrollState()
            val readAloudSection = remember { BringIntoViewRequester() }
            // The Listening sheet's one-time line asks for Read aloud: scroll to it.
            LaunchedEffect(Unit) { if (selectedTab == ReaderSettingsTab.READ_ALOUD) readAloudSection.bringIntoView() }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(pageScroll).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    tabs.forEach { (tab, label) ->
                        Text(
                            label,
                            style = Ember.type.section,
                            color = colors.ink,
                            modifier = Modifier
                                .padding(start = 20.dp, top = 16.dp)
                                .then(if (tab == ReaderSettingsTab.READ_ALOUD) Modifier.bringIntoViewRequester(readAloudSection) else Modifier)
                                .semantics { heading() },
                        )
                        EmberGroupCard { InCardTabContent { tabContent(tab) } }
                    }
                }
                EmberScrollbar(pageScroll)
            }
        } else ReaderTabRow(
            tabs = tabs,
            selected = selectedTab,
            onSelected = { tab ->
                selectedTab = tab
                ReaderSettingsTabMemory.lastTab = tab
            },
        )

        if (!webPointer) key(selectedTab) {
            val tabScroll = rememberScrollState()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(tabScroll),
                ) {
                    tabContent(selectedTab)
                }
                EmberScrollbar(tabScroll)
            }
        }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        // Wide web decides on the space it is given (Settings' 720 pane); elsewhere on the window, as before.
        when (if (LocalWebPointerLayout.current) widthClassFor(maxWidth) else LocalWindowWidthClass.current) {
            WindowWidthClass.Compact -> Column(modifier = Modifier.fillMaxSize()) {
                previewPane(Modifier.weight(PREVIEW_WEIGHT).fillMaxWidth())
                panel(Modifier.weight(1f - PREVIEW_WEIGHT).fillMaxWidth())
            }
            // Stacked as on phones, the panel centred at the reading-column width.
            WindowWidthClass.Medium -> Column(modifier = Modifier.fillMaxSize()) {
                // In wide web Settings' pane (no title of its own) the page lines up with the pane's heading and cards, 20 in.
                previewPane(Modifier.weight(PREVIEW_WEIGHT).fillMaxWidth().then(if (showTitle) Modifier else Modifier.padding(horizontal = 20.dp)))
                panel(Modifier.weight(1f - PREVIEW_WEIGHT).centredMaxWidth(contentMaxWidth))
            }
            // Preview on the left, panel on the right, each half the width.
            WindowWidthClass.Expanded -> Row(modifier = Modifier.fillMaxSize()) {
                previewPane(Modifier.weight(1f).fillMaxHeight().then(if (webPointer) Modifier.padding(40.dp) else Modifier))
                panel(
                    Modifier.weight(1f).fillMaxHeight().centredMaxWidth(READER_PANEL_MAX_WIDTH)
                        // Wide web with a mouse: a hairline between the preview and the settings.
                        .then(if (webPointer) Modifier.drawWithContent {
                            drawContent()
                            val x = if (layoutDirection == LayoutDirection.Rtl) size.width else 0f
                            drawLine(colors.line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        } else Modifier),
                )
            }
        }

        EmberSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
