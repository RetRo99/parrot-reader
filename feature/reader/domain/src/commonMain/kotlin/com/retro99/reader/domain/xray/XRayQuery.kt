package com.retro99.reader.domain.xray

/** One mention of a name, trimmed to the name itself. */
private class Mention(val start: Int, val end: Int, val paragraph: Int, val key: String)

/** Every spelling found of a name, with its mentions in text order. */
private class Name(val key: String, val tokens: List<String>) {
    val mentions = ArrayList<Mention>()
    val honorific: String? get() = tokens.first().lowercase().takeIf { it in HONORIFICS }
}

/** One question to an [XRayIndex]: everything here looks at the text before [bound] only. */
internal class XRayQuery(private val index: XRayIndex, private val bound: Int) {
    private val nameTokens = HashMap<String, Boolean>()

    /**
     * A single capitalised word is a name when, before the bound, it is capitalised in the middle of
     * sentences at least twice and mostly: "Will" and "Hope" are written in lower case far more often.
     */
    private fun isNameToken(token: String): Boolean = nameTokens.getOrPut(token) {
        val low = token.lowercase()
        if (low in NOT_NAMES || low in HONORIFICS) return@getOrPut false
        val capitalised = index.capMid[token].countBelow(bound)
        val plain = index.lower[low].countBelow(bound)
        capitalised >= 2 && capitalised * 10 >= (capitalised + plain) * 6
    }

    private fun names(): Map<String, Name> {
        val found = LinkedHashMap<String, Name>()
        for (run in index.runs) {
            if (run.end > bound) break
            var from = 0
            // A capital that opens a sentence proves nothing: "Yesterday Darcy" is Darcy.
            if (run.initial) while (from < run.tokens.size && run.tokens[from].lowercase() !in HONORIFICS && !isNameToken(run.tokens[from])) from++
            val tokens = run.tokens.subList(from, run.tokens.size)
            if (tokens.isEmpty()) continue
            val accepted = if (tokens.size == 1) isNameToken(tokens[0])
            else tokens[0].lowercase() in HONORIFICS || tokens.any(::isNameToken)
            if (!accepted) continue
            val key = tokens.joinToString(" ")
            found.getOrPut(key) { Name(key, tokens) }.mentions += Mention(run.tokStarts[from], run.end, run.paragraph, key)
        }
        return found
    }

