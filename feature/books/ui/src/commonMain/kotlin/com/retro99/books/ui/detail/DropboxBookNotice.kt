package com.retro99.books.ui.detail

import com.retro99.base.result.AppError
import com.retro99.server.dropbox.DropboxException
import com.retro99.server.dropbox.DropboxFileProblem
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import resources.translations.*

/** What the book page tells about a Dropbox book (design/DROPBOX_LIBRARY_DESIGN.md, "Book page"). */
enum class DropboxBookNotice(val title: StringResource, val body: StringResource) {
    Protected(StringRes.dropbox_cant_open_title, StringRes.dropbox_protected_body),
    Damaged(StringRes.dropbox_cant_open_title, StringRes.dropbox_damaged_body),
    Offline(StringRes.dropbox_book_offline_title, StringRes.dropbox_book_offline_body),
    Stopped(StringRes.dropbox_book_stopped_title, StringRes.dropbox_book_stopped_body),
    Reconnect(StringRes.dropbox_reconnect_title, StringRes.dropbox_book_reconnect_body),
    Vanished(StringRes.dropbox_book_vanished_title, StringRes.dropbox_book_vanished_body),
    Gone(StringRes.dropbox_book_gone_title, StringRes.dropbox_book_gone_body),
}

/** The notice for a failed download or update. */
fun dropboxNoticeFor(error: AppError): DropboxBookNotice = when (error) {
    is AppError.UnknownError -> when (val cause = error.throwable) {
        is DropboxFileProblem ->
            if (cause.kind == DropboxFileProblem.Kind.Protected) DropboxBookNotice.Protected else DropboxBookNotice.Damaged
        is DropboxException.ReconnectRequired -> DropboxBookNotice.Reconnect
        else -> DropboxBookNotice.Stopped
    }
    is AppError.NetworkError -> if (error.isConnectivity) DropboxBookNotice.Offline else DropboxBookNotice.Stopped
    is AppError.ApiError -> when (error.code) {
        401 -> DropboxBookNotice.Reconnect
        409 -> DropboxBookNotice.Vanished
        else -> DropboxBookNotice.Stopped
    }
    is AppError.AuthError -> DropboxBookNotice.Reconnect
    else -> DropboxBookNotice.Stopped
}
