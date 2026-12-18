package com.retro99.books.ui.detail

import com.retro99.base.result.AppError
import com.retro99.server.dropbox.DropboxException
import com.retro99.server.dropbox.DropboxFileProblem
import kotlin.test.Test
import kotlin.test.assertEquals

class DropboxBookNoticeTest {
    private fun notice(error: AppError) = dropboxNoticeFor(error)

    @Test
    fun `a protected file is named as protected`() =
        assertEquals(DropboxBookNotice.Protected, notice(AppError.UnknownError(DropboxFileProblem(DropboxFileProblem.Kind.Protected))))

    @Test
    fun `a damaged file is named as damaged`() =
        assertEquals(DropboxBookNotice.Damaged, notice(AppError.UnknownError(DropboxFileProblem(DropboxFileProblem.Kind.Broken))))

    @Test
    fun `no connection is offline`() =
        assertEquals(DropboxBookNotice.Offline, notice(AppError.NetworkError(DropboxException.Network(), isConnectivity = true)))

    @Test
    fun `a dropped connection is a stopped download`() =
        assertEquals(DropboxBookNotice.Stopped, notice(AppError.NetworkError(DropboxException.Network())))

    @Test
    fun `an expired sign-in asks to reconnect`() {
        assertEquals(DropboxBookNotice.Reconnect, notice(AppError.ApiError(401)))
        assertEquals(DropboxBookNotice.Reconnect, notice(AppError.AuthError("expired")))
    }

    @Test
    fun `a file Dropbox no longer has is vanished`() =
        assertEquals(DropboxBookNotice.Vanished, notice(AppError.ApiError(409)))
}
