package com.retro99.reader.domain.ask

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskServiceTest {
    private fun config(url: String, model: String = "gpt-4o-mini", key: String = "sk-SECRET-123") = AskServiceConfig(url, model, key)

    @Test
    fun `the endpoint is the address plus chat completions unless it already ends so`() {
        assertEquals("https://api.openai.com/v1/chat/completions", config("https://api.openai.com/v1").endpoint)
        assertEquals("https://api.openai.com/v1/chat/completions", config(" https://api.openai.com/v1/ ").endpoint)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", config("https://openrouter.ai/api/v1/chat/completions").endpoint)
        assertEquals("http://localhost:11434/v1/chat/completions", config("http://localhost:11434/v1", key = "").endpoint)
    }

    @Test
    fun `a setup is checked in order and a plain http address is allowed only on this network`() {
        assertEquals(AskConfigProblem.NO_URL, config("").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("api.openai.com/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("ftp://host/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https://").problem())
        // A name is judged when the request goes out, on the address it resolves to (OpenAiAskEngineTest); a bare address is judged here.
        assertNull(config("http://api.example.com/v1").problem())
        assertEquals(AskConfigProblem.INSECURE_URL, config("http://203.0.113.9/v1").problem())
        assertEquals(AskConfigProblem.INSECURE_URL, config("http://[2001:db8::1]:11434/v1").problem())
        assertNull(config("http://192.168.1.20:1234/v1").problem())
        assertNull(config("http://10.0.2.2:11434/v1", key = "").problem())
        assertNull(config("http://my-mac.local:1234/v1").problem())
        assertEquals(AskConfigProblem.NO_MODEL, config("https://api.openai.com/v1", model = " ").problem())
        assertNull(config("http://203.0.113.9/v1").endpoint)
        assertTrue(config("https://api.openai.com/v1").isUsable)
        assertEquals("api.openai.com", config("https://API.openai.com:443/v1").host)
    }

    @Test
    fun `addresses that read one way to a person and another to a program are refused`() {
        // The backslash is a slash to browsers: the host would be evil.com.
        assertEquals(AskConfigProblem.BAD_URL, config("http://evil.com\\@localhost:11434/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https://api.openai.com\\@evil.com/v1").problem())
        // A user name or password in the address: the part before @ is not the host.
        assertEquals(AskConfigProblem.BAD_URL, config("http://localhost:11434@evil.com/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https://User@api.openai.com/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https://user:secret@api.openai.com/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("http://evil.com@localhost/v1").problem())
        // Spaces and control characters, a missing // and an empty host.
        assertEquals(AskConfigProblem.BAD_URL, config("https://api.openai.com /v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https://api.open\u0000ai.com/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https:api.openai.com/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("http:/localhost/v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https:///v1").problem())
        assertEquals(AskConfigProblem.BAD_URL, config("https://:443/v1").problem())
    }

    @Test
    fun `an uppercase scheme and host are the same address and a bracketed ipv6 address is read as one`() {
        val upper = config("HTTPS://API.OpenAI.com/v1")
        assertNull(upper.problem())
        assertEquals("api.openai.com", upper.host)
        val local = config("HTTP://LOCALHOST:11434/v1", key = "")
        assertNull(local.problem())
        assertEquals("localhost", local.host)
        assertNull(config("http://[::1]:11434/v1", key = "").problem())
        assertEquals("::1", config("http://[::1]:11434/v1", key = "").host)
        assertNull(config("http://[fd12:3456:789a::1]/v1", key = "").problem())
        assertNull(config("http://[fe80::1]/v1", key = "").problem())
        assertNull(config("http://[::ffff:192.168.1.20]/v1", key = "").problem())
        assertEquals(AskConfigProblem.INSECURE_URL, config("http://[::ffff:8.8.8.8]/v1").problem())
    }

    @Test
    fun `an international name works over https and is never taken for a local one over plain http`() {
        val idn = config("https://b\u00fccher.example/v1")
        assertNull(idn.problem())
        assertTrue(idn.host!!.endsWith("example"))
        // Plain http to a name is allowed only when the name resolves to a local address, which only the engine can know.
        assertNull(config("http://b\u00fccher.example/v1").problem())
        assertNull(config("http://localhost.evil.com/v1").problem()) // a name, not localhost: the resolver decides
        assertEquals("localhost.evil.com", config("http://localhost.evil.com/v1").host)
    }

    @Test
    fun `numeric address forms that a resolver reads differently are refused over plain http`() {
        // 2130706433 is 127.0.0.1 and 134744072 is 8.8.8.8: a person cannot tell, so neither is accepted.
        listOf("http://2130706433/v1", "http://134744072/v1", "http://0177.0.0.1:11434/v1", "http://0x7f.0.0.1/v1", "http://0x7f000001/v1", "http://127.1/v1", "http://010.0.0.1/v1")
            .forEach { assertEquals(AskConfigProblem.BAD_URL, config(it).problem(), it) }
        assertNull(config("http://127.0.0.1:11434/v1").problem())
        assertNull(config("http://172.16.4.5/v1").problem())
        assertEquals(AskConfigProblem.INSECURE_URL, config("http://172.32.0.1/v1").problem())
        assertEquals(AskConfigProblem.INSECURE_URL, config("http://8.8.8.8/v1").problem())
    }

    @Test
    fun `a key that could not be read is a problem of its own until it is typed again`() {
        val lost = AskServiceConfig("https://api.openai.com/v1", "gpt-4o-mini", "", keyUnreadable = true)
        assertEquals(AskConfigProblem.KEY_UNREADABLE, lost.problem())
        assertFalse(lost.isUsable)
        assertNull(lost.endpoint)
        assertNull(lost.copy(apiKey = "sk-new", keyUnreadable = false).problem())
        assertTrue("SECRET" !in config("https://api.openai.com/v1").toString())
    }

    @Test
    fun `the key never shows in the text of a setup`() {
        val text = config("https://api.openai.com/v1").toString()
        assertFalse("SECRET" in text)
        assertTrue("key=set" in text)
        assertTrue("key=none" in config("http://localhost:11434/v1", key = "").toString())
        assertFalse("SECRET" in AskFailure(AskError.UNAUTHORIZED).toString())
        assertFalse("question text" in AskMessage("user", "question text").toString())
    }

    @Test
    fun `http statuses map to what the reader can act on`() {
        assertEquals(AskError.UNAUTHORIZED, mapAskStatus(401).error)
        assertEquals(AskError.UNAUTHORIZED, mapAskStatus(403).error)
        assertEquals(AskError.NOT_FOUND, mapAskStatus(404).error)
        assertEquals(AskError.TOO_LONG, mapAskStatus(413).error)
        assertEquals(AskError.TOO_LONG, mapAskStatus(400, """{"error":{"message":"This model's maximum context length is 8192 tokens"}}""").error)
        assertEquals(AskError.REFUSED, mapAskStatus(400, """{"error":{"message":"bad parameter"}}""").error)
        assertEquals(AskError.REFUSED, mapAskStatus(422).error)
        assertEquals(AskError.SERVER, mapAskStatus(500).error)
        assertEquals(AskError.SERVER, mapAskStatus(503).error)
        assertEquals(AskError.TIMEOUT, mapAskStatus(408).error)
        assertEquals(AskError.BAD_RESPONSE, mapAskStatus(302).error)
        assertEquals(AskFailure(AskError.RATE_LIMITED, 30), mapAskStatus(429, "", 30))
        assertEquals(AskFailure(AskError.RATE_LIMITED, null), mapAskStatus(429))
        assertEquals(86_400L, mapAskStatus(429, "", 999_999).retryAfterSeconds)
    }
}
