package com.retro99.onboarding.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.retro99.onboarding.domain.bookLanguage
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.retro99.base.ui.compose.emberDialogKeyFact
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.emberFocusRing
import androidx.compose.foundation.shape.RoundedCornerShape
import com.retro99.base.ui.platform.isEinkDisplay
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeDetection
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.PaywallPlans
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.playerRate
import com.retro99.onboarding.domain.PaywallPurchase
import com.retro99.onboarding.domain.PurchaseState
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OnboardingSkip
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.SetupSource
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.onboarding_back
import resources.translations.onboarding_book_continue_own
import resources.translations.onboarding_book_start
import resources.translations.onboarding_card_start
import resources.translations.onboarding_done_library
import resources.translations.onboarding_continue
import resources.translations.onboarding_counter
import resources.translations.onboarding_voice_use
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.speedText
import resources.translations.onboarding_plan_get
import resources.translations.onboarding_plan_not_now
import resources.translations.onboarding_plan_working
import resources.translations.guide_replay_close
import resources.translations.onboarding_skip
import resources.translations.onboarding_skip_confirm
import resources.translations.onboarding_skip_keep
import resources.translations.onboarding_skip_title
import resources.translations.onboarding_steps_title
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** What the screen would open in on a fresh install: an e-ink display, else the system dark setting (spec 5). */
@Composable
fun rememberDetectedMode(): ModeChoice {
    val dark = isSystemInDarkTheme()
    return remember(dark) {
        if (isEinkDisplay()) ModeChoice(OnboardingTheme.Eink, ModeReason.Device)
        else ModeDetection.detect(null, null, dark, null)
    }
}

/** First-run setup. [onFinished] runs after setup ends by Skip; [onOpenLibrary] after "Go to my library" (setup saved, text size applied). */
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    /** "Go to my library" on the last step (setup saved): the Library tab opens. */
    onOpenLibrary: () -> Unit = onFinished,
    onSourcePicked: (SetupSource) -> Unit = {},
    /** The sources connected now, from the live server list: step 2 shows one row for each. */
    connectedSources: List<SetupSource> = emptyList(),
    /** "Start reading": setup is saved and the book opens in the reader (its library id, or null when there is none: the library opens). */
    onStartReading: (bookId: String?) -> Unit = { onFinished() },
    modifier: Modifier = Modifier,
    onSignIn: () -> Unit = {},
    detected: ModeChoice = rememberDetectedMode(),
    viewModel: OnboardingViewModel = koinViewModel { parametersOf(detected) },
) {
    // A pack may have been added or deleted since the last look: each time the voice step opens it is read again.
    val onVoiceStep by remember(viewModel) { viewModel.controller.state.map { it.stepId == StepId.Voice }.distinctUntilChanged() }.collectAsState(false)
    LaunchedEffect(onVoiceStep) { if (onVoiceStep) viewModel.refreshVoicePacks() }
    val voiceStatus by viewModel.voiceStatus.collectAsState()
    val ownPreview by viewModel.ownPreview.collectAsState()
    val voiceConfig by viewModel.voiceConfig.collectAsState()
    val sizesRead by viewModel.voiceSizesRead.collectAsState()
    val installedPacks by viewModel.voiceInstalledPacks.collectAsState()
    val bookLanguage by remember(viewModel) { viewModel.controller.state.map { it.bookLanguage }.distinctUntilChanged() }.collectAsState(viewModel.controller.state.value.bookLanguage)
    // The status kind is a key so the cards say "On this phone" as soon as the pack is installed.
    val voiceHooks = remember(voiceConfig, sizesRead, installedPacks, bookLanguage, voiceStatus::class) {
        VoiceHooks.of(
            viewModel.controller, language = bookLanguage, config = voiceConfig, sizeMb = viewModel::voiceSizeMb,
            installed = viewModel::voiceInstalled, flow = viewModel.voiceFlow,
        )
    }
    OnboardingContent(
        controller = viewModel.controller,
        voiceStatus = voiceStatus,
        onDownloadNow = viewModel::downloadVoiceNow,
        plan = viewModel.planHooks,
        onMode = viewModel::setMode,
        onOpenLibrary = { viewModel.finish(onOpenLibrary) },
        onStartReading = { viewModel.startReading(onStartReading, onFinished) },
        onSkipFinished = { viewModel.afterSkip(onFinished) },
        modifier = modifier,
        bookStep = { state, kind -> BookStep(state, kind, viewModel, onChoose = viewModel.controller::chooseBook, onSource = { viewModel.connectSource(it, onSourcePicked) }, connected = connectedSources) },
        isDebug = viewModel.isDebug,
        voiceHooks = voiceHooks,
        askStart = true,
        onSignIn = onSignIn,
        detected = detected,
        ownPreview = ownPreview,
    )
}

