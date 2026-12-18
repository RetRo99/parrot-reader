package com.retro99.reader.ui.reader.comic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.reader.ui.model.comicSpreadOf
import com.retro99.reader.ui.model.comicSpreadOnScreen
import com.retro99.reader.ui.model.comicSpreads
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import resources.translations.reader_comic_current
import resources.translations.reader_comic_direction
import resources.translations.reader_comic_direction_ltr
import resources.translations.reader_comic_direction_ltr_note
import resources.translations.reader_comic_direction_rtl
import resources.translations.reader_comic_direction_rtl_note
import resources.translations.reader_comic_fit_width_note
import resources.translations.reader_comic_got_it
import resources.translations.reader_comic_show_tap_zones
import resources.translations.reader_comic_tap_body_ltr
import resources.translations.reader_comic_tap_body_rtl
import resources.translations.reader_comic_tap_title
import resources.translations.reader_comic_tap_zone_middle
import resources.translations.reader_comic_two_pages
import resources.translations.reader_comic_two_pages_auto_note
import resources.translations.reader_comic_two_pages_off
import resources.translations.reader_comic_two_pages_off_note
import resources.translations.reader_fit
import resources.translations.reader_fit_page
import resources.translations.reader_fit_page_note
import resources.translations.reader_fit_width
import resources.translations.reader_next_page
import resources.translations.reader_overlay_contents
import resources.translations.reader_overlay_display
import resources.translations.reader_page_number
import resources.translations.reader_page_number_current
import resources.translations.reader_page_of_pages
import resources.translations.reader_pages_left
import resources.translations.reader_pages_spread_of
import resources.translations.reader_previous_page
import resources.translations.reader_slider_description
import resources.translations.settings_scroll_mode_auto
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.fitsTwoFixedPages
import androidx.compose.ui.unit.DpSize

private const val MAX_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** Two pages side by side need a wide window held sideways that is not a phone (design, ComicWide). */
fun comicShowsTwoPages(twoPagesSetting: Boolean, width: Dp, height: Dp): Boolean =
    twoPagesSetting && fitsTwoFixedPages(DpSize(width, height))

/**
 * The comic pages: a pager of spreads (one page, or two on a wide window), tap zones, swipe,
 * pinch and double-tap zoom. [onShown] reports the settled spread's first page.
 */
