package com.retro99.reader.ui.reader

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `clearAndSetSemantics {}` strips the Text the PostHog SDK blanks by, so whatever it wraps is recorded in the clear unless a
 * `noSessionReplay()` stands in front of it in the chain (behind it the clear erases the mask). Every clear in shared code that
 * does not set its own text or description (which the SDK blanks) must be masked this way. The scan covers every shipped source
 * set, and both the lambda and the parenthesised call form (QA-BUG-1181).
 */
class ClearedSemanticsGuardTest {
    private val root = File("../../..")
    private val clear = Regex("""clearAndSetSemantics\s*[({]""")

    /** Own text: `text =` or `contentDescription =` set as a property, not a `val text = ...` or `x.text == y`. */
    private val ownText = Regex("""(?<![\w.])(?<!val )(?<!var )(contentDescription|text)\s*=(?!=)""")

    /** Lines of the clears in [source] that set no text of their own and have no `noSessionReplay()` in front. */
    private fun bareClearLines(text: String): List<Int> = withoutComments(text).let { source -> clear.findAll(source).mapNotNull { match ->
        val open = source[match.range.last]
        val close = if (open == '{') '}' else ')'
        var depth = 1
        var i = match.range.last + 1
        while (depth > 0 && i < source.length) { depth += (if (source[i] == open) 1 else 0) - (if (source[i] == close) 1 else 0); i++ }
        val body = source.substring(match.range.last + 1, i - 1)
        val own = ownText.containsMatchIn(body)
        val before = source.substring(0, match.range.first).trimEnd().removeSuffix(".").trimEnd()
        val masked = Regex("""noSessionReplay\(\)\s*$""").containsMatchIn(before)
        (source.substring(0, match.range.first).count { it == '\n' } + 1).takeIf { !own && !masked }
    }.toList() }

    /** Comments blanked out, line breaks kept, so a KDoc that names the call is not a use of it. */
    private fun withoutComments(source: String) =
        Regex("""/\*.*?\*/|//[^\n]*""", RegexOption.DOT_MATCHES_ALL).replace(source) { m -> m.value.map { if (it == '\n') '\n' else ' ' }.joinToString("") }

    @Test
    fun everyBareClearIsMaskedInFrontOfIt() {
        val bare = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".git" && it.name != "web" && it.name != "node_modules" && it.name != ".claude" }
            .filter { it.isFile && it.extension == "kt" && shippedSourceSet(it) }
            .flatMap { file -> bareClearLines(file.readText()).map { "${file.relativeTo(root).path}:$it" } }
            .toList().sorted()
        assertEquals(emptyList(), bare)
    }

    /** `.../src/<set>/...` where the set is not a test one (commonTest, androidHostTest, iosTest...) and not the web's: replay never runs there (PostHogJsLockDown). */
    private fun shippedSourceSet(file: File): Boolean {
        val path = file.invariantSeparatorsPath
        if ("/src/" !in path) return false
        val set = path.substringAfter("/src/").substringBefore('/')
        return !set.endsWith("Test") && set != "wasmJsMain"
    }

    @Test
    fun aClearNamedOnlyInACommentIsNotAUse() {
        assertEquals(emptyList(), bareClearLines("/** the nodes `clearAndSetSemantics {}` emptied */\n// clearAndSetSemantics {}\nval x = 1"))
        assertEquals(listOf(3), bareClearLines("/* one\n two */\nModifier.clearAndSetSemantics {}"))
    }

    @Test
    fun theLambdaFormIsFoundMaskedOrNot() {
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics {}"))
        assertEquals(emptyList(), bareClearLines("Modifier.noSessionReplay().clearAndSetSemantics {}"))
        assertEquals(emptyList(), bareClearLines("Modifier\n    .noSessionReplay()\n    .clearAndSetSemantics { }"))
    }

    @Test
    fun theParenthesisedCallFormIsFoundToo() {
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics({ })"))
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics(properties)"))
        assertEquals(emptyList(), bareClearLines("Modifier.noSessionReplay().clearAndSetSemantics({ })"))
    }

    @Test
    fun aMaskBehindTheClearDoesNotCount() {
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics {}.noSessionReplay()"))
    }

    @Test
    fun onlyTextSetAsAPropertyCountsAsOwnText() {
        assertEquals(emptyList(), bareClearLines("Modifier.clearAndSetSemantics { text = AnnotatedString(label) }"))
        assertEquals(emptyList(), bareClearLines("Modifier.clearAndSetSemantics { contentDescription = label }"))
        // a local named text, a comparison and a foreign property are not the node's own text
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics { val text = label }"))
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics { if (text == label) Unit }"))
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics { other.text = label }"))
        assertEquals(listOf(1), bareClearLines("Modifier.clearAndSetSemantics { alttext = label }"))
    }
}
