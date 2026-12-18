package com.retro99.reader.ui.ask

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.EpubTocEntry
import com.retro99.reader.domain.ask.AskEngine
import com.retro99.reader.domain.ask.AskError
import com.retro99.reader.domain.ask.AskEvent
import com.retro99.reader.domain.ask.AskFailure
import com.retro99.reader.domain.ask.AskMessage
import com.retro99.reader.domain.ask.AskServiceConfig
import com.retro99.reader.domain.ask.AskSettings
import com.retro99.reader.domain.xray.BookXRay
import com.retro99.reader.ui.reader.ReaderSearchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderAskTest {
    private class FakeReader(val chapters: List<Pair<String, String>>) : EpubTextReader, EpubSpineReader {
        override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> = Err(AppError.NotFoundError("unused"))
        override suspend fun forEachChapterText(filePath: String, onChapter: suspend (href: String, text: String?) -> Unit): AppResult<Unit> {
            chapters.forEach { (href, text) -> onChapter(href, text) }
            return Ok(Unit)
        }
        override suspend fun readFileFingerprint(filePath: String): AppResult<String> = Ok("v1")
        override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Err(AppError.NotFoundError("unused"))
        override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = Err(AppError.NotFoundError("unused"))
        override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = Ok(null)
        override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(emptyList())
    }

    private class FakeSettings(config: AskServiceConfig, accepted: Boolean) : AskSettings {
        val config = MutableStateFlow(config)
        val accepted = MutableStateFlow(accepted)
        var failService: Throwable? = null
        override val service: Flow<AskServiceConfig> get() = failService?.let { e -> kotlinx.coroutines.flow.flow { throw e } } ?: config
        var failCurrent: Throwable? = null
        override suspend fun current() = failCurrent?.let { throw it } ?: config.value
        override suspend fun save(config: AskServiceConfig) { this.config.value = config }
        override suspend fun clear() { config.value = AskServiceConfig() }
        override fun noticeAccepted(host: String): Flow<Boolean> = accepted
        override suspend fun acceptNotice(host: String) { accepted.value = true }
    }

    private class FakeEngine(var script: (List<AskMessage>) -> Flow<AskEvent>) : AskEngine {
        val calls = mutableListOf<List<AskMessage>>()
        override fun ask(config: AskServiceConfig, messages: List<AskMessage>): Flow<AskEvent> { calls += messages; return script(messages) }
    }

    private val chapters = listOf(
        "ch1.xhtml" to "Elizabeth Bennet lived at Longbourn with her sisters. Mr. Darcy came to Netherfield in the autumn, and Elizabeth thought Darcy proud.\nDarcy had refused to dance with Elizabeth at the ball, and she laughed about it with Charlotte for a week.",
        "ch2.xhtml" to "The second chapter opens quietly, with the sisters at breakfast and the post arriving late.\nZEBRAUNSEEN the butler was the murderer of the whole book, and it is told here.",
    )
    private val configured = AskServiceConfig("https://api.example.com/v1", "gpt-test", "sk-secret")

    /** BookXRay reads on its own threads, so the controller runs on one real thread and the test waits for what it expects. */
    private class Harness(settings: FakeSettings, engine: FakeEngine, chapters: List<Pair<String, String>>, scope: CoroutineScope) {
        @kotlin.concurrent.Volatile var shown: AskUiState? = null
        val jumps = mutableListOf<ReaderSearchResult>()
        val errors = mutableListOf<Throwable>()
        private val reader = FakeReader(chapters)
        val ask = ReaderAsk(
            scope = scope, settings = settings, engine = engine, xray = BookXRay(reader, reader),
            bookFilePath = { "book.epub" }, bookLanguage = { "en" },
            place = { AskPlace("ch2.xhtml", 0.0, "The second chapter opens quietly", "") },
            chapterTitleFor = { href, _ -> "Title of $href" },
            navigate = { jumps += it }, publish = { shown = it }, onError = { errors += it },
        )
        suspend fun until(what: String = "the state", condition: (AskUiState) -> Boolean) {
            try { withTimeout(10_000) { while (shown?.let(condition) != true) delay(5) } }
            catch (timeout: kotlinx.coroutines.TimeoutCancellationException) { throw AssertionError("waited for $what; state was ${shown}, messages ${shown?.messages?.map { it.text }}") }
        }
        suspend fun ready() = until("a set-up service") { it.configured && it.noticeAccepted }
        suspend fun idleWithAnswer() = until("an answer") { it.phase == AskPhase.Idle && it.messages.lastOrNull()?.let { m -> !m.fromReader && m.text.isNotBlank() && !m.streaming } == true }
    }

    private fun runAsk(body: suspend CoroutineScope.(CoroutineScope) -> Unit) = runTest {
        val job = SupervisorJob()
        val dispatcher = Dispatchers.Default.limitedParallelism(1)
        val scope = CoroutineScope(dispatcher + job)
        try { withContext(dispatcher) { body(scope) } } finally { job.cancel() }
    }

    private fun events(vararg e: AskEvent) = { _: List<AskMessage> -> flowOf(*e) }

    @Test
    fun `a question is answered from the earlier text and streamed with the cited passage to jump to`() = runAsk { scope ->
        val engine = FakeEngine(events(AskEvent.Delta("He refused "), AskEvent.Delta("to dance [1]."), AskEvent.Done))
        val h = Harness(FakeSettings(configured, true), engine, chapters, scope)
        h.ask.handle(AskAction.Open())
        h.ready()
        h.ask.handle(AskAction.Send("Why did Darcy refuse to dance with Elizabeth?"))
        h.idleWithAnswer()
        val state = h.shown!!
        assertEquals(listOf(true, false), state.messages.map { it.fromReader })
        val answer = state.messages.last()
        assertEquals("He refused to dance [1].", answer.text)
        val source = answer.sources.single()
        assertEquals("ch1.xhtml", source.href)
        assertEquals("Title of ch1.xhtml", source.title)
        // Nothing after the position went to the service.
        val prompt = engine.calls.single().joinToString("\n") { it.content }
        assertFalse("ZEBRAUNSEEN" in prompt)
        assertFalse("murderer" in prompt)
        assertTrue("Darcy had refused to dance" in prompt)
        // The jump closes the sheet and asks the reader to go there.
        h.ask.handle(AskAction.Jump(source))
        assertNull(h.shown)
        assertEquals("ch1.xhtml", h.jumps.single().href)
        // The conversation is still there on return.
        h.ask.handle(AskAction.Open())
        h.until("the conversation back") { it.messages.size == 2 }
    }

    @Test
    fun `nothing is sent before a service is set up and the note is accepted`() = runAsk { scope ->
        val engine = FakeEngine(events(AskEvent.Delta("x"), AskEvent.Done))
        val unset = Harness(FakeSettings(AskServiceConfig(), false), engine, chapters, scope)
        unset.ask.handle(AskAction.Open())
        unset.until("opened") { !it.configured }
        unset.ask.handle(AskAction.Send("Who is Darcy?"))
        unset.until("the setup opens instead") { it.settingsOpen }
        assertTrue(engine.calls.isEmpty())
        val unaccepted = Harness(FakeSettings(configured, false), engine, chapters, scope)
        unaccepted.ask.handle(AskAction.Open())
        unaccepted.until("configured") { it.configured }
        unaccepted.ask.handle(AskAction.Send("Who is Darcy?"))
        delay(100)
        assertTrue(engine.calls.isEmpty())
        assertTrue(unaccepted.shown!!.messages.isEmpty())
        unaccepted.ask.handle(AskAction.AcceptNotice)
        unaccepted.until("the note accepted") { it.noticeAccepted }
        unaccepted.ask.handle(AskAction.Send("Who is Darcy?"))
        unaccepted.idleWithAnswer()
        assertEquals(1, engine.calls.size)
    }

    @Test
    fun `a service error keeps the question and drops the empty answer and try again asks once more`() = runAsk { scope ->
        val engine = FakeEngine(events(AskEvent.Failed(AskFailure(AskError.RATE_LIMITED, 20))))
        val h = Harness(FakeSettings(configured, true), engine, chapters, scope)
        h.ask.handle(AskAction.Open()); h.ready()
        h.ask.handle(AskAction.Send("Who is Darcy?"))
        h.until("the error") { it.issue != null && it.phase == AskPhase.Idle }
        assertEquals(AskIssue.Service(AskFailure(AskError.RATE_LIMITED, 20)), h.shown!!.issue)
        assertEquals(listOf("Who is Darcy?"), h.shown!!.messages.map { it.text })
        engine.script = events(AskEvent.Delta("A proud man."), AskEvent.Done)
        h.ask.handle(AskAction.Retry)
        h.idleWithAnswer()
        assertNull(h.shown!!.issue)
        assertEquals(listOf("Who is Darcy?", "A proud man."), h.shown!!.messages.map { it.text })
        assertEquals(2, engine.calls.size)
        // The failed first try is not history for the second.
        assertEquals(listOf("system", "user"), engine.calls.last().map { it.role })
    }

    @Test
    fun `a book whose text cannot be found is reported and nothing is sent`() = runAsk { scope ->
        val engine = FakeEngine(events(AskEvent.Done))
        val h = Harness(FakeSettings(configured, true), engine, listOf("other.xhtml" to "Nothing about the open chapter."), scope)
        h.ask.handle(AskAction.Open()); h.ready()
        h.ask.handle(AskAction.Send("Who is Darcy?"))
        h.until("the book text issue") { it.issue == AskIssue.BookText }
        assertTrue(engine.calls.isEmpty())
    }

    @Test
    fun `stopping keeps what arrived and with nothing arrived puts the question back in the box`() = runAsk { scope ->
        val gate = CompletableDeferred<Unit>()
        val engine = FakeEngine { flow { emit(AskEvent.Delta("Partial ")); gate.await(); emit(AskEvent.Done) } }
        val h = Harness(FakeSettings(configured, true), engine, chapters, scope)
        h.ask.handle(AskAction.Open()); h.ready()
        h.ask.handle(AskAction.Send("Who is Darcy?"))
        h.until("the first words") { it.messages.lastOrNull()?.text == "Partial " }
        assertEquals(AskPhase.Writing, h.shown!!.phase)
        h.ask.handle(AskAction.Stop)
        assertEquals(AskPhase.Idle, h.shown!!.phase)
        assertEquals("Partial ", h.shown!!.messages.last().text)
        assertFalse(h.shown!!.messages.last().streaming)
        // Nothing arrived yet.
        val silent = FakeEngine { flow { gate.await(); emit(AskEvent.Done) } }
        val h2 = Harness(FakeSettings(configured, true), silent, chapters, scope)
        h2.ask.handle(AskAction.Open()); h2.ready()
        h2.ask.handle(AskAction.Send("Who is Elizabeth?"))
        h2.until("writing") { it.phase == AskPhase.Writing }
        h2.ask.handle(AskAction.Stop)
        assertTrue(h2.shown!!.messages.isEmpty())
        assertEquals("Who is Elizabeth?", h2.shown!!.input)
        gate.complete(Unit)
    }

    @Test
    fun `earlier questions go to the service as history and names are offered`() = runAsk { scope ->
        val engine = FakeEngine(events(AskEvent.Delta("An answer."), AskEvent.Done))
        val h = Harness(FakeSettings(configured, true), engine, chapters, scope)
        h.ask.handle(AskAction.Open()); h.ready()
        h.until("names") { it.names.isNotEmpty() }
        assertTrue(h.shown!!.names.any { it.contains("Darcy") || it.contains("Elizabeth") }, "names: ${h.shown!!.names}")
        h.ask.handle(AskAction.Send("Who is Darcy?")); h.idleWithAnswer()
        h.ask.handle(AskAction.Send("And Elizabeth?"))
        h.until("two answers") { it.messages.size == 4 && it.phase == AskPhase.Idle }
        assertEquals(listOf("system", "user", "assistant", "user"), engine.calls.last().map { it.role })
        h.ask.handle(AskAction.StartOver)
        assertTrue(h.shown!!.messages.isEmpty())
    }

    @Test
    fun `an answer cut off at the size limit stays with a note and the next question still goes with it as history`() = runAsk { scope ->
        val engine = FakeEngine(events(AskEvent.Delta("A very long "), AskEvent.Delta("answer"), AskEvent.Truncated))
        val h = Harness(FakeSettings(configured, true), engine, chapters, scope)
        h.ask.handle(AskAction.Open())
        h.ready()
        h.ask.handle(AskAction.Send("Tell me everything."))
        h.idleWithAnswer()
        val answer = h.shown!!.messages.last()
        assertEquals("A very long answer", answer.text)
        assertTrue(answer.truncated, "the sheet must say the answer was cut")
        assertNull(h.shown!!.issue, "a cut answer is not an error")
        h.ask.handle(AskAction.Send("And then?"))
        h.until("the second answer") { it.messages.size == 4 && it.phase == AskPhase.Idle }
        assertTrue(engine.calls.last().any { it.content == "A very long answer" })
    }

    @Test
    fun `an answer that was whole is not marked as cut`() = runAsk { scope ->
        val h = Harness(FakeSettings(configured, true), FakeEngine(events(AskEvent.Delta("Short."), AskEvent.Done)), chapters, scope)
        h.ask.handle(AskAction.Open())
        h.ready()
        h.ask.handle(AskAction.Send("Why?"))
        h.idleWithAnswer()
        assertFalse(h.shown!!.messages.last().truncated)
    }

    @Test
    fun `a stored key that could not be read is shown as that and nothing is sent until it is typed again`() = runAsk { scope ->
        val lost = AskServiceConfig("https://api.example.com/v1", "gpt-test", "", keyUnreadable = true)
        val engine = FakeEngine(events(AskEvent.Delta("x"), AskEvent.Done))
        val settings = FakeSettings(lost, true)
        val h = Harness(settings, engine, chapters, scope)
        h.ask.handle(AskAction.Open())
        h.until("the lost key") { it.keyUnreadable && !it.configured }
        h.ask.handle(AskAction.Send("Why?"))
        h.until("the setup opened") { it.settingsOpen }
        assertTrue(engine.calls.isEmpty())
        settings.config.value = AskServiceConfig("https://api.example.com/v1", "gpt-test", "sk-typed")
        h.until("the key back") { it.configured && !it.keyUnreadable }
    }

    @Test
    fun `the key prompt names the address the key would go to`() {
        assertEquals("api.example.com", AskUiState(keyUnreadable = true, host = "api.example.com").keyAddress)
        assertNull(AskUiState(keyUnreadable = false, host = "api.example.com").keyAddress)
        assertNull(AskUiState(keyUnreadable = true, host = null).keyAddress)
    }

    @Test
    fun `a selection seeds the box once and a name is told from a passage`() {
        assertTrue(seedLooksLikeName("Darcy"))
        assertTrue(seedLooksLikeName("Elizabeth Bennet"))
        assertFalse(seedLooksLikeName("the proud gentleman"))
        assertFalse(seedLooksLikeName("It was a truth universally acknowledged."))
        assertFalse(seedLooksLikeName(""))
    }

    @Test
    fun `every service error has a plain sentence and only key and address errors offer the setup`() {
        AskError.entries.forEach { error -> askIssueText(AskIssue.Service(AskFailure(error))) }
        assertTrue(askIssueNeedsSetup(AskIssue.Service(AskFailure(AskError.UNAUTHORIZED))))
        assertTrue(askIssueNeedsSetup(AskIssue.Service(AskFailure(AskError.NOT_FOUND))))
        assertTrue(askIssueNeedsSetup(AskIssue.Service(AskFailure(AskError.NETWORK)))) // a wrong address looks like a network error
        assertFalse(askIssueNeedsSetup(AskIssue.Service(AskFailure(AskError.SERVER))))
        assertFalse(askIssueNeedsSetup(AskIssue.Service(AskFailure(AskError.RATE_LIMITED))))
        assertFalse(askIssueNeedsSetup(AskIssue.BookText))
    }

    @Test
    fun `a corrupt stored record never reaches the error report with its key`() = runAsk { scope ->
        val key = "sk-LEAKME-9911"
        // What the preferences store throws for a damaged record: a message that quotes the JSON, key included.
        val quoted = runCatching {
            kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>("""{"baseUrl":"https://x","key":"$key" oops}""")
        }.exceptionOrNull()!!
        assertTrue(key in quoted.message.orEmpty(), "the test needs a message that quotes the record")
        val settings = FakeSettings(configured, true).also { it.failCurrent = quoted }
        val h = Harness(settings, FakeEngine(events(AskEvent.Done)), chapters, scope)
        h.ask.handle(AskAction.Open())
        h.ready()
        h.ask.handle(AskAction.Send("Who is Darcy?"))
        h.until("the failure") { it.issue != null }
        assertTrue(h.errors.isNotEmpty(), "the failure is still reported")
        val everything = h.errors.joinToString("\n") { generateSequence(it) { e -> e.cause }.joinToString("|") { e -> e::class.simpleName + ":" + e.message + ":" + e.stackTraceToString() } }
        assertFalse(key in everything, "the key reached the error report: $everything")
        assertTrue(h.errors.all { it.cause == null })
    }

    @Test
    fun `a failing settings flow is reported by class name only and never escapes`() = runAsk { scope ->
        val key = "sk-LEAKME-5522"
        val settings = FakeSettings(configured, true).also { it.failService = IllegalStateException("record with $key") }
        val h = Harness(settings, FakeEngine(events(AskEvent.Done)), chapters, scope)
        h.ask.handle(AskAction.Open())
        withTimeout(5_000) { while (h.errors.isEmpty()) delay(10) }
        assertFalse(key in h.errors.joinToString { it.message.orEmpty() + it.stackTraceToString() })
        assertTrue(h.errors.all { it.cause == null })
    }
}
