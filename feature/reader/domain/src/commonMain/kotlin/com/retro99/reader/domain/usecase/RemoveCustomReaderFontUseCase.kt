package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.onSuccess
import com.retro99.base.result.CompletableResult
import com.retro99.reader.domain.ReaderFontImportManager
import com.retro99.reader.domain.ReaderSettingsRepository
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** Takes an added font off the list, then deletes its file. */
@Factory
class RemoveCustomReaderFontUseCase(
    @Provided private val readerFontImportManager: ReaderFontImportManager,
    @Provided private val readerSettingsRepository: ReaderSettingsRepository,
) {
    suspend operator fun invoke(cssFamily: String): CompletableResult {
        val fonts = readerSettingsRepository.getCustomFonts().first()
        val font = fonts.firstOrNull { it.cssFamily == cssFamily } ?: return Ok(Unit)
        return readerSettingsRepository.saveCustomFonts(fonts - font)
            .onSuccess { readerFontImportManager.removeFont(font) }
    }
}