/** The shell and the steps over a controller; the book step is passed in because it needs the import and address checks. */
@Composable
fun OnboardingContent(
    controller: OnboardingController,
    onMode: (OnboardingTheme) -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier,
    /** "Start reading" on the Ready step: the chosen book opens in the reader, nothing plays. */
    onStartReading: () -> Unit = {},
    onSkipFinished: () -> Unit = {},
    voiceStatus: VoiceStatus? = null,
    onDownloadNow: () -> Unit = {},
    plan: PlanHooks = PlanHooks.None,
    bookStep: @Composable (OnboardingState, LayoutKind) -> Unit,
    isDebug: Boolean = false,
    listenPlayer: @Composable () -> ListenPlayer = { rememberListenPlayer() },
    voiceHooks: VoiceHooks = remember(controller) { VoiceHooks.of(controller) },
    /** Ask "new or sign in" first on a fresh install (the app's onboarding; previews and tests leave it off). */
    askStart: Boolean = false,
    onSignIn: () -> Unit = {},
    /** The mode that was picked for the user, so its tile keeps saying so after they choose another (null: not known here). */
    detected: ModeChoice? = null,
    /** The added book's author, cover and first lines for the Ready step's card; the book step gets them through [bookStep]. */
    ownPreview: OwnBookPreview? = null,
) {
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsState()
    val pendingTerms by voiceHooks.flow.pendingState.collectAsState()
    val purchase by plan.purchase.collectAsState()
    var selectedPlan by rememberSaveable { mutableStateOf<String?>(null) }
    val chosenPlan = selectedPlan ?: state.plan ?: PaywallPlans.FREE_ID
    val flow = controller.flow
    // Skip ends setup (directly, or after the paywall's Plan step): the library opens and the starter book goes in.
    val finishedOnEntry = remember { state.finished }
    LaunchedEffect(state.finished) { if (state.finished && state.skipped && !finishedOnEntry) onSkipFinished() }
    val shell = shellModel(state, flow)
    var showSkip by rememberSaveable { mutableStateOf(false) }
    // Use is a suspend commit (terms, mobile data): taps while it runs are ignored, the button shows busy.
    var committing by remember { mutableStateOf(false) }
    // "Start reading" and "Go to my library" silence the Ready sample from the press, while the starter import still runs (QA-BUG-2873).
    val sampleStopper = remember { SampleStopper() }
    val skipFocus = remember { FocusRequester() }
    var skipFocused by remember { mutableStateOf(false) }
    val colors = Ember.colors
    var startChosen by rememberSaveable { mutableStateOf(false) }
    var signInOpened by rememberSaveable { mutableStateOf(false) }
    val mobileVoice by voiceHooks.flow.mobileState.collectAsState()

    // A fresh install first welcomes the user: Get started into setup, or sign in to Parrot Cloud (which brings setup back).
    if (askStart && !startChosen && showStartChoice(state, flow.replay)) {
        StartStep(
            onSetUp = { startChosen = true },
            onSignIn = { signInOpened = true; onSignIn() },
            modifier = modifier.testTag("onboarding-start"),
            returnFocusToSignIn = signInOpened,
            isDebug = isDebug,
            player = listenPlayer(),
            voice = state.voice,
        )
        return
    }

    // System Back (key, gesture, browser Back) does what the on-screen Back does; on the summary, which has no Back link, it
    // also steps back. Off on Welcome unless reached from Text size (then it returns there; otherwise leaves the app as before), on tips and Home, and while the skip dialog is up (it takes Back itself).
    // A replay has its own Back (it closes the replay), so this one stays off.
    if (!flow.replay && !showSkip && (state.stepId != StepId.Welcome || state.returnTo != null) && state.stepId.isMain) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = { if (shell.showBack) controller.back() else flow.previousOf(state.stepId)?.let(controller::go) },
        )
    }

    BoxWithConstraints(modifier.fillMaxSize().background(colors.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val kind = layoutFor(maxWidth.value.toInt())
        Row(Modifier.fillMaxSize()) {
            if (kind.showsStepList) StepList(shell, onGo = { controller.go(it) })
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Header(
                    shell = shell,
                    showCounter = kind.showsCounter,
                    onBack = controller::back,
                    onSkip = { showSkip = true },
                    skipEnabled = headerSkipEnabled(state.stepId, purchase),
                    skipFocus = skipFocus,
                    onSkipFocus = { skipFocused = it },
                )
                val footer: @Composable () -> Unit = {
                    Footer(
                        shell = shell,
                        state = state,
                        mainText = when {
                            state.stepId == StepId.Plan && purchase is PurchaseState.Pending -> stringResource(StringRes.onboarding_plan_working)
                            state.stepId == StepId.Plan && !PaywallPlans.isFree(chosenPlan) ->
                                stringResource(StringRes.onboarding_plan_get, plan.plans.firstOrNull { it.id == chosenPlan }?.name.orEmpty())
                            state.stepId == StepId.Done && flow.replay -> stringResource(StringRes.guide_replay_close)
                            else -> mainActionText(state)
                        },
                        mainEnabled = planMainEnabled(state.stepId, purchase) && !committing,
                        replay = flow.replay,
                        onMain = {
                            when {
                                state.stepId == StepId.Done -> { sampleStopper.stop(); if (flow.replay) onOpenLibrary() else onStartReading() }
                                // The one free classic is the answer unless a file was added; picking it here keeps "Back, then Continue" working.
                                state.stepId == StepId.Book -> { if (state.book == null && state.ownBook == null) controller.chooseBook(state.variant); controller.next() }
                                // "Use" is the commit: the chosen voice's pack starts here (terms first for a voice that needs them, mobile data asked before leaving).
                                state.stepId == StepId.Voice -> if (!committing) { committing = true; scope.launch { try { if (voiceHooks.flow.commit(state.voice)) controller.next() } finally { committing = false } } }
                                state.stepId == StepId.Plan && !PaywallPlans.isFree(chosenPlan) -> plan.onBuy(chosenPlan)
                                state.stepId == StepId.Plan -> { controller.choosePlan(PaywallPlans.FREE_ID); controller.next() }
                                else -> controller.next()
                            }
                        },
                        note = if (state.stepId == StepId.Voice) voiceNote(state.voice, voiceHooks) else null,
                        onLibrary = { sampleStopper.stop(); onOpenLibrary() },
                        onNotNow = { controller.choosePlan(PaywallPlans.FREE_ID); controller.next() },
                    )
                }
                CompositionLocalProvider(LocalStepFooter provides footer, LocalStepWide provides (kind == LayoutKind.Wide)) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (state.stepId) {
                            StepId.Welcome -> WelcomeStep(state, onMode = onMode, showMode = !flow.replay, detected = detected, isDebug = isDebug, player = listenPlayer())
                            StepId.Book -> bookStep(state, kind)
                            StepId.Look -> LookStep(state, onSize = controller::setTextSize, onChangeMode = { controller.go(StepId.Welcome, StepId.Look) }, showChangeMode = !flow.replay)
                            StepId.Voice -> VoiceStep(
                                state, voiceHooks, onSpeed = controller::setSpeed, onSamplePlayed = controller::voiceSamplePlayed,
                                book = StarterBooks.of(state.book ?: state.variant), isDebug = isDebug, readAlongPlayer = listenPlayer(),
                            )
                            StepId.Plan -> PlanStep(plan.plans, chosenPlan, onSelect = { selectedPlan = it }, purchase = purchase)
                            StepId.Done -> DoneStep(state, flow, voiceStatus, onChange = { controller.go(it.changeStep, StepId.Done) }, isDebug = isDebug, player = listenPlayer(), stopper = sampleStopper, ownPreview = ownPreview)
                            // Home is the step setup ends on; the shell leaves for the library at once, and no step draws it.
                            else -> Unit
                        }
                    }
                }
            }
        }
    }

    pendingTerms?.let { pending ->
        VoiceTermsSheet(voiceHooks.sizeMb(pending.voice.engine), onAccept = { scope.launch { if (voiceHooks.flow.accept()) controller.next() } }, onDecline = voiceHooks.flow::decline)
    }
    // A pack that would download over mobile data asks before anything is saved: Download now and Wait for Wi-Fi commit, closing it saves nothing.
    mobileVoice?.let { voice ->
        MobileDataSheet(
            voice, voiceHooks.sizeMb(voice.engine),
            onNow = { voiceHooks.flow.downloadNow(); onDownloadNow(); controller.next() },
            onWait = { voiceHooks.flow.waitForWifi(); controller.next() },
            onDismiss = voiceHooks.flow::dismissMobile,
        )
    }

    if (showSkip) {
        val body = OnboardingSkip.dialogBody(state)
        EmberDialog(
            onDismissRequest = { showSkip = false },
            title = stringResource(StringRes.onboarding_skip_title),
            body = boldMarked(body),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.onboarding_skip_keep), EmberDialogActionStyle.Neutral, initialFocus = true) { showSkip = false },
                EmberDialogAction(stringResource(StringRes.onboarding_skip_confirm), EmberDialogActionStyle.Main) { showSkip = false; controller.confirmSkip() },
            ),
        )
    }
    // The dialog is gone, so focus goes back to "Skip setup" (when it is still on the screen).
    var dialogWasShown by remember { mutableStateOf(false) }
    // Read inside the loop, never captured at launch: the screen can change while the dialog closes.
    val skipVisibleNow by rememberUpdatedState(shell.showSkip)
    LaunchedEffect(showSkip) {
        if (showSkip) {
            dialogWasShown = true
        } else if (dialogWasShown) {
            dialogWasShown = false
            // The dialog's window must be gone before the page can take focus back, and it may hand focus to the
            // title first: ask again each frame until Skip setup reports focus.
            var tries = 0
            while (skipVisibleNow && !skipFocused && tries++ < 10) {
                withFrameNanos { }
                runCatching { skipFocus.requestFocus() }
            }
        }
    }
}

