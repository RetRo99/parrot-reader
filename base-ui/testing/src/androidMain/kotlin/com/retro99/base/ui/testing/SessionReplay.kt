package com.retro99.base.ui.testing

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

/** What PostHog's Android session replay reads to blank a component: its semantics key `ph-no-capture`, true, here or on an ancestor. */
fun SemanticsNode.isHiddenFromSessionReplay(): Boolean =
    generateSequence(this) { it.parent }.any { node ->
        node.config.any { (key, value) -> key.name == "ph-no-capture" && value == true }
    }

/**
 * Every text this node and its descendants show that a PostHog screenshot would NOT blank: the screenshot masks
 * read the semantics tree, so a text node outside any `ph-no-capture` node is drawn in the clear.
 * Walk it with the roots of an unmerged tree (`onAllNodes(isRoot(), useUnmergedTree = true)`): a sheet is a root of its own.
 */
fun SemanticsNode.textShownInSessionReplay(): List<String> {
    val own = if (isHiddenFromSessionReplay()) {
        emptyList()
    } else {
        val shown = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        shown + config.getOrNull(SemanticsProperties.EditableText)?.text.let { listOfNotNull(it) }
    }
    return own + children.flatMap { it.textShownInSessionReplay() }
}

/**
 * The nodes under this one that `clearAndSetSemantics {}` emptied and nobody masked. The SDK blanks a node that carries
 * Text, EditableText or a ContentDescription, or sits under `ph-no-capture`; a node that only clears carries none of
 * them, so whatever it draws (words, an initial, a count) goes into the recording in the clear. The unmerged tree keeps
 * the flag, so this finds them without knowing what they draw.
 */
fun SemanticsNode.unmaskedClearedNodes(): List<SemanticsNode> {
    val bare = config.isClearingSemantics && !isHiddenFromSessionReplay() &&
        config.getOrNull(SemanticsProperties.Text) == null &&
        config.getOrNull(SemanticsProperties.EditableText) == null &&
        config.getOrNull(SemanticsProperties.ContentDescription) == null
    return (if (bare) listOf(this) else emptyList()) + children.flatMap { it.unmaskedClearedNodes() }
}
