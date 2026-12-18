package com.retro99.reader.ui.ask

import com.retro99.base.network.classifyNetworkFailure
import com.retro99.reader.domain.ask.AskEngine
import com.retro99.reader.domain.ask.AskError
import com.retro99.reader.domain.ask.AskEvent
import com.retro99.reader.domain.ask.AskFailure
import com.retro99.reader.domain.ask.AskSettings
import com.retro99.reader.domain.ask.AskTurn
import com.retro99.reader.domain.ask.buildAskContext
import com.retro99.reader.domain.ask.citedSources
import com.retro99.reader.domain.xray.BookXRay
import com.retro99.reader.domain.xray.XRayUnavailable
import com.retro99.reader.ui.reader.ReaderSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** What is reported for a failure here: the class name of the error and nothing else (no message, no cause, no stack of the original). */
internal class AskReport(error: Throwable) : Exception("ask_book: " + classifyNetworkFailure(error).errorType)

/**
 * "Ask this book": one conversation per open book. Every question is answered from the text before the place the
 * reader is at (see buildAskContext), by the service the reader typed in. [publish] shows the state in the sheet
 * (null hides it); the conversation stays here while the sheet is closed, so a jump to a passage and back finds it.
 */
internal class ReaderAsk(
    private val scope: CoroutineScope,
    private val settings: AskSettings,
    private val engine: AskEngine,
    private val xray: BookXRay,
    private val bookFilePath: () -> String?,
    private val bookLanguage: () -> String?,
    private val place: () -> AskPlace?,
    private val chapterTitleFor: (href: String, progression: Double?) -> String?,
    private val navigate: (ReaderSearchResult) -> Unit,
    private val publish: (AskUiState?) -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    private var conversation = AskUiState()
    private var open = false
    private var nextId = 1L
    private var job: Job? = null
    private var watchJob: Job? = null
    private var namesJob: Job? = null

    fun handle(action: AskAction) {
        when (action) {
            is AskAction.Open -> open(action.seed)
            AskAction.Close -> close()
            is AskAction.InputChanged -> change { it.copy(input = action.text) }
            is AskAction.Send -> send(action.text ?: conversation.input)
            AskAction.Stop -> stop()
            AskAction.Retry -> retry()
            AskAction.StartOver -> { job?.cancel(); conversation = conversation.copy(messages = emptyList(), phase = AskPhase.Idle, issue = null, input = ""); show() }
            AskAction.AcceptNotice -> conversation.host?.let { host -> scope.launch { settings.acceptNotice(host) } }
            AskAction.SeedUsed -> change { it.copy(seed = null) }
            is AskAction.Jump -> jump(action.source)
            AskAction.OpenSettings -> change { it.copy(settingsOpen = true) }
            AskAction.CloseSettings -> change { it.copy(settingsOpen = false) }
        }
    }

    private fun change(edit: (AskUiState) -> AskUiState) {
        conversation = edit(conversation)
        show()
    }

    private fun show() = publish(if (open) conversation else null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun open(seed: String?) {
        open = true
        conversation = conversation.copy(seed = seed, issue = if (conversation.busy) conversation.issue else null)
        show()
        watchJob?.cancel()
        // The service and the note change while the sheet is open (the setup sheet is one tap away).
        watchJob = scope.launch {
            settings.service
                .catch { if (it is CancellationException) throw it; onError(AskReport(it)) }
                .flatMapLatest { config -> combine(flowOf(config), config.host?.let { settings.noticeAccepted(it) } ?: flowOf(false)) { c, accepted -> c to accepted } }
                .collect { (config, accepted) ->
                    change { it.copy(configured = config.isUsable, keyUnreadable = config.keyUnreadable, host = config.host, noticeAccepted = accepted, settingsOpen = it.settingsOpen) }
                }
        }
        if (conversation.names.isEmpty()) {
            namesJob?.cancel()
            namesJob = scope.launch {
                val names = runCatching { bookText()?.names.orEmpty() }.getOrDefault(emptyList())
                change { it.copy(names = names.take(MAX_NAME_CHIPS)) }
            }
        }
    }

    private fun close() {
        open = false
        watchJob?.cancel()
        // An answer being written stops with the sheet; what arrived stays.
        if (conversation.busy) stop()
        show()
    }

    private suspend fun bookText(): com.retro99.reader.domain.xray.AskBookText? {
        val path = bookFilePath() ?: return null
        val at = place() ?: return null
        return xray.askText(path, at.href, at.progression, at.quote, at.before, bookLanguage())
    }

    private fun send(text: String) {
        val question = text.trim()
        if (question.isEmpty() || conversation.busy) return
        if (!conversation.configured) { change { it.copy(settingsOpen = true) }; return }
        if (!conversation.noticeAccepted) return
        val history = turns(conversation.messages)
        val answerId = nextId + 1
        change {
            it.copy(
                messages = it.messages + AskMessageUi(nextId, true, question) + AskMessageUi(answerId, false, "", streaming = true),
                input = "", phase = AskPhase.Preparing, issue = null,
            )
        }
        nextId += 2
        job = scope.launch { answer(question, history, answerId) }
    }

    private suspend fun answer(question: String, history: List<AskTurn>, answerId: Long) {
        try {
            val config = settings.current()
            val book = try { bookText() } catch (error: XRayUnavailable) { onError(AskReport(error)); null }
            if (book == null) return fail(answerId, AskIssue.BookText)
            val plan = withContext(Dispatchers.Default) { buildAskContext(book.index, book.bound, question, history, book.names) }
            change { it.copy(phase = AskPhase.Writing) }
            val answer = StringBuilder()
            var failure: AskFailure? = null
            var cutOff = false
            engine.ask(config, plan.messages).collect { event ->
                when (event) {
                    is AskEvent.Delta -> { answer.append(event.text); setAnswer(answerId, answer.toString(), streaming = true) }
                    AskEvent.Done -> Unit
                    AskEvent.Truncated -> cutOff = true
                    is AskEvent.Failed -> failure = event.failure
                }
            }
            val text = answer.toString()
            failure?.let { return fail(answerId, AskIssue.Service(it), partial = text) }
            if (text.isBlank()) return fail(answerId, AskIssue.Service(AskFailure(AskError.BAD_RESPONSE)))
            val sources = citedSources(text, plan.sources).map { AskSourceUi(it.id, it.href, it.progression, chapterTitleFor(it.href, it.progression), it.excerpt) }
            change { state ->
                state.copy(
                    messages = state.messages.map { if (it.id == answerId) it.copy(text = text, sources = sources, streaming = false, truncated = cutOff) else it },
                    phase = AskPhase.Idle,
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            // Only the kind of failure is reported: this try also holds the stored record, whose error text can quote the key.
            onError(AskReport(error))
            fail(answerId, AskIssue.Service(AskFailure(AskError.NETWORK)))
        }
    }

    private fun setAnswer(id: Long, text: String, streaming: Boolean) =
        change { state -> state.copy(phase = AskPhase.Writing, messages = state.messages.map { if (it.id == id) it.copy(text = text, streaming = streaming) else it }) }

    /** The question stays in the chat so "Try again" can send it again; an answer that began stays too. */
    private fun fail(answerId: Long, issue: AskIssue, partial: String = "") = change { state ->
        state.copy(
            messages = if (partial.isBlank()) state.messages.filterNot { it.id == answerId }
            else state.messages.map { if (it.id == answerId) it.copy(streaming = false) else it },
            phase = AskPhase.Idle, issue = issue,
        )
    }

    private fun stop() {
        job?.cancel()
        val messages = conversation.messages
        val last = messages.lastOrNull()
        conversation = when {
            // Nothing came back: the question goes back in the box to be sent again or changed.
            last != null && !last.fromReader && last.text.isBlank() ->
                conversation.copy(messages = messages.dropLast(2), input = messages.getOrNull(messages.size - 2)?.text.orEmpty(), phase = AskPhase.Idle)
            // What arrived stays.
            last != null && !last.fromReader -> conversation.copy(messages = messages.dropLast(1) + last.copy(streaming = false), phase = AskPhase.Idle)
            else -> conversation.copy(phase = AskPhase.Idle)
        }
        show()
    }

    private fun retry() {
        val question = conversation.messages.lastOrNull { it.fromReader }?.text ?: return
        if (conversation.busy) return
        // The question that failed is sent again as a new turn: its first copy, with no answer, is dropped.
        val trimmed = if (conversation.messages.lastOrNull()?.fromReader == true) conversation.messages.dropLast(1) else conversation.messages
        conversation = conversation.copy(messages = trimmed, issue = null)
        send(question)
    }

    /** Finished question and answer pairs, oldest first; a question without an answer is not history. */
    private fun turns(messages: List<AskMessageUi>): List<AskTurn> = buildList {
        var i = 0
        while (i < messages.size - 1) {
            val ask = messages[i]
            val reply = messages[i + 1]
            if (ask.fromReader && !reply.fromReader && !reply.streaming && reply.text.isNotBlank()) {
                add(AskTurn(true, ask.text)); add(AskTurn(false, reply.text)); i += 2
            } else i++
        }
    }

    private fun jump(source: AskSourceUi) {
        val json = buildJsonObject {
            put("href", source.href)
            put("type", "application/xhtml+xml")
            source.title?.let { put("title", it) }
            putJsonObject("locations") { put("progression", source.progression) }
        }
        close()
        navigate(
            ReaderSearchResult(
                href = source.href, type = "application/xhtml+xml", title = source.title, progression = source.progression,
                position = null, totalProgression = null, before = null, match = null, after = null, index = -1, locatorJson = json.toString(),
            ),
        )
    }

    private companion object {
        const val MAX_NAME_CHIPS = 2
    }
}
