@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.reader.domain.ReaderFontImportManager
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.WebFile
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.await
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise

private fun jsNewId(): String = js("crypto.randomUUID()")
private fun jsKeepFont(family: String, file: JsAny): Promise<JsString> =
    js("globalThis.parrotReaderFit.keepFont(family, file)")
private fun jsDropFont(family: String): Promise<JsAny?> = js("globalThis.parrotReaderFit.dropFont(family)")

// As AndroidReaderFontImportManager, with the browser's Cache Storage for the app's files folder:
// reader-fit.mjs keeps the file under its family name and gives it to the page from there.
@Single(binds = [ReaderFontImportManager::class])
class WebReaderFontImportManager : ReaderFontImportManager {
    override suspend fun importFont(platformFile: PlatformFile): AppResult<CustomReaderFontDomainModel> = try {
        val extension = platformFile.name.substringAfterLast('.', "").lowercase()
        if (extension !in SUPPORTED_EXTENSIONS) {
            Err(AppError.UnknownError(Throwable("Unsupported font file type: $extension")))
        } else {
            val file = (platformFile.webFile as? WebFile.FileWrapper)?.file ?: error("Not a file: $platformFile")
            val id = jsNewId()
            val displayName = platformFile.name.substringBeforeLast('.', platformFile.name).ifBlank { "Custom Font" }
            val family = "UserFont-${displayName.toSafeCssToken()}-$id"
            val path = jsKeepFont(family, file).await<JsString>().toString()
            Ok(CustomReaderFontDomainModel(id, displayName, family, path, platformFile.name))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Err(AppError.UnknownError(e))
    }

    override suspend fun removeFont(font: CustomReaderFontDomainModel) {
        jsDropFont(font.cssFamily).await<JsAny?>()
    }

    private fun String.toSafeCssToken(): String =
        lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").trim('-').ifBlank { "custom" }

    private companion object {
        val SUPPORTED_EXTENSIONS = setOf("ttf", "otf", "woff", "woff2")
    }
}
