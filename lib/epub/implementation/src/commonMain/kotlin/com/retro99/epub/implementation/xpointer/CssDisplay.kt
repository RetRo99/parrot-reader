package com.retro99.epub.implementation.xpointer

/*
 * What a book's CSS says about `display`, enough to tell block from inline the way crengine does (QA-BUG-0132): crengine sets an
 * element's `_isBlock` from its computed display (`display` above inline and not none), after the book's style sheet. Read here:
 * the element's `style=`, `<style>` and linked sheets, declarations of `display` under selectors of one compound (`name`, `.class`,
 * `#id`, `name.class`, `*`, comma lists). Left out, so such a rule does not apply: combinators, attributes, pseudo classes,
 * and the inside of at-rules (`@media`).
 * shortcut: no inheritance or other cascade (display is not inherited); upgrade if books show up that need a descendant selector.
 */

/** crengine's `css_d_names` values that [isBlock] says yes to (display above inline, not none); the other known names say no. */
private val blockDisplays = setOf(
    "block", "-cr-list-item-final", "list-item", "inline-block", "inline-table", "table", "table-row-group", "table-header-group",
    "table-footer-group", "table-row", "table-column-group", "table-column", "table-cell", "table-caption",
)
/** Bounds on what a book's CSS may cost: blockOf scans every rule per element (QA-BUG-0351). Past them a rule or text does not apply. */
private const val MAX_RULES = 2_000
private const val MAX_SHEET_CHARS = 1_000_000
private const val MAX_TOTAL_CHARS = 2_000_000
private val inlineDisplays = setOf("ruby", "run-in", "inline", "none", "inherit", "initial")

internal class DisplayRules private constructor(private val rules: List<Rule>) {

    private class Rule(
        val name: String?,
        val id: String?,
        val classes: List<String>,
        val block: Boolean,
        val important: Boolean,
        val order: Int,
    ) {
        val specificity get() = (if (id != null) 10_000 else 0) + classes.size * 100 + (if (name != null) 1 else 0)
    }

    /** Whether the book's CSS makes [element] block (true) or not (false); null when it says nothing about its display. */
    fun blockOf(element: RawElement): Boolean? {
        val classes = element.attributes["class"]?.split(' ', '\t', '\n', '\r')?.filter { it.isNotEmpty() }.orEmpty()
        val id = element.attributes["id"]
        var best: Rule? = null
        for (rule in rules) {
            if (rule.name != null && rule.name != element.name) continue
            if (rule.id != null && rule.id != id) continue
            if (!classes.containsAll(rule.classes)) continue
            val current = best
            if (current == null || beats(rule, current)) best = rule
        }
        val fromStyle = element.attributes["style"]?.let { declaredDisplay(it) }
        val winner = best
        return when {
            winner != null && winner.important -> winner.block
            fromStyle != null -> fromStyle.first
            else -> winner?.block
        }
    }

    private fun beats(rule: Rule, than: Rule): Boolean = when {
        rule.important != than.important -> rule.important
        rule.specificity != than.specificity -> rule.specificity > than.specificity
        else -> rule.order > than.order
    }

    companion object {
        val None = DisplayRules(emptyList())

        /** The rules of [sheets] (their text, in document order). */
        fun of(sheets: List<String>): DisplayRules {
            if (sheets.isEmpty()) return None
            val rules = mutableListOf<Rule>()
            var budget = MAX_TOTAL_CHARS
            for (sheet in sheets) {
                if (budget <= 0 || rules.size >= MAX_RULES) break
                val text = sheet.take(minOf(MAX_SHEET_CHARS, budget))
                budget -= text.length
                parseSheet(text, rules)
            }
            return if (rules.isEmpty()) None else DisplayRules(rules)
        }

        private fun parseSheet(source: String, into: MutableList<Rule>) {
            val css = stripComments(source)
            var index = 0
            while (index < css.length && into.size < MAX_RULES) {
                while (index < css.length && css[index].isWhitespace()) index++
                if (index >= css.length) break
                if (css[index] == '@') {
                    // An at-rule: skipped whole, a block's content included (shortcut: @media rules do not apply).
                    val brace = css.indexOf('{', index).let { if (it < 0) css.length else it }
                    val semicolon = css.indexOf(';', index).let { if (it < 0) css.length else it }
                    index = if (semicolon < brace) semicolon + 1 else skipBlock(css, brace)
                    continue
                }
                val open = css.indexOf('{', index)
                if (open < 0) break
                val close = css.indexOf('}', open).let { if (it < 0) css.length else it }
                val declared = declaredDisplay(css.substring(open + 1, close))
                if (declared != null) {
                    css.substring(index, open).split(',').forEach { selector ->
                        compound(selector.trim())?.let { (name, id, classes) ->
                            into += Rule(name, id, classes, declared.first, declared.second, into.size)
                        }
                    }
                }
                index = close + 1
            }
        }

        private fun skipBlock(css: String, open: Int): Int {
            var depth = 0
            var index = open
            while (index < css.length) {
                when (css[index]) {
                    '{' -> depth++
                    '}' -> { depth--; if (depth == 0) return index + 1 }
                }
                index++
            }
            return css.length
        }

        private fun stripComments(css: String): String {
            val out = StringBuilder(css.length)
            var index = 0
            while (index < css.length) {
                if (css.startsWith("/*", index)) {
                    val end = css.indexOf("*/", index + 2)
                    index = if (end < 0) css.length else end + 2
                } else {
                    out.append(css[index++])
                }
            }
            return out.toString()
        }

        private val simpleCompound = Regex("""^(\*|[A-Za-z_][\w-]*)?((?:[.#][\w-]+)*)$""")

        /** A selector of one compound: its element name (null for none or `*`), id and classes; null for anything more. */
        private fun compound(selector: String): Triple<String?, String?, List<String>>? {
            val match = simpleCompound.matchEntire(selector) ?: return null
            val name = match.groupValues[1].takeIf { it.isNotEmpty() && it != "*" }?.lowercase()
            var id: String? = null
            val classes = mutableListOf<String>()
            Regex("""([.#])([\w-]+)""").findAll(match.groupValues[2]).forEach {
                if (it.groupValues[1] == ".") classes += it.groupValues[2] else if (id == null) id = it.groupValues[2] else return null
            }
            if (name == null && id == null && classes.isEmpty() && selector != "*") return null
            return Triple(name, id, classes)
        }
    }
}

/** The last valid `display` of a declaration block: whether it is block, and whether it is `!important`; null when there is none. */
internal fun declaredDisplay(declarations: String): Pair<Boolean, Boolean>? {
    var found: Pair<Boolean, Boolean>? = null
    declarations.split(';').forEach { declaration ->
        val colon = declaration.indexOf(':')
        if (colon < 0 || declaration.substring(0, colon).trim().lowercase() != "display") return@forEach
        var value = declaration.substring(colon + 1).trim().lowercase()
        val important = value.endsWith("important") && value.dropLast("important".length).trimEnd().endsWith("!")
        if (important) value = value.dropLast("important".length).trimEnd().dropLast(1).trimEnd()
        val block = when (value) {
            in blockDisplays -> true
            in inlineDisplays -> false
            else -> return@forEach // crengine ignores a value it does not know
        }
        // Within one block an important declaration is not replaced by a plain one.
        if (found?.second != true || important) found = block to important
    }
    return found
}
