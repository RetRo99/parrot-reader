package com.retro99.base.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RetryAfterTest {
    // Wed, 21 Oct 2015 07:28:00 GMT
    private val date = 1_445_412_480_000L

    @Test
    fun `delta seconds`() {
        assertEquals(17_000L, parseRetryAfterMillis(" 17 ", date))
        assertEquals(0L, parseRetryAfterMillis("0", date))
    }

    @Test
    fun `an http date counts from now and a past one is zero`() {
        assertEquals(120_000L, parseRetryAfterMillis("Wed, 21 Oct 2015 07:28:00 GMT", date - 120_000))
        assertEquals(0L, parseRetryAfterMillis("Wed, 21 Oct 2015 07:28:00 GMT", date + 5_000))
    }

    @Test
    fun `no header or an unreadable one is null`() {
        assertNull(parseRetryAfterMillis(null, date))
        assertNull(parseRetryAfterMillis("  ", date))
        assertNull(parseRetryAfterMillis("-5", date))
        assertNull(parseRetryAfterMillis("soon", date))
    }
}
