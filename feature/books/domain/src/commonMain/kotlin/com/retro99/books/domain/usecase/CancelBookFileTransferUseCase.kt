package com.retro99.books.domain.usecase

import com.retro99.books.domain.BookFileTransferManager
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single
class CancelBookFileTransferUseCase(
    @Provided private val transferManager: BookFileTransferManager,
) {
    suspend operator fun invoke(transferId: String) = transferManager.cancelTransfer(transferId)
}
