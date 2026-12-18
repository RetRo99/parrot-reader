package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TabletAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.welcome_any_device
import resources.translations.welcome_eink_ready
import resources.translations.welcome_works_offline

private const val WELCOME_ART_HEIGHT = 450f
private const val WELCOME_ART_BOTTOM = 364f
private const val WELCOME_PILL_TOP = 316f
private const val WELCOME_PILL_TOUCH = 48f

/**
 * The page the welcome picture shows: the opening of the app's own Frankenstein (Letter 1), the same two sentences as the bundled
 * voice clips (a test in the onboarding module keeps them equal to the starter book's).
 */
val WELCOME_PAGE_SENTENCES: List<String> = listOf(
    "You will rejoice to hear that no disaster has accompanied the commencement of an enterprise which you have regarded with such evil forebodings.",
    "I arrived here yesterday, and my first task is to assure my dear sister of my welfare and increasing confidence in the success of my undertaking.",
)

/**
 * A player wired to the picture: [highlighted] is the sentence being read (null while idle, so nothing is marked), [fraction] how far
 * the clip is, [length] its length as "m:ss", [description] what a screen reader says of the button ("Play sample, Heart"). A panel
 * given none draws no player pill at all.
 */
class WelcomeReadAlong(
    val highlighted: Int?,
    val playing: Boolean,
    val fraction: Float,
    val length: String,
    val description: String,
    val onToggle: () -> Unit,
)

/** A clip length as "m:ss" (12.4 seconds is "0:12"). */
fun welcomeClipLength(seconds: Double): String {
    val whole = seconds.coerceAtLeast(0.0).toInt()
    return "${whole / 60}:${(whole % 60).toString().padStart(2, '0')}"
}

/**
 * The drawing's scale in fit mode: as the panel's [panelHeight] allows, and as the art's [areaHeight] allows once a gap of 6 dp
 * (and, with a player pill, its whole 48 dp touch box, which does not shrink with the drawing) is left under the pill.
 */
fun welcomeFitScale(panelHeight: Float, areaHeight: Float, withPlayer: Boolean): Float =
    minOf(panelHeight / WELCOME_ART_HEIGHT, (areaHeight - 6f - if (withPlayer) WELCOME_PILL_TOUCH else 0f) / WELCOME_PILL_TOP).coerceIn(0f, 1f)

/**
 * The read-along picture of the welcome screens (sign-in welcome, setup's start screen): a page read aloud with its
 * sentence highlighted while it is read, a player pill when [readAlong] is wired, and the feature chips. [chipsModifier] places the chips (a centred column on wide
 * screens); [centerArtwork] centres the artwork vertically in fit mode instead of pinning it to the top.
 */
@Composable
fun WelcomeHeroPanel(
    height: Dp,
    chapterLabel: String,
    modifier: Modifier = Modifier,
    fitArtwork: Boolean = false,
    shape: Shape = RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp),
    chipsModifier: Modifier = Modifier,
    centerArtwork: Boolean = false,
    readAlong: WelcomeReadAlong? = null,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val panelShape = shape
    val chips = Modifier.fillMaxWidth().then(chipsModifier).padding(horizontal = 18.dp).padding(bottom = 32.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clipFill(colors.welcomeHero, panelShape)
            .then(if (isEink) Modifier.border(2.dp, colors.line, panelShape) else Modifier),
    ) {
        if (fitArtwork) {
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                    // Leave a gap even when translated chips wrap onto two lines.
                    // The pill's 48 dp touch box does not shrink with the drawing, so it must fit whole under the clip.
                    val scale = welcomeFitScale(height.value, maxHeight.value, withPlayer = readAlong != null)
                    val top = if (centerArtwork) ((maxHeight.value - (WELCOME_PILL_TOP * scale + if (readAlong != null) WELCOME_PILL_TOUCH else 0f)) / 2f).coerceAtLeast(0f).dp else 0.dp
                    WelcomeArtwork(
                        chapterLabel,
                        scale,
                        Modifier.padding(top = top).wrapContentHeight(Alignment.Top, unbounded = true),
                        coverOrigin = TransformOrigin(0.5f, 0f),
                        readAlong = readAlong,
                    )
                }
                WelcomeFeatureChips(chips)
            }
        } else {
            val scale = minOf(height.value / WELCOME_ART_HEIGHT, (height.value - 68f) / WELCOME_ART_BOTTOM)
                .coerceIn(0.4f, 1f)
            WelcomeArtwork(chapterLabel, scale, readAlong = readAlong)
            WelcomeFeatureChips(Modifier.align(Alignment.BottomCenter).then(chips))
        }
    }
}

