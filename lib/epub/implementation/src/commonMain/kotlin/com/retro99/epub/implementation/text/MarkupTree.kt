package com.retro99.epub.implementation.text

/** An element of a document read by [scanMarkup]: names lowercased and without prefix, children elements or text. */
internal class MarkupElement(val name: String, val attributes: Map<String, String>) {
    val children = mutableListOf<Any>() // MarkupElement or String

    fun kids(name: String): List<MarkupElement> = children.filterIsInstance<MarkupElement>().filter { it.name == name }

    /** Every element below this one named [name], in document order. */
    fun all(name: String): List<MarkupElement> = children.filterIsInstance<MarkupElement>().flatMap { child ->
        (if (child.name == name) listOf(child) else emptyList()) + child.all(name)
    }

    /** The text of this element and all below it, as the DOM's textContent. */
    val text: String
        get() = children.joinToString("") { if (it is MarkupElement) it.text else it as String }
}

/**
 * [content] as a tree under a nameless root. An end tag closes the nearest open element of its
 * name (and any left open inside it); one with no such open element is ignored.
 */
internal fun markupTree(content: String): MarkupElement {
    val root = MarkupElement("", emptyMap())
    val open = mutableListOf(root)
    scanMarkup(content) { token ->
        when (token) {
            is MarkupToken.StartTag -> {
                val element = MarkupElement(token.name, token.attributes)
                open.last().children += element
                if (!token.selfClosing) open += element
            }
            is MarkupToken.Text -> open.last().children += token.text
            is MarkupToken.EndTag -> {
                val at = open.indexOfLast { it.name == token.name }
                if (at > 0) while (open.size > at) open.removeAt(open.lastIndex)
            }
        }
    }
    return root
}
