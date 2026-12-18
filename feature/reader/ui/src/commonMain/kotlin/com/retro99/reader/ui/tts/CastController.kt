package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.database.api.cast.CastDatabase
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.cast.CAST_MODE
import com.retro99.reader.domain.cast.CastJob
import com.retro99.reader.domain.cast.CastPlanSource
import com.retro99.reader.domain.cast.CastQuoteHit
import com.retro99.reader.domain.cast.CastRosterEntry
import com.retro99.reader.domain.cast.CastVoicePool
import com.retro99.reader.domain.cast.listed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single

/** Where Cast stands for the open book. */
sealed interface CastStatus {
    /** Cast is off. */
    data object Off : CastStatus
    /** The book's people and quotes are being found; [done] of [total] chapters. */
    data class Working(val done: Int, val total: Int) : CastStatus
    /** Ready: [characters] people found, [voiced] of them with a voice of their own. */
    data class Ready(val characters: Int, val voiced: Int) : CastStatus
    /** The voice cannot cast (a phone voice with no second voice of its language, or no neural voice downloaded). */
    data object NoVoices : CastStatus
    /** The book's text could not be read; Cast reads in one voice. */
    data object Failed : CastStatus
}

/** Android sets this at start-up: keeps the analysis going while the reader is closed (`CastWorker`, which calls [CastController.finish]). */
object CastBackground {
    var keepRunning: ((bookId: String, filePath: String) -> Unit)? = null
}

/**
 * Cast for the open book: the switch (kept per book), the job that finds who speaks, the voices, and the plan the read-aloud
 * engine asks for each chapter. The job is cheap (rules only, no model) and runs in this process; Android also has a
 * worker for it (`CastWorker`) so it can finish while the reader is closed.
 */
