@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.base.ui.compose

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.viewinterop.WebElementView
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.w3c.dom.HTMLElement
import resources.icons.Res

// The page's side is credential-form.js; how it fits together: docs/web-password-manager-plan.md.
private fun jsCreate(
    fontUrl: String,
    onInput: (String, String) -> Unit,
    onSubmit: () -> Unit,
    onFocus: (String, Boolean) -> Unit,
): HTMLElement = js("globalThis.parrotCredentialForm.create(fontUrl, onInput, onSubmit, onFocus)")

@Suppress("UNUSED_PARAMETER")
private fun jsPlace(
    form: HTMLElement, kind: String, x: Double, y: Double, width: Double, height: Double,
    fontSize: Double, color: String, caret: String, background: String, placeholderColor: String, placeholderSize: Double,
): Unit = js("form.parrot.place(kind, x, y, width, height, { fontSize, color, caret, background, placeholderColor, placeholderSize })")
private fun jsUnplace(form: HTMLElement, kind: String): Unit = js("form.parrot.unplace(kind)")
private fun jsSet(form: HTMLElement, kind: String, value: String): Unit = js("form.parrot.set(kind, value)")
private fun jsAttrs(form: HTMLElement, kind: String, label: String, placeholder: String?, enabled: Boolean, invalid: Boolean, visible: Boolean): Unit =
    js("form.parrot.attrs(kind, label, placeholder, enabled, invalid, visible)")
private fun jsFocus(form: HTMLElement, kind: String): Unit = js("form.parrot.focus(kind)")
private fun jsMode(form: HTMLElement, newPassword: Boolean, email: Boolean): Unit = js("form.parrot.mode(newPassword, email)")
private fun jsHiddenUsername(form: HTMLElement): Unit = js("form.parrot.hiddenUsername()")
private fun jsHover(form: HTMLElement, kind: String, on: Boolean): Unit = js("form.parrot.hover(kind, on)")
private fun jsSubmit(form: HTMLElement): Unit = js("form.parrot.submit()")
private fun jsPopup(form: HTMLElement, on: Boolean): Unit = js("form.parrot.popup(on)")
private fun jsClose(form: HTMLElement): Unit = js("form.parrot.close()")

private val CredentialInput.kind get() = when (this) {
    CredentialInput.Username -> "username"
    CredentialInput.Password -> "password"
    CredentialInput.RepeatPassword -> "repeat"
}

private class WebCredentialForm(fontUrl: String) : CredentialForm, CredentialInputs {
    var onUsernameChange: (String) -> Unit = {}
    var onPasswordChange: (String) -> Unit = {}
    var onRepeatPasswordChange: (String) -> Unit = {}
    var onSubmit: () -> Unit = {}
    var density: Density = Density(1f)
    private var area: LayoutCoordinates? = null
    private val slots = mutableMapOf<CredentialInput, SlotState>()

    private class SlotState(val requester: FocusRequester) {
        var coordinates: LayoutCoordinates? = null
        var look: (() -> Unit)? = null
        var onFocusChanged: (Boolean) -> Unit = {}
    }

    val element: HTMLElement = jsCreate(
        fontUrl = fontUrl,
        onInput = { kind, value ->
            when (kind) {
                "username" -> onUsernameChange(value)
                "repeat" -> onRepeatPasswordChange(value)
                else -> onPasswordChange(value)
            }
        },
        onSubmit = { onSubmit() },
        onFocus = { kind, focused ->
            val slot = slots[CredentialInput.entries.first { it.kind == kind }]
            slot?.onFocusChanged?.invoke(focused)
            // A press put the focus in the input: Compose's focus follows to the slot, so Tab and
            // Shift+Tab (Compose's) go on from here and the field before sees its focus leave.
            if (focused) runCatching { slot?.requester?.requestFocus() }
        },
    )

    override fun submit() = jsSubmit(element)

    fun placeArea(coordinates: LayoutCoordinates) {
        area = coordinates
        slots.values.forEach { it.look?.invoke() }
    }

    fun close() = jsClose(element)

