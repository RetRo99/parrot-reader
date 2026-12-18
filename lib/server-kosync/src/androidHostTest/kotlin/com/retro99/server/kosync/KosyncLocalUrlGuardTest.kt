package com.retro99.server.kosync

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KosyncLocalUrlGuardTest {
    @Test
    fun only_localhost_and_127_0_0_1_pass() {
        assertNull(localKosyncUrlProblem("http://localhost:17200"))
        assertNull(localKosyncUrlProblem("http://127.0.0.1:17200"))
        assertNull(localKosyncUrlProblem("http://LOCALHOST:17200/"))
    }

    @Test
    fun every_other_host_is_refused_with_a_message_that_names_it() {
        val refused = listOf(
            "https://sync.koreader.rocks",
            "http://localhost.evil.example:17200",
            "http://evil.example/localhost",
            "http://localhost@evil.example:17200",
            "http://127.0.0.1.evil.example",
            "http://10.0.2.2:17200",
            "http://192.168.1.5:17200",
            "localhost:17200",
            "not a url",
            "ftp://localhost",
        )
        for (url in refused) {
            val problem = assertNotNull(localKosyncUrlProblem(url), url)
            assertTrue(problem.contains("KOSYNC_TEST_URL"), problem)
        }
        assertEquals(refused.size, refused.count { localKosyncUrlProblem(it) != null })
    }
}
