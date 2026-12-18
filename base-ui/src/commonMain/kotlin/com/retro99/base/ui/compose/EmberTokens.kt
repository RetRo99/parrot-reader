package com.retro99.base.ui.compose

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Visual mode of the app. [Eink] is a high-contrast, motion-free light theme. */
enum class EmberMode { Night, Day, Eink }

/** Ember color tokens. Screens reference these by name and never use hex values. */
@Immutable
data class EmberColors(
    val bg: Color,
    val surface: Color,
    val nav: Color,
    val ink: Color,
    val ink2: Color,
    val line: Color,
    val accent: Color,
    val accentText: Color,
    val onAccent: Color,
    val navActive: Color,
    val navActiveContent: Color,
    val track: Color,
    val chip: Color,
    val chipBorder: Color,
    /** [Color.Transparent] means the cover has no border. */
    val coverBorder: Color,
    val error: Color,
    val onError: Color,
    /** Text and check color on a selected chip, segment or radio row. */
    val chipSelectedText: Color,
    /** Softer accent for secondary bars next to a highlighted one. */
    val mutedAccent: Color,
    /** Destructive actions such as clearing data. */
    val destructive: Color,
    /** Positive status such as a connected server. */
    val success: Color,
    /**
     * Text and icon on a tinted ("soft") fill: the design system's `softInk`. Day's is its
     * own value, darker than both [accentText] and [navActiveContent], so a soft button
     * stays readable on the pale `navActive` fill.
     */
    val softInk: Color,
    /**
     * The lighter fill under the read part of a progress bar, for a range that is ready to
     * play but not yet reached — prepared chapter audio (design decision 5). Drawn dotted
     * on e-ink, where there is no second colour.
     */
    val preparedRange: Color,
    /** Fill behind inline error messages. */
    val errorContainer: Color,
    /** Welcome-page hero and read-along illustration colors. */
    val welcomeHero: Color,
    val welcomePage: Color,
    val welcomePageInk: Color,
    val welcomeHighlight: Color,
    val welcomeCoverGreen: Color,
    val welcomeCoverRed: Color,
    val welcomeChip: Color,
    /** Fixed book-details hero; never derived from cover art. */
    val bookHero: Color = bg,
    /** Highlight colours for saved highlights. */
    val highlights: EmberHighlights = EmberDayHighlights,
    /** Gentle selected-position fill and apply target tiles. */
    val surfaceSelected: Color = accent.copy(alpha = .06f).compositeOver(surface),
    /** Generated catalogue covers use the same palette in Day and Night. */
    val catalogueCovers: List<Color> = listOf(Color(0xFF8E3B20), Color(0xFF3D5948), Color(0xFF50446F), Color(0xFFAD892C)),
    val catalogueCoverInk: Color = Color.White,
)

/**
 * One highlight colour. [fill] is drawn behind text on the page and in colour dots;
 * [bar] is the stronger edge bar of a saved row; [line] is the rule the page draws under a
 * highlight that carries a note — the colour's darker tone on a light page, its lighter tone
 * on a dark one.
 */
@Immutable
data class EmberHighlightColor(
    val fill: Color,
    val bar: Color,
    val line: Color = bar,
)

/** The four highlight colours: amber (default), rose, sage and sky. */
@Immutable
data class EmberHighlights(
    val amber: EmberHighlightColor,
    val rose: EmberHighlightColor,
    val sage: EmberHighlightColor,
    val sky: EmberHighlightColor,
)

val EmberDayHighlights = EmberHighlights(
    amber = EmberHighlightColor(fill = Color(0xFFFBE2A4), bar = Color(0xFFF0D184), line = Color(0xFFB98A1E)),
    rose = EmberHighlightColor(fill = Color(0xFFF6D0CB), bar = Color(0xFFE9B4AC), line = Color(0xFFB5564C)),
    sage = EmberHighlightColor(fill = Color(0xFFD6E6C8), bar = Color(0xFFBCD4A8), line = Color(0xFF5E8A45)),
    sky = EmberHighlightColor(fill = Color(0xFFD2E2F2), bar = Color(0xFFB2CBE5), line = Color(0xFF4A7BA8)),
)

