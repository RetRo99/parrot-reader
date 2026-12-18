package com.retro99.onboarding.ui

import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import co.touchlab.kermit.Logger
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.Dp
import com.retro99.base.ui.compose.WelcomeHeroPanel
import com.retro99.base.ui.compose.WelcomeReadAlong
import com.retro99.base.ui.compose.welcomeClipLength
import com.retro99.base.ui.compose.welcomeSideBySide
import resources.translations.welcome_subtitle
import resources.translations.welcome_letter_one
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.ui.graphics.vector.ImageVector
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberSheetTitle
import com.retro99.base.ui.compose.emberSheetPadding
import com.retro99.onboarding.domain.SetupSource
import resources.translations.onboarding_start_title
import resources.translations.onboarding_start_line
import resources.translations.onboarding_start_setup
import resources.translations.onboarding_start_signin
import resources.translations.cloud_account_title
import resources.translations.settings_sync_backup_subtitle
import resources.translations.connect_source_abs_detail
import resources.translations.connect_source_opds_detail
import resources.translations.connect_source_dropbox_detail
import resources.translations.kosync_row_subtitle
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import kotlin.math.ceil
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.EmberStepper
import com.retro99.base.ui.compose.literataFamily
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.onboarding.domain.OnboardingFlow
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.StarterBook
import com.retro99.onboarding.domain.OwnBook
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.speedText
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceId
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import org.jetbrains.compose.resources.stringResource
import resources.translations.onboarding_book_add_computer
import resources.translations.onboarding_source_abs_detail
import resources.translations.onboarding_source_storyteller_detail
import resources.translations.onboarding_book_add_phone
import resources.translations.onboarding_book_add_tablet
import resources.translations.onboarding_book_connect
import resources.translations.onboarding_book_source_kosync
import resources.translations.onboarding_book_source_opds
import resources.translations.onboarding_look_bigger
import resources.translations.onboarding_look_change_mode
import resources.translations.onboarding_look_line
import resources.translations.onboarding_look_smaller
import resources.translations.onboarding_mode_day
import resources.translations.onboarding_mode_eink
import resources.translations.onboarding_mode_night
import resources.translations.onboarding_preview
import resources.translations.onboarding_size_value
import resources.translations.onboarding_step_done
import resources.translations.onboarding_step_look
import resources.translations.onboarding_summary_change
import resources.translations.onboarding_summary_change_row
import resources.translations.onboarding_summary_mode
import resources.translations.onboarding_summary_size
import resources.translations.onboarding_summary_voice
import resources.translations.onboarding_book_title_own
import resources.translations.onboarding_book_title_classic
import resources.translations.onboarding_book_source_connected
import resources.translations.onboarding_book_use_classic
import resources.translations.onboarding_book_other_ways_start
import resources.translations.onboarding_book_or_own
import resources.translations.onboarding_book_file_failed
import resources.translations.onboarding_book_choose_other
import resources.translations.onboarding_done_read_aloud_by
import resources.translations.onboarding_voice_on_phone
import resources.translations.onboarding_ready_voice_downloading
import resources.translations.onboarding_ready_voice_downloading_unknown
import resources.translations.onboarding_ready_voice_failed
import resources.translations.onboarding_ready_voice_wifi
import resources.translations.onboarding_size_named
import resources.translations.onboarding_size_extra_small
import resources.translations.onboarding_size_small
import resources.translations.onboarding_size_medium
import resources.translations.onboarding_size_large
import resources.translations.onboarding_size_extra_large
import resources.translations.onboarding_welcome_eyebrow
import resources.translations.onboarding_welcome_line
import resources.translations.onboarding_welcome_title

@Composable
private fun themeLabel(theme: OnboardingTheme): String = stringResource(
    when (theme) {
        OnboardingTheme.Night -> StringRes.onboarding_mode_night
        OnboardingTheme.Day -> StringRes.onboarding_mode_day
        OnboardingTheme.Eink -> StringRes.onboarding_mode_eink
    },
)

