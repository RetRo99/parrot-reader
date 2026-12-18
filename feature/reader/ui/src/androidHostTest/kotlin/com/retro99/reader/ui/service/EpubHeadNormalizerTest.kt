package com.retro99.reader.ui.service

import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class EpubHeadNormalizerTest {
    @Test fun plainSelfClosingHead() = assertEquals("<head></head><body>x</body>", normalizeEpubHead("<head/><body>x</body>"))
    @Test fun attributesArePreserved() = assertEquals("<head lang=\"en\"></head>", normalizeEpubHead("<head lang=\"en\"/>"))
    @Test fun whitespaceBeforeSlashIsAccepted() = assertEquals("<head ></head>", normalizeEpubHead("<head />"))
    @Test fun tagNameIsCaseInsensitive() = assertEquals("<HEAD ></HEAD>", normalizeEpubHead("<HEAD />"))
    @Test fun normalHeadIsByteForByteUnchanged() = assertEquals("<head >x</head>", normalizeEpubHead("<head >x</head>"))
    @Test fun missingHeadIsSynthesizedBeforeBody() = assertEquals("<head></head><body>x</body>", normalizeEpubHead("<body>x</body>"))
    @Test fun headPrefixIsNotMatched() = assertEquals("<header/>", normalizeEpubHead("<header/>"))
    @Test fun bodyTextAndCommentsAreNotMatched() = assertEquals("<head></head><body>head</body><!-- <head/> -->", normalizeEpubHead("<head/><body>head</body><!-- <head/> -->"))

    @Test fun declaredWindows1250ChapterReachesReadiumAsUtf8() {
        for (head in listOf("<head/>", "<head></head>")) {
            val chapter = "<?xml version=\"1.0\" encoding=\"windows-1250\"?><html>$head<body>Čaša žganja, šopek</body></html>"
            val out = normalizeEpubChapter(chapter.toByteArray(Charset.forName("windows-1250")))
            assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html><head></head><body>Čaša žganja, šopek</body></html>", out.toString(Charsets.UTF_8), head)
        }
    }

    @Test fun utf16ChapterWithByteOrderMarkReachesReadiumAsUtf8() {
        val chapter = "﻿<?xml version='1.0' encoding='UTF-16'?><html><head></head><body>Čaša</body></html>"
        val out = normalizeEpubChapter(chapter.toByteArray(Charsets.UTF_16BE))
        assertEquals("<?xml version='1.0' encoding='UTF-8'?><html><head></head><body>Čaša</body></html>", out.toString(Charsets.UTF_8))
    }

    @Test fun encodingAttributeOutsideTheDeclarationIsNotACharset() {
        for (attribute in listOf("application/x-tex", "utf8mb4", "ISO-8859-2")) {
            val chapter = "<html><head/><body>Čaša <math><annotation encoding=\"$attribute\">x</annotation></math></body></html>"
            val out = normalizeEpubChapter(chapter.toByteArray(Charsets.UTF_8))
            assertEquals(chapter.replace("<head/>", "<head></head>"), out.toString(Charsets.UTF_8), attribute)
        }
    }

    @Test fun unknownDeclaredCharsetFallsBackToUtf8() =
        assertEquals(Charsets.UTF_8, epubChapterCharset("<?xml version='1.0' encoding='utf8mb4'?><html/>".toByteArray()))

    @Test fun htmlEntityNamesBecomeNumericInEveryCharset() {
        val utf8 = "<html><head></head><body>Caf&eacute;&nbsp;noir &amp; tea</body></html>"
        assertEquals(
            "<html><head></head><body>Caf&#233;&#160;noir &amp; tea</body></html>",
            normalizeEpubChapter(utf8.toByteArray()).toString(Charsets.UTF_8),
        )
        val latin2 = "<?xml version=\"1.0\" encoding=\"ISO-8859-2\"?><html><head></head><body>Čaša&nbsp;vode</body></html>"
        assertEquals(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><html><head></head><body>Čaša&#160;vode</body></html>",
            normalizeEpubChapter(latin2.toByteArray(Charset.forName("ISO-8859-2"))).toString(Charsets.UTF_8),
        )
    }

    @Test fun unchangedUtf8ChapterKeepsItsBytes() {
        val chapter = "<?xml version='1.0' encoding='utf-8'?><html><head></head><body>Čaša</body></html>".toByteArray()
        assertContentEquals(chapter, normalizeEpubChapter(chapter))
    }
}
