package com.retro99.books.ui.components

import com.retro99.base.ui.replay.noSessionReplay
import resources.translations.books_add_paste
import resources.translations.books_add_clipboard
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import com.retro99.base.ui.compose.EmberTooltip
import resources.translations.books_dock_close_search
import resources.translations.books_search_clear
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.retro99.base.ui.platform.isWebPlatform
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_dock_add
import resources.translations.books_add_audio_folder
import resources.translations.books_dock_add_description
import resources.translations.app_settings_servers
import resources.translations.books_dock_connect_server
import resources.translations.dropbox_connect_row
import resources.translations.books_dock_get_books
import resources.translations.books_empty_import_cta
import resources.translations.books_dock_search
import resources.translations.books_dock_search_short
import com.retro99.base.ui.compose.clipFill

private val DockHeight = 56.dp
private val DockShape = RoundedCornerShape(18.dp)
private val EinkBorder = 2.dp
private val ActiveBorder = 1.5.dp
private val KeyboardShownBottomPadding = 8.dp
private val KeyboardHiddenBottomPadding = 20.dp
private val DockBottomPadding = 16.dp
private val DockTopPadding = 8.dp
/** Room left between the dock and the last row of a list, so the row can scroll clear of it. */
private val DockClearance = 24.dp

/**
 * Gap under the active search dock: tight above the keyboard, roomier above the screen edge.
 * Uses the IME inset in pixels, which works on every platform (`isImeVisible` is Android-only).
 */
internal fun searchDockBottomPadding(imeBottomPx: Int): Dp =
    if (imeBottomPx > 0) KeyboardShownBottomPadding else KeyboardHiddenBottomPadding
private val ActiveEinkBorder = 2.5.dp

/**
 * How much bottom padding a list under the [LibraryDock] needs for its last row to scroll
 * fully above the dock: the dock's height, the gap it leaves below, the navigation bar it
 * rides above while searching (when the tab bar is out of the way and the list reaches the
 * screen edge), and clear space between the two.
 */
@Composable
fun libraryDockBottomPadding(isSearchActive: Boolean): Dp {
    val belowDock = if (isSearchActive) KeyboardHiddenBottomPadding else DockBottomPadding
    val navigationBar = if (isSearchActive) {
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    } else {
        0.dp
    }
    return DockHeight + belowDock + navigationBar + DockClearance
}

/**
 * Floating search field and Add button pinned above the bottom navigation on the Library tab,
 * or, [atTop], placed under the Library title (wide windows).
 * While [isSearchActive] the field is outlined in the accent color, Add becomes a close button and
 * the dock rides above the keyboard (or 20dp above the screen edge when it is hidden).
 */
@Composable
fun LibraryDock(
    searchFieldState: TextFieldState,
    isSearchActive: Boolean,
    focusRequester: FocusRequester,
    onSearchFocused: () -> Unit,
    onSearchSubmitted: () -> Unit,
    onCloseSearch: () -> Unit,
    /** The + opens the Add books page (redesign A6); every way of adding is on that page. */
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
    atTop: Boolean = false,
    /** Compact, with the Continue line above: the line holds the screen's accent, so Add goes soft. */
    softAdd: Boolean = false,
    iconOnlyAdd: Boolean = false,
    shortSearchHint: Boolean = false,
) {
    val insetsModifier = if (atTop) {
        // Under the Library title on wide windows: nothing to ride above.
        Modifier.padding(top = DockTopPadding)
    } else if (isSearchActive) {
        Modifier
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(
                bottom = searchDockBottomPadding(
                    imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current),
                ),
            )
    } else {
        Modifier.padding(bottom = DockBottomPadding)
    }

    Row(
        modifier = modifier
            .then(insetsModifier)
            .fillMaxWidth()
            .padding(horizontal = if (atTop) 24.dp else 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchField(
            state = searchFieldState,
            isActive = isSearchActive,
            focusRequester = focusRequester,
            onFocused = onSearchFocused,
            onSubmitted = onSearchSubmitted,
            shortHint = shortSearchHint,
            modifier = Modifier.weight(1f),
        )
        if (isSearchActive) {
            CloseSearchButton(onClick = onCloseSearch)
        } else {
            AddButton(onClick = onAddClick, soft = softAdd, iconOnly = iconOnlyAdd, modifier = Modifier.tipAnchor("add"))
        }
    }
}

