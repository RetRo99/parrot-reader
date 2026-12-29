package com.retro99.parrot.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.retro99.base.deeplink.DeepLinkUriBuilder
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.data.ArticleLinkFetcher
import com.retro99.books.data.LinkFetch
import com.retro99.books.domain.AudiobookImportManager
import com.retro99.books.domain.AudiobookImportOutcome
import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.books.domain.ReadAnything
import com.retro99.books.domain.ReadAnythingImporter
import com.retro99.books.domain.isAudioFileName
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.ImportEpubUseCase
import com.retro99.books.ui.model.importRefusalMessage
import com.retro99.books.ui.model.isReadableFile
import com.retro99.books.ui.model.readableKindsLabelNow
import com.retro99.home.ui.deeplink.DeepLinkHandler
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import resources.translations.books_audio_import_failed
import resources.translations.books_audio_import_no_space
import resources.translations.books_import_failure_too_large
import resources.translations.books_import_summary_added
import resources.translations.read_later_shelf
import resources.translations.read_link_failed
import resources.translations.read_link_missing
import resources.translations.read_link_no_text
import resources.translations.read_link_unsupported_type
import resources.translations.read_text_empty
import resources.translations.web_drop_failed
import resources.translations.web_drop_not_epub

/**
 * Open-with and share-into-Parrot: a file another app hands over goes through the same
 * import as the library's Files button, then opens in the reader.
 */
internal object IncomingBook : KoinComponent {

    private val importEpub: ImportEpubUseCase by inject()
    private val audiobookImport: AudiobookImportManager by inject()
    private val autoBackup: AutoBackupCoordinator by inject()
    private val analytics: com.retro99.analytics.api.Analytics by inject()
    private val deepLinkHandler: DeepLinkHandler by inject()
    private val readAnything: ReadAnythingImporter by inject()
    private val linkFetcher: ArticleLinkFetcher by inject()

    // Not the activity's scope: a rotation during a long import must not cancel it.
    // A handler as well: an exception from a hostile page or a bad redirect must tell the reader, not end the app.
    private var lastContext: Context? = null
    private val scope = MainScope() + CoroutineExceptionHandler { _, _ ->
        lastContext?.let { context -> MainScope().launch { runCatching { context.toast(getString(StringRes.read_link_failed)) } } }
    }

    private val _importing = MutableStateFlow<List<String>>(emptyList())

    /** Names of the files being imported, for the "Importing book…" dialog; empty when none runs. */
    val importing: StateFlow<List<String>> = _importing.asStateFlow()

    suspend fun <T> whileImporting(name: String, block: suspend () -> T): T {
        _importing.update { it + name }
        try {
            return block()
        } finally {
            _importing.update { it - name }
        }
    }

    /** The files another app opened or shared with Parrot (content:// only, see [acceptIncomingUri]); empty for any other intent. */
    fun urisOf(intent: Intent?, ownPackage: String): List<Uri> = when (intent?.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }.filter { uri -> acceptIncomingUri(uri.scheme, uri.authority, ownPackage) }

    /**
     * Audio files go in together as one audiobook (every M4B is a book of its own); anything else as before. One
     * import at a time, then one outcome: a single book opens, several are counted.
     */
    fun import(context: Context, uris: List<Uri>, mimeType: String?) {
        val appContext = context.applicationContext
        val files = uris.map { uri ->
            PlatformFile(uri) to (runCatching { PlatformFile(uri).name }.getOrNull() ?: uri.lastPathSegment.orEmpty())
        }
        val (audio, others) = files.partition { (_, name) -> isAudioFileName(name) || (mimeType?.startsWith("audio/") == true && name.substringAfterLast('.', "").isEmpty()) }
        scope.launch {
            val added = mutableListOf<Pair<String, String>>()
            if (audio.isNotEmpty()) added += importAudio(appContext, audio.map { it.first }, audio.first().second)
            others.forEach { (file, name) -> importBook(appContext, file, name, mimeType)?.let { added += it } }
            when (val next = incomingNextStep(added)) {
                is IncomingNext.Open -> deepLinkHandler.handleDeepLinkWhenObserved(
                    DeepLinkUriBuilder.buildReaderUri(LOCAL_SERVER_ID, next.bookId, next.bookType),
                )
                is IncomingNext.Added -> appContext.toast(getString(StringRes.books_import_summary_added, next.count))
                IncomingNext.Nothing -> Unit
            }
        }
    }

    /** The text another app shared (a note, a selection, a web address), when no file came with it. */
    fun sharedTextOf(intent: Intent?): String? =
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() else null

