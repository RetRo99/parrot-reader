package com.retro99.reader.ui.playback.auto

import android.util.Log
import android.util.LruCache
import com.github.michaelbull.result.getOrElse
import com.retro99.base.book.DropboxChapterRef
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.toBookDomainModel
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.usecase.GetReaderSettingsUseCase
import com.retro99.reader.domain.usecase.PropagateToLinkedCopiesUseCase
import com.retro99.reader.domain.usecase.SaveReadingProgressUseCase
import com.retro99.reader.ui.navigator.ReadAloudPlaceStore
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import com.retro99.reader.ui.service.EpubPublicationService
import com.retro99.reader.ui.tts.AndroidSystemTtsSynthesizer
import com.retro99.reader.ui.tts.AndroidHeadlessChapterText
import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSynthesizer
import com.retro99.reader.ui.tts.TtsVoicePreparationState
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.ServerBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import java.io.File
import kotlin.time.Instant

class CarReadAloudVoiceUnavailable : IllegalStateException("No compatible offline reading voice")

@Single
class CarReadAloudFactory(
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val publicationService: EpubPublicationService,
    @Provided private val ebookFiles: EbookFileDownloader,
    @Provided private val getSettings: GetReaderSettingsUseCase,
    private val engine: TtsReadAloudEngine,
    private val synthesizer: TtsSynthesizer,
    systemSynthesizer: AndroidSystemTtsSynthesizer,
    private val placeStore: ReadAloudPlaceStore,
    private val preparation: TtsVoicePreparationStateHolder,
    @Provided private val saveProgress: SaveReadingProgressUseCase,
    @Provided private val propagate: PropagateToLinkedCopiesUseCase,
) {
    val availabilityChanges: Flow<Unit> = merge(
        systemSynthesizer.voiceInventoryChanges,
        getSettings().map { it.ttsVoiceId }.distinctUntilChanged().map { },
        preparation.state.filter { it !is TtsVoicePreparationState.Running }.map { },
    )
    private data class FileVersion(val path: String, val size: Long, val modified: Long)
    private data class TextAvailability(val readable: Boolean, val language: String?)
    private val textCache = LruCache<FileVersion, TextAvailability>(256)
    // SaveReadingProgressUseCase persists the durable sync intent. Keep writes ordered across book switches.
    private val positions = Channel<PositionDomainModel>(Channel.UNLIMITED)
    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (position in positions) {
                try {
                    if (saveProgress(position).isOk) propagate(position.serverId, position.bookUuid, position)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.e("ParrotAuto", "Could not save reading voice position", error)
                }
            }
        }
    }

    private suspend fun localBook(serverId: String, bookUuid: String): Pair<ServerBook, File>? {
        val record = repositoryProvider.getBooksRepository(serverId)?.getBook(bookUuid)?.first()?.getOrElse { null } ?: return null
        val resource = record.mediaResources.firstOrNull { it.mediaType == BookType.EBOOK.value }
        if (BookKind.fromValue(resource?.kind ?: record.ebookKind) != BookKind.EPUB) return null
        val local = (record.toBookDomainModel() as? BookDomainModel.LibraryBook)?.deviceFilePath(BookType.EBOOK)
        val file = (local ?: ebookFiles.getCachedEbookPath(bookUuid, BookType.EBOOK))?.let(::File)?.takeIf(File::isFile) ?: return null
        return record to file
    }

    private suspend fun voice(language: String?, preferred: String?) = withContext(Dispatchers.IO) {
        synthesizer.awaitReady()
        carReadingVoice(language, preferred, synthesizer.defaultVoice()?.id, synthesizer.availableVoices())
    }

    suspend fun isAvailable(serverId: String, bookUuid: String): Boolean = withContext(Dispatchers.IO) {
        val (record, file) = localBook(serverId, bookUuid) ?: return@withContext false
        val key = FileVersion(file.path, file.length(), file.lastModified())
        val text = textCache.get(key) ?: run {
            val epub = publicationService.openPublication(file.path, serverId, bookUuid, BookType.EBOOK).getOrElse { null } ?: return@withContext false
            try {
                val source = AndroidHeadlessChapterText(epub)
                val hasText = carReadAloudStart(source.chapterHrefs(), null, null, null, null, source::readAloudSentences) != null
                TextAvailability(hasText, epub.language ?: record.language).also { textCache.put(key, it) }
            } finally {
                epub.publication.close()
            }
        }
        text.readable && voice(text.language, getSettings().first().ttsVoiceId) != null
    }

    suspend fun prepare(serverId: String, bookUuid: String): CarReadAloudSession? {
        val (record, file) = withContext(Dispatchers.IO) { localBook(serverId, bookUuid) } ?: return null
        val epub = publicationService.openPublication(file.path, serverId, bookUuid, BookType.EBOOK).getOrElse { null } ?: return null
        var retained = false
        try {
            val language = epub.language ?: record.language
            val settings = getSettings().first()
            val activeVoice = voice(language, settings.ttsVoiceId) ?: throw CarReadAloudVoiceUnavailable()
            val source = AndroidHeadlessChapterText(epub)
            val order = source.chapterHrefs()
            val book = placeStore.book(serverId, bookUuid, { record.title }, epub::cover, BookType.EBOOK, language)
            val read = repositoryProvider.getReaderRepository(serverId)?.getLocalPosition(bookUuid)
            val position = read?.getOrElse { null }
            val href = position?.locatorHref?.let { DropboxChapterRef.fileOf(it, order) }
            val locatorAt = position?.observedAt?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() } ?: position?.timestamp
            val start = carReadAloudStart(order, book.savedSentencePlace(), href, position?.progression, locatorAt, source::readAloudSentences) ?: return null
            Log.d("ParrotAuto", "Prepared reading voice chapter=${order.indexOf(start.href)} sentence=${start.index} neural=${activeVoice.isNeural}")
            val chapterStarts = withContext(Dispatchers.IO) {
                epub.publication.positionsByReadingOrder().map { it.firstOrNull()?.locations?.totalProgression }
            }
            return CarReadAloudSession(
                engine, book, record.title, epub.cover(), epub.tableOfContents, source, start, activeVoice.id, settings.ttsRate, settings.ttsPitch,
                saveProgress = { place, index, fraction, title ->
                    if (read?.isOk == true) {
                        val beginning = chapterStarts.getOrNull(index)
                        val end = if (index == order.lastIndex) 1.0 else chapterStarts.getOrNull(index + 1)
                        val total = if (beginning != null && end != null) beginning + (end - beginning) * fraction else null
                        positions.trySend(carReadingPosition(serverId, bookUuid, place, title, order.size, fraction, total))
                    }
                },
                closePublication = { epub.publication.close() },
            ).also { retained = true }
        } finally {
            if (!retained) epub.publication.close()
        }
    }
}

/** The spine determines EPUB progression. chapterIndex belongs to the native audio track in the shared position row. */
internal fun carReadingPosition(
    serverId: String, bookUuid: String, place: ReadAloudSentencePlace, title: String?,
    chapters: Int, progression: Double, total: Double?,
) = PositionDomainModel(
    serverId = serverId, bookUuid = bookUuid, timestamp = place.savedAtMs, observedAt = Instant.fromEpochMilliseconds(place.savedAtMs).toString(),
    createdAt = null, updatedAt = null, locatorHref = place.href, locatorType = "application/xhtml+xml", locatorTitle = title,
    locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = progression, totalChapters = chapters,
    totalDurationMs = null, totalProgression = total, position = null,
)