@Composable
private fun mainActionText(state: OnboardingState): String = when (state.stepId) {
    StepId.Voice -> stringResource(StringRes.onboarding_voice_use, state.voice.displayName, speedText(state.speed))
    StepId.Done -> stringResource(StringRes.onboarding_card_start)
    StepId.Book ->
        if (state.ownBook != null) stringResource(StringRes.onboarding_book_continue_own)
        else stringResource(StringRes.onboarding_book_start, StarterBooks.of(state.variant).title)
    else -> stringResource(StringRes.onboarding_continue)
}

@Composable
private fun Header(
    shell: ShellModel,
    showCounter: Boolean,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    skipEnabled: Boolean,
    skipFocus: FocusRequester,
    onSkipFocus: (Boolean) -> Unit,
) {
    // 12 dp: a Text button's touch target reaches 12 dp past its label, so it stays inside the screen edge.
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (isLargeText() && isShortScreen()) 0.dp else 4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (shell.showBack) EmberButton(stringResource(StringRes.onboarding_back), onBack, style = EmberButtonStyle.Text, compact = true)
            }
            val counter = shell.counter
            if (showCounter && counter != null) {
                Text(
                    stringResource(StringRes.onboarding_counter, counter.position, counter.total),
                    color = Ember.colors.ink2, style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (shell.showSkip) EmberButton(
                    stringResource(StringRes.onboarding_skip), onSkip, Modifier.testTag("onboarding-skip").focusRequester(skipFocus).onFocusChanged { onSkipFocus(it.isFocused) },
                    style = EmberButtonStyle.Text, compact = true, enabled = skipEnabled,
                )
            }
        }
        val counter = shell.counter
        if (showCounter && counter != null) {
            Box(
                Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().height(Ember.style.progressHeightSmall)
                    .background(Ember.colors.track),
            ) {
                Box(Modifier.fillMaxWidth(counter.position / counter.total.toFloat()).fillMaxHeight().background(Ember.colors.accent))
            }
        }
    }
}