    /**
     * Shared text becomes a book on the Read later shelf and opens in the reader. A web address is fetched first:
     * a page is cut to its article, a PDF or EPUB link imports as that file. An empty share says so.
     */
    fun importText(context: Context, text: String) {
        val appContext = context.applicationContext
        lastContext = appContext
        scope.launch {
            val link = ReadAnything.linkIn(text)
            val shown = link ?: text.trim().take(40)
            val document = if (link == null) {
                ReadAnything.documentFromText(text) ?: return@launch appContext.toast(getString(StringRes.read_text_empty))
            } else {
                when (val fetched = whileImporting(link) { linkFetcher.fetch(link) }) {
                    is LinkFetch.Fetched -> fetched.document
                    is LinkFetch.Failed -> return@launch appContext.toast(
                        getString(if (fetched.status == 404 || fetched.status == 410) StringRes.read_link_missing else StringRes.read_link_failed),
                    )
                    LinkFetch.NoText -> return@launch appContext.toast(getString(StringRes.read_link_no_text))
                    LinkFetch.UnsupportedType -> return@launch appContext.toast(getString(StringRes.read_link_unsupported_type))
                    LinkFetch.TooLarge -> return@launch appContext.toast(getString(StringRes.books_import_failure_too_large))
                }
            }
            whileImporting(shown) { readAnything.import(document.fileName, document.bytes, getString(StringRes.read_later_shelf)) }
                .onSuccess { imported -> openImported(imported) }
                .onFailure { error ->
                    appContext.toast(importRefusalMessage(error)?.let { getString(it) } ?: getString(StringRes.web_drop_failed, document.fileName))
                }
        }
    }

    private suspend fun openImported(imported: com.retro99.books.domain.ImportedBookFile) {
        analytics.logEvent(com.retro99.analytics.api.BookAnalyticsEvent.BookImported(bookUuid = imported.libraryBookId))
        autoBackup.onBookImported(imported.libraryBookId, imported.mediaType)
        deepLinkHandler.handleDeepLinkWhenObserved(
            DeepLinkUriBuilder.buildReaderUri(LOCAL_SERVER_ID, imported.libraryBookId, BookType.EBOOK.value),
        )
    }

    /** Every book the audio files made (an M4B each); a failure is told here. */
    private suspend fun importAudio(appContext: Context, files: List<PlatformFile>, name: String): List<Pair<String, String>> {
        val outcomes = whileImporting(name) { audiobookImport.import(audiobookImport.planPickedFiles(files)) { } }
        outcomes.filterIsInstance<AudiobookImportOutcome.Failed>().forEach { failed ->
            appContext.toast(getString(if (failed.noSpace) StringRes.books_audio_import_no_space else StringRes.books_audio_import_failed))
        }
        outcomes.filterIsInstance<AudiobookImportOutcome.Added>().forEach { added ->
            analytics.logEvent(com.retro99.analytics.api.BookAnalyticsEvent.BookImported(bookUuid = added.libraryBookId))
        }
        return outcomes.mapNotNull { outcome ->
            val id = (outcome as? AudiobookImportOutcome.Added)?.libraryBookId ?: (outcome as? AudiobookImportOutcome.AlreadyOnShelf)?.libraryBookId
            id?.let { it to BookType.AUDIOBOOK.value }
        }
    }

    private suspend fun importBook(appContext: Context, file: PlatformFile, name: String, mimeType: String?): Pair<String, String>? {
        // The filters also take application/octet-stream, which many apps send for any download.
        if (!isReadableFile(name, mimeType)) {
            appContext.toast(getString(StringRes.web_drop_not_epub, readableKindsLabelNow(), name))
            return null
        }
        var result: Pair<String, String>? = null
        whileImporting(name) { importEpub(file) }
            .onSuccess { imported ->
                // A book that needs the upload-rights question stays on this device only:
                // only the library screen can ask it.
                analytics.logEvent(com.retro99.analytics.api.BookAnalyticsEvent.BookImported(bookUuid = imported.libraryBookId))
                autoBackup.onBookImported(imported.libraryBookId, imported.mediaType)
                result = imported.libraryBookId to BookType.EBOOK.value
            }
            .onFailure { error ->
                appContext.toast(importRefusalMessage(error)?.let { getString(it) } ?: getString(StringRes.web_drop_failed, name))
            }
        return result
    }

    private fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}

/**
 * Only content:// from another app is imported. A file:// URI would let any app make Parrot read its own private
 * files (file:///data/data/<parrot>/...), and Parrot's own provider's URIs lead into its data folder.
 */
internal fun acceptIncomingUri(scheme: String?, authority: String?, ownPackage: String): Boolean {
    if (!scheme.equals("content", ignoreCase = true) || authority.isNullOrEmpty()) return false
    // "<userId>@authority" is ContentResolver's cross-user form and would reach our own provider: no userinfo at all.
    if ('@' in authority) return false
    // Compare the host as the resolver does: no port, no trailing dot, any case.
    val host = authority.substringBefore(':').trimEnd('.').lowercase()
    val own = ownPackage.lowercase()
    return host.isNotEmpty() && host != own && !host.startsWith("$own.")
}

/** What follows a share or open-with once every file has been tried. */
internal sealed interface IncomingNext {
    data class Open(val bookId: String, val bookType: String) : IncomingNext
    data class Added(val count: Int) : IncomingNext
    data object Nothing : IncomingNext
}

/** One book added is opened; several are only counted (which one would be the right one to open?). */
internal fun incomingNextStep(added: List<Pair<String, String>>): IncomingNext = when (added.size) {
    0 -> IncomingNext.Nothing
    1 -> IncomingNext.Open(added.single().first, added.single().second)
    else -> IncomingNext.Added(added.size)
}
