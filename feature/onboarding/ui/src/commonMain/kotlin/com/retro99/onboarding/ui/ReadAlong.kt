package com.retro99.onboarding.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import co.touchlab.kermit.Logger
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.literataFamily
import com.retro99.onboarding.domain.ListenStatus
import com.retro99.onboarding.domain.MissingClipPlan
import com.retro99.onboarding.domain.SentenceSpan
import com.retro99.onboarding.domain.StarterBook
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.missingClipPlan
import com.retro99.onboarding.domain.parseTimings
import com.retro99.onboarding.domain.playerRate
import com.retro99.onboarding.domain.speedText
import com.retro99.onboarding.domain.timerSpans
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.onboarding_listen_missing
import resources.translations.onboarding_listen_pause
import resources.translations.onboarding_listen_play_again
import resources.translations.onboarding_listen_sentence_current
import resources.translations.onboarding_voice_speed
import resources.translations.onboarding_voice_speed_value
import kotlin.math.roundToInt
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

private val log = Logger.withTag("OnboardingListen")

internal class Clip(val uri: String, val bytes: ByteArray, val spans: List<SentenceSpan>)

private class Loaded(val voice: VoiceId, val clip: Clip?)

/** Every voice reads the same passage from its own bundled clip (`files/audio/voices/<engine>_<n>.m4a`) with the timings of its sentences. */
internal suspend fun loadClip(voice: VoiceId): Clip? = try {
    val spans = parseTimings(Res.readBytes("files/${voice.sampleTimingsPath}").decodeToString()) ?: error("bad timings")
    val path = "files/${voice.sampleAudioPath}"
    Clip(Res.getUri(path), Res.readBytes(path), spans).also { log.i { "voice ${voice.readerId}: clip ${voice.sampleAudioPath} sentences=${spans.size}" } }
} catch (e: Exception) {
    log.w { "voice ${voice.readerId}: clip ${voice.sampleAudioPath} missing: ${e.message}" }
    null
}

/** What a sample's playback shows: the session (null while its clip loads or when none could play), the polled view and the missing-clip flag. */
internal class SampleListen(val session: ListenSession?, val view: ListenView?, val missing: Boolean) {
    val playing get() = view?.status is ListenStatus.Playing

    /** The sentence to mark: none while idle (before play and after the end), none without a session. */
    val highlighted: Int? get() = view?.highlighted?.takeIf { session != null }

    fun toggle() { session?.togglePlay() }
}

/**
 * One voice's bundled clip of [book]'s opening, read at [speed]: loads it (the dev build falls back to a timer without sound), builds
 * the session, polls its view every 100 ms, reports the first play of each voice, pauses when the app pauses and releases the player when
 * the screen leaves. A voice change loads that voice's clip at the same sentence and plays on; [playTaps] counts taps that toggle play.
 * Shared by the voice step's read-along, the Welcome sample and the Ready step.
 */
