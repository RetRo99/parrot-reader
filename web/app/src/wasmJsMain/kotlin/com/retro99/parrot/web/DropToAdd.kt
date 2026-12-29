@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.michaelbull.result.onErr
import com.github.michaelbull.result.onOk
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.deeplink.DeepLinkUriBuilder
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.AutoBackupCoordinator
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.usecase.ImportEpubUseCase
import com.retro99.books.ui.model.importRefusalMessage
import com.retro99.books.ui.model.isReadableFileName
import com.retro99.books.ui.model.readableKindsLabel
import com.retro99.books.ui.model.readableKindsLabelNow
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.home.ui.deeplink.DeepLinkHandler
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.WebFile
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.general_close
import resources.translations.web_drop_added
import resources.translations.web_drop_already
import resources.translations.web_drop_adding
import resources.translations.web_drop_failed
import resources.translations.web_drop_hint
import resources.translations.web_drop_not_epub
import resources.translations.web_drop_to_add
import com.retro99.base.ui.compose.clipFill

/**
 * Book files (EPUB, PDF, comics: what the web reader opens) dropped anywhere on the window are added to the library: the panel while files are
 * dragged over, then a card with the progress and the result. Each book goes the way the library's
 * Add goes (BooksListViewModel.importBook): the same import, then "Add new books automatically".
 * Place over the app, filling the window.
 */
@Composable
fun DropToAdd(modifier: Modifier = Modifier) {
    val importEpub: ImportEpubUseCase = koinInject()
    val autoBackup: AutoBackupCoordinator = koinInject()
    val analytics: com.retro99.analytics.api.Analytics = koinInject()
    val library: LibraryBooksDatabase = koinInject()
    val deepLinks: DeepLinkHandler = koinInject()
    val scope = rememberCoroutineScope()
    var dragged by remember { mutableIntStateOf(0) }
    val drops = remember {
        DroppedBooks(scope, importEpub, autoBackup, analytics, library, deepLinks).also { drops ->
            watchDrops(over = { dragged = it }, gone = { dragged = 0 }, dropped = { files -> drops.add(files.toList().map { PlatformFile(WebFile.FileWrapper(it)) }) })
        }
    }
    // "Open with" Parrot: the same import as a drop, then the book opens as on Android. Only while
    // this is on screen: the front page has none, and an import started there would be cancelled.
    DisposableEffect(drops) {
        watchLaunches { files -> drops.add(files.toList().map { PlatformFile(WebFile.FileWrapper(it)) }, open = true) }
        onDispose { stopLaunches() }
    }
    Box(modifier.fillMaxSize()) {
        // Above a phone's bottom bar.
        DropCard(drops, Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 96.dp))
        if (dragged > 0) DropPanel(dragged)
    }
}

/** One line of the result; [problem] for a file that was not added. */
private data class ResultLine(val text: String, val problem: Boolean)

