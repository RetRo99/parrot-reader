package com.retro99.parrot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.github.michaelbull.result.fold
import com.github.michaelbull.result.onSuccess
import com.retro99.base.deeplink.DeepLinkUriBuilder
import com.retro99.base.result.AppResult
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.ImportEpubUseCase
import com.retro99.books.ui.components.ImportingBookDialog
import com.retro99.books.ui.model.importRefusalMessage
import com.retro99.books.ui.model.isReadableFile
import com.retro99.books.ui.model.readableKindsLabelNow
import com.retro99.home.ui.deeplink.DeepLinkHandler
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import resources.translations.general_ok
import resources.translations.web_drop_failed
import resources.translations.web_drop_not_epub

/**
 * "Open in Parrot" on the iPhone, what Android's IncomingBook does: ContentView.swift copies the
 * file Files or another app hands over into its own folder under tmp, and this runs the library's
 * Files-button import on the copy, then opens the book in the reader. The folder goes afterwards.
 */
object IncomingBookBridge {
    // Not a screen's scope: leaving the screen during a long import must not cancel it.
    private val scope = MainScope()
    private val importing = MutableStateFlow<List<String>>(emptyList())
    private val problem = MutableStateFlow<String?>(null)

    /** Imports the copy at [path], named [name] as the other app named it. */
    fun importBook(path: String, name: String) {
        ensureKoin()
        scope.launch {
            importing.update { it + name }
            val outcome = try {
                val koin = KoinPlatform.getKoin()
                runIncomingImport(
                    path = path,
                    name = name,
                    importFile = { koin.get<ImportEpubUseCase>()(PlatformFile(NSURL.fileURLWithPath(it))) },
                    onImported = { imported ->
                        koin.get<com.retro99.analytics.api.Analytics>()
                            .logEvent(com.retro99.analytics.api.BookAnalyticsEvent.BookImported(bookUuid = imported.libraryBookId))
                        koin.get<AutoBackupCoordinator>().onBookImported(imported.libraryBookId, imported.mediaType)
                        koin.get<DeepLinkHandler>().handleDeepLinkWhenObserved(
                            DeepLinkUriBuilder.buildReaderUri(LOCAL_SERVER_ID, imported.libraryBookId, BookType.EBOOK.value),
                        )
                    },
                    removeFolder = { removeFolder(it) },
                )
            } finally {
                importing.update { it - name }
            }
            showProblem(outcome, name)
        }
    }

    /** ContentView.swift could not copy the file: the same message as an import that fails. */
    fun reportCopyFailure(name: String) {
        scope.launch { showProblem(IncomingOutcome.Failed, name) }
    }

    private suspend fun showProblem(outcome: IncomingOutcome, name: String) {
        problem.value = when (outcome) {
            IncomingOutcome.Imported -> return
            IncomingOutcome.NotReadable -> getString(StringRes.web_drop_not_epub, readableKindsLabelNow(), name)
            is IncomingOutcome.Refused -> getString(outcome.message)
            IncomingOutcome.Failed -> getString(StringRes.web_drop_failed, name)
        }
    }

    /** The "Importing book…" dialog while an import runs, then what went wrong, if anything. */
    @Composable
    fun Overlay() {
        importing.collectAsState().value.lastOrNull()?.let { name -> ImportingBookDialog(name) }
        problem.collectAsState().value?.let { message ->
            val close = { problem.value = null }
            EmberDialog(
                onDismissRequest = close,
                title = message,
                actions = listOf(EmberDialogAction(stringResource(StringRes.general_ok), EmberDialogActionStyle.Main, onClick = close)),
            )
        }
    }
}

internal sealed interface IncomingOutcome {
    data object Imported : IncomingOutcome
    data object NotReadable : IncomingOutcome
    data class Refused(val message: StringResource) : IncomingOutcome
    data object Failed : IncomingOutcome
}

@OptIn(ExperimentalForeignApi::class)
private fun removeFolder(path: String) {
    NSFileManager.defaultManager.removeItemAtPath(path.substringBeforeLast('/'), error = null)
}

/** Routes the copy at [path] to [importFile] when its name is a readable kind; the copy's folder goes either way. */
internal suspend fun runIncomingImport(
    path: String,
    name: String,
    importFile: suspend (String) -> AppResult<ImportedBookFile>,
    onImported: suspend (ImportedBookFile) -> Unit,
    removeFolder: (String) -> Unit,
): IncomingOutcome = try {
    if (!isReadableFile(name, mimeType = null)) {
        IncomingOutcome.NotReadable
    } else {
        importFile(path)
            .onSuccess { onImported(it) }
            .fold(
                success = { IncomingOutcome.Imported },
                failure = { error -> importRefusalMessage(error)?.let(IncomingOutcome::Refused) ?: IncomingOutcome.Failed },
            )
    }
} finally {
    removeFolder(path)
}