@Composable
internal fun rememberSampleListen(
    book: StarterBook, voice: VoiceId, speed: Float, isDebug: Boolean,
    player: ListenPlayer, onPlayed: (VoiceId) -> Unit = {}, playTaps: Int = 0,
    clipLoader: suspend (VoiceId) -> Clip? = ::loadClip,
): SampleListen {
    // One value per finished load, tagged with what it loaded, so the effect never runs on a half-updated pair (two loads per voice change before).
    val loaded by produceState<Loaded?>(null, voice) { value = Loaded(voice, clipLoader(voice)) }
    var session by remember { mutableStateOf<ListenSession?>(null) }
    var message by remember { mutableStateOf(false) }
    var loadFailed by remember(loaded) { mutableStateOf(false) }
    var builtFrom by remember { mutableStateOf<Pair<Loaded, Boolean>?>(null) }

    LaunchedEffect(loaded, loadFailed) {
        val result = loaded?.takeIf { it.voice == voice } ?: return@LaunchedEffect
        // The effect can restart with the same keys (seen in a test: twice on open); build each session once.
        if (builtFrom == (result to loadFailed)) return@LaunchedEffect
        builtFrom = result to loadFailed
        val clip = result.clip
        // Read before the old clip stops: the place and whether it was playing carry over to the new voice.
        val carry = session?.takeUnless { loadFailed }?.view()
        session?.stop()
        session?.release()
        message = false
        val ready = clip.takeUnless { loadFailed }
        session = when {
            ready != null && runCatching { player.load(ready.uri, ready.bytes) }.onFailure { log.w { "clip does not play: ${it.message}" } }.isSuccess -> {
                player.setRate(playerRate(speed))
                ListenSession(player, ready.spans)
            }
            missingClipPlan(isDebug) == MissingClipPlan.TimerHighlight -> {
                log.w { "no clip for ${voice.id}: highlighting on a timer" }
                val spans = timerSpans(book.text, playerRate(speed))
                val start = TimeSource.Monotonic.markNow()
                ListenSession(TimerPlayer(spans) { start.elapsedNow().toDouble(DurationUnit.SECONDS) }, spans)
            }
            else -> { message = true; null }
        }
        // Picking a voice plays its sample at once, so voices compare without a separate Play.
        if (carry != null && session != null) session?.let { s -> s.carryOver(carry); if (s.view().status !is ListenStatus.Playing) s.togglePlay() }
        if (carry != null) log.i { "voice ${voice.id}: kept sentence index=${carry.index} playing=${carry.status is ListenStatus.Playing}" }
    }
    // A tap on the card of the voice already selected: play, or pause when it plays; one made while the clip still loads waits for the session. A tap while the clip still loads waits for the session.
    var tapsSeen by remember { mutableIntStateOf(playTaps) }
    LaunchedEffect(playTaps, session) { val s = session; if (s != null && playTaps != tapsSeen) { tapsSeen = playTaps; s.togglePlay() } }
    LaunchedEffect(speed) { player.setRate(playerRate(speed)); log.i { "rate=${playerRate(speed)}" } }

    var view by remember { mutableStateOf<ListenView?>(null) }
    LaunchedEffect(session) {
        val s = session ?: return@LaunchedEffect
        var last: ListenView? = null
        var sinceLog = 0
        while (isActive) {
            if (s.failed()) { log.w { "clip failed after load" }; loadFailed = true; return@LaunchedEffect }
            val now = s.view()
            view = now
            sinceLog += 1
            if (now != last || (now.status is ListenStatus.Playing && sinceLog >= 5)) {
                log.i { "view index=${now.index} status=${now.status} pos=${(now.positionSec * 100).toLong() / 100.0} rate=${playerRate(speed)}" }
                sinceLog = 0
            }
            last = now
            delay(100)
        }
    }
    // The first time each voice's sample plays is reported once, however often it is paused and played again.
    val reported = remember { mutableSetOf<VoiceId>() }
    val playing = view?.status is ListenStatus.Playing
    LaunchedEffect(voice, playing) { if (playing && reported.add(voice)) onPlayed(voice) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { log.i { "app paused: pause" }; session?.stop() }
    DisposableEffect(Unit) { onDispose { log.i { "step left: stop and release" }; session?.stop(); session?.release() } }
    return SampleListen(session, view, message)
}

/**
 * The read-along of the voice step: [book]'s opening two sentences read by [voice] at [speed], one sentence marked and kept in view.
 * A voice change loads that voice's clip at the start of the same sentence and plays on; a speed change sets the rate on the running
 * clip. The toolbar has Play or Pause and the speed ([onSpeed] opens its sheet).
 */
@Composable
internal fun ReadAlong(
    book: StarterBook, voice: VoiceId, speed: Float, isDebug: Boolean, onSpeed: () -> Unit,
    player: ListenPlayer = rememberListenPlayer(), onPlayed: (VoiceId) -> Unit = {}, playTaps: Int = 0, modifier: Modifier = Modifier,
    /** How a voice's clip is read; tests slow it down. */
    clipLoader: suspend (VoiceId) -> Clip? = ::loadClip,
) {
    val listen = rememberSampleListen(book, voice, speed, isDebug, player, onPlayed, playTaps, clipLoader)
    val session = listen.session
    val view = listen.view
    val message = listen.missing
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(20.dp)
    val ink = colors.welcomePageInk
    Column(
        modifier.testTag("read-along-card").clip(shape).background(colors.welcomePage, shape)
            .border(if (eink) 2.dp else Ember.style.border, if (eink) colors.line else colors.chipBorder, shape),
    ) {
        // Large text on a short phone leaves the card little room: the passage keeps it, the book name goes.
        if (!(isLargeText() && isShortScreen())) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(book.title, color = ink, style = Ember.type.bookTitle, maxLines = 1, modifier = Modifier.weight(1f))
            Text(book.where, color = ink, style = Ember.type.meta.copy(fontSize = 13.sp))
        }
        // The passage takes the card's height and scrolls inside it; the sentence being read is always brought into view.
        val scroll = rememberScrollState()
        val placed = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
        var viewport by remember { mutableIntStateOf(0) }
        val current = view?.highlighted?.takeIf { session != null }
        val currentPlace = current?.let { placed[it] }
        LaunchedEffect(current, currentPlace, viewport) {
            val (top, height) = currentPlace ?: return@LaunchedEffect
            val target = when {
                height > viewport || top < scroll.value -> top
                top + height > scroll.value + viewport -> top + height - viewport
                else -> return@LaunchedEffect
            }
            scroll.animateScrollTo(target.coerceIn(0, scroll.maxValue))
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewport = it.height }.testTag("listen-passage")
                .verticalScroll(scroll).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            book.text.forEachIndexed { i, sentence ->
                SentenceRow(
                    sentence, current = current == i, played = (view?.index ?: -1) > i,
                    onTap = { log.i { "tap sentence index=$i" }; session?.tapSentence(i) },
                    modifier = Modifier.onPlaced { placed[i] = it.positionInParent().y.roundToInt() to it.size.height },
                )
            }
        }
        if (message) Text(stringResource(StringRes.onboarding_listen_missing), color = ink, style = Ember.type.meta.copy(fontSize = 14.sp), modifier = Modifier.padding(8.dp).testTag("listen-missing"))
        Box(Modifier.fillMaxWidth().height(Ember.style.border.coerceAtLeast(1.dp)).background(ink.copy(alpha = 0.22f)))
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = PLAY_ROW_BOTTOM), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            ListenSpeedChip(
                stringResource(StringRes.onboarding_voice_speed_value, speedText(speed)),
                stringResource(StringRes.onboarding_voice_speed) + " " + stringResource(StringRes.onboarding_voice_speed_value, speedText(speed)), onSpeed,
            )
            if (session != null) ListenPlayPill(voice.displayName, view?.status, onClick = { session?.togglePlay() })
        }
    }
}