@Composable
internal fun ComicPages(
    state: ComicUiState,
    onShown: (page: Int, twoPages: Boolean) -> Unit,
    onTapMiddle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    BoxWithConstraints(modifier.fillMaxSize().background(colors.bg)) {
        val twoPages = comicShowsTwoPages(state.settings.twoPages, maxWidth, maxHeight)
        val wide = if (twoPages) state.widePages else emptySet()
        val spreads = remember(state.pages.size, twoPages, wide) { comicSpreads(state.pages.size, twoPages, wide) }
        val target = comicSpreadOf(state.page, spreads)
        // A new pager when the pairing changes: its pages are other spreads.
        key(twoPages, wide) {
            val pager = rememberPagerState(initialPage = target) { spreads.size }
            val scope = rememberCoroutineScope()
            var zoomed by remember { mutableStateOf(false) }
            LaunchedEffect(pager) {
                snapshotFlow { pager.settledPage }.collect { settled ->
                    spreads.getOrNull(settled)?.let { spread -> onShown(spread.first(), twoPages) }
                }
            }
            // A jump (slider, contents, bookmark, sync, keys) moves the pager.
            LaunchedEffect(target) {
                if (pager.currentPage != target) {
                    if (kotlin.math.abs(pager.currentPage - target) == 1) pager.animateScrollToPage(target)
                    else pager.scrollToPage(target)
                }
            }
            HorizontalPager(
                state = pager,
                // Right to left: page 1 at the right, swiping right turns to the next.
                reverseLayout = state.rightToLeft,
                beyondViewportPageCount = 1,
                userScrollEnabled = !zoomed,
                key = { index -> spreads[index].first() },
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val spread = spreads[index]
                ZoomableSpread(
                    resetKey = pager.settledPage,
                    onZoomed = { zoomed = it },
                    onTap = { fraction ->
                        val third = when {
                            fraction < 1f / 3 -> -1
                            fraction > 2f / 3 -> 1
                            else -> 0
                        }
                        if (third == 0) {
                            onTapMiddle()
                        } else {
                            // The right side is next left to right; the left side is next right to left.
                            val forward = if (state.rightToLeft) third < 0 else third > 0
                            val next = pager.currentPage + if (forward) 1 else -1
                            if (next in spreads.indices) scope.launch { pager.animateScrollToPage(next) }
                        }
                    },
                ) {
                    SpreadContent(
                        pages = comicSpreadOnScreen(spread, state.rightToLeft),
                        twoPages = twoPages,
                        fitWidth = state.settings.fitWidth,
                        source = state.source,
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableSpread(
    resetKey: Int,
    onZoomed: (Boolean) -> Unit,
    onTap: (xFraction: Float) -> Unit,
    content: @Composable () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(resetKey) {
        scale = 1f
        offset = Offset.Zero
        onZoomed(false)
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { point -> onTap(point.x / size.width) },
                    onDoubleTap = { point ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = DOUBLE_TAP_ZOOM
                            // Zoom in on the tapped point.
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            offset = (centre - point) * (DOUBLE_TAP_ZOOM - 1f)
                        }
                        onZoomed(scale > 1f)
                    },
                )
            }
            .pointerInput(Unit) {
                // Pinch always zooms; one finger pans only while zoomed, so the pager swipes at 1x.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pinching = event.changes.count { it.pressed } > 1
                        if (pinching || scale > 1f) {
                            val newScale = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                            val maxX = size.width * (newScale - 1f) / 2f
                            val maxY = size.height * (newScale - 1f) / 2f
                            val moved = offset + event.calculatePan()
                            scale = newScale
                            offset = if (newScale <= 1f) Offset.Zero
                                else Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                            onZoomed(scale > 1f)
                            event.changes.forEach { change -> if (change.positionChanged()) change.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    ) {
        content()
    }
}

@Composable
private fun SpreadContent(pages: List<Int>, twoPages: Boolean, fitWidth: Boolean, source: ComicPageSource?) {
    val gutter = Ember.colors.ink.copy(alpha = 0.18f)
    val row: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(rowModifier, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            pages.forEachIndexed { slot, page ->
                // The two pages meet in the middle; a page alone in a two-page window stays centred.
                val alignment = when {
                    pages.size == 1 -> Alignment.Center
                    slot == 0 -> Alignment.CenterEnd
                    else -> Alignment.CenterStart
                }
                if (slot == 1) Box(Modifier.width(1.dp).fillMaxHeight().background(gutter))
                ComicPageImage(
                    source = source,
                    index = page,
                    contentScale = if (fitWidth) ContentScale.FillWidth else ContentScale.Fit,
                    alignment = alignment,
                    modifier = Modifier.weight(1f).then(if (fitWidth) Modifier else Modifier.fillMaxHeight()),
                )
            }
        }
    }
    if (fitWidth) {
        // A page shorter than the window (a tall phone) sits in the middle, as in Fit page.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val window = maxHeight
            Box(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = window),
                contentAlignment = Alignment.Center,
            ) { row(Modifier.fillMaxWidth()) }
        }
    } else {
        row(Modifier.fillMaxSize())
    }
}

/**
 * One page's picture, decoded by Coil at the size it is shown. A page this platform cannot
 * decode (AVIF where the browser or Android lacks it; iPhone decodes AVIF through ImageIO) shows a numbered placeholder; it keeps
 * its place so page numbers match every device.
 */
@Composable
internal fun ComicPageImage(
    source: ComicPageSource?,
    index: Int,
    contentScale: ContentScale,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
) {
    val bytes by produceState<ByteArray?>(null, source, index) { value = source?.page(index) }
    var failed by remember(bytes) { mutableStateOf(false) }
    Box(modifier, contentAlignment = alignment) {
        val data = bytes
        if (data == null || failed) {
            PagePlaceholder(index, if (source == null) Modifier.fillMaxSize() else Modifier.fillMaxSize().aspectRatio(2f / 3f, matchHeightConstraintsFirst = true))
        } else {
            AsyncImage(
                model = ImageRequest.Builder(LocalPlatformContext.current).data(data).comicPageDecoder(data).build(),
                contentDescription = null,
                contentScale = contentScale,
                alignment = alignment,
                onError = { failed = true },
                onSuccess = { success ->
                    val size = success.painter.intrinsicSize
                    if (size.isSpecified) source?.onPageSize(index, size.width, size.height)
                },
                modifier = if (contentScale == ContentScale.FillWidth) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
            )
        }
    }
}

/** Picks the decoder for a page's [bytes] where this platform's default cannot (AVIF on iPhone). */
internal expect fun ImageRequest.Builder.comicPageDecoder(bytes: ByteArray): ImageRequest.Builder

/** A labelled page placeholder ("[Comic page 12]"): previews, and pages that cannot be shown. */
@Composable
private fun PagePlaceholder(index: Int, modifier: Modifier) {
    val colors = Ember.colors
    Box(
        modifier.background(Color.White).border(1.dp, colors.line),
        contentAlignment = Alignment.Center,
    ) {
        Text("[Comic page ${index + 1}]", color = Color(0xFF6B5E52), fontSize = 13.sp)
    }
}

/** "Page 12 of 48" or "Pages 12–13 of 48" for the spread starting at 0-based [page]. */
@Composable
internal fun comicPageLine(page: Int, lastShown: Int, pageCount: Int): String =
    if (lastShown > page) stringResource(StringRes.reader_pages_spread_of, page + 1, lastShown + 1, pageCount)
    else stringResource(StringRes.reader_page_of_pages, page + 1, pageCount)

/**
 * The comic's bottom panel: page line, slider (stepper on e-ink) and the Contents and Display
 * tiles. [compactHeight]: a phone held sideways, everything in one row.
 */
@Composable
internal fun ComicControlsPanel(
    state: ComicUiState,
    lastShown: Int,
    isEink: Boolean,
    compactHeight: Boolean,
    onGoTo: (Int) -> Unit,
    onContents: () -> Unit,
    onDisplay: () -> Unit,
    tile: @Composable (label: String, icon: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val pageCount = state.pages.size
    var preview by remember { mutableStateOf<Int?>(null) }
    val shownPage = preview ?: state.page
    val shownLast = if (preview != null) preview!! else lastShown
    val pageLine: @Composable (Modifier) -> Unit = { lineModifier ->
        Row(lineModifier, verticalAlignment = Alignment.CenterVertically) {
            Text(
                comicPageLine(shownPage, shownLast, pageCount),
                color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            val left = (pageCount - 1 - shownLast).coerceAtLeast(0)
            if (left > 0) Text(pluralStringResource(PluralRes.reader_pages_left, left, left), color = colors.ink2, fontSize = 13.sp)
        }
    }
    val slider: @Composable (Modifier) -> Unit = { sliderModifier ->
        FixedPageSlider(
            page = state.page,
            pageCount = pageCount,
            rightToLeft = state.rightToLeft,
            isEink = isEink,
            source = state.source,
            onPreview = { preview = it },
            onCommit = { page ->
                preview = null
                onGoTo(page)
            },
            modifier = sliderModifier,
        )
    }
    val tiles: @Composable (Modifier) -> Unit = { tilesModifier ->
        Row(tilesModifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tile(stringResource(StringRes.reader_overlay_contents), { Icon(Icons.Outlined.GridView, null) }, onContents, Modifier.weight(1f))
            tile(
                stringResource(StringRes.reader_overlay_display),
                { Text("Aa", style = Ember.type.cardTitle, color = colors.ink, modifier = Modifier.noSessionReplay().clearAndSetSemantics {}) },
                onDisplay,
                Modifier.weight(1f),
            )
        }
    }
    Surface(
        modifier = modifier.fillMaxWidth()
            .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier),
        shape = shape,
        color = colors.surface,
        shadowElevation = if (isEink) 0.dp else 2.dp,
    ) {
        if (compactHeight) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    pageLine(Modifier.fillMaxWidth())
                    slider(Modifier.fillMaxWidth())
                }
                tiles(Modifier.width(200.dp))
            }
        } else {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth().navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    pageLine(Modifier.fillMaxWidth())
                    slider(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    tiles(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/**
 * The page slider shared by comics and PDFs: the page turns on release; while dragging, a
 * bubble shows the page's thumbnail. Right to left puts page 1 at the right edge. E-ink: a
 * stepper instead. [page] and the callbacks are 0-based.
 */
@Composable
internal fun FixedPageSlider(
    page: Int,
    pageCount: Int,
    rightToLeft: Boolean,
    isEink: Boolean,
    source: ComicPageSource?,
    onPreview: (Int?) -> Unit,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val description = stringResource(
        StringRes.reader_slider_description,
        stringResource(StringRes.reader_page_of_pages, page + 1, pageCount),
    )
    if (isEink || pageCount < 2) {
        Row(modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isEink) {
                StepButton(Icons.Default.Remove, stringResource(StringRes.reader_previous_page), enabled = page > 0) { onCommit(page - 1) }
                Text(
                    stringResource(StringRes.reader_page_of_pages, page + 1, pageCount),
                    color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                StepButton(Icons.Default.Add, stringResource(StringRes.reader_next_page), enabled = page < pageCount - 1) { onCommit(page + 1) }
            }
        }
        return
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val value = dragging ?: page.toFloat()
    BoxWithConstraints(modifier) {
        val trackWidth = maxWidth
        CompositionLocalProvider(LocalLayoutDirection provides if (rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Slider(
                value = value,
                onValueChange = { moved ->
                    dragging = moved
                    onPreview(moved.roundToInt())
                },
                onValueChangeFinished = {
                    val target = (dragging ?: page.toFloat()).roundToInt()
                    dragging = null
                    onPreview(null)
                    onCommit(target)
                },
                valueRange = 0f..(pageCount - 1).toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = colors.accent,
                    activeTrackColor = colors.accent,
                    inactiveTrackColor = colors.track,
                ),
                modifier = Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = description },
            )
        }
        dragging?.let { held ->
            val shownPage = held.roundToInt()
            val fraction = held / (pageCount - 1)
            val x = trackWidth * (if (rightToLeft) 1f - fraction else fraction)
            SliderBubble(
                source = source,
                page = shownPage,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset((x - 48.dp).roundToPx().coerceIn(0, (trackWidth - 96.dp).roundToPx().coerceAtLeast(0)), -(160.dp).roundToPx()) },
            )
        }
    }
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp).border(2.dp, colors.ink, RoundedCornerShape(12.dp)),
    ) { Icon(icon, contentDescription = label, tint = if (enabled) colors.ink else colors.ink2) }
}

@Composable
private fun SliderBubble(source: ComicPageSource?, page: Int, modifier: Modifier) {
    val colors = Ember.colors
    Column(
        modifier
            .width(96.dp)
            .clipFill(colors.surface, RoundedCornerShape(12.dp))
            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ComicPageImage(
            source = source,
            index = page,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(width = 72.dp, height = 108.dp).clip(RoundedCornerShape(4.dp)),
        )
        Text(
            stringResource(StringRes.reader_page_number, page + 1),
            color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** The Contents sheet's Pages tab: a grid of thumbnails, the current page outlined. */
@Composable
internal fun ComicPagesGrid(
    state: ComicUiState,
    lastShown: Int,
    onGoTo: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    BoxWithConstraints(modifier) {
        val columns = if (maxWidth >= 560.dp) 4 else 3
        val grid = rememberLazyGridState(initialFirstVisibleItemIndex = state.page)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = grid,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        ) {
            itemsIndexed(state.pages, key = { index, _ -> index }) { index, _ ->
                val current = index in state.page..lastShown
                val label = stringResource(if (current) StringRes.reader_page_number_current else StringRes.reader_page_number, index + 1)
                Column(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onGoTo(index) }
                        .semantics(mergeDescendants = true) { contentDescription = label },
                ) {
                    ComicPageImage(
                        source = state.source,
                        index = index,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(4.dp))
                            .border(if (current) 3.dp else 1.dp, if (current) colors.accent else colors.line, RoundedCornerShape(4.dp)),
                    )
                    Row(Modifier.padding(top = 4.dp).noSessionReplay().clearAndSetSemantics {}) {
                        Text("${index + 1}", color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        if (current) {
                            Text(
                                " " + stringResource(StringRes.reader_comic_current),
                                color = colors.accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Display: Fit, Two pages and Reading direction; changes apply at once behind the sheet. */
@Composable
internal fun ComicDisplaySheet(
    state: ComicUiState,
    onAction: (ComicAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Ember.colors
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp).navigationBarsPadding()) {
            Text(
                stringResource(StringRes.reader_overlay_display),
                style = Ember.type.cardTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
                color = colors.ink,
                modifier = Modifier.semantics { heading() }.padding(bottom = 8.dp),
            )
            DisplaySection(
                label = stringResource(StringRes.reader_fit),
                options = listOf(false, true),
                selected = state.settings.fitWidth,
                optionLabel = { stringResource(if (it) StringRes.reader_fit_width else StringRes.reader_fit_page) },
                note = stringResource(if (state.settings.fitWidth) StringRes.reader_comic_fit_width_note else StringRes.reader_fit_page_note),
                onSelect = { onAction(ComicAction.SetFitWidth(it)) },
            )
            DisplaySection(
                label = stringResource(StringRes.reader_comic_two_pages),
                options = listOf(true, false),
                selected = state.settings.twoPages,
                optionLabel = { stringResource(if (it) StringRes.settings_scroll_mode_auto else StringRes.reader_comic_two_pages_off) },
                note = stringResource(if (state.settings.twoPages) StringRes.reader_comic_two_pages_auto_note else StringRes.reader_comic_two_pages_off_note),
                onSelect = { onAction(ComicAction.SetTwoPages(it)) },
            )
            DisplaySection(
                label = stringResource(StringRes.reader_comic_direction),
                options = listOf(false, true),
                selected = state.rightToLeft,
                optionLabel = { stringResource(if (it) StringRes.reader_comic_direction_rtl else StringRes.reader_comic_direction_ltr) },
                note = stringResource(if (state.rightToLeft) StringRes.reader_comic_direction_rtl_note else StringRes.reader_comic_direction_ltr_note),
                onSelect = { onAction(ComicAction.SetRightToLeft(it)) },
            )
            EmberButton(
                text = stringResource(StringRes.reader_comic_show_tap_zones),
                onClick = { onAction(ComicAction.ShowTapZones) },
                style = com.retro99.base.ui.compose.EmberButtonStyle.Text,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun <T> DisplaySection(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: @Composable (T) -> String,
    note: String,
    onSelect: (T) -> Unit,
) {
    val colors = Ember.colors
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(label, color = colors.ink2, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        EmberSegmented(options = options, selected = selected, label = optionLabel, onSelect = onSelect)
        Text(note, color = colors.ink2, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** The tap-zone guide: shown the first time any comic opens, and from Display. */
@Composable
internal fun ComicTapZonesOverlay(
    rightToLeft: Boolean,
    isEink: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** The page area inside the screen: the zone lines and labels stay off the top and bottom bars. */
    pageArea: PaddingValues = PaddingValues(),
) {
    val colors = Ember.colors
    val night = colors.bg.luminanceBelowHalf()
    val scrim = if (isEink) Color.Transparent else colors.ink.copy(alpha = if (night) 0.70f else 0.55f).let {
        // Night's ink is light: the scrim stays dark.
        if (night) Color.Black.copy(alpha = 0.70f) else it
    }
    val lineColor = if (isEink) Color.Black else Color.White.copy(alpha = 0.8f)
    val previous = stringResource(StringRes.reader_previous_page)
    val next = stringResource(StringRes.reader_next_page)
    val labels = listOf(
        if (rightToLeft) next else previous,
        stringResource(StringRes.reader_comic_tap_zone_middle),
        if (rightToLeft) previous else next,
    )
    Box(
        modifier
            .fillMaxSize()
            .background(scrim)
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
    ) {
        Row(
            Modifier.fillMaxSize().padding(pageArea).noSessionReplay().clearAndSetSemantics {}.drawBehind {
                val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                val stroke = (if (isEink) 2.dp else 1.5.dp).toPx()
                listOf(size.width / 3f, size.width * 2f / 3f).forEach { x ->
                    drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), stroke, pathEffect = dash)
                }
            },
        ) {
            labels.forEach { text ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(
                        text,
                        color = colors.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .clipFill(colors.surface, RoundedCornerShape(50))
                            .then(if (isEink) Modifier.border(2.dp, Color.Black, RoundedCornerShape(50)) else Modifier)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 96.dp, start = 20.dp, end = 20.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clipFill(colors.surface, RoundedCornerShape(20.dp))
                .then(if (isEink) Modifier.border(2.dp, Color.Black, RoundedCornerShape(20.dp)) else Modifier)
                .padding(20.dp),
        ) {
            Text(
                stringResource(StringRes.reader_comic_tap_title),
                style = Ember.type.cardTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(if (rightToLeft) StringRes.reader_comic_tap_body_rtl else StringRes.reader_comic_tap_body_ltr),
                color = colors.ink2, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp),
            )
        }
        EmberButton(
            text = stringResource(StringRes.reader_comic_got_it),
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 40.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
        )
    }
}

private fun Color.luminanceBelowHalf(): Boolean = (0.2126f * red + 0.7152f * green + 0.0722f * blue) < 0.5f