/** Compact Library replaces its toolbar with the active field. */
@Composable
internal fun CompactLibrarySearch(
    searchFieldState: TextFieldState,
    focusRequester: FocusRequester,
    label: String,
    onSubmitted: () -> Unit,
    onClose: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClose, Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(StringRes.books_dock_close_search), tint = Ember.colors.ink)
        }
        SearchField(
            state = searchFieldState,
            isActive = true,
            focusRequester = focusRequester,
            onFocused = {},
            onSubmitted = onSubmitted,
            shortHint = false,
            modifier = Modifier.weight(1f),
            compactLabel = label,
            onClear = onClear,
        )
    }
}

@Composable
private fun SearchField(
    state: TextFieldState,
    isActive: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onSubmitted: () -> Unit,
    shortHint: Boolean,
    modifier: Modifier = Modifier,
    compactLabel: String? = null,
    onClear: (() -> Unit)? = null,
) {
    val colors = Ember.colors
    val style = Ember.style
    val label = compactLabel ?: stringResource(StringRes.books_dock_search)
    val outline = when {
        isActive && style.isEink -> ActiveEinkBorder to colors.chipBorder
        isActive -> ActiveBorder to colors.accent
        style.isEink -> EinkBorder to colors.chipBorder
        else -> style.border to colors.chipBorder
    }
    val textStyle = Ember.type.meta.copy(fontSize = 16.sp, color = colors.ink)
    // Web: focus alone never opens search, so Tab passes through (web finding W2); a press or text
    // does. Phones and tablets: focus opens it, as a TalkBack double-tap only focuses the field.
    val focusOpensSearch = remember { !isWebPlatform() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, isActive) {
        if (focused && !isActive) {
            snapshotFlow { state.text.toString() }.drop(1).first()
            onFocused()
        }
    }

    Row(
        modifier = modifier
            .dockShadow()
            .height(if (compactLabel == null) DockHeight else 48.dp)
            .clipFill(colors.surface, DockShape)
            .border(outline.first, outline.second, DockShape)
            .padding(start = 18.dp, end = if (onClear == null) 18.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (compactLabel == null) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (isActive) colors.ink else colors.ink2,
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        BasicTextField(
            state = state,
            modifier = Modifier.noSessionReplay()
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    focused = focusState.isFocused
                    if (focusState.isFocused) {
                        state.edit { placeCursorAtEnd() }
                        if (focusOpensSearch) onFocused()
                    }
                }
                .pointerInput(isActive) {
                    if (!isActive && !focusOpensSearch) awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        onFocused()
                    }
                }
                .semantics { contentDescription = label },
            textStyle = textStyle,
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmitted() },
            decorator = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (state.text.isEmpty()) {
                        Text(
                            text = if (shortHint) stringResource(StringRes.books_dock_search_short) else label,
                            style = textStyle.copy(color = colors.ink2),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )
        if (onClear != null && state.text.isNotEmpty()) {
            IconButton(onClear, Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Close, stringResource(StringRes.books_search_clear), tint = colors.ink2)
            }
        }
    }
}

@Composable
private fun CloseSearchButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style
    val description = stringResource(StringRes.books_dock_close_search)
    val borderWidth = if (style.isEink) EinkBorder else style.border

    EmberTooltip(description) {
        Box(
            modifier = modifier
                .dockShadow()
                .size(DockHeight)
                .clipFill(colors.surface, DockShape)
                .border(borderWidth, colors.chipBorder, DockShape)
                .clickable(onClick = onClick)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = colors.ink,
            )
        }
    }
}

@Composable
private fun AddButton(
    onClick: () -> Unit,
    soft: Boolean,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
) {
    val colors = Ember.colors
    val tinted = soft && !Ember.style.isEink
    val fill = if (tinted) colors.navActive else colors.accent
    val content = if (tinted) colors.softInk else colors.onAccent
    val description = stringResource(StringRes.books_dock_add_description)

    Row(
        modifier = modifier
            .dockShadow()
            .height(DockHeight)
            .clipFill(fill, DockShape)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .padding(horizontal = if (iconOnly) 16.dp else 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = content,
        )
        if (!iconOnly) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(StringRes.books_dock_add),
                style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = content,
                maxLines = 1,
            )
        }
    }
}

/** Soft drop shadow in Night (50% black) and Day (22% black); none on e-ink. */
@Composable
private fun Modifier.dockShadow(): Modifier {
    if (Ember.style.isEink) return this
    val isNight = Ember.colors.bg.luminance() < 0.5f
    val shadowColor = Color.Black.copy(alpha = if (isNight) 0.5f else 0.22f)
    return shadow(
        elevation = 12.dp,
        shape = DockShape,
        ambientColor = shadowColor,
        spotColor = shadowColor,
    )
}
