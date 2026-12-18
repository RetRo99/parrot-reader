package com.retro99.reader.domain.align

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WordAlignerTest {

    private val chapter = ("the captain rode out at dawn with twelve men and found the river frozen so they turned back " +
        "toward the fort where the governor waited for news of the long winter and the little ships that never came " +
        "home again until spring when the ice broke and the first sails showed on the grey water of the bay").split(' ')

    /** The narrator reads every book word, one every 400 ms starting at [startMs]. */
    private fun read(words: List<String>, startMs: Long = 0, skip: Set<Int> = emptySet()) =
        words.mapIndexedNotNull { i, w -> if (i in skip) null else HeardWord(w, startMs + i * 400L) }

    @Test
    fun `every word of a perfect reading gets its own time`() {
        val times = alignWords(chapter, read(chapter))
        assertEquals(chapter.indices.map { it * 400L }, times.toList())
    }

    @Test
    fun `words the speech model missed are interpolated between their neighbours`() {
        val times = alignWords(chapter, read(chapter, skip = setOf(10, 11, 40)))
        assertEquals(4000L, times[10])
        assertEquals(4400L, times[11])
        assertEquals(16000L, times[40])
    }

    @Test
    fun `a narrator intro and outro that the book does not have leave the book times untouched`() {
        val intro = "chapter three of the story of pocahontas this is a librivox recording all librivox recordings are in the public domain".split(' ')
        val outro = "end of chapter three recording by a volunteer".split(' ')
        val heard = read(intro) + read(chapter, startMs = 60_000) + read(outro, startMs = 200_000)
        val times = alignWords(chapter, heard)
        assertEquals(60_000L, times.first())
        assertEquals(60_000L + (chapter.size - 1) * 400L, times.last())
    }

    @Test
    fun `front matter the narrator never read has no time and the first read word does`() {
        val book = "project gutenberg ebook of the story licence terms apply to this file".split(' ') + chapter
        val times = alignWords(book, read(chapter, startMs = 1000))
        assertTrue(times.take(12).all { it == -1L })
        assertEquals(1000L, times[12])
    }

    @Test
    fun `a chapter in the middle of the book is placed after the chapters before it`() {
        val before = "an earlier chapter about the voyage across the cold sea with many sailors who sang old songs while rowing hard".split(' ')
        val after = "a later chapter about the winter at the fort with little bread and many fevers among the weary settlers there".split(' ')
        val book = before + chapter + after
        val times = alignWords(book, read(chapter, startMs = 5000))
        assertEquals(-1L, times[before.size - 1])
        assertEquals(5000L, times[before.size])
        assertEquals(-1L, times.last())
    }

    @Test
    fun `numbers are matched by how they are said aloud`() {
        val book = "in 1607 the 3 ships landed with 144 colonists near the cape and the long river of the wide marsh".split(' ')
        val said = "in sixteen oh seven the three ships landed with one hundred and forty four colonists near the cape and the long river of the wide marsh".split(' ')
        val times = alignWords(book, read(said))
        assertEquals(0L, times[0])
        assertEquals(said.indexOf("ships") * 400L, times[4])
        assertEquals(said.indexOf("landed") * 400L, times[5])
        assertEquals(said.indexOf("colonists") * 400L, times[8])
    }

    @Test
    fun `spoken numbers`() {
        assertEquals(listOf("sixteen", "oh", "seven"), spokenNumber("1607"))
        assertEquals(listOf("nineteen", "eighty", "four"), spokenNumber("1984"))
        assertEquals(listOf("forty", "two"), spokenNumber("42"))
        assertEquals(listOf("one", "hundred", "and", "forty", "four"), spokenNumber("144"))
        assertEquals(listOf("two", "thousand"), spokenNumber("2000"))
        assertEquals(listOf("zero", "seven"), spokenNumber("07"))
    }

    @Test
    fun `digits of other scripts and long or zero led strings are read digit by digit and never throw`() {
        assertEquals(listOf("three"), spokenNumber("\u0663"))
        assertEquals(listOf("twelve"), spokenNumber("\uFF11\uFF12"))
        assertEquals(List(8) { "zero" } + "three", spokenNumber("\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0660\u0663"))
        assertEquals(listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine"), spokenNumber("123456789"))
        assertEquals(listOf("zero", "zero", "four", "two"), spokenNumber("0042"))
        assertEquals(listOf("three", "ships"), spokenWords("\u0663 ships"))
        assertEquals(20, spokenNumber("99999999999999999999").size)
    }

    @Test
    fun `hyphens and punctuation split into spoken words`() {
        assertEquals(listOf("well", "known"), spokenWords("Well-known,"))
        assertEquals(listOf("don't"), spokenWords("“Don’t!”"))
    }

    @Test
    fun `no heard words or no book words align nothing`() {
        assertTrue(alignWords(chapter, emptyList()).all { it == -1L })
        assertEquals(0, alignWords(emptyList(), read(chapter)).size)
    }

    private val next = ("curiouser and curiouser cried alice she was so much surprised that for the moment she quite forgot how to speak good english " +
        "now i am opening out like the largest telescope that ever was").split(' ')

    @Test
    fun `a heading that follows the narrators outro and intro is placed where it was read and not spread over them`() {
        val outro = "end of chapter one recording by a volunteer".split(' ')
        val intro = "chapter two of alice's adventures this is a librivox recording all librivox recordings are in the public domain".split(' ')
        val heading = "chapter two the pool of tears".split(' ')
        val heard = read(chapter) + read(outro, startMs = 20_000) + read(intro, startMs = 30_000) + read(heading, startMs = 50_000) + read(next, startMs = 60_000)
        val book = chapter + "CHAPTER II. THE POOL OF TEARS.".split(' ') + next
        val times = alignWords(book, heard)
        val at = chapter.size
        assertEquals(listOf(50_000L, 50_400L, 50_800L, 51_200L, 51_600L, 52_000L), (at until at + 6).map { times[it] })
        assertEquals(60_000L, times[at + 6])
    }

    @Test
    fun `a paragraph the narrator skipped gets no time wherever it sits between two read paragraphs`() {
        val skipped = "the editor adds that this paragraph was inserted by a later publisher and discusses the printing history of the volume at some length".split(' ')
        val book = chapter + skipped + next
        val times = alignWords(book, read(chapter) + read(next, startMs = 20_000))
        assertTrue(skipped.indices.all { times[chapter.size + it] == -1L }, times.slice(chapter.size until chapter.size + skipped.size).toString())
        assertEquals(20_000L, times[chapter.size + skipped.size])
    }

    @Test
    fun `a Roman numeral after a heading word is said as a number and anywhere else it stays a word`() {
        assertEquals(listOf("four"), spokenWordsAfter("CHAPTER", "IV."))
        assertEquals(listOf("one"), spokenWordsAfter("Book", "I"))
        assertEquals(listOf("twelve"), spokenWordsAfter("part", "XII"))
        assertEquals(listOf("iv"), spokenWordsAfter("said", "IV"))
        assertEquals(listOf("i"), spokenWordsAfter(null, "I"))
    }

    @Test
    fun `scattered common words between two unlike texts are not matches`() {
        val outro = "end of chapter two recording by a volunteer".split(' ')
        val intro = "this is a librivox recording and all librivox recordings are in the public domain for more information and to find out how a volunteer can help".split(' ')
        val garbled = "chapter free uh cork us ray sand along tail".split(' ')
        val heard = read(chapter) + read(outro, startMs = 20_000) + read(intro, startMs = 30_000) + read(garbled, startMs = 50_000) + read(next, startMs = 60_000)
        val book = chapter + "CHAPTER III. A Caucus-Race and a Long Tale they were indeed a queer looking party that".split(' ') + next
        val times = alignWords(book, heard)
        // "chapter", "a" and "and" occur in the outro and the intro, but 5 of 14 words is no reading of that sentence
        assertTrue(times.slice(chapter.size until chapter.size + 14).none { it in 20_000L until 50_000L }, times.slice(chapter.size until chapter.size + 14).toString())
    }

    @Test
    fun `a heading word is not matched to the same word in the outro when the rest of the heading was read after the intro`() {
        val outro = "end of chapter two recording by a volunteer".split(' ')
        val intro = "this is a librivox recording and all librivox recordings are in the public domain for more information and to find out how you can volunteer".split(' ')
        val heading = "chapter three a caucus race and a long tale".split(' ')
        val garbled = "thay wear in did uh quirk looking part".split(' ')
        val heard = read(chapter) + read(outro, startMs = 20_000) + read(intro, startMs = 30_000) + read(heading + garbled, startMs = 50_000) + read(next, startMs = 60_000)
        val contents = "CHAPTER III. A Caucus-Race and a Long Tale".split(' ') // the contents page prints the heading too, so its words are no anchor
        val book = contents + chapter + "CHAPTER III. A Caucus-Race and a Long Tale they were indeed a queer looking party that".split(' ') + next
        val times = alignWords(book, heard)
        val at = contents.size + chapter.size
        assertTrue(times[at] == -1L || times[at] >= 50_000L, "the word chapter got ${times[at]} ms, inside the outro")
        assertEquals(50_400L, times[at + 1])
        assertEquals(60_000L, times[at + 16])
    }

    @Test
    fun `words the speech model heard wrongly such as a name are placed between their neighbours`() {
        val wrong = setOf(10, 25, 26, 27)
        val heard = chapter.mapIndexed { i, w -> HeardWord(if (i in wrong) "xqz$i" else w, i * 400L) }
        val times = alignWords(chapter, heard)
        assertEquals(chapter.indices.map { it * 400L }, times.toList())
    }

    @Test
    fun `a stretch of six words with one right word as an old spelling gives still gets its times`() {
        val wrong = (20..25).toSet() - 22
        val heard = chapter.mapIndexed { i, w -> HeardWord(if (i in wrong) "xqz$i" else w, i * 400L) }
        assertEquals(chapter.indices.map { it * 400L }, alignWords(chapter, heard).toList())
    }

    /** The narrator reads "dawn" (index 5), heard as "dorn", at 2200 ms: its neighbours say 1600 and 3600, so their midpoint 2600 is 400 ms off. */
    private fun dawnHeard(): List<HeardWord> = chapter.mapIndexed { i, w ->
        val ms = when { i < 6 -> i * 400L; i == 6 -> 3600L; else -> 3600L + (i - 6) * 400L }
        HeardWord(if (i == 5) "dorn" else w, if (i == 5) 2200L else ms)
    }

    @Test
    fun `a misheard word gets the time the audio says and not the midpoint of its neighbours`() {
        val asked = ArrayList<List<String>>()
        val aligner = GapAligner { tokens, before, after, from, to ->
            asked += tokens
            assertEquals(3, before)
            assertEquals(3, after)
            assertTrue(from <= 600L && to >= 4400L, "audio $from..$to")
            LongArray(tokens.size) { if (it == before) 2200L else -1L }
        }
        val times = alignWords(chapter, dawnHeard(), aligner)
        assertEquals(listOf(chapter.subList(2, 9)), asked)
        assertEquals(2200L, times[5])
        assertEquals(1600L, times[4])
    }

    @Test
    fun `a gap the aligner cannot judge keeps the interpolated time`() {
        assertEquals(2600L, alignWords(chapter, dawnHeard(), { _, _, _, _, _ -> null })[5])
        assertEquals(2600L, alignWords(chapter, dawnHeard())[5])
    }

    @Test
    fun `a time outside the neighbours or out of order is ignored`() {
        assertEquals(2600L, alignWords(chapter, dawnHeard(), { tokens, _, _, _, _ -> LongArray(tokens.size) { 9000L } })[5])
        assertEquals(2600L, alignWords(chapter, dawnHeard(), { tokens, _, _, _, _ -> LongArray(tokens.size) { 1000L } })[5])
    }

    @Test
    fun `text that nobody read is not offered to the aligner`() {
        val extra = "an added paragraph that the narrator never read aloud in this recording at all".split(' ')
        var calls = 0
        val book = chapter.take(40) + extra + chapter.drop(40)
        val times = alignWords(book, read(chapter), { tokens, _, _, _, _ -> calls++; LongArray(tokens.size) { 5L } })
        assertEquals(0, calls)
        assertEquals(chapter.indices.map { it * 400L }.take(40), times.take(40))
    }

    @Test
    fun `the word chapter before another number in the outro is not the heading even when the words before it match`() {
        val outro = "chapter two this is a librivox recording all librivox recordings are in the public domain".split(' ')
        val heading = "chapter three a caucas race and a long tale of a mouse".split(' ') // the model heard caucus wrongly, so no four words of the heading are an anchor
        val heard = read(chapter) + read(outro, startMs = 30_000) + read(heading, startMs = 60_000) + read(next, startMs = 70_000)
        val book = chapter + "CHAPTER III. A Caucus-Race and a Long Tale of a Mouse.".split(' ') + next
        val times = alignWords(book, heard)
        val at = chapter.size
        assertEquals(60_000L, times[at])
        assertEquals(60_400L, times[at + 1])
        assertEquals(70_000L, times[at + 11])
    }

    @Test
    fun `a heading read before the first matched word gets its times from the audio and the front matter before it none`() {
        val heading = "chapter one down the rabbit hole".split(' ')
        val front = "project gutenberg ebook of alice licence terms apply to this file and its contents".split(' ')
        val garbled = "chaptor wun down thee rabid hoal".split(' ')
        val heard = read(garbled, startMs = 40_000) + read(chapter, startMs = 50_000)
        val book = front + heading + chapter
        val asked = ArrayList<Int>()
        val aligner = GapAligner { tokens, before, after, from, to ->
            asked += tokens.size - after
            assertEquals(0, before)
            assertTrue(from <= 40_000L && to >= 50_000L, "audio $from..$to")
            // The audio holds exactly the heading: only a tail of at most six words fits, and the tail ends at its true end.
            if (tokens.size - after > heading.size) null else LongArray(tokens.size) { k -> if (k < tokens.size - after) 40_000L + (k + heading.size - (tokens.size - after)) * 400L else 50_000L + (k - (tokens.size - after)) * 400L }
        }
        val times = alignWords(book, heard, aligner)
        assertEquals(listOf(40_000L, 40_400L, 40_800L, 41_200L, 41_600L, 42_000L), (front.size until front.size + 6).map { times[it] })
        assertTrue(times.take(front.size).all { it == -1L })
        assertEquals(50_000L, times[front.size + 6])
        assertEquals(listOf(16, 12, 10, 8, 7, 6), asked)
    }

    @Test
    fun `only stretches that hold a word whose time matters are offered to the aligner`() {
        val asked = ArrayList<List<String>>()
        val aligner = GapAligner { tokens, _, _, _, _ -> asked += tokens; null }
        // Word 10 was misheard; word 25 was not heard at all, so no heard word stands in its place and only the audio can time it.
        val heard = chapter.mapIndexedNotNull { i, w -> if (i == 25) null else HeardWord(if (i == 10) "xqz$i" else w, i * 400L) }
        val needed = BooleanArray(chapter.size).also { it[25] = true }
        alignWords(chapter, heard, aligner, needed)
        assertEquals(1, asked.size)
        assertTrue(chapter[25] in asked.single(), "asked ${asked.single()}")
        asked.clear()
        alignWords(chapter, heard, aligner, null)
        assertEquals(2, asked.size)
    }
}
