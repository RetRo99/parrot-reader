package com.retro99.reader.ui.align

import com.retro99.reader.ui.tts.TtsModelDirectory
import com.retro99.reader.ui.tts.followingOnlyTrustedRedirects
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import okio.Path
import org.koin.core.annotation.Single

/** Hosts the speech model may be downloaded from or redirected to: Hugging Face and its CDN. */
internal fun isHuggingFaceHost(host: String): Boolean = host.lowercase().let {
    it == "huggingface.co" || it.endsWith(".huggingface.co") || it == "hf.co" || it.endsWith(".hf.co")
}

/** The speech model of the audiobook pairing, in the app's model folder (`align-models/`). */
@Single
class AlignModelManager(directory: TtsModelDirectory) {
    private val store by lazy {
        val client = HttpClient {
            followRedirects = false
            install(HttpTimeout) { connectTimeoutMillis = 30_000; socketTimeoutMillis = 60_000 }
        }.followingOnlyTrustedRedirects(::isHuggingFaceHost)
        AlignModelStore(directory.path / "align-models", client, directory::availableBytes)
    }

    fun filesIfPresent(): AlignModelFiles? = store.filesIfPresent()
    fun downloadBytesNeeded(): Long = store.downloadBytesNeeded()
    fun availableBytes(): Long = store.availableBytes()
    suspend fun ensure(onProgress: (Long, Long) -> Unit = { _, _ -> }): AlignModelFiles = store.ensure(onProgress)
    suspend fun delete() = store.delete()
}
