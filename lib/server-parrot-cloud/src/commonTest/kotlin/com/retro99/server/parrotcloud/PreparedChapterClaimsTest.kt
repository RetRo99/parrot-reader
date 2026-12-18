package com.retro99.server.parrotcloud

import com.retro99.books.domain.PreparedChapterClaim
import com.retro99.books.domain.PreparedChapterClaimResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreparedChapterClaimsTest {
    private val path = "tts-prepared/" + "a".repeat(64) + "/" + "b".repeat(64) + ".zip"
    private val calls = mutableListOf<Pair<String, JsonObject>>()

    private fun claims(answer: String) = PreparedChapterClaimsRpc(rpc = { name, body ->
        calls += name to body
        Json.parseToJsonElement(answer)
    })

    @Test
    fun `claim sends book - path - device and kind and maps granted`() = runTest {
        val result = claims("""{"status":"granted","device_kind":"phone","seconds_left":1800}""")
            .claim("book-1", path, "device-1", "phone")

        assertEquals(PreparedChapterClaimResult.Granted(1800), result)
        val (name, body) = calls.single()
        assertEquals("claim_prepared_chapter", name)
        assertEquals(JsonPrimitive("book-1"), body["p_cloud_book_id"])
        assertEquals(JsonPrimitive(path), body["p_relative_path"])
        assertEquals(JsonPrimitive("device-1"), body["p_device_id"])
        assertEquals(JsonPrimitive("phone"), body["p_device_kind"])
    }

    @Test
    fun `claim with an unknown kind sends null`() = runTest {
        claims("""{"status":"granted","seconds_left":1800}""").claim("book-1", path, "device-1", null)

        assertEquals(JsonNull, calls.single().second["p_device_kind"])
    }

    @Test
    fun `held carries the holder's device kind`() = runTest {
        assertEquals(
            PreparedChapterClaimResult.Held("tablet", 600),
            claims("""{"status":"held","device_kind":"tablet","seconds_left":600}""")
                .claim("book-1", path, "device-1", "phone"),
        )
        assertEquals(
            PreparedChapterClaimResult.Held(null, 5),
            claims("""{"status":"held","device_kind":null,"seconds_left":5}""")
                .claim("book-1", path, "device-1", "phone"),
        )
    }

    @Test
    fun `not allowed maps to NotAllowed`() = runTest {
        assertEquals(
            PreparedChapterClaimResult.NotAllowed,
            claims("""{"status":"not_allowed","seconds_left":0}""").claim("book-1", path, "device-1", "phone"),
        )
    }

    @Test
    fun `release sends book - path and device and answers released`() = runTest {
        assertTrue(claims("""{"status":"released"}""").release("book-1", path, "device-1"))

        val (name, body) = calls.single()
        assertEquals("release_prepared_chapter_claim", name)
        assertEquals(setOf("p_cloud_book_id", "p_relative_path", "p_device_id"), body.keys)
        assertEquals(JsonPrimitive("device-1"), body["p_device_id"])
    }

    @Test
    fun `the list maps every other device's claim`() = runTest {
        val held = claims(
            """[{"relative_path":"$path","device_id":"other","device_kind":"tablet","seconds_left":42},
                {"relative_path":"p2","device_id":"third","device_kind":null,"seconds_left":1}]""",
        ).heldByOthers("book-1", "device-1")

        assertEquals(
            listOf(
                PreparedChapterClaim(path, "other", "tablet", 42),
                PreparedChapterClaim("p2", "third", null, 1),
            ),
            held,
        )
        val (name, body) = calls.single()
        assertEquals("get_prepared_chapter_claims", name)
        assertEquals(setOf("p_cloud_book_id", "p_device_id"), body.keys)
    }

    @Test
    fun `an empty list is no claims`() = runTest {
        assertEquals(emptyList(), claims("[]").heldByOthers("book-1", "device-1"))
    }

    @Test
    fun `an exception from any call is unreachable`() = runTest {
        val failing = PreparedChapterClaimsRpc(rpc = { _, _ -> error("no network") })

        assertEquals(PreparedChapterClaimResult.Unreachable, failing.claim("book-1", path, "device-1", "phone"))
        assertFalse(failing.release("book-1", path, "device-1"))
        assertNull(failing.heldByOthers("book-1", "device-1"))
    }

    @Test
    fun `an answer the client cannot read is unreachable`() = runTest {
        assertEquals(
            PreparedChapterClaimResult.Unreachable,
            claims("""{"status":"maybe"}""").claim("book-1", path, "device-1", "phone"),
        )
        assertNull(claims("""{"oops":1}""").heldByOthers("book-1", "device-1"))
    }

    @Test
    fun `a call slower than five seconds is unreachable`() = runTest {
        val slow = PreparedChapterClaimsRpc(rpc = { _, _ ->
            delay(CLAIM_CALL_TIMEOUT_MS + 1)
            Json.parseToJsonElement("""{"status":"granted","seconds_left":1800}""")
        })

        assertEquals(PreparedChapterClaimResult.Unreachable, slow.claim("book-1", path, "device-1", "phone"))
        assertFalse(slow.release("book-1", path, "device-1"))
        assertNull(slow.heldByOthers("book-1", "device-1"))
    }

}
