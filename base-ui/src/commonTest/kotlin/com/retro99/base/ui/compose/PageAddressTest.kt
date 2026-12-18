package com.retro99.base.ui.compose

import kotlin.test.Test
import kotlin.test.assertEquals

class PageAddressTest {
    @Test
    fun partsAreEncodedAsEncodeUriComponentDoes() {
        assertEquals("Pride%20%26%20Prejudice%2F1", PageAddress.encodePart("Pride & Prejudice/1"))
        assertEquals("%C4%8Cas%20%C3%BC%20%F0%9F%98%80", PageAddress.encodePart("Čas ü 😀"))
        assertEquals("a-b_c.d!~*'()", PageAddress.encodePart("a-b_c.d!~*'()"))
    }

    @Test
    fun localBooksHaveAShortAddress() {
        assertEquals("/book/a-1", PageAddress.book("local", "a-1"))
        assertEquals("/book/cloud/b%202", PageAddress.book("cloud", "b 2"))
        assertEquals("/series/s%201/Dune", PageAddress.series("s 1", "Dune"))
    }
}