/** Adds dropped files one after another; files dropped meanwhile join the same run. */
private class DroppedBooks(
    private val scope: CoroutineScope,
    private val importEpub: ImportEpubUseCase,
    private val autoBackup: AutoBackupCoordinator,
    private val analytics: com.retro99.analytics.api.Analytics,
    private val library: LibraryBooksDatabase,
    private val deepLinks: DeepLinkHandler,
) {
    private val waiting = ArrayDeque<PlatformFile>()
    private var work: Job? = null
    private var added = 0
    private val onShelf = mutableSetOf<String>()
    private val already = mutableListOf<String>()
    private val notEpub = mutableListOf<String>()
    private val refused = mutableListOf<String>()
    private val failed = mutableListOf<String>()
    private val toOpen = mutableSetOf<PlatformFile>()
    private var opening: String? = null

    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var adding by mutableStateOf<String?>(null)
    var result by mutableStateOf<List<ResultLine>?>(null)

    /** [open]: the reader opens the last of these books once it is added (or found on the shelf). */
    fun add(files: List<PlatformFile>, open: Boolean = false) {
        if (work?.isActive != true) clear()
        val (books, others) = files.partition { isReadableFileName(it.name) }
        if (open) toOpen += books
        notEpub += others.map { it.name }
        waiting += books
        total += books.size
        if (work?.isActive == true) return
        work = scope.launch {
            // The import answers with the shelf's own copy for a book it already has.
            onShelf += runCatching { library.observeLibraryBooks().first() }.getOrDefault(emptyList())
                .filter { it.deletedAt == null }.map { it.libraryBookId }
            while (waiting.isNotEmpty()) {
                val book = waiting.removeFirst()
                adding = getString(StringRes.web_drop_adding, book.name, done + 1, total)
                importEpub(book)
                    .onOk { imported ->
                        if (book in toOpen) opening = imported.libraryBookId
                        if (!onShelf.add(imported.libraryBookId)) {
                            already += book.name
                            return@onOk
                        }
                        added++
                        analytics.logEvent(com.retro99.analytics.api.BookAnalyticsEvent.BookImported(bookUuid = imported.libraryBookId))
                        autoBackup.onBookImported(imported.libraryBookId, imported.mediaType)
                    }
                    .onErr { error ->
                        val refusal = importRefusalMessage(error)
                        if (refusal == null) failed += book.name else refused += "${getString(refusal)}: ${book.name}"
                    }
                done++
            }
            adding = null
            val lines = listOfNotNull(
                ResultLine(getPluralString(PluralRes.web_drop_added, added, added), problem = false).takeIf { added > 0 },
                ResultLine(getString(StringRes.web_drop_already, already.joinToString(", ")), problem = false).takeIf { already.isNotEmpty() },
                ResultLine(getString(StringRes.web_drop_failed, failed.joinToString(", ")), problem = true).takeIf { failed.isNotEmpty() },
                ResultLine(getString(StringRes.web_drop_not_epub, readableKindsLabelNow(), notEpub.joinToString(", ")), problem = true).takeIf { notEpub.isNotEmpty() },
            ) + refused.map { ResultLine(it, problem = true) }
            result = lines
            opening?.let { id ->
                deepLinks.handleDeepLinkWhenObserved(DeepLinkUriBuilder.buildReaderUri(LOCAL_SERVER_ID, id, BookType.EBOOK.value))
            }
            announce(lines.joinToString(" ") { it.text }, urgent = lines.any { it.problem })
        }
    }

    fun clear() {
        added = 0
        done = 0
        total = 0
        onShelf.clear()
        already.clear()
        notEpub.clear()
        refused.clear()
        failed.clear()
        toOpen.clear()
        opening = null
        result = null
    }
}

/** Shown only while files are dragged over the window: the browser hides their names until the drop. */
@Composable
private fun DropPanel(count: Int) {
    val colors = Ember.colors
    Box(
        Modifier
            .fillMaxSize()
            .background(colors.bg.copy(alpha = 0.88f))
            .padding(24.dp)
            .drawBehind {
                drawRoundRect(
                    color = colors.accent,
                    cornerRadius = CornerRadius(24.dp.toPx()),
                    style = Stroke(width = 3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 9.dp.toPx()))),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(120.dp).clipFill(colors.navActive, RoundedCornerShape(32.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.FileDownload, contentDescription = null, tint = readableOnNavActive(colors, colors.accent), modifier = Modifier.size(56.dp))
            }
            Text(
                pluralStringResource(PluralRes.web_drop_to_add, count, count),
                style = Ember.type.screenTitle,
                color = colors.ink,
                textAlign = TextAlign.Center,
            )
            Text(stringResource(StringRes.web_drop_hint, readableKindsLabel()), style = Ember.type.meta, color = colors.ink2, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun DropCard(drops: DroppedBooks, modifier: Modifier) {
    val adding = drops.adding
    val result = drops.result
    // A plain result goes by itself; one with a file not added stays until closed.
    LaunchedEffect(result) {
        if (result != null && result.none { it.problem }) {
            delay(6_000)
            drops.result = null
        }
    }
    if (adding == null && result == null) return
    EmberCard(modifier.widthIn(max = 480.dp).fillMaxWidth()) {
        if (adding != null) {
            Text(adding, style = Ember.type.label, color = Ember.colors.ink)
            Spacer(Modifier.size(12.dp))
            EmberProgress(progress = drops.done.toFloat() / drops.total.coerceAtLeast(1), height = 6.dp, modifier = Modifier.fillMaxWidth())
        } else if (result != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    result.forEach { line ->
                        Text(line.text, style = Ember.type.label, color = if (line.problem) Ember.colors.error else Ember.colors.ink)
                    }
                }
                Spacer(Modifier.size(12.dp))
                EmberButton(stringResource(StringRes.general_close), onClick = drops::clear, style = EmberButtonStyle.Text, compact = true)
            }
        }
    }
}