/** Translucent fills so light text stays readable on dark pages. */
val EmberNightHighlights = EmberHighlights(
    amber = EmberHighlightColor(fill = Color(0x66C9962E), bar = Color(0xFF8A6A2A), line = Color(0xFFE3B24A)),
    rose = EmberHighlightColor(fill = Color(0x66B5615A), bar = Color(0xFF8C4A45), line = Color(0xFFE08A80)),
    sage = EmberHighlightColor(fill = Color(0x66708F5E), bar = Color(0xFF55704A), line = Color(0xFF9CC58A)),
    sky = EmberHighlightColor(fill = Color(0x66607FA3), bar = Color(0xFF46607E), line = Color(0xFF8FB8DC)),
)

/** E-ink has no colour: highlights are a black underline and rows a black bar. */
val EmberEinkHighlights = EmberHighlightColor(fill = Color.Black, bar = Color.Black).let { black ->
    EmberHighlights(amber = black, rose = black, sage = black, sky = black)
}

/** Per-mode style values that are not colors. */
@Immutable
data class EmberStyle(
    val titleWeight: FontWeight,
    val italicWeight: FontWeight,
    /** Dividers and chip outlines. */
    val border: Dp,
    /** Progress bar height for hero surfaces. */
    val progressHeight: Dp,
    /** Progress bar height for list rows. */
    val progressHeightSmall: Dp,
    val progressOutlined: Boolean,
    /** [0.dp] means no shadow. */
    val coverElevation: Dp,
    /** False on e-ink: no transitions and no ripples. */
    val animations: Boolean,
    val detailBorder: Dp = 1.dp,
    val detailProgressHeight: Dp = 6.dp,
) {
    val isEink: Boolean get() = progressOutlined
}

val EmberNightColors = EmberColors(
    bg = Color(0xFF16110D),
    surface = Color(0xFF211A14),
    nav = Color(0xFF120E0A),
    ink = Color(0xFFF2E8DA),
    ink2 = Color(0xFFB3A594),
    line = Color(0xFF33291F),
    accent = Color(0xFFD98A4E),
    accentText = Color(0xFFE59A5F),
    onAccent = Color(0xFF1C0F05),
    navActive = Color(0xFF3A2615),
    navActiveContent = Color(0xFFE59A5F),
    track = Color(0xFF3A2E23),
    chip = Color(0xFF211A14),
    chipBorder = Color(0xFF3A2E23),
    coverBorder = Color(0xFF4A3B2C),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    chipSelectedText = Color(0xFFF2C39A),
    mutedAccent = Color(0xFF7A5A40),
    destructive = Color(0xFFF08A7A),
    success = Color(0xFF9CC58A),
    softInk = Color(0xFFE59A5F),
    preparedRange = Color(0xFF6B4A30),
    errorContainer = Color(0xFF3D1C18),
    welcomeHero = Color(0xFF2A1E15),
    welcomePage = Color(0xFFE9DCC7),
    welcomePageInk = Color(0xFF2A2019),
    welcomeHighlight = Color(0xFFF0C79C),
    welcomeCoverGreen = Color(0xFF2B4A3C),
    welcomeCoverRed = Color(0xFF7A3434),
    welcomeChip = Color(0xFF3A2615),
    bookHero = Color(0xFF2E2016),
    highlights = EmberNightHighlights,
)

val EmberDayColors = EmberColors(
    bg = Color(0xFFF7F1E8),
    surface = Color(0xFFFFFFFF),
    nav = Color(0xFFF1E8DB),
    ink = Color(0xFF221A13),
    ink2 = Color(0xFF5E5145),
    line = Color(0xFFE6DBCB),
    accent = Color(0xFFA9561F),
    accentText = Color(0xFF9A4D1A),
    onAccent = Color(0xFFFFFFFF),
    navActive = Color(0xFFF3D9C3),
    navActiveContent = Color(0xFF221A13),
    track = Color(0xFFEADFCF),
    chip = Color(0xFFFFFFFF),
    chipBorder = Color(0xFFE6DBCB),
    coverBorder = Color.Transparent,
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    // 4.56:1 on navActive (#9A4D1A was 4.499:1, just under AA for the 15sp chip label).
    chipSelectedText = Color(0xFF994C19),
    mutedAccent = Color(0xFFD9B597),
    destructive = Color(0xFFA8321F),
    success = Color(0xFF3E6B2E),
    softInk = Color(0xFF7A3A12),
    preparedRange = Color(0xFFE3B994),
    errorContainer = Color(0xFFFBE6E3),
    welcomeHero = Color(0xFFEFDFCB),
    welcomePage = Color.White,
    welcomePageInk = Color(0xFF221A13),
    welcomeHighlight = Color(0xFFF3D9C3),
    welcomeCoverGreen = Color(0xFF2B4A3C),
    welcomeCoverRed = Color(0xFF8E3B2E),
    welcomeChip = Color.White,
    bookHero = Color(0xFFEFDFCB),
)

