package com.retro99.books.ui.series

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.*
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.platform.isWebPlatform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.series_count
import resources.translations.series_count_matching
import resources.translations.series_search_submit
import resources.translations.series_search_clear
import resources.translations.series_source_error_message
import resources.translations.series_source_error_title
import resources.translations.series_source_unnamed
import resources.translations.series_try_again

/**
 * The web build (design/WEB_BROWSE_DESIGN.md direction B). Host tests provide true, as
 * Robolectric is not the web; Android and iPhone keep the default, false.
 */
internal val LocalWebSite = staticCompositionLocalOf { isWebPlatform() }

/** Wide web Browse: the web build in an Expanded window (840 and wider), with or without a mouse. */
@Composable
internal fun wideWebBrowse(): Boolean = LocalWebSite.current && LocalWindowWidthClass.current == WindowWidthClass.Expanded

/** The count beside "Browse": "24 series", or while searching "5 of 24 series". */
@Composable
internal fun seriesCountLabel(total: Int, matching: Int? = null): String =
    if (matching == null) pluralStringResource(Res.plurals.series_count, total, total)
    else pluralStringResource(Res.plurals.series_count_matching, total, matching, total)

/**
 * Content padding that puts a full-window grid's cells on web's 1200 site column with its 24
 * side padding (as CoverWall.kt), so the wheel and scrollbar work from the window's edges.
 */
@Composable
internal fun BoxWithConstraintsScope.siteColumnPadding(): PaddingValues {
    val spare = (maxWidth - (wideContentMaxWidth + 48.dp)).coerceAtLeast(0.dp)
    // Ltr: the offset from the start, which is where the padding goes in either direction.
    val lead = with(LocalDensity.current) {
        LocalColumnAlignment.current.align((maxWidth - spare).roundToPx(), maxWidth.roundToPx(), LayoutDirection.Ltr).toDp()
    }
    return PaddingValues(start = 24.dp + lead, end = 24.dp + spare - lead, top = 24.dp, bottom = 24.dp)
}

/** Draft and submitted queries are saved independently: E-ink redraws on submit only. */
@Composable
fun SeriesSearch(placeholder: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    var draft by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    val eink = Ember.style.isEink
    LaunchedEffect(draft, submitted, eink) { onQuery(if (eink) submitted else draft) }
    if (compact) return CompactSeriesSearch(placeholder, draft, { draft = it }, { submitted = draft }, modifier)
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = draft,
        onValueChange = { draft = it },
        singleLine = true,
        textStyle = Ember.type.meta.copy(fontSize = 15.sp, color = Ember.colors.ink),
        cursorBrush = SolidColor(Ember.colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submitted = draft }),
        modifier = modifier.noSessionReplay().fillMaxWidth().heightIn(min = 52.dp).semantics { contentDescription = placeholder },
        decorationBox = { field ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clipFill(Ember.colors.surface, shape).border(Ember.style.border, Ember.colors.line, shape)
                .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.Search, null, tint = Ember.colors.ink2)
                Box(Modifier.weight(1f)) {
                    if (draft.isEmpty()) Text(placeholder, style = Ember.type.meta, color = Ember.colors.ink2)
                    field()
                }
                if (eink) EmberButton(stringResource(StringRes.series_search_submit), { submitted = draft }, style = EmberButtonStyle.Text)
            }
        },
    )
}

/**
 * Wide web's search pill (design/WEB_BROWSE_DESIGN.md "Title row"): 40 tall, a 2 accent edge while
 * focused or holding text, a "×" that clears it; Esc clears it, a second Esc leaves it.
 */
@Composable
private fun CompactSeriesSearch(placeholder: String, draft: String, onDraft: (String) -> Unit, onSubmit: () -> Unit, modifier: Modifier) {
    val eink = Ember.style.isEink
    val colors = Ember.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focusManager = LocalFocusManager.current
    val active = focused || draft.isNotEmpty()
    val edge = if (eink) (if (active) 3.dp else 2.dp) else (if (active) 2.dp else 1.dp)
    val field = remember { FocusRequester() }
    // The "×" leaves the tree when the text is gone; focus goes to the field, not the page.
    val clear: () -> Unit = { onDraft(""); onSubmit(); field.requestFocus() }
    BasicTextField(
        value = draft,
        onValueChange = onDraft,
        singleLine = true,
        textStyle = Ember.type.meta.copy(fontSize = 14.sp, color = colors.ink),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        interactionSource = interaction,
        modifier = modifier.noSessionReplay().fillMaxWidth().height(48.dp).focusRequester(field).semantics { contentDescription = placeholder }.onPreviewKeyEvent {
            if (it.key != Key.Escape || it.type != KeyEventType.KeyDown) false
            else { if (draft.isNotEmpty()) clear() else focusManager.clearFocus(); true }
        },
        decorationBox = { field ->
            // The pill is drawn 40dp tall inside a 48dp slot, so the "×" gets a 48dp touch target.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                Row(Modifier.fillMaxWidth().height(40.dp).clipFill(colors.surface, CircleShape)
                    .border(edge, if (active && !eink) colors.accent else colors.line, CircleShape)
                    .padding(start = 14.dp, end = if (draft.isEmpty() && !eink) 14.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint = colors.ink2)
                    Box(Modifier.weight(1f)) {
                        if (draft.isEmpty()) Text(placeholder, style = Ember.type.meta.copy(fontSize = 14.sp), color = colors.ink2, maxLines = 1)
                        field()
                    }
                    if (eink) EmberButton(stringResource(StringRes.series_search_submit), onSubmit, style = EmberButtonStyle.Text)
                    if (draft.isNotEmpty()) Spacer(Modifier.width(48.dp))
                }
                if (draft.isNotEmpty()) EmberTooltip(stringResource(StringRes.series_search_clear)) {
                    IconButton(onClick = clear, modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)) {
                        Icon(Icons.Default.Close, stringResource(StringRes.series_search_clear), Modifier.size(18.dp), tint = colors.ink2)
                    }
                }
            }
        },
    )
}

@Composable
fun SeriesCover(coverUrl: String?, title: String, key: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Box(modifier.size(44.dp, 60.dp).clipFill(if (Ember.style.isEink) Ember.colors.surface else Ember.colors.navActive, shape)
        .then(if (Ember.style.isEink) Modifier.border(2.dp, Ember.colors.line, shape) else Modifier),
        contentAlignment = Alignment.Center) {
        if (coverUrl == null) {
            Text(title.split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() },
                style = Ember.type.screenTitle.copy(fontSize = 15.sp), color = if (Ember.style.isEink) Ember.colors.ink else Ember.colors.navActiveContent)
        } else {
            EmberCover(coverUrl, key, null, Modifier.matchParentSize())
        }
    }
}

@Composable
fun SeriesSourceError(source: String?, onRetry: () -> Unit) {
    EmberMessageBox(stringResource(StringRes.series_source_error_message), title = stringResource(StringRes.series_source_error_title, source ?: stringResource(StringRes.series_source_unnamed)), isError = true) {
        EmberButton(stringResource(StringRes.series_try_again), onRetry, style = EmberButtonStyle.Text)
    }
}
