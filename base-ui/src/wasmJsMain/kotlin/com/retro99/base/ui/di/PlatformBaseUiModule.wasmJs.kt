@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)

package com.retro99.base.ui.di

import com.retro99.base.ui.lookup.TextHandoff
import com.retro99.base.ui.lookup.WebTextHandoff
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.base.ui.translate.BrowserSentenceTranslator
import com.retro99.base.ui.translate.SentenceTranslator
import kotlin.io.encoding.Base64
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
actual class PlatformBaseUiModule {
    // The browser's share sheet where it exists and takes the content, otherwise the clipboard for
    // text and a download for a file (shell.js). Nothing is thrown into shared code.
    @Single
    fun provideTextHandoff(): TextHandoff = WebTextHandoff()

    // The browser's Translator API where it exists; the controls stay hidden where it does not (Firefox, Safari, older Chrome).
    @Single
    fun provideSentenceTranslator(): SentenceTranslator = BrowserSentenceTranslator()

    @Single
    fun provideFileSharer(): FileSharer = object : FileSharer {
        // On web a file's "path" is an address the page can fetch.
        override fun shareFile(filePath: String, mimeType: String, title: String?) = jsShareFile(filePath, mimeType, title)
        override fun shareText(text: String, title: String?) = jsShareText(text, title)
        override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) =
            jsShareTextAsFile(fileName, text, mimeType, title)
        override fun saveTextAsFile(fileName: String, text: String, mimeType: String, title: String?) =
            jsSaveTextAsFile(fileName, text, mimeType)
        override suspend fun saveImage(fileName: String, png: ByteArray) = jsSaveImage(fileName, Base64.encode(png))
        override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) =
            jsShareImage(fileName, Base64.encode(png), text, title)
        override val canShareFiles: Boolean get() = jsCanShareFiles()
    }
}

private fun jsCanShareFiles(): Boolean = js("globalThis.parrotShell.canShareFiles()")
private fun jsSaveImage(name: String, base64: String) {
    js("globalThis.parrotShell.saveImage(name, base64)")
}
private fun jsShareImage(name: String, base64: String, text: String, title: String?) {
    js("globalThis.parrotShell.shareImage(name, base64, text, title)")
}

private fun jsShareFile(address: String, type: String, title: String?) {
    js("globalThis.parrotShell.shareFile(address, type, title)")
}
private fun jsShareText(text: String, title: String?) {
    js("globalThis.parrotShell.shareText(text, title)")
}
private fun jsShareTextAsFile(name: String, text: String, type: String, title: String?) {
    js("globalThis.parrotShell.shareTextAsFile(name, text, type, title)")
}
private fun jsSaveTextAsFile(name: String, text: String, type: String) {
    js("globalThis.parrotShell.saveTextAsFile(name, text, type)")
}