@Composable
private fun WelcomeArtwork(
    chapterLabel: String,
    scale: Float,
    modifier: Modifier = Modifier,
    coverOrigin: TransformOrigin = TransformOrigin.Center,
    readAlong: WelcomeReadAlong? = null,
) {
    val colors = Ember.colors
    // The covers and page are decorative; the chips keep their own description and the player pill (when wired) its button.
    // A drawing scaled as a whole: its page text ignores the font scale, or large text spills out of the page.
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1f),
    ) {
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().noSessionReplay().clearAndSetSemantics { }) {
        DemoBookCover(
            color = colors.welcomeCoverGreen,
            rotation = -10f,
            x = -112.dp * scale,
            y = 134.dp * scale,
            scale = scale,
            origin = coverOrigin,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        DemoBookCover(
            color = colors.welcomeCoverRed,
            rotation = 10f,
            x = 112.dp * scale,
            y = 134.dp * scale,
            scale = scale,
            origin = coverOrigin,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        DemoPage(chapterLabel = chapterLabel, highlighted = readAlong?.highlighted, scale = scale, modifier = Modifier.align(Alignment.TopCenter))
        }
        if (readAlong != null) DemoPlayerPill(readAlong, scale = scale, modifier = Modifier.align(Alignment.TopCenter))
    }
    }
}

@Composable
private fun DemoBookCover(
    color: androidx.compose.ui.graphics.Color,
    rotation: Float,
    x: androidx.compose.ui.unit.Dp,
    y: androidx.compose.ui.unit.Dp,
    scale: Float,
    origin: TransformOrigin,
    modifier: Modifier = Modifier,
) {
    val isEink = Ember.style.isEink
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = modifier
            .offset(x = x, y = y)
            .size(width = 176.dp, height = 200.dp)
            .graphicsLayer {
                rotationZ = rotation
                scaleX = scale
                scaleY = scale
                transformOrigin = origin
            }
            .testTag("welcome-back-cover")
            .clipFill(color, shape)
            .then(if (isEink) Modifier.border(2.dp, Ember.colors.line, shape) else Modifier),
    )
}

@Composable
private fun DemoPage(
    chapterLabel: String,
    highlighted: Int?,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val pageShape = RoundedCornerShape(12.dp)
    val pageText = WELCOME_PAGE_SENTENCES.joinToString(" ")
    // The marked range: the sentence being read, none while idle.
    val highlightStart = highlighted?.let { i -> WELCOME_PAGE_SENTENCES.take(i).sumOf { it.length + 1 } } ?: 0
    val highlightEnd = highlighted?.let { highlightStart + WELCOME_PAGE_SENTENCES[it].length } ?: 0
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }

    Column(
        modifier = modifier
            .offset(y = 90.dp * scale)
            .width(274.dp)
            .height(250.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 0f)
            }
            .clipFill(colors.welcomePage, pageShape)
            .then(if (isEink) Modifier.border(2.dp, colors.line, pageShape) else Modifier)
            .padding(horizontal = 18.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = chapterLabel,
            fontFamily = literataFamily(),
            fontSize = 10.sp,
            letterSpacing = 2.sp,
            color = colors.welcomePageInk.copy(alpha = if (isEink) 1f else 0.6f),
            maxLines = 1,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = pageText,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(if (highlighted != null) "welcome-reading" else "welcome-idle")
                .drawBehind {
                    val layout = textLayout ?: return@drawBehind
                    val boxesByLine = (highlightStart until highlightEnd)
                        .mapNotNull { index ->
                            val bounds = layout.getBoundingBox(index)
                            if (bounds.width <= 0f) null else layout.getLineForOffset(index) to bounds
                        }
                        .groupBy({ it.first }, { it.second })

                    boxesByLine.values.forEach { boxes ->
                        val left = boxes.minOf { it.left }
                        val right = boxes.maxOf { it.right }
                        val top = boxes.minOf { it.top }
                        val bottom = boxes.maxOf { it.bottom }
                        if (isEink) {
                            val underlineY = bottom + 1.dp.toPx()
                            drawLine(
                                color = colors.line,
                                start = Offset(left, underlineY),
                                end = Offset(right, underlineY),
                                strokeWidth = 2.dp.toPx(),
                            )
                        } else {
                            val horizontalPad = 2.dp.toPx()
                            val verticalPad = 1.dp.toPx()
                            drawRoundRect(
                                color = colors.welcomeHighlight,
                                topLeft = Offset(left - horizontalPad, top - verticalPad),
                                size = Size(
                                    right - left + horizontalPad * 2,
                                    bottom - top + verticalPad * 2,
                                ),
                                cornerRadius = CornerRadius(3.dp.toPx()),
                            )
                        }
                    }
                },
            onTextLayout = { textLayout = it },
            fontFamily = literataFamily(),
            // Two whole sentences of Letter 1 on the page: 13sp (the E-ink floor), nine lines that end above the player pill.
            fontSize = 13.sp,
            lineHeight = 18.5.sp,
            color = colors.welcomePageInk,
            textAlign = TextAlign.Start,
            maxLines = 9,
        )
    }
}

