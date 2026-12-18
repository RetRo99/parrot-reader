package com.retro99.server.kosync

import com.retro99.epub.api.XPointerRung
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val ID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

private fun transport(
    converter: FakeConverter,
    shares: KosyncChapterShares,
    ownDevice: String = "parrot-a",
    answer: String,
) = KosyncProgressTransport(
    api = KosyncApi(HttpClient(MockEngine { respond(answer, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }), "http://nas.home:17200"),
    auth = KosyncAuth("rok", "5f4dcc3b5aa765d61d8327deb882cf99"),
    books = { id -> if (id == ID) EPUB_BOOK else null },
    mapper = KosyncProgressMapper(converter, shares),
    serverId = "kosync-1",
    device = KosyncDevice(name = "Parrot Android", id = ownDevice),
)

private const val KOBO = """{"device":"Kobo","document":"$ID","progress":"/body/DocFragment[3]/body/p","timestamp":1794482771,"percentage":0.31,"device_id":"kobo-1"}"""

class KosyncPulledPlaceTest {

    @Test
    fun `a pulled epub place carries the share of the whole book`() = runTest {
        val converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch3.xhtml", 0.5, XPointerRung.Full))
        val shares = KosyncChapterShares { file, href, progression ->
            assertEquals("/books/a.epub", file)
            assertEquals("OEBPS/ch3.xhtml", href)
            0.25 * progression
        }

        val remote = transport(converter, shares, answer = KOBO).fetchProgress(setOf(ID)).getValue(ID)

        assertEquals(0.125, remote.snapshot.totalProgression)
    }

    @Test
    fun `when the share cannot be worked out the place has none`() = runTest {
        val converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch3.xhtml", 0.5, XPointerRung.Full))

        val remote = transport(converter, KosyncChapterShares { _, _, _ -> null }, answer = KOBO).fetchProgress(setOf(ID)).getValue(ID)

        assertNull(remote.snapshot.totalProgression)
    }

    @Test
    fun `a place this install wrote is not pulled`() = runTest {
        val converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch3.xhtml", 0.5, XPointerRung.Full))
        val own = KOBO.replace("kobo-1", "parrot-a")

        val found = transport(converter, KosyncChapterShares { _, _, _ -> 0.5 }, answer = own).fetchProgress(setOf(ID))

        assertEquals(emptySet(), found.keys)
    }

    @Test
    fun `a place another Parrot install wrote is pulled`() = runTest {
        val converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch3.xhtml", 0.5, XPointerRung.Full))
        val other = KOBO.replace("kobo-1", "parrot-b")

        val found = transport(converter, KosyncChapterShares { _, _, _ -> 0.5 }, answer = other).fetchProgress(setOf(ID))

        assertEquals(setOf(ID), found.keys)
    }
}
