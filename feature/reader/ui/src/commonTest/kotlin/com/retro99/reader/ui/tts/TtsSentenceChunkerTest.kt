package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TtsSentenceChunkerTest {

    @Test
    fun `chunk keeps abbreviations and decimals inside their sentence`() {
        // Given
        val text = "Dr. Smith paid 3.50 dollars. Then he left!"

        // When
        val result = TtsSentenceChunker.chunk(
            text,
        )

        // Then
        assertEquals(
            listOf(
                "Dr. Smith paid 3.50 dollars.",
                "Then he left!",
            ),
            result,
        )
    }

    @Test
    fun `chunk splits long text at a clause boundary`() {
        // Given
        val firstClause = "a".repeat(180)
        val secondClause = "b".repeat(180)

        // When
        val result = TtsSentenceChunker.chunk("$firstClause, $secondClause")

        // Then
        assertEquals(2, result.size)
        assertTrue(result.all { chunk -> chunk.length <= 280 })
    }

    @Test
    fun `chunk hard splits long text without natural boundaries`() {
        // Given
        val text = "a".repeat(600)

        // When
        val result = TtsSentenceChunker.chunk(text)

        // Then
        assertEquals(3, result.size)
        assertEquals(text, result.joinToString(separator = ""))
        assertTrue(result.all { chunk -> chunk.length <= 280 })
    }

    @Test
    fun `chunk does not split an emoji surrogate pair at the hard boundary`() {
        // Given
        val emoji = "\uD83D\uDE00"
        val text = "a".repeat(279) + emoji + "b".repeat(300)

        // When
        val result = TtsSentenceChunker.chunk(text)

        // Then
        assertEquals(text, result.joinToString(separator = ""))
        assertEquals(279, result.first().length)
        assertTrue(result[1].startsWith(emoji))
        assertTrue(result.all { chunk -> chunk.length <= 280 })
    }

    @Test
    fun `chunk returns nothing for an empty string`() {
        // When
        val result = TtsSentenceChunker.chunk("")

        // Then
        assertEquals(emptyList(), result)
    }

    @Test
    fun `chunk returns nothing for whitespace only`() {
        // When
        val result = TtsSentenceChunker.chunk("   \n\t  ")

        // Then
        assertEquals(emptyList(), result)
    }

    @Test
    fun `chunk keeps text with no terminator as one sentence`() {
        // When
        val result = TtsSentenceChunker.chunk("There is no terminator here")

        // Then
        assertEquals(listOf("There is no terminator here"), result)
    }

    @Test
    fun `chunk splits after a price and its decimal amount`() {
        // When
        val result = TtsSentenceChunker.chunk("Dr. Smith paid \$3.50. He left.")

        // Then
        assertEquals(listOf("Dr. Smith paid \$3.50.", "He left."), result)
    }

    @Test
    fun `chunk keeps a closing quote with the sentence it ends`() {
        // When
        val result = TtsSentenceChunker.chunk("\"Stop there.\" She turned away.")

        // Then
        assertEquals(listOf("\"Stop there.\"", "She turned away."), result)
    }

    @Test
    fun `a one-character ellipsis follows the three-dot rule`() {
        assertEquals(listOf("A pause\u2026 then more."), TtsSentenceChunker.chunk("A pause\u2026 then more."))
        assertEquals(listOf("She paused\u2026", "Then she left."), TtsSentenceChunker.chunk("She paused\u2026 Then she left."))
        assertEquals(listOf("It trails off\u2026"), TtsSentenceChunker.chunk("It trails off\u2026"))
    }

    @Test
    fun `chunk keeps a spaced ellipsis inside its sentence`() {
        // When
        val result = TtsSentenceChunker.chunk("He paused ... then spoke again.")

        // Then
        assertEquals(listOf("He paused ... then spoke again."), result)
    }

    @Test
    fun `chunk keeps a question mark and an exclamation mark together`() {
        // When
        val result = TtsSentenceChunker.chunk("Really?! I had no idea.")

        // Then
        assertEquals(listOf("Really?!", "I had no idea."), result)
    }

    @Test
    fun `chunk splits Cyrillic sentences at their full stop`() {
        // When
        val result = TtsSentenceChunker.chunk("Привет, мир. Как дела?")

        // Then
        assertEquals(listOf("Привет, мир.", "Как дела?"), result)
    }

    @Test
    fun `chunk splits Japanese punctuation`() {
        // When
        val result = TtsSentenceChunker.chunk("これは本です。それはペンですか？")

        // Then
        // The ideographic full stop and the full-width question mark end a sentence even though
        // Japanese puts no space after them.
        assertEquals(listOf("これは本です。", "それはペンですか？"), result)
    }

    @Test
    fun `chunk splits a Japanese paragraph of three sentences`() {
        // When
        val result = TtsSentenceChunker.chunk("これは本です。それはペンですか？とても面白い！")

        // Then
        assertEquals(
            listOf("これは本です。", "それはペンですか？", "とても面白い！"),
            result,
        )
    }

    @Test
    fun `chunk splits a Chinese paragraph of three sentences`() {
        // When
        val result = TtsSentenceChunker.chunk("这是一本书。那是一支笔吗？非常有趣！")

        // Then
        assertEquals(
            listOf("这是一本书。", "那是一支笔吗？", "非常有趣！"),
            result,
        )
    }

    @Test
    fun `chunk keeps a Japanese closing quote with the sentence it ends`() {
        // When
        val result = TtsSentenceChunker.chunk("「これは本です。」それはペンですか？")

        // Then
        assertEquals(
            listOf("「これは本です。」", "それはペンですか？"),
            result,
        )
    }

    @Test
    fun `chunk splits mixed Latin and Japanese text`() {
        // When
        val result = TtsSentenceChunker.chunk("Hello there. これは本です。Goodbye now.")

        // Then
        assertEquals(
            listOf("Hello there.", "これは本です。", "Goodbye now."),
            result,
        )
    }

    @Test
    fun `chunk loses no Japanese text`() {
        // Given
        val text = "これは本です。それはペンですか？とても面白い！彼は「はい。」と言った。"

        // When
        val result = TtsSentenceChunker.chunk(text)

        // Then
        assertEquals(text, result.joinToString(separator = ""))
    }

    @Test
    fun `chunk splits after a full-width ellipsis`() {
        // When
        val result = TtsSentenceChunker.chunk("そうですか⋯それは残念です。")

        // Then
        assertEquals(listOf("そうですか⋯", "それは残念です。"), result)
    }

    @Test
    fun `chunk splits around numbers without splitting inside them`() {
        // When
        val result = TtsSentenceChunker.chunk("It cost 1,000.5 credits. Use v2.4.20 now.")

        // Then
        assertEquals(listOf("It cost 1,000.5 credits.", "Use v2.4.20 now."), result)
    }

    @Test
    fun `chunk keeps dotted abbreviations inside their sentence as the reader does`() {
        // The reader's splitter keeps these whole, so a sentence must not pause after them.
        listOf(
            "Small birds, e.g. sparrows and finches, came to the window.",
            "He meant the eldest, i.e. Jane, when he spoke.",
            "The coach left at six a.m. and reached the town.",
            "The lecture began at four p.m. in the great hall.",
            "Mr. Collins rose and bowed to Prof. Grant.",
        ).forEach { sentence -> assertEquals(listOf(sentence), TtsSentenceChunker.chunk(sentence)) }
    }

    @Test
    fun `chunk splits where the reader's splitter splits`() {
        val text = "We met at 3:05 p.m. and left. The U.S. team won. It ended... Then quiet."
        val expected = com.retro99.reader.ui.navigator.splitSentences(text).map { span -> text.substring(span.start, span.end) }
        assertEquals(expected, TtsSentenceChunker.chunk(text))
    }
}
