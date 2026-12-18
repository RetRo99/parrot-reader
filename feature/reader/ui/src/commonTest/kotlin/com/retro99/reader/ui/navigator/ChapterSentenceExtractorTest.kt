package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChapterSentenceExtractorTest {
    @Test
    fun `normalized spoken chunks retain exact raw chapter ranges`() {
        val json = """{"status":"success","sentences":[{"id":"s1","t":"Ana%20left.%20Bor%20stayed.","start":100,"r":"%20Ana%20%20left.%0ABor%20stayed.%20"}]}"""
        val sentences = ChapterSentenceExtractor.parseResult(json)
        assertEquals(listOf("Ana left.", "Bor stayed."), sentences.map { it.text })
        assertEquals(listOf(101, 112), sentences.map { it.startOffset })
        assertEquals(listOf("Ana  left.", "Bor stayed."), sentences.map { it.rawText })
    }

    @Test
    fun `currency sentence boundaries preserve exact text for prepared audio lookup`() {
        val text = "Dr. Smith paid \$3.50. He left."
        val json = """{"status":"success","sentences":[{"id":"p1","t":"${text.replace(" ", "%20")}","start":100,"r":"${text.replace(" ", "%20")}"}]}"""

        val sentences = ChapterSentenceExtractor.parseResult(json)

        assertEquals(listOf("Dr. Smith paid \$3.50.", "He left."), sentences.map { it.text })
        assertEquals(listOf(100, 122), sentences.map { it.startOffset })
        assertEquals(listOf("Dr. Smith paid \$3.50.", "He left."), sentences.map { it.rawText })
    }

    @Test
    fun `readable content check does not modify the document`() {
        // When
        val script = ChapterSentenceExtractor.getReadableContentCheckScript()

        // Then
        assertTrue(script.contains("textContent"))
        assertFalse(script.contains("buildSentenceSpans"))
        assertFalse(script.contains("extractContents"))
    }

    @Test
    fun `sentence extraction ignores unrelated sentence ids`() {
        // When
        val script = ChapterSentenceExtractor.getScript()

        // Then
        assertTrue(script.contains(".parrot-sentence"))
        assertTrue(script.contains("[id*=\".xhtml-sentence\"]"))
        assertFalse(script.contains("[id*=\"sentence\"]"))
    }

    @Test
    fun `sentence extraction treats digits as numbers not initialisms and recognizes ellipses`() {
        val script = ChapterSentenceExtractor.getScript()

        assertTrue(script.contains("rawToken.length <= 2 && /^[A-Z]+$/.test(rawToken)"))
        assertTrue(script.contains("isEllipsis(text, i)"))
    }

    @Test
    fun `parseResult decodes ordered Unicode sentences`() {
        // Given
        val encodedResult =
            """
                {
                    "status":"success",
                    "sentences":[
                        {"id":"sentence-1","t":"Hello%20world%21"},
                        {"id":"sentence-2","t":"%C5%BDivjo%2C%20svet%21"}
                    ]
                }
            """.trimIndent()

        // When
        val result = ChapterSentenceExtractor.parseResult(
            encodedResult,
        )

        // Then
        assertEquals(2, result.size)
        assertEquals(0, result[0].index)
        assertEquals("sentence-1", result[0].elementId)
        assertEquals("Hello world!", result[0].text)
        assertEquals(1, result[1].index)
        assertEquals("sentence-2", result[1].elementId)
        assertEquals("Živjo, svet!", result[1].text)
    }

    @Test
    fun `parseResult splits oversized sentences while preserving their element`() {
        // Given
        val longSentence = "a".repeat(600)
        val encodedResult =
            """
                {
                    "status":"success",
                    "sentences":[
                        {"id":"sentence-1","t":"$longSentence"}
                    ]
                }
            """.trimIndent()

        // When
        val result = ChapterSentenceExtractor.parseResult(encodedResult)

        // Then
        assertEquals(3, result.size)
        assertEquals(
            longSentence,
            result.joinToString(separator = "") { sentence -> sentence.text },
        )
        assertTrue(result.all { sentence -> sentence.elementId == "sentence-1" })
        assertTrue(result.all { sentence -> sentence.text.length <= 280 })
    }


    @Test
    fun `parseResult splits a Japanese paragraph into three sentences`() {
        // Given
        val text = "これは本です。それはペンですか？とても面白い！"
        val json = """{"status":"success","sentences":[{"id":"p1","t":"$text","start":40,"r":"$text"}]}"""

        // When
        val sentences = ChapterSentenceExtractor.parseResult(json)

        // Then
        assertEquals(
            listOf("これは本です。", "それはペンですか？", "とても面白い！"),
            sentences.map { sentence -> sentence.text },
        )
        assertEquals(listOf(40, 47, 56), sentences.map { sentence -> sentence.startOffset })
        assertEquals(text, sentences.joinToString(separator = "") { sentence -> sentence.text })
    }

    @Test
    fun `parseResult splits a Chinese paragraph into three sentences`() {
        // Given
        val text = "这是一本书。那是一支笔吗？非常有趣！"
        val json = """{"status":"success","sentences":[{"id":"p1","t":"$text"}]}"""

        // When
        val sentences = ChapterSentenceExtractor.parseResult(json)

        // Then
        assertEquals(
            listOf("这是一本书。", "那是一支笔吗？", "非常有趣！"),
            sentences.map { sentence -> sentence.text },
        )
    }

    @Test
    fun `parseResult keeps a Japanese closing quote with its sentence`() {
        // Given
        val text = "「これは本です。」それはペンですか？"
        val json = """{"status":"success","sentences":[{"id":"p1","t":"$text"}]}"""

        // When
        val sentences = ChapterSentenceExtractor.parseResult(json)

        // Then
        assertEquals(
            listOf("「これは本です。」", "それはペンですか？"),
            sentences.map { sentence -> sentence.text },
        )
    }

    @Test
    fun `parseResult splits mixed Latin and Japanese text`() {
        // Given
        val json =
            """{"status":"success","sentences":[{"id":"p1","t":"Hello%20there.%20これは本です。Goodbye%20now."}]}"""

        // When
        val sentences = ChapterSentenceExtractor.parseResult(json)

        // Then
        assertEquals(
            listOf("Hello there.", "これは本です。", "Goodbye now."),
            sentences.map { sentence -> sentence.text },
        )
    }

    @Test
    fun `sentence extraction script ends sentences on full-width punctuation`() {
        // When
        val script = ChapterSentenceExtractor.getScript()

        // Then
        assertTrue(script.contains("isFullWidthTerminator"))
        assertTrue(script.contains("\\u3002"))
        assertTrue(script.contains("\\uFF01"))
        assertTrue(script.contains("\\uFF1F"))
        assertTrue(script.contains("\\u300D"))
    }

    @Test
    fun `parseTextAnchor decodes and trims to 20 words before and 30 after`() {
        // Given
        val before = (1..25).joinToString("%20") { index -> "b$index" }
        val after = (1..35).joinToString("%20%0A") { index -> "a$index" }
        val json = """{"status":"success","before":"$before","after":"$after"}"""

        // When
        val anchor = ChapterSentenceExtractor.parseTextAnchor(json)

        // Then
        assertEquals((6..25).joinToString(" ") { index -> "b$index" }, anchor?.before)
        assertEquals((1..30).joinToString(" ") { index -> "a$index" }, anchor?.after)
    }

    @Test
    fun `parseTextAnchor decodes Unicode and quotes`() {
        // Given
        val json = """{"status":"success","before":"%22%C5%BDivjo","after":"svet%21%22"}"""

        // When
        val anchor = ChapterSentenceExtractor.parseTextAnchor(json)

        // Then
        assertEquals("\"Živjo", anchor?.before)
        assertEquals("svet!\"", anchor?.after)
    }

    @Test
    fun `parseTextAnchor gives no anchor for a script error`() {
        // When
        val anchor = ChapterSentenceExtractor.parseTextAnchor(
            """{"status":"error","message":"nothing visible"}""",
        )

        // Then
        assertNull(anchor)
    }
}