/**
 * The Welcome sample page, the hero of its step: it fills the space it is given with the book's opening. The sentence being read is marked
 * only while the clip plays or is paused part-way (no highlight when idle); the mini player under it plays and pauses the clip. [trailing]
 * sits in the top row beside "Preview".
 */
@Composable
internal fun SamplePage(variant: Variant, sizeSp: Int, listen: SampleListen, voiceName: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val book = StarterBooks.of(variant)
    val colors = Ember.colors
    OnboardingCard(modifier.testTag("sample-card")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            SmallLabel(stringResource(StringRes.onboarding_preview), bold = true)
            trailing?.invoke()
        }
        // The book's opening fills the space the card has: the clip's sentences, then what follows them in the book, idle ending on a whole line
        // (an ellipsis when that stops inside a sentence). While the clip plays the passage is whole and scrolls to the sentence being read.
        val sentences = book.text + book.continuation
        val scroll = rememberScrollState()
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val style = passageStyle(sizeSp)
        val titleStyle = Ember.type.bookTitle
        val text = passageText(sentences, listen.highlighted)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val titleHeight = remember(book.title, titleStyle, density, constraints.maxWidth) { measurer.measure(book.title, titleStyle, constraints = Constraints(maxWidth = constraints.maxWidth), density = density).size.height }
            val above = titleHeight + with(density) { 8.dp.roundToPx() }
            val room = constraints.maxHeight - above
            val layout = remember(text, style, density, constraints.maxWidth) { measurer.measure(text, style, constraints = Constraints(maxWidth = constraints.maxWidth), density = density) }
            val plan = remember(layout, room) { planExcerpt(layout, room) }
            val cut = plan.lines.takeIf { listen.highlighted == null }
            // The sentence being read ends in view: the passage's top for the first, else the bottom of the sentence.
            val readEnd = listen.highlighted?.takeIf { it > 0 }?.let { h ->
                val end = sentences.take(h + 1).sumOf { it.length } + h
                above + ceil(layout.getLineBottom(layout.getLineForOffset((end - 1).coerceAtLeast(0)))).toInt() - constraints.maxHeight
            }
            LaunchedEffect(listen.highlighted, readEnd) {
                if (listen.highlighted == null) return@LaunchedEffect
                scroll.animateScrollTo((readEnd ?: 0).coerceAtLeast(0))
            }
            Column(Modifier.fillMaxSize().clipToBounds().testTag("sample-viewport").verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(book.title, color = colors.ink, style = titleStyle)
                SamplePassage(
                    sentences, listen.highlighted, sizeSp,
                    maxLines = cut ?: Int.MAX_VALUE, overflow = if (cut != null && plan.ellipsis) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
            }
        }
        MiniPlayer(book, voiceName, listen.view, listen::toggle)
    }
}

/**
 * The first screen of a fresh install (design/ember/ONBOARDING_START_DESIGN.md): the read-along picture, "Welcome to
 * Parrot", "Get started" into setup, and "Sign in to Parrot Cloud" for a returning user. [returnFocusToSignIn] puts
 * focus back on the sign-in button when the user comes back from the Parrot Cloud sign-in.
 */
