package com.retro99.server.kosync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class KosyncKeyTest {
    @Test
    fun `the key is the md5 hex of the password`() {
        assertEquals("5f4dcc3b5aa765d61d8327deb882cf99", kosyncKey("password"))
        assertEquals("5d41402abc4b2a76b9719d911017c592", kosyncKey("hello"))
    }

    @Test
    fun `an empty password has the md5 of nothing`() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", kosyncKey(""))
    }

    @Test
    fun `the password is hashed as UTF-8`() {
        assertEquals("12841e4ba5e37d2fbfc78458c6714ade", kosyncKey("pässwörd"))
        assertEquals("20f067a5a2dc7872d0e33bef7a177148", kosyncKey("pa:ss 😀"))
    }

    @Test
    fun `an auth value never prints its key`() {
        val key = kosyncKey("hunter2")
        val text = KosyncAuth("rok", key).toString()
        assertFalse(text.contains(key), text)
        assertEquals(true, text.contains("rok"))
    }
}
