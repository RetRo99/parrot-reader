package com.retro99.base.ui.compose

import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.StringResource

/** How a [StatusLineSpec] is told apart: [Problem] is an error, [Done] a success, [Working] a running job, [Note] anything else. */
enum class StatusKind { Note, Working, Done, Problem }

/** A string resource and its arguments, resolved by the [StatusLine] that draws it, so a mapping from state stays pure. */
data class StatusText(val res: StringResource, val args: List<Any> = emptyList())

/** [None] draws no bar; [Running] a bar with no count yet (the work has no percentage); [Fraction] a bar filled to a share. */
sealed interface StatusBar {
    data object None : StatusBar
    data object Running : StatusBar
    data class Fraction(val value: Float) : StatusBar
}

/** A button of a status line: [label] names it for life, [action] is what the screen does on a click. */
data class StatusButton<A>(
    val label: StatusText,
    val action: A,
    val description: StatusText? = null,
    /** The button's label ends with "…" and the action asks first. */
    val destructive: Boolean = false,
)

/**
 * One status, in words, under the thing it belongs to (app rule 5): an [icon], the [headline]
 * (what is happening or what happened), optional [detail] parts (joined with " · "), a [bar] when there is
 * progress, and the fix as a button ([fix]); [second] is a quiet second button (Cancel, Dismiss).
 */
data class StatusLineSpec<A>(
    val kind: StatusKind,
    val icon: ImageVector,
    val headline: StatusText,
    val detail: List<StatusText> = emptyList(),
    val bar: StatusBar = StatusBar.None,
    val fix: StatusButton<A>? = null,
    val second: StatusButton<A>? = null,
)
