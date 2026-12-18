package com.retro99.reader.ui.anki

import android.content.Context
import com.github.michaelbull.result.get
import com.retro99.epub.api.EpubWebManifestReader
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.ui.tts.SupertonicTermsStore
import com.retro99.reader.ui.tts.TtsAudioGenerator
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.anki.AnkiDeckCheck
import com.retro99.saved.domain.anki.AnkiDeckFailure
import com.retro99.saved.domain.anki.AnkiDeckMaker
import com.retro99.saved.domain.anki.AnkiDeckProgress
import java.io.File
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import okio.IOException
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Anki deck with sentence audio, in the reader's saved voice, speed and pitch. Audio comes from
 * [TtsAudioGenerator.exportSentenceAudio]: prepared read-aloud audio where it exists, else made
 * in the background and encoded to AAC. Nothing is downloaded: a natural voice whose pack is not on
 * the phone is reported by [check] instead.
 */
@Single(binds = [AnkiDeckMaker::class])
class AndroidAnkiDeckMaker(
    @Provided private val context: Context,
    private val settings: ReaderSettingsRepository,
    private val synthesizer: TtsSynthesizer,
    private val generator: TtsAudioGenerator,
    private val termsStore: SupertonicTermsStore,
    private val manifests: EpubWebManifestReader,
) : AnkiDeckMaker {

    private suspend fun voiceStatus(): AnkiVoiceStatus {
        val voiceId = settings.getReaderSettings().first().ttsVoiceId
        return ankiVoiceStatus(voiceId, synthesizer.availableVoices(), synthesizer.defaultVoice(), termsStore.hasAcceptedCurrentTerms())
    }

    override suspend fun check(books: List<SavedItemsExport.BookNotes>): AnkiDeckCheck {
        val words = SavedItemsExport.ankiWords(books)
        if (words.isEmpty()) return AnkiDeckCheck.NoWords
        return when (val status = voiceStatus()) {
            is AnkiVoiceStatus.Problem -> AnkiDeckCheck.VoiceNotReady(status.name, status.problem)
            is AnkiVoiceStatus.Ready -> AnkiDeckCheck.Ready(
                voiceName = status.name,
                words = words.size,
                sentences = words.count { word -> word.sentenceText.isNotBlank() },
            )
        }
    }

    override fun make(books: List<SavedItemsExport.BookNotes>, fileName: String): Flow<AnkiDeckProgress> = channelFlow {
        val words = SavedItemsExport.ankiWords(books)
        val status = voiceStatus()
        if (words.isEmpty() || status !is AnkiVoiceStatus.Ready) {
            send(AnkiDeckProgress.Failed(AnkiDeckFailure.VoiceNotReady))
            return@channelFlow
        }
        val current = settings.getReaderSettings().first()
        val voice = AnkiVoice(status.voiceId, current.ttsRate, current.ttsPitch)
        val exports = File(context.filesDir, "exports").apply { mkdirs() }
        // Decks of earlier runs stay a day (one may still be open in a share sheet), then go: they are the person's already, in Downloads or Anki.
        deleteOldDecks(exports, System.currentTimeMillis())
        val destination = deckFile(exports, "anki-${Random.nextLong().toULong()}", fileName).toOkioPath()
        val work = File(context.cacheDir, "anki-deck-${Random.nextLong().toULong()}").toOkioPath()
        val builder = AnkiDeckBuilder(
            clips = { text, language ->
                generator.exportSentenceAudio(text, voice.id, voice.rate, voice.pitch, language)?.let { audio -> AnkiClip(audio.file, audio.temporary) }
            },
            collection = AndroidAnkiCollectionWriter(),
            files = okio.FileSystem.SYSTEM,
            nowMs = { Clock.System.now().toEpochMilliseconds() },
            fileLanguage = { path -> manifests.readLanguage(path).get() },
        )
        try {
            val built = builder.build(words, voice, work, destination) { done, total -> trySend(AnkiDeckProgress.Working(done, total)) }
            send(
                when (built) {
                    AnkiBuild.VoiceFailed -> AnkiDeckProgress.Failed(AnkiDeckFailure.VoiceNotReady)
                    is AnkiBuild.Built -> AnkiDeckProgress.Done(
                        path = built.file.toString(), fileName = fileName, cards = built.cards, withAudio = built.withAudio,
                        withoutAudio = built.withoutAudio, noSentence = built.noSentence, bytes = built.bytes,
                    )
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            send(AnkiDeckProgress.Failed(AnkiDeckFailure.Storage))
        } catch (error: android.database.sqlite.SQLiteFullException) {
            send(AnkiDeckProgress.Failed(AnkiDeckFailure.Storage))
        } catch (error: Exception) {
            co.touchlab.kermit.Logger.w(tag = "AnkiDeck", throwable = error) { "The deck could not be made" }
            send(AnkiDeckProgress.Failed(AnkiDeckFailure.Unexpected))
        }
    }.flowOn(Dispatchers.IO)
}

/** The deck of one run: a folder of its own, so a run never writes over or removes the deck another run is sharing. */
internal fun deckFile(exports: File, run: String, fileName: String): File = File(File(exports, run), fileName)

/**
 * Removes decks of earlier runs once they are older than [maxAgeMs] (a day by default), with the
 * run folder that held them; a younger deck may still be open in a share sheet. Only `.apkg` and
 * `.apkg.part` files and the folders made by [deckFile] are touched.
 */
internal fun deleteOldDecks(exports: File, nowMs: Long, maxAgeMs: Long = DECK_KEEP_MS) {
    fun isDeck(file: File) = file.isFile && (file.extension == "apkg" || file.name.endsWith(".apkg.part"))
    fun old(file: File) = nowMs - file.lastModified() > maxAgeMs
    exports.listFiles().orEmpty().forEach { entry ->
        if (isDeck(entry)) {
            if (old(entry)) entry.delete()
        } else if (entry.isDirectory && entry.name.startsWith("anki-")) {
            entry.listFiles().orEmpty().filter { file -> isDeck(file) && old(file) }.forEach { file -> file.delete() }
            if (entry.listFiles().isNullOrEmpty()) entry.delete()
        }
    }
}

internal const val DECK_KEEP_MS = 24L * 60 * 60 * 1000
