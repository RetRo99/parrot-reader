package com.retro99.server.audiobookshelf

import kotlin.test.Test
import kotlin.test.assertEquals

/** R3 D2: the item's folder as MiscController builds it and fileUtils.sanitizeFilename cleans it (ABS 2.37.1). */
class AudiobookshelfRelPathTest {
    @Test
    fun plainIsAuthorThenTitle() {
        assertEquals("Ann Lee/A Book", audiobookshelfRelPath("A Book", listOf("Ann Lee")))
    }

    @Test
    fun noAuthorIsTheTitleAlone() {
        assertEquals("A Book", audiobookshelfRelPath("A Book", emptyList()))
    }

    @Test
    fun severalAuthorsAreJoinedTheWayAbsSplitsThem() {
        assertEquals("Ann Lee & Bob Ray/A Book", audiobookshelfRelPath("A Book", listOf("Ann Lee", "Bob Ray")))
    }

    @Test
    fun theFirstColonBecomesADashAndIllegalCharactersGo() {
        assertEquals("Ann Lee/Part One - Begin Again", audiobookshelfRelPath("Part One: Begin: Again", listOf("Ann Lee")))
        assertEquals("ACDC/WhyHowWhat", audiobookshelfRelPath("Why?/How*<What>|\"", listOf("AC/DC")))
    }

    @Test
    fun controlsLineBreaksTrailingDotsAndSpacesGoAndSpacesCollapse() {
        assertEquals("AnnLee/A Book", audiobookshelfRelPath("A\u0007  Book...  ", listOf("Ann\nLee")))
    }

    @Test
    fun windowsReservedNamesAndOnlyDotsAreEmptiedAndDropped() {
        assertEquals("Con Man", audiobookshelfRelPath("Con Man", listOf("con")))
        assertEquals("Ann Lee", audiobookshelfRelPath("..", listOf("Ann Lee")))
    }

    @Test
    fun aLongTitleIsTrimmedTo255Utf16Bytes() {
        val path = audiobookshelfRelPath("a".repeat(300), listOf("Ann Lee"))
        assertEquals("Ann Lee/" + "a".repeat(127), path)
    }
}