@Composable
fun StartStep(
    onSetUp: () -> Unit, onSignIn: () -> Unit, modifier: Modifier = Modifier, returnFocusToSignIn: Boolean = false,
    isDebug: Boolean = false, player: ListenPlayer = rememberListenPlayer(), voice: VoiceId = VoiceId.Ava,
) {
    val colors = Ember.colors
    // The picture's play button plays [voice]'s bundled clip (a fresh setup's voice, the one step 1 plays); Get started, Sign in and leaving the screen stop it.
    val listen = rememberSampleListen(StarterBooks.of(Variant.Fr), voice, 1f, isDebug, player)
    val readAlong = listen.session?.let { session ->
        val status = listen.view?.status
        WelcomeReadAlong(
            highlighted = listen.highlighted,
            playing = listen.playing,
            fraction = listen.view?.fraction ?: 0f,
            length = welcomeClipLength(session.durationSec),
            description = "${playActionText(status)}, ${voice.displayName}",
            onToggle = listen::toggle,
        )
    }
    val stopSample = { if (listen.playing) startLog.i { "start screen: sample stopped" }; listen.session?.stop(); Unit }
    val setUp = { stopSample(); onSetUp() }
    val signIn = { stopSample(); onSignIn() }
    val signInFocus = remember { FocusRequester() }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(returnFocusToSignIn) {
        runCatching { if (returnFocusToSignIn) signInFocus.requestFocus() else titleFocus.requestFocus() }
    }
    val chapter = stringResource(StringRes.welcome_letter_one)
    BoxWithConstraints(modifier.fillMaxSize().background(colors.bg)) {
        val wide = startWide(maxWidth, maxHeight, isLargeText())
        val windowHeight = maxHeight
        if (wide) {
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp)) {
                WelcomeHeroPanel(
                    height = windowHeight - 48.dp,
                    chapterLabel = chapter,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    fitArtwork = true,
                    shape = RoundedCornerShape(28.dp),
                    centerArtwork = true,
                    readAlong = readAlong,
                )
                Column(
                    Modifier.width(476.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 48.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    StartContent(setUp, signIn, signInFocus, titleFocus, buttonGap = 32.dp, sidePadding = 0.dp)
                }
            }
        } else {
            val density = LocalDensity.current
            val statusBar = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
            var contentHeight by remember { mutableStateOf(290.dp) }
            val panel = startPanelHeight(maxHeight, contentHeight + 24.dp, statusBar)
            Column(
                Modifier.fillMaxSize()
                    .then(if (panel == null) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            ) {
                if (panel != null) {
                    WelcomeHeroPanel(height = panel, chapterLabel = chapter, modifier = Modifier.testTag("start-panel"), fitArtwork = true, centerArtwork = true, readAlong = readAlong)
                    Spacer(Modifier.weight(1f))
                } else {
                    Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars))
                }
                Spacer(Modifier.height(24.dp))
                // Measured at full height (unbounded), not as squeezed by the column: otherwise the picture never shrinks
                // and large text pushes the sign-in button off the bottom.
                Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).onSizeChanged { contentHeight = with(density) { it.height.toDp() } }) {
                    StartContent(setUp, signIn, signInFocus, titleFocus, buttonGap = 20.dp, sidePadding = 20.dp)
                }
            }
        }
    }
}

@Composable
private fun StartContent(
    onSetUp: () -> Unit,
    onSignIn: () -> Unit,
    signInFocus: FocusRequester,
    titleFocus: FocusRequester,
    buttonGap: Dp,
    sidePadding: Dp,
) {
    val colors = Ember.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = sidePadding)) {
        Text(
            stringResource(StringRes.onboarding_start_title),
            modifier = Modifier.fillMaxWidth().focusRequester(titleFocus).focusable().semantics { heading() },
            style = Ember.type.screenTitle.copy(fontSize = 32.sp, lineHeight = 38.sp),
            color = colors.ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(StringRes.welcome_subtitle),
            style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp),
            color = colors.ink2,
        )
        Spacer(Modifier.height(buttonGap))
        EmberButton(
            stringResource(StringRes.onboarding_start_setup), onSetUp,
            Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("start-setup"),
        )
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(StringRes.onboarding_start_line),
            modifier = Modifier.fillMaxWidth(),
            color = colors.ink2,
            style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        EmberButton(
            stringResource(StringRes.onboarding_start_signin), onSignIn,
            Modifier.fillMaxWidth().heightIn(min = 52.dp).focusRequester(signInFocus).testTag("start-signin"),
            style = EmberButtonStyle.Outline,
        )
        Spacer(Modifier.height(12.dp))
    }
}