val EmberEinkColors = EmberColors(
    bg = Color.White,
    surface = Color.White,
    nav = Color.White,
    ink = Color.Black,
    ink2 = Color(0xFF222222),
    line = Color.Black,
    accent = Color.Black,
    surfaceSelected = Color.White,
    accentText = Color.Black,
    onAccent = Color.White,
    navActive = Color.Black,
    navActiveContent = Color.White,
    track = Color.White,
    chip = Color.White,
    chipBorder = Color.Black,
    coverBorder = Color.Black,
    error = Color.Black,
    onError = Color.White,
    chipSelectedText = Color.White,
    mutedAccent = Color.White,
    destructive = Color.Black,
    success = Color.Black,
    softInk = Color.Black,
    preparedRange = Color.Black,
    errorContainer = Color.White,
    welcomeHero = Color.White,
    welcomePage = Color.White,
    welcomePageInk = Color.Black,
    welcomeHighlight = Color.Transparent,
    welcomeCoverGreen = Color.Black,
    welcomeCoverRed = Color.White,
    welcomeChip = Color.White,
    highlights = EmberEinkHighlights,
    catalogueCovers = listOf(Color.White),
    catalogueCoverInk = Color.Black,
)

val EmberNightStyle = EmberStyle(
    titleWeight = FontWeight.Medium,
    italicWeight = FontWeight.Normal,
    border = 1.dp,
    progressHeight = 4.dp,
    progressHeightSmall = 3.dp,
    progressOutlined = false,
    coverElevation = 12.dp,
    animations = true,
)

val EmberDayStyle = EmberNightStyle.copy(
    titleWeight = FontWeight.SemiBold,
    coverElevation = 8.dp,
)

val EmberEinkStyle = EmberStyle(
    titleWeight = FontWeight.Bold,
    italicWeight = FontWeight.Medium,
    border = 1.5.dp,
    progressHeight = 10.dp,
    progressHeightSmall = 8.dp,
    progressOutlined = true,
    coverElevation = 0.dp,
    animations = false,
    detailBorder = 2.dp,
    detailProgressHeight = 10.dp,
)

fun EmberMode.colors(): EmberColors = when (this) {
    EmberMode.Night -> EmberNightColors
    EmberMode.Day -> EmberDayColors
    EmberMode.Eink -> EmberEinkColors
}

fun EmberMode.style(): EmberStyle = when (this) {
    EmberMode.Night -> EmberNightStyle
    EmberMode.Day -> EmberDayStyle
    EmberMode.Eink -> EmberEinkStyle
}

/**
 * [text] as drawn on a [EmberColors.navActive] fill. E-ink's fill is black like its ink, so text that is barely
 * distinguishable from the fill (under 3:1; E-ink's ink2 #222222 is 1.3:1) flips to [EmberColors.navActiveContent].
 * Day and Night pairs are all above 3:1 and are returned as they are.
 */
fun readableOnNavActive(colors: EmberColors, text: Color): Color {
    val (high, low) = listOf(text.luminance(), colors.navActive.luminance()).sortedDescending()
    return if ((high + 0.05f) / (low + 0.05f) < 3f) colors.navActiveContent else text
}

/** Label colour of a selected sidebar row painted with [EmberColors.navActive]. */
fun selectedRowText(colors: EmberColors): Color = readableOnNavActive(colors, colors.accentText)

/** Accent dot or badge drawn on a [EmberColors.navActive] fill: E-ink's accent is as black as its fill, so it flips like text does. */
fun accentOnNavActive(colors: EmberColors): Color = readableOnNavActive(colors, colors.accent)

/** Text drawn on [accentOnNavActive]. */
fun onAccentOnNavActive(colors: EmberColors): Color =
    if (accentOnNavActive(colors) == colors.accent) colors.onAccent else colors.navActive