    private fun place(input: CredentialInput, state: SlotState, style: TextStyle, background: Color, caret: Color, placeholderColor: Color, placeholderFontSize: TextUnit) {
        val area = area?.takeIf { it.isAttached } ?: return
        val slot = state.coordinates?.takeIf { it.isAttached } ?: return
        val at = area.localPositionOf(slot, Offset.Zero)
        val px = density.density.toDouble()
        val fontPx = with(density) { style.fontSize.toPx() } / px
        // 0: the placeholder takes the input's own size.
        val placeholderPx = if (placeholderFontSize.isSpecified) with(density) { placeholderFontSize.toPx() } / px else 0.0
        jsPlace(
            element, input.kind, at.x / px, at.y / px, slot.size.width / px, slot.size.height / px,
            fontPx, style.color.toCss(), caret.toCss(), background.toCss(), placeholderColor.toCss(), placeholderPx,
        )
    }

    @Composable
    override fun Slot(
        input: CredentialInput,
        label: String,
        style: TextStyle,
        background: Color,
        enabled: Boolean,
        isError: Boolean,
        passwordVisible: Boolean,
        placeholder: String?,
        placeholderColor: Color,
        focusRequester: FocusRequester?,
        onFocusChanged: (Boolean) -> Unit,
        modifier: Modifier,
        placeholderFontSize: TextUnit,
    ) {
        val ownRequester = remember { FocusRequester() }
        val requester = focusRequester ?: ownRequester
        val state = remember(input, requester) { SlotState(requester) }
        val caret = Ember.colors.accent
        state.onFocusChanged = onFocusChanged
        state.look = { place(input, state, style, background, caret, placeholderColor, placeholderFontSize) }
        SideEffect {
            slots[input] = state
            jsAttrs(element, input.kind, label, placeholder, enabled, isError, passwordVisible)
            state.look?.invoke()
        }
        DisposableEffect(input, state) {
            onDispose {
                if (slots[input] === state) slots.remove(input)
                jsUnplace(element, input.kind)
            }
        }
        Spacer(
            modifier
                // The input names itself (aria-label); this place is not a second control. The
                // page's Tab order puts the input here by place (screen-reader.mjs withCredentials).
                .clearAndSetSemantics {}
                .onGloballyPositioned {
                    state.coordinates = it
                    state.look?.invoke()
                }
                .focusRequester(requester)
                // One way only: the input loses the page's focus when Compose focuses something else.
                .onFocusChanged { if (it.isFocused) jsFocus(element, input.kind) }
                .focusable(enabled)
                .pointerInput(input) {
                    awaitPointerEventScope {
                        while (true) {
                            val type = awaitPointerEvent().type
                            // Nothing of Compose's is over the input here: let presses reach it.
                            if (type == PointerEventType.Enter || type == PointerEventType.Move) jsHover(element, input.kind, true)
                        }
                    }
                }
                // The canvas is cleared here, so the input under it shows through.
                .drawBehind { drawRect(Color.Transparent, blendMode = BlendMode.Clear) },
        )
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
actual fun rememberCredentialForm(
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    newPassword: Boolean,
    emailUsername: Boolean,
    repeatPassword: String,
    onRepeatPasswordChange: (String) -> Unit,
): CredentialForm {
    val form = remember { WebCredentialForm(Res.getUri("font/figtree_regular.ttf")) }
    form.onUsernameChange = onUsernameChange
    form.onPasswordChange = onPasswordChange
    form.onRepeatPasswordChange = onRepeatPasswordChange
    form.onSubmit = onSubmit
    form.density = LocalDensity.current
    // State set by the app (a saved server's name) shows in the inputs; typing comes back the same.
    SideEffect {
        // Before the values: an input made later (its field shows later) takes both.
        jsMode(form.element, newPassword, emailUsername)
        jsSet(form.element, "username", username)
        if (newPassword && username.isNotEmpty()) jsHiddenUsername(form.element)
        jsSet(form.element, "password", password)
        jsSet(form.element, "repeat", repeatPassword)
    }
    DisposableEffect(form) { onDispose { form.close() } }
    return form
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun CredentialFormArea(form: CredentialForm, spacing: Dp, inPopup: Boolean, content: @Composable () -> Unit) {
    val web = form as? WebCredentialForm ?: return content()
    SideEffect { jsPopup(web.element, inPopup) }
    Box {
        // Under the fields: the inputs are placed in it where the fields' Slots are.
        WebElementView(
            factory = { web.element },
            // Not a stop of its own: Compose's focus stays on the slots, and Tab moves through them.
            modifier = Modifier.matchParentSize().onGloballyPositioned { web.placeArea(it) }.focusProperties { canFocus = false },
        )
        CompositionLocalProvider(LocalCredentialInputs provides web) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing)) { content() }
        }
    }
}