@Composable
private fun DemoPlayerPill(
    readAlong: WelcomeReadAlong,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val shape = CircleShape
    // The touch area is this unscaled 48 dp box; only the drawing inside it shrinks with the picture.
    Box(
        modifier = modifier
            .offset(y = WELCOME_PILL_TOP.dp * scale)
            .width(200.dp)
            .height(WELCOME_PILL_TOUCH.dp)
            .testTag("welcome-play")
            .clickable(role = Role.Button, onClick = readAlong.onToggle)
            .semantics { contentDescription = readAlong.description },
    ) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 0f)
            }
            .shadow(if (isEink) 0.dp else Ember.style.coverElevation, shape)
            .clipFill(colors.surface, shape)
            .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clipFill(colors.accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (readAlong.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier.size(16.dp),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val barHeights = listOf(12, 18, 10, 24, 30, 21, 34, 18, 28, 14, 23, 12, 18, 10)
            barHeights.forEachIndexed { index, barHeight ->
                val played = index < (readAlong.fraction * barHeights.size).toInt()
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(barHeight.dp)
                        .clipFill(einkBarFill(played, isEink, colors.accent, colors.ink2.copy(alpha = 0.48f), colors.surface), CircleShape)
                        // E-ink allows only black and white: an unplayed bar is white with a black outline.
                        .then(if (isEink && !played) Modifier.border(1.dp, colors.line, CircleShape) else Modifier),
                )
            }
        }
        Text(
            text = readAlong.length,
            style = Ember.type.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = colors.ink2,
            maxLines = 1,
        )
    }
    }
}

@Composable
fun WelcomeFeatureChips(modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val offline = stringResource(StringRes.welcome_works_offline)
    val anyDevice = stringResource(StringRes.welcome_any_device)
    val einkReady = stringResource(StringRes.welcome_eink_ready)

    Row(
        // Min intrinsic height: a chip whose text wraps to two lines makes all three the same height.
        modifier = modifier.height(IntrinsicSize.Min).clearAndSetSemantics {
            contentDescription = "$offline · $anyDevice · $einkReady"
            traversalIndex = 2f
        },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeatureChip(
            label = offline,
            icon = Icons.Filled.Download,
            modifier = Modifier.weight(1f),
            isEink = isEink,
        )
        FeatureChip(
            label = anyDevice,
            icon = Icons.Filled.Sync,
            modifier = Modifier.weight(1f),
            isEink = isEink,
        )
        FeatureChip(
            label = einkReady,
            icon = Icons.Filled.TabletAndroid,
            modifier = Modifier.weight(1f),
            isEink = isEink,
        )
    }
}

@Composable
private fun FeatureChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isEink: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val shape = CircleShape
    Row(
        modifier = modifier
            .heightIn(min = 30.dp)
            .fillMaxHeight()
            .clipFill(if (isEink) colors.surface else colors.welcomeChip, shape)
            .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accentText,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = colors.accentText,
            fontSize = welcomeChipLabelSp(isEink).sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            // Two lines, not an ellipsis: "Funktioniert offline" does not fit a chip on a phone (QA-BUG-0404).
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(vertical = 2.dp),
        )
    }
}

/** E-ink has a 13sp text floor (Ember type); elsewhere the chips keep their compact 11.5sp. */
fun welcomeChipLabelSp(isEink: Boolean): Float = if (isEink) 13f else 11.5f

internal fun einkBarFill(
    played: Boolean,
    isEink: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    unplayed: androidx.compose.ui.graphics.Color,
    surface: androidx.compose.ui.graphics.Color,
): androidx.compose.ui.graphics.Color = when {
    played -> accent
    isEink -> surface
    else -> unplayed
}

/** Short and wider than tall (a phone sideways): the hero in one column, the choices in the other. */
fun welcomeSideBySide(width: Dp, height: Dp, largeText: Boolean): Boolean =
    !largeText && width > height && height < 600.dp && width >= 560.dp
