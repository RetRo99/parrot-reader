package com.retro99.epub.implementation.xpointer

/*
 * crengine's text pre-processing, ported from lvxml.cpp `PreProcessXmlString` (+ `codeconvert`, `ExpandTabs`) as KOReader v2026.07.1 runs it
 * for one run of text (one `OnText` call): only space, tab, CR and LF are blanks and collapse (a form feed or a no-break space is a
 * character); entities are decoded AFTER that, so a decoded `&#32;` or `&#10;` never collapses; a `&` that starts no entity is dropped
 * together with the character after it; CDATA text has no entities.
 */

/** One run of text as crengine keeps it ([text]) and as plain markup text ([plain]: entities decoded, blanks as written). */
internal class CrRun(val text: String, val plain: String, val toPlain: IntArray)

private val entities: Map<String, String> by lazy {
    val map = HashMap<String, String>(4096)
    crEntityChunks.forEach { chunk ->
        chunk.split(';').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val name = pair.substringBefore('=')
            map[name] = pair.substringAfter('=').split(',').joinToString("") { hex -> codePointToString(hex.toInt(16)) }
        }
    }
    map
}

internal fun crText(raw: String, pre: Boolean, cdata: Boolean): CrRun {
    val out = StringBuilder(raw.length)
    val plain = StringBuilder(raw.length)
    val map = ArrayList<Int>(raw.length + 1)
    var column = 0
    fun put(text: String, at: Int) {
        for (char in text) {
            if (pre && char == '\t') {
                val spaces = 8 - (column and 7)
                repeat(spaces) { out.append(' '); map.add(at) }
                column += spaces
            } else {
                out.append(char)
                map.add(at)
                column = if (char == '\n') 0 else column + 1
            }
        }
    }
    var spaces = 0 // nsp: blanks kept or dropped since the last other character
    var inEntity = false
    var state = 0
    var number = 0L
    var previous = ' '
    var i = 0
    while (i < raw.length) {
        val original = raw[i]
        var char = original
        val at = plain.length
        if (char.code <= '&'.code) {
            if (pre) {
                if (char == '\r') {
                    if ((i == 0 || previous != '\n') && (i == raw.length - 1 || raw[i + 1] != '\n')) {
                        put("\n", at)
                        plain.append('\n')
                        previous = '\n'
                    }
                    i++
                    continue
                } else if (char == '\n') {
                    put("\n", at)
                    plain.append('\n')
                    previous = '\n'
                    i++
                    continue
                }
            } else if (char == '\r' || char == '\n' || char == '\t') {
                char = ' '
            }
            if (char == '&' && !cdata) {
                number = 0
                inEntity = true
                state = 1
                previous = char
                i++
                continue
            }
            if (!inEntity && char == ' ') {
                if (pre || spaces == 0) put(" ", at)
                // plain text keeps the blank as written (a CR LF pair is one line break)
                if (original == '\r') {
                    if (i + 1 >= raw.length || raw[i + 1] != '\n') plain.append('\n')
                } else {
                    plain.append(original)
                }
                spaces++
                previous = char
                i++
                continue
            }
        }
        if (!inEntity) {
            put(char.toString(), at)
            plain.append(char)
            spaces = 0
            previous = char
            i++
            continue
        }
        val digit = char - '0'
        val hex = hexValue(char)
        when {
            state == 2 && char == 'x' -> state = 22
            state == 22 && hex >= 0 -> number = number * 16 + hex
            state == 2 && digit in 0..9 -> number = number * 10 + digit
            char == '#' && state == 1 -> state = 2
            state == 1 && (char in 'a'..'z' || char in 'A'..'Z') -> {
                var k = 0
                while (k < 32 && i + k < raw.length && raw[i + k] != ';' && raw[i + k] != ' ') k++
                if (k == 32) k--
                val terminator = raw.getOrNull(i + k)
                val decoded = if (terminator == ';' || terminator == ' ') entities[raw.substring(i, i + k)] else null
                if (decoded != null) {
                    put(decoded, at)
                    plain.append(decoded)
                    i += k
                    spaces = 0
                } else {
                    put("&$char", at)
                    plain.append('&').append(char)
                }
                state = 0
            }
            char == ';' -> {
                if (number != 0L) {
                    val text = codePointToString(codeConvert(number))
                    put(text, at)
                    plain.append(text)
                }
                state = 0
                spaces = 0
            }
            else -> state = 0
        }
        if (state == 0) inEntity = false
        previous = char
        i++
    }
    map.add(plain.length)
    return CrRun(out.toString(), plain.toString(), map.toIntArray())
}

private fun hexValue(char: Char): Int = when (char) {
    in '0'..'9' -> char - '0'
    in 'a'..'f' -> char - 'a' + 10
    in 'A'..'F' -> char - 'A' + 10
    else -> -1
}

/** crengine's `codeconvert`: Windows-1252 code points 128..159 meant as printable characters. */
private fun codeConvert(code: Long): Int = when (code) {
    128L -> 8364; 130L -> 8218; 131L -> 402; 132L -> 8222; 133L -> 8230; 134L -> 8224; 135L -> 8225; 136L -> 710
    137L -> 8240; 138L -> 352; 139L -> 8249; 140L -> 338; 142L -> 381; 145L -> 8216; 146L -> 8217; 147L -> 8220
    148L -> 8221; 149L -> 8226; 150L -> 8211; 151L -> 8212; 152L -> 732; 153L -> 8482; 154L -> 353; 155L -> 8250
    156L -> 339; 158L -> 382; 159L -> 376
    else -> if (code in 1..0x10FFFF) code.toInt() else 0xFFFD
}

/** [codePoint] as text; nothing for a surrogate half, which no document holds. */
internal fun codePointToString(codePoint: Int): String = when {
    codePoint in 0xD800..0xDFFF || codePoint <= 0 || codePoint > 0x10FFFF -> ""
    codePoint < 0x10000 -> codePoint.toChar().toString()
    else -> {
        val offset = codePoint - 0x10000
        charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
    }
}
