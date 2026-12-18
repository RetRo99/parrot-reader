package com.retro99.reader.ui.playback.auto

import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.usecase.DownloadedAudioBook
import com.retro99.reader.domain.usecase.ObserveDownloadedAudioBooksUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.stateIn
import org.jetbrains.compose.resources.getString
import resources.translations.Res
import resources.translations.car_format_epub_listening
import resources.translations.car_reading_voice
import resources.translations.positions_format_audio

internal object AutoMediaIds {
    const val ROOT = "[root]"
    const val BOOKS = "[books]"
    const val PAIRED_RECORDINGS = "com.retro99.parrot.PAIRED_RECORDINGS"
    private const val NARRATED = "book:"
    private const val AUDIO = "audiobook:"
    private const val SPEECH = "tts:"

    data class Selection(val serverId: String, val uuid: String, val type: BookType)

    fun bookId(serverId: String, uuid: String, type: BookType = BookType.READALOUD): String =
        when (type) {
            BookType.AUDIOBOOK -> AUDIO
            BookType.EBOOK -> SPEECH
            BookType.READALOUD -> NARRATED
        } + serverId + ":" + uuid

    fun parseBookId(id: String): Selection? {
        val type = when {
            id.startsWith(NARRATED) -> BookType.READALOUD
            id.startsWith(AUDIO) -> BookType.AUDIOBOOK
            id.startsWith(SPEECH) -> BookType.EBOOK
            else -> return null
        }
        val parts = id.substringAfter(':').split(':', limit = 2)
        if (parts.size != 2 || parts.any(String::isEmpty)) return null
        return Selection(parts[0], parts[1], type)
    }
}