@Single
class CastController(
    private val engine: TtsReadAloudEngine,
    private val synthesizer: TtsSynthesizer,
    private val job: CastJob,
    private val plans: CastPlanSource,
    private val database: CastDatabase,
    private val preferences: Preferences,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _status = MutableStateFlow<CastStatus>(CastStatus.Off)
    val status: StateFlow<CastStatus> = _status
    private val _roster = MutableStateFlow<List<CastRosterEntry>>(emptyList())
    val roster: StateFlow<List<CastRosterEntry>> = _roster
    private var bookId: String? = null
    private var filePath: String? = null
    private var running: Job? = null

    /** The voice the book reads in when nothing is playing yet (the reader's chosen voice); null: the engine's default. */
    var narratorHint: String? = null


    init {
        engine.castSource = { info, texts, voice -> piecesFor(info, texts, voice) }
    }

    /** [CAST_MODE]; a test turns it on. */
    internal var castMode: Boolean = CAST_MODE

    fun isEnabled(bookId: String): Boolean = castMode && preferences.getBoolean(PreferencesKey.CastEnabled(bookId))

    /** The reader opened a book: its file is where the job reads, and a book with Cast on carries on where it was. */
    fun attach(bookId: String, filePath: String?) {
        if (this.bookId == bookId && this.filePath == filePath) return
        this.bookId = bookId
        this.filePath = filePath
        _status.value = CastStatus.Off
        _roster.value = emptyList()
        if (isEnabled(bookId)) start()
    }

    fun setEnabled(on: Boolean) {
        if (!castMode) return
        val id = bookId ?: return
        preferences.putBoolean(PreferencesKey.CastEnabled(id), on)
        if (on) { start(); filePath?.let { CastBackground.keepRunning?.invoke(id, it) } } else {
            running?.cancel()
            _status.value = CastStatus.Off
        }
        scope.launch { engine.castChanged() }
    }

    /**
     * Carries the analysis of [bookId] through to its end and says whether it finished: joins the run the reader started when
     * it is on that book, otherwise runs the job itself (a worker in a fresh process). A chapter done is never done again.
     */
    suspend fun finish(bookId: String, filePath: String): Boolean {
        val own = running?.takeIf { it.isActive && this.bookId == bookId }
        if (own != null) { own.join(); return _status.value !is CastStatus.Failed }
        if (!isEnabled(bookId)) return true
        return job.run(bookId, filePath) is CastJob.Outcome.Done
    }

    private fun start() {
        val id = bookId ?: return
        val path = filePath ?: return
        running?.cancel()
        _status.value = CastStatus.Working(0, 0)
        running = scope.launch {
            try {
                when (job.run(id, path) { done, total -> _status.value = CastStatus.Working(done, total) }) {
                    is CastJob.Outcome.Unreadable -> _status.value = CastStatus.Failed
                    is CastJob.Outcome.Done -> refresh()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _status.value = CastStatus.Failed
            }
        }
    }

    /** Reads the roster again (after a correction or a voice pick) and tells the engine. */
    suspend fun refresh() {
        val id = bookId ?: return
        val pool = pool()
        if (pool == null) { _status.value = CastStatus.NoVoices; _roster.value = emptyList(); return }
        val roster = plans.roster(id, pool)
        _roster.value = roster
        val listed = roster.listed()
        _status.value = CastStatus.Ready(listed.size, listed.count { it.voiceId != null })
    }

    /** The voices Cast draws on while [engine] reads in its voice; null when there is no other voice of that kind. */
    fun pool(): CastVoicePool? = CastVoicePools.forNarrator(narratorId(), synthesizer.availableVoices())

    private fun narratorId(): String? = engine.liveVoiceId ?: narratorHint ?: synthesizer.defaultVoice()?.id

    /** Characters a voice can be picked for: the pool. */
    fun voiceChoices(): List<TtsVoice> {
        val pool = pool() ?: return emptyList()
        val ids = (pool.female + pool.male).toSet()
        return synthesizer.availableVoices().filter { it.id in ids }
    }

    suspend fun pickVoice(characterId: Long, voiceId: String?) {
        val id = bookId ?: return
        database.setVoice(id, characterId, voiceId, locked = voiceId != null)
        refresh()
        engine.castChanged()
    }

    /** The quote the selected text lies in, for "This is..."; null when the cast found no quote there. */
    suspend fun quoteAt(chapterHref: String, before: String, selected: String): CastQuoteHit? {
        val id = bookId ?: return null
        val path = filePath ?: return null
        return plans.quoteAt(id, path, chapterHref, before, selected)
    }

    /**
     * "This is X": [hit] was said by [characterId] (null: nobody to voice), or by a new person named [newName]. A spelling it
     * teaches puts the chapters back, and the job goes over them again.
     */
    suspend fun thisIs(hit: CastQuoteHit, characterId: Long?, newName: String? = null) {
        val id = bookId ?: return
        val path = filePath ?: return
        val again = plans.thisIs(id, path, hit, characterId, newName)
        if (again) start() else refresh()
        engine.castChanged()
    }

    private suspend fun piecesFor(info: TtsPlaybackInfo, texts: List<String>, narrator: String?): List<List<com.retro99.reader.domain.cast.SpokenPiece>?>? {
        val id = bookId?.takeIf { it == info.bookUuid && isEnabled(it) } ?: return noPlan("book or switch")
        val path = filePath ?: return noPlan("no file")
        val href = info.chapterHref ?: return noPlan("no chapter")
        val voice = narrator ?: narratorId() ?: return noPlan("no narrator")
        val pool = CastVoicePools.forNarrator(voice, synthesizer.availableVoices()) ?: return noPlan("no second voice")
        return plans.pieces(id, path, href, texts, voice, pool) ?: noPlan("chapter not done, no voiced quote or text unreadable")
    }

    private fun noPlan(why: String): List<List<com.retro99.reader.domain.cast.SpokenPiece>?>? {
        runCatching { Logger.i(tag = "CastController") { "No cast plan: $why" } }
        return null
    }
}
