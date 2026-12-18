package com.retro99.base.book

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxElementRefTest {
    private val ids = listOf("a", "emma-ch5", "p12")

    @Test
    fun `an id selector becomes its index among the chapter ids and back`() {
        val ref = DropboxElementRef.of("#p12", ids)
        assertEquals("el:2-3", ref)
        assertEquals("#p12", DropboxElementRef.resolve(ref!!, ids))
    }

    @Test
    fun `the reference holds no word of the id`() {
        assertTrue("emma" !in DropboxElementRef.of("#emma-ch5", ids)!!)
    }

    @Test
    fun `an unknown id or a chapter of another count resolves nothing`() {
        assertNull(DropboxElementRef.of("#missing", ids))
        assertNull(DropboxElementRef.of("p.cls", ids))
        assertNull(DropboxElementRef.resolve("el:2-3", ids + "x"))
        assertNull(DropboxElementRef.resolve("el:5-3", ids))
    }

    @Test
    fun `ids are read in document order without repeats`() {
        assertEquals(listOf("a", "b"), DropboxElementRef.idsOf("""<body id="a"><p id='b'/><p id="a"/><p data-id="z"/></body>"""))
    }
}