internal class AutoMediaBrowser(
    observeBooks: ObserveDownloadedAudioBooksUseCase,
    scope: CoroutineScope,
    coverArt: suspend (String) -> Uri? = { null },
    private val canReadAloud: suspend (serverId: String, bookUuid: String) -> Boolean = { _, _ -> false },
    voiceChanges: Flow<Unit> = flowOf(Unit),
    notify: (parent: String, count: Int) -> Unit = { _, _ -> },
) {
    private data class Shelf(
        val items: List<MediaItem>,
        val allSourcesAnswered: Boolean,
        val pendingSpeech: List<MediaItem> = emptyList(),
    )

    private val downloads by lazy {
        val state = observeBooks().distinctUntilChanged()
            .combine(voiceChanges.onStart { emit(Unit) }) { books, _ -> books }.transformLatest { library ->
            val books = library.books
            val rows = books.map { if (it.type == BookType.EBOOK) null else bookItem(it) }.toMutableList()
            val speech = books.indices.filter { books[it].type == BookType.EBOOK }
            val pending = speech.associateWith { bookItem(books[it]) }.toMutableMap()
            suspend fun publish() = emit(Shelf(rows.filterNotNull(), library.allSourcesAnswered, pending.values.toList()))
            publish()

            val audioRows = books.indices.filter { books[it].type == BookType.AUDIOBOOK }.associateBy {
                books[it].book.serverId to books[it].book.uuid
            }
            // Validate each downloaded publication independently. A slow title must not hide another usable offline voice.
            speech.asFlow().flatMapMerge(concurrency = 4) { i ->
                flow {
                    val book = books[i].book
                    val available = try {
                        canReadAloud(book.serverId, book.uuid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("ParrotAuto", "Cannot read offline text or voice", e)
                        false
                    }
                    emit(i to available)
                }
            }.collect { (i, available) ->
                val candidate = pending.remove(i)
                if (available) {
                    val entry = books[i]
                    val audio = audioRows[entry.book.serverId to entry.book.uuid]
                    if (audio == null) {
                        rows[i] = candidate
                    } else {
                        rows[i] = bookItem(entry, displayPaired = true)
                        rows[audio] = bookItem(books[audio], displayPaired = true)
                    }
                }
                publish()
            }

            // Browsing, selection and search can already use the shelf while thumbnails are generated.
            for (batch in rows.indices.chunked(8)) {
                var changed = false
                for (i in batch) {
                    val row = rows[i] ?: continue
                    val url = books[i].book.coverUrl ?: continue
                    val art = try {
                        coverArt(url)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("ParrotAuto", "Car cover unavailable", e)
                        null
                    } ?: continue
                    rows[i] = row.buildUpon().setMediaMetadata(row.mediaMetadata.buildUpon().setArtworkUri(art).build()).build()
                    changed = true
                }
                if (changed) publish()
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)
        scope.launch {
            var hadBooks = false
            state.filterNotNull().collect { shelf ->
                val rows = shelf.items
                Log.d("ParrotAuto", "Downloaded audio changed: ${rows.size} books")
                notify(AutoMediaIds.BOOKS, rows.size)
                if (hadBooks != rows.isNotEmpty()) {
                    hadBooks = rows.isNotEmpty()
                    notify(AutoMediaIds.ROOT, if (hadBooks) 2 else 1)
                }
            }
        }
        state
    }

    fun getRootItem() = folder(AutoMediaIds.ROOT, "Parrot")

    suspend fun getItem(id: String): MediaItem? = when (id) {
        AutoMediaIds.ROOT -> getRootItem()
        AutoMediaIds.BOOKS -> folder(AutoMediaIds.BOOKS, "Downloaded Books")
        AutoBookExcerpt.CATEGORY_ID -> AutoBookExcerpt.categoryItem()
        AutoBookExcerpt.ID -> AutoBookExcerpt.mediaItem()
        else -> if (AutoMediaIds.parseBookId(id) == null) null else withTimeoutOrNull(5_000) {
            val shelf = downloads.filterNotNull().first { state ->
                state.items.any { it.mediaId == id } || (state.allSourcesAnswered && state.pendingSpeech.none { it.mediaId == id })
            }
            shelf.items.find { it.mediaId == id }
        }
    }

    fun searchResults(query: String, preferExact: Boolean = false): Flow<List<MediaItem>> {
        val term = query.trim()
        fun exact(item: MediaItem): Boolean = listOf(item.mediaMetadata.title, item.mediaMetadata.albumTitle)
            .any { it?.toString()?.equals(term, ignoreCase = true) == true }
        fun matches(item: MediaItem): Boolean = item.mediaMetadata.title?.contains(term, ignoreCase = true) == true ||
            item.mediaMetadata.artist?.contains(term, ignoreCase = true) == true
        return downloads.filterNotNull().mapNotNull { state ->
            val available = state.items + AutoBookExcerpt.mediaItem()
            if (term.isEmpty()) return@mapNotNull available
            val results = available.filter(::matches).sortedByDescending(::exact)
            when {
                preferExact && results.none(::exact) && (state.pendingSpeech.any(::exact) || !state.allSourcesAnswered) -> null
                results.isEmpty() && state.pendingSpeech.any(::matches) -> null
                else -> results
            }
        }.distinctUntilChanged()
    }

    suspend fun search(query: String): List<MediaItem> = searchResults(query).first()

    suspend fun resolveSearch(query: String): MediaItem? = withTimeoutOrNull(5_000) {
        searchResults(query, preferExact = true).first().firstOrNull()
    }

    suspend fun getChildren(parentId: String, page: Int = 0, pageSize: Int = Int.MAX_VALUE): List<MediaItem>? {
        val items = when (parentId) {
            AutoMediaIds.ROOT -> buildList {
                if (downloads.filterNotNull().first().items.isNotEmpty()) add(folder(AutoMediaIds.BOOKS, "Downloaded Books"))
                add(AutoBookExcerpt.categoryItem())
            }
            AutoMediaIds.BOOKS -> downloads.filterNotNull().first().items
            AutoBookExcerpt.CATEGORY_ID -> listOf(AutoBookExcerpt.mediaItem())
            else -> return null
        }
        return page(items, page, pageSize)
    }

    fun page(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem>? {
        if (page < 0 || pageSize <= 0) return null
        val start = page.toLong() * pageSize
        if (start >= items.size) return emptyList()
        return items.subList(start.toInt(), minOf(start + pageSize, items.size.toLong()).toInt())
    }

    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS).build(),
    ).build()

    private suspend fun bookItem(downloaded: DownloadedAudioBook, displayPaired: Boolean = downloaded.paired): MediaItem {
        val book = downloaded.book
        val author = when (book) {
            is BookDomainModel.LibraryBook -> book.author
            is BookDomainModel.StorytellerBook -> book.authors.firstOrNull()?.name
        }
        val title = if (displayPaired) {
            val format = if (downloaded.type != BookType.AUDIOBOOK) Res.string.car_format_epub_listening else Res.string.positions_format_audio
            "${getString(format)} · ${book.title}"
        } else book.title
        val metadata = MediaMetadata.Builder().setTitle(title).setAlbumTitle(book.title).setArtist(author)
            .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
        val subtitle = if (downloaded.type == BookType.EBOOK) {
            listOfNotNull(getString(Res.string.car_reading_voice), author?.takeIf { it.isNotBlank() }).joinToString(" · ")
        } else author
        if (downloaded.type == BookType.EBOOK || displayPaired) metadata.setDisplayTitle(title).setSubtitle(subtitle)
        if (downloaded.paired) {
            metadata
                .setExtras(Bundle().apply { putBoolean(AutoMediaIds.PAIRED_RECORDINGS, true) })
        }
        return MediaItem.Builder().setMediaId(AutoMediaIds.bookId(book.serverId, book.uuid, downloaded.type))
            .setMediaMetadata(metadata.build()).build()
    }
}