/** Wide windows (840dp and up) and phones sideways put the picture beside the text, as the sign-in welcome does. */
internal fun startWide(width: Dp, height: Dp, largeText: Boolean): Boolean =
    width >= 840.dp || welcomeSideBySide(width, height, largeText)

/**
 * The picture's height on a phone: what the column leaves after [content]; null
 * (no picture, the column scrolls) when less than 160dp is left.
 */
internal fun startPanelHeight(available: Dp, content: Dp, statusBar: Dp): Dp? {
    val left = available - content
    return if (left < 160.dp + statusBar) null else left
}

@Composable
fun WelcomeStep(
    state: OnboardingState, onMode: (OnboardingTheme) -> Unit, showMode: Boolean = true, detected: ModeChoice? = null,
    isDebug: Boolean = false, player: ListenPlayer = rememberListenPlayer(),
) {
    // The play button of the sample plays the chosen voice's bundled clip; leaving the step stops it and releases the player.
    val book = StarterBooks.of(state.variant)
    val listen = rememberSampleListen(book, state.voice, state.speed, isDebug, player)
    StepZones(
        top = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(32.dp).clipFill(Ember.colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Text("P", color = Ember.colors.onAccent, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Eyebrow(stringResource(StringRes.onboarding_welcome_eyebrow))
            }
            StepTitle(stringResource(StringRes.onboarding_welcome_title), StepId.Welcome)
            BodyLine(stringResource(StringRes.onboarding_welcome_line))
        },
        preview = {
            SamplePage(
                state.variant, sizeSp = 17, listen, state.voice.displayName, Modifier.fillMaxSize(),
                trailing = { Text(themeLabel(state.theme), color = Ember.colors.ink2, style = Ember.type.meta, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            )
        },
        controls = { if (showMode) ThemeTiles(state.theme, suggestedMode(state, detected), onMode) },
    )
}

@Composable
fun LookStep(state: OnboardingState, onSize: (Int) -> Unit, onChangeMode: () -> Unit, showChangeMode: Boolean = true) {
    val book = StarterBooks.of(state.book ?: state.variant)
    StepZones(
        top = {
            StepTitle(stringResource(StringRes.onboarding_step_look), StepId.Look)
            BodyLine(stringResource(StringRes.onboarding_look_line))
        },
        // The page itself, set at the chosen size: the change must show, so the card is as tall as the step allows.
        preview = {
            OnboardingCard(Modifier.fillMaxSize().testTag("look-preview")) {
                // The size is named once, in the stepper below (QA-BUG-2801).
                SmallLabel(stringResource(StringRes.onboarding_preview).uppercase(), bold = true)
                PageText(book, state.textSize, Modifier.weight(1f).fillMaxWidth())
            }
        },
        controls = {
            Column(Modifier.testTag("look-controls"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberStepper(
                    inline = isShortScreen(), modifier = Modifier.fillMaxWidth().testTag("look-stepper"),
                    label = stringResource(StringRes.onboarding_step_look),
                    value = stringResource(StringRes.onboarding_size_value, state.textSize),
                    canDecrease = canStepTextSize(state.textSize, -1),
                    canIncrease = canStepTextSize(state.textSize, +1),
                    onDecrease = { onSize(stepTextSize(state.textSize, -1)) },
                    onIncrease = { onSize(stepTextSize(state.textSize, +1)) },
                    decreaseLabel = stringResource(StringRes.onboarding_look_smaller),
                    increaseLabel = stringResource(StringRes.onboarding_look_bigger),
                )
                OnboardingCard(padding = 10.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ThemeSwatch(state.theme, Modifier.size(width = 44.dp, height = 36.dp), compact = true)
                        Column(Modifier.weight(1f)) {
                            SmallLabel(stringResource(StringRes.onboarding_summary_mode))
                            Text(themeLabel(state.theme), color = Ember.colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                        }
                        if (showChangeMode) EmberButton(stringResource(StringRes.onboarding_look_change_mode), onChangeMode, style = EmberButtonStyle.Text, compact = true)
                    }
                }
            }
        },
    )
}

@Composable
fun BookStep(state: OnboardingState, kind: LayoutKind, viewModel: OnboardingViewModel, onChoose: (Variant?) -> Unit, onSource: (SetupSource) -> Unit = {}, connected: List<SetupSource> = emptyList()) {
    val file by viewModel.file.collectAsState()
    val pending by viewModel.pending.collectAsState()
    val ownPreview by viewModel.ownPreview.collectAsState()
    val picker = rememberFilePickerLauncher(type = FileKitType.File(extensions = listOf("epub", "pdf")), mode = FileKitMode.Single) { picked ->
        if (picked != null) viewModel.importFile(picked)
    }
    BookStepContent(state, kind, file, onAddFile = { picker.launch() }, onChoose = onChoose, onSource = onSource, connected = connected, ownPreview = ownPreview, pending = pending)
}

/**
 * Your first book (setup-r2, own-book-r1): the book card, one primary action under it. The card is the free classic until a file was added
 * ([pending] while it is being added), then that file as the book: its cover, title and first lines. Other ways to start are rows under it.
 */
@Composable
fun BookStepContent(
    state: OnboardingState, kind: LayoutKind, file: FileStatus, onAddFile: () -> Unit, onChoose: (Variant?) -> Unit, onSource: (SetupSource) -> Unit = {}, connected: List<SetupSource> = emptyList(),
    ownPreview: OwnBookPreview? = null, pending: OwnBook? = null,
) {
    val classic = StarterBooks.of(state.variant)
    val own = state.ownBook
    val adding = own ?: pending?.takeIf { file == FileStatus.Importing }
    // An own book with lines takes the free height like the classic does: more whole lines, no empty gap above the button.
    val cardFills = adding == null || ownPreview?.text is PreviewText.Lines
    var sources by rememberSaveable { mutableStateOf(false) }
    val chrome = remember { CardChrome() }
    StepZones(
        top = {
            StepTitle(stringResource(if (adding != null) StringRes.onboarding_book_title_own else StringRes.onboarding_book_title_classic), StepId.Book)
        },
        preview = {
            val model = bookCardModel(state, own, ownPreview, pending = adding.takeIf { own == null })
            if (cardFills) BookCard(model, Modifier.fillMaxSize(), fills = true, chrome = chrome) else BookCard(model)
        },
        previewFills = cardFills,
        previewMin = chrome.minHeight(passageCardMin(fixedDp = 140 + if (cardFills && adding != null) OWN_BOOK_LINES_BOTTOM_GAP.value.toInt() else 0, chromeDp = 0, sizeSp = 17f)), // the card's head and three whole lines, however long the title; the step scrolls when that does not fit (QA-BUG-2920)
        controls = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallLabel(stringResource(if (adding != null) StringRes.onboarding_book_other_ways_start else StringRes.onboarding_book_or_own), bold = true)
                BookAddRows(kind, adding != null, file, onAddFile, connected, classic.title, { onChoose(state.variant) }) { sources = true }
                if (file == FileStatus.Failed) {
                    Text(
                        stringResource(StringRes.onboarding_book_file_failed), color = Ember.colors.error, style = Ember.type.meta.copy(fontSize = 14.sp),
                        modifier = Modifier.testTag("book-file-error").semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
    )
    if (sources) ConnectSources(onSource) { sources = false }
}

/** The ways to start with another book: the free classic (once a file is the book), a file, a library or server, and what is connected now. */
@Composable
private fun BookAddRows(
    kind: LayoutKind, hasFile: Boolean, file: FileStatus, onAddFile: () -> Unit, connected: List<SetupSource>,
    classicTitle: String, onUseClassic: () -> Unit, onConnect: () -> Unit,
) {
    EmberCard(Modifier.testTag("book-add-rows"), contentPadding = 0.dp) {
        if (hasFile) {
            EmberSettingRow(
                title = stringResource(StringRes.onboarding_book_use_classic, classicTitle),
                subtitle = null,
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                onClick = onUseClassic,
                modifier = Modifier.testTag("book-use-classic"),
                trailing = { EmberChevron() },
            )
            EmberRowDivider()
        }
        EmberSettingRow(
            title = stringResource(
                if (hasFile) StringRes.onboarding_book_choose_other else when (deviceClassFor(kind, isWebPlatform())) {
                    DeviceClass.Computer -> StringRes.onboarding_book_add_computer
                    DeviceClass.Tablet -> StringRes.onboarding_book_add_tablet
                    DeviceClass.Phone -> StringRes.onboarding_book_add_phone
                },
            ),
            subtitle = null,
            icon = Icons.Outlined.Description,
            onClick = { if (file != FileStatus.Importing) onAddFile() },
            modifier = Modifier.testTag("book-add-file"),
            trailing = { EmberChevron() },
        )
        EmberRowDivider()
        EmberSettingRow(
            title = stringResource(StringRes.onboarding_book_connect),
            subtitle = null,
            icon = Icons.Outlined.CloudQueue,
            onClick = onConnect,
            modifier = Modifier.testTag("book-connect"),
            trailing = { EmberChevron() },
        )
        connected.forEach { source ->
            EmberRowDivider()
            EmberSettingRow(
                title = stringResource(StringRes.onboarding_book_source_connected, sourceTitle(source)),
                subtitle = null,
                icon = Icons.Outlined.Check,
                modifier = Modifier.testTag("book-source-connected"),
            )
        }
    }
}

/** The sheet of the book sources; a row opens that source's own connect screen over setup, which stays on step 2. */
@Composable
private fun ConnectSources(onSource: (SetupSource) -> Unit, onDismiss: () -> Unit) {
    EmberBottomSheet(onDismiss = onDismiss) {
        SourcesSheetContent { onDismiss(); onSource(it) }
    }
}

/** The sheet's content, apart from its window so a test can check it. */
@Composable
internal fun SourcesSheetContent(onSource: (SetupSource) -> Unit) {
    Column(Modifier.emberSheetPadding().padding(bottom = 16.dp).testTag("book-sources"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EmberSheetTitle(stringResource(StringRes.onboarding_book_connect))
        SourceRows(onSource)
    }
}

/** One Ember row per source, in the Library's group-card style: icon, title, one-line subtitle, chevron. */
@Composable
internal fun SourceRows(onSource: (SetupSource) -> Unit) {
    EmberGroupCard(Modifier.testTag("source-rows")) {
        SetupSource.forSetup.forEachIndexed { index, source ->
            if (index > 0) EmberRowDivider()
            EmberSettingRow(
                title = sourceTitle(source),
                subtitle = sourceSubtitle(source),
                icon = sourceIcon(source),
                onClick = { onSource(source) },
                modifier = Modifier.testTag("source-${source.id}"),
                trailing = { EmberChevron() },
            )
        }
    }
}

@Composable
private fun sourceTitle(source: SetupSource): String = when (source) {
    SetupSource.ParrotCloud -> stringResource(StringRes.cloud_account_title)
    SetupSource.Storyteller -> "Storyteller"
    SetupSource.Audiobookshelf -> "Audiobookshelf"
    SetupSource.Opds -> stringResource(StringRes.onboarding_book_source_opds)
    SetupSource.Dropbox -> "Dropbox"
    SetupSource.Kosync -> stringResource(StringRes.onboarding_book_source_kosync)
}

/** The lines the app already uses: Connect a source for the four, the You page for Parrot Cloud, Settings for KOReader sync. */
@Composable
private fun sourceSubtitle(source: SetupSource): String = stringResource(
    when (source) {
        SetupSource.ParrotCloud -> StringRes.settings_sync_backup_subtitle
        SetupSource.Storyteller -> StringRes.onboarding_source_storyteller_detail
        SetupSource.Audiobookshelf -> StringRes.onboarding_source_abs_detail
        SetupSource.Opds -> StringRes.connect_source_opds_detail
        SetupSource.Dropbox -> StringRes.connect_source_dropbox_detail
        SetupSource.Kosync -> StringRes.kosync_row_subtitle
    },
)

private fun sourceIcon(source: SetupSource): ImageVector = when (source) {
    SetupSource.ParrotCloud -> Icons.Outlined.CloudQueue
    SetupSource.Storyteller -> Icons.Outlined.Headphones
    SetupSource.Audiobookshelf -> Icons.Outlined.LibraryMusic
    SetupSource.Opds -> Icons.AutoMirrored.Outlined.MenuBook
    SetupSource.Dropbox -> Icons.Outlined.FolderOpen
    SetupSource.Kosync -> Icons.Outlined.Sync
}

@Composable
private fun StatusLine(text: String, ok: Boolean?) {
    Text(
        text, color = if (ok == true) Ember.colors.success else Ember.colors.ink2,
        style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private val log = Logger.withTag("OnboardingReady")
private val startLog = Logger.withTag("OnboardingStart")

/** How the shell silences the Ready sample from a button press: [DoneStep] hooks the stop to its player. */
class SampleStopper { var stop: () -> Unit = {} }

/**
 * Ready to read (setup-r2): the book as the page will open (cover, title, who reads it and how fast, the passage at the chosen text size and
 * mode, one sample play), then Voice, Text size and Mode each with Change. The main button, "Start reading", is the shell's.
 */
@Composable
fun DoneStep(
    state: OnboardingState, flow: OnboardingFlow, voiceStatus: VoiceStatus?, onChange: (SummaryRow) -> Unit,
    isDebug: Boolean = false, player: ListenPlayer = rememberListenPlayer(), stopper: SampleStopper = remember { SampleStopper() },
    ownPreview: OwnBookPreview? = null,
) {
    // Pressed buttons stop the sample at once, not when the step is disposed a frame later (the import can still be running).
    DisposableEffect(player, stopper) {
        stopper.stop = { player.pause(); log.i { "leaving Ready: sample stopped" } }
        onDispose { stopper.stop = {} }
    }
    val chrome = remember { CardChrome() }
    StepZones(
        top = { StepTitle(stringResource(StringRes.onboarding_step_done), StepId.Done, compact = isShortScreen()) },
        preview = {
            val own = state.ownBook
            if (own != null) {
                val model = bookCardModel(state, own, ownPreview)
                if (ownPreview?.text is PreviewText.Lines) BookCard(model, Modifier.fillMaxSize(), fills = true, sizeSp = state.textSize, coverWidth = 48.dp, chrome = chrome)
                else BookCard(model, sizeSp = state.textSize, coverWidth = 48.dp)
            }
            else ReadyPreview(state, isDebug, player, Modifier.fillMaxSize(), chrome)
        },
        previewFills = state.ownBook == null || ownPreview?.text is PreviewText.Lines,
        previewMin = chrome.minHeight(if (isLargeText()) passageCardMin(fixedDp = 190, chromeDp = 40, sizeSp = state.textSize.toFloat()) else passageCardMin(fixedDp = 190, chromeDp = 0, sizeSp = state.textSize.toFloat())), // the card's head, its Listen row and three whole passage lines, however long the title; the page scrolls when that does not fit (QA-BUG-2920)
        controls = { SummaryRows(state, flow, voiceStatus, onChange) },
    )
}

/** The Frankenstein card as the page opens: set at the chosen text size, read by the chosen voice from its bundled clip, with one sample play. */
@Composable
private fun ReadyPreview(state: OnboardingState, isDebug: Boolean, player: ListenPlayer, modifier: Modifier, chrome: CardChrome) {
    val book = StarterBooks.of(state.book ?: state.variant)
    val listen = rememberSampleListen(book, state.voice, state.speed, isDebug, player)
    BookCard(bookCardModel(state, null, null), modifier, fills = true, sizeSp = state.textSize, highlighted = listen.highlighted, coverWidth = 48.dp, chrome = chrome) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = if (isShortScreen()) 0.dp else 4.dp, bottom = PLAY_ROW_BOTTOM), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(StringRes.onboarding_done_read_aloud_by, state.voice.displayName, speedText(state.speed)),
                color = Ember.colors.welcomePageInk, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 17.sp), modifier = Modifier.weight(1f),
            )
            if (listen.session != null) ListenPlayPill(state.voice.displayName, listen.view?.status, onClick = listen::toggle)
        }
    }
}

/** What the voice's pack is doing, in one short line: how far it is and that reading can start now, or where it will download. */
@Composable
private fun readyVoiceStatusText(status: VoiceStatus): String = when (status) {
    is VoiceStatus.Done -> stringResource(StringRes.onboarding_voice_on_phone)
    is VoiceStatus.Downloading -> status.totalMb?.takeIf { it > 0 }
        ?.let { stringResource(StringRes.onboarding_ready_voice_downloading, (status.doneMb * 100 / it).coerceIn(0, 99)) }
        ?: stringResource(StringRes.onboarding_ready_voice_downloading_unknown)
    is VoiceStatus.Failed -> stringResource(StringRes.onboarding_ready_voice_failed)
    is VoiceStatus.Idle, is VoiceStatus.MobileData -> stringResource(StringRes.onboarding_ready_voice_wifi)
}

@Composable
private fun textSizeLabel(size: Int): String = stringResource(
    StringRes.onboarding_size_named,
    stringResource(
        when (textSizeName(size)) {
            TextSizeName.ExtraSmall -> StringRes.onboarding_size_extra_small
            TextSizeName.Small -> StringRes.onboarding_size_small
            TextSizeName.Medium -> StringRes.onboarding_size_medium
            TextSizeName.Large -> StringRes.onboarding_size_large
            TextSizeName.ExtraLarge -> StringRes.onboarding_size_extra_large
        },
    ),
    size,
)

/** The setup as one card of rows: what was picked, and Change to go back to that step. */
@Composable
private fun SummaryRows(state: OnboardingState, flow: OnboardingFlow, voiceStatus: VoiceStatus?, onChange: (SummaryRow) -> Unit) {
    OnboardingCard(Modifier.testTag("done-summary"), padding = if (isShortScreen()) 8.dp else 12.dp, spacing = if (isShortScreen()) 4.dp else 8.dp) {
        summaryRows(flow).forEachIndexed { index, row ->
            if (index > 0) EmberRowDivider()
            val label = stringResource(
                when (row) {
                    SummaryRow.Voice -> StringRes.onboarding_summary_voice
                    SummaryRow.Mode -> StringRes.onboarding_summary_mode
                    SummaryRow.TextSize -> StringRes.onboarding_summary_size
                },
            )
            val value = when (row) {
                SummaryRow.Voice -> state.voice.displayName
                SummaryRow.Mode -> themeLabel(state.theme)
                SummaryRow.TextSize -> textSizeLabel(state.textSize)
            }
            val changeDescription = stringResource(StringRes.onboarding_summary_change_row, label)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    SmallLabel(label)
                    Text(value, color = Ember.colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
                    if (row == SummaryRow.Voice && voiceStatus != null) {
                        Text(readyVoiceStatusText(voiceStatus), color = Ember.colors.ink2, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 17.sp), modifier = Modifier.testTag("voice-status"))
                    }
                }
                EmberButton(
                    stringResource(StringRes.onboarding_summary_change), { onChange(row) },
                    style = EmberButtonStyle.Text, compact = true,
                    modifier = Modifier.semantics { contentDescription = changeDescription },
                )
            }
        }
    }
}
