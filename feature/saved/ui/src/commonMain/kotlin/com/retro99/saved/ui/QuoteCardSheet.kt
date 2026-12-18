package com.retro99.saved.ui

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.CoilImage
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberColors
import com.retro99.base.ui.compose.accentOnNavActive
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberSheetTitle
import com.retro99.base.ui.compose.EmberDialogSize
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.rememberDominantColorState
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.base.ui.compose.frauncesFamily
import com.retro99.base.ui.compose.literataFamily
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.base.ui.sharing.FileShareChoice
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.base.ui.sharing.encodeToPng
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatform
import resources.translations.general_cancel
import resources.translations.reader_contents_collapsed
import resources.translations.reader_contents_expanded
import resources.translations.quote_card_audio_card_text
import resources.translations.quote_card_audio_checking
import resources.translations.quote_card_audio_failed
import resources.translations.quote_card_audio_limited
import resources.translations.quote_card_audio_making
import resources.translations.quote_card_audio_progress
import resources.translations.quote_card_audio_narrator
import resources.translations.quote_card_audio_no_voice
import resources.translations.quote_card_audio_not_here
import resources.translations.quote_card_audio_share
import resources.translations.quote_card_audio_title
import resources.translations.quote_card_audio_voice
import resources.translations.quote_card_audio_web
import resources.translations.quote_card_cover
import resources.translations.quote_card_edit
import resources.translations.quote_card_edit_done
import resources.translations.quote_card_edit_label
import resources.translations.quote_card_format
import resources.translations.quote_card_square
import resources.translations.quote_card_story
import resources.translations.quote_card_download
import resources.translations.quote_card_ember
import resources.translations.quote_card_file
import resources.translations.quote_card_night
import resources.translations.quote_card_paper
import resources.translations.quote_card_preview_a11y
import resources.translations.quote_card_save
import resources.translations.quote_card_save_failed
import resources.translations.quote_card_saved
import resources.translations.quote_card_share_failed
import resources.translations.quote_card_shortened
import resources.translations.quote_card_show_cover
import resources.translations.quote_card_style
import resources.translations.quote_card_title
import resources.translations.quote_card_try_again
import resources.translations.quote_card_with_cover
import resources.translations.saved_share
import com.retro99.base.ui.compose.clipFill
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.stateDescription
import com.retro99.base.ui.compose.EmberChevron
import resources.translations.quote_card_customise
import resources.translations.quote_card_customise_help
import resources.translations.quote_card_share_image

/** Card colours are fixed: the image goes to other people, whatever the app's mode. */
enum class QuoteCardStyle(
    val label: StringResource,
    val ground: Color,
    val ink: Color,
    val ink2: Color,
    val mark: Color,
    val line: Color,
    /** Paper's 1px edge; the dark cards have none. */
    val edge: Color?,
    val coverEdge: Color?,
) {
    Paper(StringRes.quote_card_paper, Color(0xFFF7F1E8), Color(0xFF221A13), Color(0xFF5E5145), Color(0xFFA9561F), Color(0xFFE6DBCB), Color(0xFFE6DBCB), null),
    Night(StringRes.quote_card_night, Color(0xFF16110D), Color(0xFFF2E8DA), Color(0xFFB3A594), Color(0xFFD98A4E), Color(0xFF3A2E23), null, Color(0xFF4A3B2C)),
    Ember(StringRes.quote_card_ember, Color(0xFF8E3B20), Color.White, Color(0xFFF3D9C3), Color(0xFFF3D9C3), Color.White.copy(alpha = 0.28f), null, Color.White.copy(alpha = 0.4f)),
    /** The ground is the cover's own colour (see [coverGround]); [ground] here is only the swatch before one is known. */
    Cover(StringRes.quote_card_cover, Color(0xFF3A3F4A), Color(0xFFF2E8DA), Color(0xFFD7C9B6), Color(0xFFF3D9C3), Color.White.copy(alpha = 0.28f), null, Color.White.copy(alpha = 0.4f)),
}

/** The card's own pixel size; the 300dp preview is drawn ×3.6 into it. */
const val QUOTE_CARD_EXPORT_PX = 1080
internal const val QUOTE_CARD_LONG = 140
internal const val QUOTE_CARD_CUT = 400

/** A clip this young is kept when the sheet closes: the app it was sent to may still be reading it. */
internal const val QUOTE_CLIP_KEEP_MS = 10 * 60_000L