    /**
     * Groups names where one is a token-suffix of another (Darcy, Mr. Darcy, Fitzwilliam Darcy), the
     * most mentioned first. Two groups with different honorifics (Mr. and Mrs. Bennet) stay apart.
     */
    private fun clusters(names: Collection<Name>): Map<String, Int> {
        val list = names.sortedWith(compareByDescending<Name> { it.mentions.size }.thenBy { it.key })
        val parent = IntArray(list.size) { it }
        val honorific = Array(list.size) { list[it].honorific }
        fun find(x: Int): Int { var r = x; while (parent[r] != r) r = parent[r]; return r }
        val byIndex = list.withIndex().associate { it.value.key to it.index }
        val bySuffix = HashMap<String, MutableList<Int>>()
        list.forEachIndexed { i, name ->
            for (k in 1 until name.tokens.size) bySuffix.getOrPut(name.tokens.takeLast(k).joinToString(" ")) { mutableListOf() } += i
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra == rb) return
            val ha = honorific[ra]
            val hb = honorific[rb]
            if (ha != null && hb != null && ha != hb) return
            parent[rb] = ra
            if (ha == null) honorific[ra] = hb
        }
        for (a in list.indices) for (b in bySuffix[list[a].key].orEmpty()) union(a, b)
        // A first name alone ("Elizabeth") is the one full name that starts with it ("Elizabeth Bennet"), if there is only one.
        val byFirst = HashMap<String, MutableList<Int>>()
        list.forEachIndexed { i, name ->
            val first = name.tokens.dropLast(1).firstOrNull { it.lowercase() !in HONORIFICS }
            if (first != null) byFirst.getOrPut(first) { mutableListOf() } += i
        }
        for (a in list.indices) {
            if (list[a].tokens.size != 1) continue
            val full = byFirst[list[a].key]?.map(::find)?.toSet() ?: continue
            if (full.size == 1) union(a, full.first())
        }
        return byIndex.mapValues { find(it.value) }
    }

    /** The names seen before the bound that were met at least twice, most mentioned first (one spelling per person). */
    fun topNames(max: Int): List<String> {
        val found = names().values
        val cluster = clusters(found)
        val total = HashMap<Int, Int>()
        val label = HashMap<Int, Pair<String, Int>>()
        for (name in found) {
            val id = cluster.getValue(name.key)
            total[id] = (total[id] ?: 0) + name.mentions.size
            if (name.mentions.size > (label[id]?.second ?: 0)) label[id] = name.key to name.mentions.size
        }
        return total.entries.filter { it.value >= 2 }.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { label.getValue(it.key).first })
            .take(max).map { label.getValue(it.key).first }
    }

    fun card(selection: String): XRayCard? {
        val selected = selectionTokens(selection) ?: return null
        val names = names()
        val key = selected.joinToString(" ")
        val exact = names[key]
        // "Darcy" picked inside "Mr. Darcy": the name that ends with the selection and is mentioned most.
        val match = exact ?: names.values.filter { it.tokens.size > selected.size && it.tokens.takeLast(selected.size) == selected }
            .maxByOrNull { it.mentions.size } ?: return null
        val cluster = clusters(names.values)
        val id = cluster[match.key] ?: return null
        val members = names.values.filter { cluster[it.key] == id }
        val mentions = members.flatMap { it.mentions }.sortedBy { it.start }
        if (mentions.isEmpty()) return null
        val first = mentions.first()
        return XRayCard(
            name = index.text.subSequence(match.mentions.first().start, match.mentions.first().end).toString(),
            count = mentions.size,
            first = index.placeOf(first.start),
            quotes = quotes(mentions),
            partial = index.partial,
            neighbours = neighbours(names.values, cluster, id, mentions),
        )
    }

    /** The first mention and the two most recent, each as its own sentence. */
    private fun quotes(mentions: List<Mention>): List<XRayQuote> {
        val picks = listOf(0, mentions.size - 2, mentions.size - 1).filter { it >= 0 }.distinct()
        val out = ArrayList<XRayQuote>()
        for (i in picks) {
            val quote = sentenceAround(mentions[i]) ?: continue
            if (out.none { it.start == quote.start }) out += quote
        }
        return out
    }

    private fun sentenceAround(mention: Mention): XRayQuote? {
        val text = index.text
        val limit = minOf(bound, text.length)
        var start = mention.start
        while (start > 0 && mention.start - start < MAX_SIDE && !endsSentence(text, start - 1)) start--
        var end = mention.end
        while (end < limit && end - mention.end < MAX_SIDE) { end++; if (endsSentence(text, end - 1)) break }
        if (end > limit) end = limit
        val cutLeft = mention.start - start >= MAX_SIDE
        // Cut by length, or by the bound falling inside the sentence: both end with an ellipsis.
        val cutRight = end > mention.end && end < text.length && !endsSentence(text, end - 1) && (end - mention.end >= MAX_SIDE || end == limit)
        // A cut lands on a word, not inside one.
        if (cutLeft) while (start < mention.start && !text[start - 1].isWhitespace()) start++
        if (cutRight) while (end > mention.end && !text[end].isWhitespace()) end--
        while (start < end && (text[start].isWhitespace() || text[start] in OPENING_QUOTES)) start++
        val body = text.subSequence(start, end).toString().trim()
        if (body.isEmpty()) return null
        return XRayQuote((if (cutLeft) "…" else "") + body + (if (cutRight) "…" else ""), start, end, index.placeOf(start))
    }

    /** [i] is the last character of a sentence: . ! ? or a paragraph end, except after Mr. Dr. and the like. */
    private fun endsSentence(text: CharSequence, i: Int): Boolean {
        val c = text[i]
        if (c == '\n') return true
        if (c !in ".!?…") return false
        if (c == '.') {
            var s = i
            while (s > 0 && text[s - 1].isLetter()) s--
            if (text.subSequence(s, i).toString().lowercase() in HONORIFICS) return false
        }
        // The sentence goes on while the next character is not a space ("3.5", `."`).
        return i + 1 >= text.length || text[i + 1] == ' ' || text[i + 1] == '\n' || text[i + 1] in "\"”’)'"
    }

    /** Other names that share a paragraph with this one in at least two paragraphs, the most often first. */
    private fun neighbours(names: Collection<Name>, cluster: Map<String, Int>, id: Int, mentions: List<Mention>): List<String> {
        val paragraphs = mentions.map { it.paragraph }.toHashSet()
        val perCluster = HashMap<Int, MutableSet<Int>>()
        val spelling = HashMap<Int, Name>()
        for (name in names) {
            val other = cluster[name.key] ?: continue
            if (other == id) continue
            val best = spelling[other]
            if (best == null || name.mentions.size > best.mentions.size) spelling[other] = name
            for (m in name.mentions) if (m.paragraph in paragraphs) perCluster.getOrPut(other) { HashSet() } += m.paragraph
        }
        return perCluster.filter { it.value.size >= 2 }.entries
            .sortedWith(compareByDescending<Map.Entry<Int, MutableSet<Int>>> { it.value.size }.thenBy { spelling.getValue(it.key).key })
            .take(3).map { spelling.getValue(it.key).key }
    }

    private companion object {
        const val MAX_SIDE = 90
        const val OPENING_QUOTES = "\"\u201c\u2018\u00ab'"
    }
}

/** The capitalised words of a selection ("Mr. Darcy," gives Mr, Darcy); null when it is not a short name. */
internal fun selectionTokens(selection: String): List<String>? {
    val words = ArrayList<String>()
    var allCapitalised = true
    forEachWord(selection.trim()) { _, _, core, capitalised ->
        words += core
        if (!capitalised) allCapitalised = false
    }
    if (!allCapitalised || words.isEmpty() || words.size > 4) return null
    return words.takeIf { list -> list.any { it.lowercase() !in HONORIFICS } }
}
