package com.retro99.books.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.retro99.base.nowMillis
import com.retro99.base.ui.compose.relativeTimeText
import com.retro99.books.domain.model.BookKind
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncAccounts
import com.retro99.server.api.KosyncProblem
import com.retro99.server.api.KosyncPulled
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import resources.translations.kosync_book_checked
import resources.translations.kosync_book_no_file
import resources.translations.kosync_book_not_synced
import resources.translations.kosync_book_off
import resources.translations.kosync_book_still_checking
import resources.translations.kosync_book_pull
import resources.translations.kosync_book_title
import resources.translations.kosync_book_trouble
import resources.translations.kosync_last_synced
import resources.translations.kosync_nothing_sent

/** The row is for an EPUB or a PDF with a KOReader sync account; comics and audiobook-only books have no KOReader document. */
internal fun kosyncRowShown(account: KosyncAccount?, hasEbook: Boolean, kind: BookKind, syncsBook: Boolean = true): Boolean =
    account != null && hasEbook && syncsBook && (kind == BookKind.EPUB || kind == BookKind.PDF)

internal fun kosyncPullOffered(account: KosyncAccount?): Boolean = account != null && account.autoSync

internal sealed interface KosyncBookStatus {
    data object AutoSyncOff : KosyncBookStatus
    data class Trouble(val problem: KosyncProblem) : KosyncBookStatus
    data object Checked : KosyncBookStatus
    data object NoFile : KosyncBookStatus
    data object StillChecking : KosyncBookStatus
    data object NotSynced : KosyncBookStatus
    data class LastSynced(val atMillis: Long) : KosyncBookStatus
    data object NothingSentYet : KosyncBookStatus
}

/** What the row says: what a pull just found, else why nothing moves, else when it last did. */
internal fun kosyncBookStatus(account: KosyncAccount?, pulled: KosyncPulled?): KosyncBookStatus? {
    if (account == null) return null
    if (!account.autoSync) return KosyncBookStatus.AutoSyncOff
    return when (pulled) {
        KosyncPulled.Checked -> KosyncBookStatus.Checked
        KosyncPulled.NoFile -> KosyncBookStatus.NoFile
        KosyncPulled.StillChecking -> KosyncBookStatus.StillChecking
        KosyncPulled.NotSynced -> KosyncBookStatus.NotSynced
        is KosyncPulled.Trouble -> KosyncBookStatus.Trouble(pulled.problem)
        KosyncPulled.Off, null -> account.trouble?.let { KosyncBookStatus.Trouble(it) }
            ?: account.lastExchangeAt?.let { KosyncBookStatus.LastSynced(it) }
            ?: KosyncBookStatus.NothingSentYet
    }
}

/** The book page's KOReader sync row: sync state in a line, and Pull now. Nothing for a book KOReader cannot hold. */
@Composable
internal fun BookDetailKosyncRow(accounts: KosyncAccounts, bookUuid: String, hasEbook: Boolean, kind: BookKind) {
    val account by remember(accounts) { accounts.observeAccount() }.collectAsState(null)
    val syncsBook by produceState(true, bookUuid) { value = accounts.syncsBook(bookUuid) }
    if (!kosyncRowShown(account, hasEbook, kind, syncsBook)) return
    var pulled by remember(bookUuid) { mutableStateOf<KosyncPulled?>(null) }
    var pulling by remember(bookUuid) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val line = when (val status = kosyncBookStatus(account, pulled)) {
        null -> null
        KosyncBookStatus.AutoSyncOff -> stringResource(StringRes.kosync_book_off)
        is KosyncBookStatus.Trouble -> stringResource(StringRes.kosync_book_trouble)
        KosyncBookStatus.Checked -> stringResource(StringRes.kosync_book_checked)
        KosyncBookStatus.NoFile -> stringResource(StringRes.kosync_book_no_file)
        KosyncBookStatus.StillChecking -> stringResource(StringRes.kosync_book_still_checking)
        KosyncBookStatus.NotSynced -> stringResource(StringRes.kosync_book_not_synced)
        is KosyncBookStatus.LastSynced -> stringResource(StringRes.kosync_last_synced, relativeTimeText(status.atMillis, nowMillis()))
        KosyncBookStatus.NothingSentYet -> stringResource(StringRes.kosync_nothing_sent)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BookDetailSavedRow(line, onClick = null, title = stringResource(StringRes.kosync_book_title), icon = Icons.Outlined.Sync, showChevron = false)
        if (kosyncPullOffered(account)) {
            DetailButton(
                stringResource(StringRes.kosync_book_pull),
                onClick = {
                    pulling = true
                    scope.launch {
                        pulled = accounts.pullNow(bookUuid)
                        pulling = false
                    }
                },
                enabled = !pulling,
                loading = pulling,
                neutral = true,
            )
        }
    }
}
