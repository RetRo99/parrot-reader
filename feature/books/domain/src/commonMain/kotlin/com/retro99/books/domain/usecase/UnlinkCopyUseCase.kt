package com.retro99.books.domain.usecase

import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BookLinksRepository
import com.retro99.books.domain.model.links.CopyKey
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Takes a copy out of its link so it shows as a separate book: "Not the same book" also blocks
 * the pair from future suggestions; "Unlink" and Undo don't.
 */
@Factory
class UnlinkCopyUseCase(
    @Provided private val bookLinksRepository: BookLinksRepository,
) {
    suspend operator fun invoke(copy: CopyKey, blockSuggestions: Boolean = true): CompletableResult =
        bookLinksRepository.unlink(copy, blockSuggestions)
}