/** The gap between a card's play row and the card's bottom edge: the 48 dp pill must never sit on the card's border (QA-BUG-2903). */
internal val PLAY_ROW_BOTTOM = 12.dp

/** The current sentence is marked by an underline everywhere (and the highlight colour outside E-ink), never by colour alone. */
@Composable
private fun SentenceRow(text: String, current: Boolean, played: Boolean, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(8.dp)
    val currentLabel = stringResource(StringRes.onboarding_listen_sentence_current)
    Box(
        modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape)
            .emberFocusRing(shape)
            .clickable(interactionSource = null, indication = emberIndication(), role = Role.Button, onClick = onTap)
            .then(if (current && !eink) Modifier.background(colors.welcomeHighlight, shape) else Modifier)
            .semantics { selected = current; if (current) stateDescription = currentLabel }
            .testTag(if (current) "listen-sentence-current" else "listen-sentence")
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val style = if (current) SpanStyle(textDecoration = TextDecoration.Underline, fontWeight = if (eink) FontWeight.Bold else null) else SpanStyle()
        Text(
            buildAnnotatedString { withStyle(style) { append(text) } },
            color = colors.welcomePageInk.copy(alpha = if (played && !current) 0.72f else 1f),
            fontFamily = literataFamily(), fontSize = 17.sp, lineHeight = 25.sp,
        )
    }
}