/** "Pride and Prejudice quote.png", safe for every file system. */
internal fun quoteCardFileName(base: String) = safeFileBase(base, fallback = "quote") + ".png"

/** Sent with the image, so a recipient with a screen reader gets the words. */
internal fun quoteCardShareText(quote: String, author: String?, title: String): String =
    "“${quote.trim()}” — " + listOfNotNull(author?.takeIf { it.isNotBlank() }, title.takeIf { it.isNotBlank() }).joinToString(", ")

/** The style the quote card last used on this device; Paper at first (and on E-ink). */
fun Preferences.lastQuoteCardStyle(): QuoteCardStyle =
    QuoteCardStyle.entries.firstOrNull { style -> style.name == getStringOrNull(PreferencesKey.QuoteCardStyle) } ?: QuoteCardStyle.Paper

fun Preferences.rememberQuoteCardStyle(style: QuoteCardStyle) = putString(PreferencesKey.QuoteCardStyle, style.name)

/**
 * The square card, laid out at 300 units wide whatever [size] is, so the preview and the
 * 1080px export are one drawing. Text ignores the system font scale: this is a picture.
 * [capture] receives the drawing at [QUOTE_CARD_EXPORT_PX] square, unclipped.
 */
@Composable
fun QuoteCard(
    quote: String,
    title: String,
    author: String?,
    coverUrl: String?,
    coverKey: String?,
    style: QuoteCardStyle,
    size: Dp,
    modifier: Modifier = Modifier,
    capture: GraphicsLayer? = null,
    format: QuoteCardFormat = QuoteCardFormat.Square,
    /** The Cover style's ground; the cover's colour, or the title's when there is no cover. */
    coverGround: Color = style.ground,
) {
    val unit = size / 300f
    val density = LocalDensity.current
    val text = quoteCardText(quote, format)
    val long = isLongQuote(text)
    val rtl = quoteCardIsRtl(text)
    val ground = if (style == QuoteCardStyle.Cover) coverGround else style.ground
    val story = format == QuoteCardFormat.Story
    val serif = frauncesFamily()
    val bookFont = literataFamily()
    // 1 unit = 1 sp = 1 dp here, scaled to the card's size.
    CompositionLocalProvider(
        LocalDensity provides Density(density.density * unit.value, fontScale = 1f),
        LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) {
        Column(
            modifier
                .noSessionReplay()
                .size(300.dp, quoteCardHeightUnits(format).dp)
                // The ground is also drawn below, inside the capture (the PNG is square); this one is the rounded preview's,
                // filled by shape where a fill inside a clip paints only its rim (the web's first run).
                .clipFill(ground, RoundedCornerShape(12.dp))
                .then(
                    if (capture == null) Modifier else Modifier.drawWithContent {
                        val factor = format.widthPx / this.size.width
                        capture.record(IntSize(format.widthPx, format.heightPx)) {
                            scale(factor, factor, pivot = Offset.Zero) { this@drawWithContent.drawContent() }
                        }
                        drawContent()
                    },
                )
                .background(ground)
                .then(if (style.edge != null) Modifier.border(1.dp, style.edge) else Modifier)
                .padding(start = 26.dp, end = 26.dp, top = if (story) 44.dp else 26.dp, bottom = if (story) 34.dp else 22.dp),
        ) {
            Box(Modifier.height(30.dp)) {
                Text(
                    "“",
                    color = style.mark,
                    style = TextStyle(fontFamily = serif, fontWeight = FontWeight.Bold, fontSize = 60.sp, lineHeight = 60.sp),
                    modifier = Modifier.wrapContentHeight(Alignment.Top, unbounded = true),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), contentAlignment = if (story) Alignment.CenterStart else Alignment.TopStart) {
                val maxFont = quoteCardMaxFont(text, format)
                // Keyed: auto-size keeps its last size when only its ceiling changes (Story back to Square left Story's size on the web).
                key(text, format, maxFont) {
                    Text(
                        text,
                        color = style.ink,
                        style = TextStyle(fontFamily = bookFont, lineHeight = 1.42.em, textDirection = TextDirection.Content, textAlign = TextAlign.Start),
                        // The estimate is the most; a quote that still does not fit steps down rather than spill out.
                        autoSize = TextAutoSize.StepBased(minFontSize = QUOTE_CARD_MIN_FONT.sp, maxFontSize = maxFont.sp),
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(style.line))
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom) {
                if (coverUrl != null) {
                    val shape = RoundedCornerShape(3.dp)
                    Box(
                        Modifier.size(30.dp, 45.dp).clipFill(style.line, shape)
                            .then(if (style.coverEdge != null) Modifier.border(1.dp, style.coverEdge, shape) else Modifier),
                    ) {
                        CoilImage(coverUrl, coverKey, Modifier.size(30.dp, 45.dp), contentScale = ContentScale.Crop)
                    }
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, color = style.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFamily = serif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp))
                    if (!author.isNullOrBlank()) {
                        Text(author, color = style.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = TextStyle(fontFamily = serif, fontStyle = FontStyle.Italic, fontSize = 12.sp, lineHeight = 16.sp))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text("PARROT", color = style.ink2,
                    style = Ember.type.meta.copy(fontSize = 10.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.14.em))
            }
        }
    }
}

private enum class QuoteCardStatus { Idle, Saving, Saved, SaveFailed, ShareFailed }

private enum class ClipStatus { Idle, Making, Failed }

/**
 * "Share as image": the card preview, its format and style (remembered on this device), Show cover,
 * editable text, then Save image and Share, and the audio clip where the platform has it.
 * Wide windows (web) put the preview left and the controls right.
 */
@Composable
fun QuoteCardSheet(
    quote: String,
    title: String,
    author: String?,
    coverUrl: String?,
    coverKey: String?,
    onDismiss: () -> Unit,
    /** What an audio clip is made from; null where the caller has no book context (the clip is then not offered). */
    clipRequest: QuoteClipRequest? = null,
) = QuoteCardSheetContent(quote, title, author, coverUrl, coverKey, onDismiss, clipRequest, customiseOpen = false)

/** The sheet; [customiseOpen] opens it with the Customise controls showing, for screenshot tests of the style pills. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuoteCardSheetContent(
    quote: String,
    title: String,
    author: String?,
    coverUrl: String?,
    coverKey: String?,
    onDismiss: () -> Unit,
    clipRequest: QuoteClipRequest?,
    customiseOpen: Boolean,
) {
    val colors = Ember.colors
    val expandedText = stringResource(StringRes.reader_contents_expanded)
    val collapsedText = stringResource(StringRes.reader_contents_collapsed)
    val preferences: Preferences = koinInject()
    val sharer: FileSharer = koinInject()
    val clips: QuoteAudioClips? = remember { runCatching { KoinPlatform.getKoin().getOrNull<QuoteAudioClips>() }.getOrNull() }
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(preferences.lastQuoteCardStyle()) }
    var format by remember { mutableStateOf(preferences.lastQuoteCardFormat()) }
    var customise by rememberSaveable { mutableStateOf(customiseOpen) }
    var showCover by rememberSaveable { mutableStateOf(true) }
    var edited by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var status by remember { mutableStateOf(QuoteCardStatus.Idle) }
    val layer = rememberGraphicsLayer()
    val web = isWebPlatform()
    val canShare = remember { sharer.canShareFiles }
    val fileName = quoteCardFileName(stringResource(StringRes.quote_card_file, title))
    val cover = coverUrl.takeIf { showCover }
    val source = edited ?: quote
    val cardText = quoteCardText(source, format)
    val dominant by rememberDominantColorState(coverUrl, coverKey, titleGround(title))
    val ground = if (coverUrl == null) titleGround(title) else coverGround(dominant)
    val styleName = stringResource(style.label)
    val formatName = stringResource(format.label())
    val previewLabel = stringResource(
        StringRes.quote_card_preview_a11y,
        cardText,
        listOfNotNull(title, author?.takeIf { it.isNotBlank() }).joinToString(", "),
        "$styleName, $formatName",
    ) + (if (cover != null) stringResource(StringRes.quote_card_with_cover) else "")

    LaunchedEffect(status) {
        if (status == QuoteCardStatus.Saved) {
            delay(2_000)
            status = QuoteCardStatus.Idle
        }
    }
    // A clip may still be on its way to the app the person chose: only the older ones go when the sheet closes.
    DisposableEffect(clips) { onDispose { clips?.cleanUp(QUOTE_CLIP_KEEP_MS) } }
    suspend fun image() = layer.toImageBitmap().encodeToPng()
    fun save() {
        status = QuoteCardStatus.Saving
        scope.launch {
            status = try {
                sharer.saveImage(fileName, image())
                QuoteCardStatus.Saved
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                QuoteCardStatus.SaveFailed
            }
        }
    }
    fun share() {
        status = QuoteCardStatus.Idle
        scope.launch {
            runCatching { sharer.shareImage(fileName, image(), quoteCardShareText(cardText.removeSuffix("…"), author, title), title) }
                .onFailure { error -> if (error is CancellationException) throw error else status = QuoteCardStatus.ShareFailed }
        }
    }

    EmberBottomSheet(onDismiss = onDismiss, dialogSize = EmberDialogSize.L) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 560.dp
            val story = format == QuoteCardFormat.Story
            val previewWidth: Dp = if (wide) (if (story) 190.dp else 280.dp) else (if (story) 190.dp else 300.dp)
            val preview: @Composable () -> Unit = {
                QuoteCard(
                    source, title, author, cover, coverKey, style, previewWidth,
                    capture = layer,
                    format = format,
                    coverGround = ground,
                    modifier = Modifier.clearAndSetSemantics {
                        contentDescription = previewLabel
                        role = Role.Image
                    },
                )
            }
            val heading: @Composable () -> Unit = {
                EmberSheetTitle(stringResource(StringRes.quote_card_title))
            }
            val shortened: @Composable () -> Unit = {
                if (quoteCardWeight(source.replace(Regex("\\s+"), " ").trim()) > format.cutWeight) {
                    Text(stringResource(StringRes.quote_card_shortened), style = Ember.type.meta.copy(fontSize = 13.sp),
                        color = colors.ink2, modifier = Modifier.padding(top = 8.dp))
                }
            }
            val controls: @Composable () -> Unit = {
                // The card and its two actions first; the rest folds into one row (QA-BUG-2424).
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 60.dp)
                        .clickable(role = Role.Button, onClickLabel = null) { customise = !customise }
                        .semantics { stateDescription = if (customise) expandedText else collapsedText },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(StringRes.quote_card_customise), color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(StringRes.quote_card_customise_help), color = colors.ink2, fontSize = 14.sp)
                    }
                    EmberChevron()
                }
                if (customise) {
                EmberSectionLabel(stringResource(StringRes.quote_card_format), Modifier.padding(top = 16.dp, bottom = 8.dp))
                EmberSegmented(
                    options = QuoteCardFormat.entries,
                    selected = format,
                    label = { stringResource(it.label()) },
                    onSelect = { option ->
                        format = option
                        preferences.rememberQuoteCardFormat(option)
                    },
                )
                EmberSectionLabel(stringResource(StringRes.quote_card_style), Modifier.padding(top = 16.dp, bottom = 8.dp))
                val groupLabel = stringResource(StringRes.quote_card_style)
                // Equal pills, fewer per line when the widest label would be cut (Fold outer screen, large font).
                EqualWidthFlowRow(
                    labels = QuoteCardStyle.entries.map { stringResource(it.label) },
                    labelStyle = STYLE_PILL_LABEL,
                    chrome = STYLE_PILL_CHROME,
                    modifier = Modifier.selectableGroup().semantics { contentDescription = groupLabel },
                ) {
                    QuoteCardStyle.entries.forEach { option ->
                        StylePill(option, ground, selected = option == style, Modifier.weight(1f)) {
                            style = option
                            preferences.rememberQuoteCardStyle(option)
                        }
                    }
                }
                if (coverUrl != null) {
                    EmberSwitchRow(
                        title = stringResource(StringRes.quote_card_show_cover),
                        subtitle = null,
                        checked = showCover,
                        onCheckedChange = { showCover = it },
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (editing) {
                    EmberTextField(
                        value = source,
                        onValueChange = { edited = it },
                        label = stringResource(StringRes.quote_card_edit_label),
                        singleLine = false,
                        minLines = 3,
                        maxLines = 8,
                        labelNote = "${quoteCardWeight(quoteCardText(source, format))} / ${format.cutWeight}",
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    EmberButton(stringResource(StringRes.quote_card_edit_done), onClick = { editing = false },
                        style = EmberButtonStyle.Text, modifier = Modifier.offset(x = (-16).dp))
                } else {
                    EmberButton(
                        stringResource(StringRes.quote_card_edit),
                        onClick = {
                            // The person edits what the card shows: the trimmed text, which they can lengthen up to the limit.
                            if (edited == null) edited = cardText
                            editing = true
                        },
                        style = EmberButtonStyle.Text,
                        modifier = Modifier.offset(x = (-16).dp).padding(top = 4.dp),
                    )
                }
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val saved = status == QuoteCardStatus.Saved
                    // Wide: natural widths so a label never wraps; the row wraps instead. Phone: equal halves.
                    val buttonWidth = if (wide) Modifier else Modifier.weight(1f)
                    if (canShare) {
                        EmberButton(stringResource(StringRes.quote_card_share_image), onClick = ::share, modifier = buttonWidth)
                    }
                    EmberButton(
                        text = stringResource(
                            when {
                                saved -> StringRes.quote_card_saved
                                web -> StringRes.quote_card_download
                                else -> StringRes.quote_card_save
                            },
                        ),
                        onClick = { if (!saved) save() },
                        style = if (canShare) EmberButtonStyle.Text else EmberButtonStyle.Primary,
                        loading = status == QuoteCardStatus.Saving,
                        icon = if (saved) Icons.Outlined.Check else null,
                        modifier = buttonWidth,
                    )
                }
                val failure = when (status) {
                    QuoteCardStatus.SaveFailed -> StringRes.quote_card_save_failed to ::save
                    QuoteCardStatus.ShareFailed -> StringRes.quote_card_share_failed to ::share
                    else -> null
                }
                failure?.let { (message, retry) ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(message), color = colors.error, style = Ember.type.meta.copy(fontSize = 14.sp),
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        EmberButton(stringResource(StringRes.quote_card_try_again), onClick = retry, style = EmberButtonStyle.Text)
                    }
                }
                if (customise) QuoteAudioClipSection(
                    clips = clips,
                    request = clipRequest?.copy(text = source, fileBase = stringResource(StringRes.quote_card_file, title)),
                    // Offered when the card holds less than the quote: the clip then can too, and is made faster.
                    cardText = cardText.removeSuffix("…").takeIf { cardText.endsWith("…") },
                    web = web,
                    sharer = sharer,
                    title = title,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            if (wide) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column {
                        preview()
                        Box(Modifier.width(previewWidth)) { shortened() }
                    }
                    Column(Modifier.weight(1f)) {
                        heading()
                        controls()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                ) {
                    heading()
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.align(Alignment.CenterHorizontally), horizontalAlignment = Alignment.CenterHorizontally) {
                        preview()
                        Box(Modifier.width(previewWidth.coerceAtLeast(240.dp))) { shortened() }
                    }
                    controls()
                }
            }
        }
    }
}

private fun QuoteCardFormat.label() = when (this) {
    QuoteCardFormat.Square -> StringRes.quote_card_square
    QuoteCardFormat.Story -> StringRes.quote_card_story
}

/**
 * The audio clip: its button where there is a way to make one, else one plain line saying why
 * there is none. Making it runs off the main thread (the clip source's job); the button shows
 * progress and a failure says so with a way to try again.
 */
@Composable
private fun QuoteAudioClipSection(
    clips: QuoteAudioClips?,
    request: QuoteClipRequest?,
    cardText: String?,
    web: Boolean,
    sharer: FileSharer,
    title: String,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(ClipStatus.Idle) }
    var limited by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var useCardText by rememberSaveable { mutableStateOf(false) }
    val availability by produceState<QuoteClipAvailability?>(null, clips, request?.voiceId, request?.narrators, request?.language) {
        value = when {
            web -> QuoteClipAvailability.Unavailable(QuoteClipReason.Web)
            clips == null || request == null -> QuoteClipAvailability.Unavailable(QuoteClipReason.NotHere)
            else -> clips.availability(request)
        }
    }
    val fileTitle = stringResource(StringRes.quote_card_file, title)
    Column(modifier.fillMaxWidth()) {
        EmberSectionLabel(stringResource(StringRes.quote_card_audio_title), Modifier.padding(top = 16.dp, bottom = 8.dp))
        when (val found = availability) {
            null -> Text(
                stringResource(StringRes.quote_card_audio_checking),
                style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            is QuoteClipAvailability.Unavailable -> Text(
                stringResource(
                    when (found.reason) {
                        QuoteClipReason.Web -> StringRes.quote_card_audio_web
                        QuoteClipReason.NoVoice -> StringRes.quote_card_audio_no_voice
                        QuoteClipReason.NotHere -> StringRes.quote_card_audio_not_here
                    },
                ),
                style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2,
            )
            is QuoteClipAvailability.Available -> {
                Text(
                    stringResource(if (found.narrator) StringRes.quote_card_audio_narrator else StringRes.quote_card_audio_voice),
                    style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2,
                )
                if (cardText != null && !found.narrator) {
                    EmberSwitchRow(
                        title = stringResource(StringRes.quote_card_audio_card_text),
                        subtitle = null,
                        checked = useCardText,
                        onCheckedChange = { useCardText = it },
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                EmberButton(
                    text = stringResource(StringRes.quote_card_audio_share),
                    onClick = {
                        if (status == ClipStatus.Making || request == null || clips == null) return@EmberButton
                        val asked = if (useCardText && cardText != null) request.copy(text = cardText) else request
                        status = ClipStatus.Making
                        progress = null
                        job = scope.launch {
                            when (val result = clips.render(asked) { done, total -> progress = done to total }) {
                                is QuoteClipResult.Ready -> {
                                    limited = result.limited
                                    status = ClipStatus.Idle
                                    // Gone at once if the share sheet is closed unused; else kept for a while, as the app chosen may still be reading it.
                                    val choice = sharer.shareFileAwaitingChoice(result.path, "audio/mp4", fileTitle) {}
                                    if (choice == FileShareChoice.ClosedWithoutChoosing) clips.cleanUp(0L)
                                }
                                QuoteClipResult.Failed -> status = ClipStatus.Failed
                            }
                        }
                    },
                    style = EmberButtonStyle.Soft,
                    loading = status == ClipStatus.Making,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (status == ClipStatus.Making) {
                    val made = progress
                    // The row is below the button, often below the sheet's visible part: scroll it into view.
                    val visible = remember { BringIntoViewRequester() }
                    LaunchedEffect(Unit) { visible.bringIntoView() }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp).bringIntoViewRequester(visible), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (made == null) stringResource(StringRes.quote_card_audio_making)
                            else stringResource(StringRes.quote_card_audio_progress, made.first, made.second),
                            style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2,
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        EmberButton(
                            stringResource(StringRes.general_cancel),
                            onClick = { job?.cancel(); job = null; status = ClipStatus.Idle; progress = null },
                            style = EmberButtonStyle.Text,
                        )
                    }
                }
                if (limited && status == ClipStatus.Idle) {
                    Text(stringResource(StringRes.quote_card_audio_limited), style = Ember.type.meta.copy(fontSize = 13.sp),
                        color = colors.ink2, modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (status == ClipStatus.Failed) {
                    Text(stringResource(StringRes.quote_card_audio_failed), color = colors.error, style = Ember.type.meta.copy(fontSize = 14.sp),
                        modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
}

/** 48dp pill with an 18dp swatch of the card's ground; selected = navActive fill, 1.5dp accent outline. */
@Composable
private fun StylePill(option: QuoteCardStyle, coverGround: Color, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = CircleShape
    Row(
        modifier.height(48.dp).clipFill(if (selected) colors.navActive else Color.Transparent, shape)
            .border(if (eink) 2.dp else 1.5.dp, stylePillOutline(colors, selected), shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp).clipFill(if (option == QuoteCardStyle.Cover) coverGround else option.ground, CircleShape).border(1.5.dp, (if (selected) readableOnNavActive(colors, colors.ink) else colors.ink).copy(alpha = if (eink) 1f else 0.25f), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(option.label), color = if (selected) colors.chipSelectedText else colors.ink,
            style = LocalTextStyle.current.merge(STYLE_PILL_LABEL), maxLines = 1)
    }
}

/** The selected pill's outline sits on navActive, where E-ink's accent is as black as the fill. */
internal fun stylePillOutline(colors: EmberColors, selected: Boolean): Color =
    if (selected) accentOnNavActive(colors) else colors.chipBorder

private val STYLE_PILL_LABEL = TextStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp)

/** Padding, swatch and gap beside the label, with 2dp to spare for rounding. */
private val STYLE_PILL_CHROME = 10.dp + 18.dp + 8.dp + 10.dp + 2.dp