@Composable
private fun Footer(
    shell: ShellModel,
    state: com.retro99.onboarding.domain.OnboardingState,
    mainText: String,
    mainEnabled: Boolean,
    replay: Boolean,
    onMain: () -> Unit,
    note: String?,
    onLibrary: () -> Unit,
    onNotNow: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = if (LocalStepWide.current) 0.dp else 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        EmberButton(mainText, onMain, Modifier.fillMaxWidth().widthIn(max = 560.dp).testTag("onboarding-main"), enabled = mainEnabled, loading = !mainEnabled)
        note?.let { SmallLabel(it, Modifier.testTag("voice-note")) }
        // Setup is not over until "Start reading", but the library is one tap away for someone who wants to look around first.
        if (shell.step == StepId.Done && !replay) {
            EmberButton(stringResource(StringRes.onboarding_done_library), onLibrary, Modifier.testTag("ready-library"), style = EmberButtonStyle.Text)
        }
        if (shell.step == StepId.Plan) {
            EmberButton(stringResource(StringRes.onboarding_plan_not_now), onNotNow, Modifier.testTag("plan-not-now"), style = EmberButtonStyle.Text, enabled = mainEnabled)
        }
    }
}

@Composable
internal fun StepList(shell: ShellModel, onGo: (StepId) -> Unit) {
    val colors = Ember.colors
    Column(
        Modifier.width(300.dp).fillMaxHeight().background(colors.surface).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(StringRes.onboarding_steps_title), color = colors.accentText, style = Ember.type.eyebrow.copy(fontSize = 13.sp))
        Spacer(Modifier.height(8.dp))
        shell.stepList.forEachIndexed { index, item ->
            val title = stepTitle(item.step)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .then(if (item.tappable && !item.current) Modifier.emberFocusRing(RoundedCornerShape(12.dp)).clickable(interactionSource = null, indication = emberIndication(), role = Role.Button) { onGo(item.step) } else Modifier)
                    .semantics(mergeDescendants = true) { if (item.current) contentDescription = title },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${index + 1}", color = if (item.current) colors.accentText else colors.ink2, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    title,
                    color = if (item.tappable) colors.ink else colors.ink2,
                    fontWeight = if (item.current) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 16.sp,
                )
            }
        }
    }
}

/** The core's text marks the key facts with ** pairs; they become bold. */
@Composable
internal fun boldMarked(text: String): AnnotatedString = buildAnnotatedString {
    val key = emberDialogKeyFact()
    boldRuns(text).forEach { (run, bold) -> if (bold) withStyle(key) { append(run) } else append(run) }
}

/** The start chooser shows only on a fresh install, before any step is seen, never in a replay or when resuming. */
internal fun showStartChoice(state: OnboardingState, replay: Boolean): Boolean =
    !replay && state.stepId == StepId.Welcome && state.seen.isEmpty() && !state.finished && state.returnTo == null
