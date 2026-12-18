package com.retro99.base.ui.translate

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Google ML Kit on-device Translation: about 30 MB per language, fetched on first use, then offline. */
class MlKitSentenceTranslator : SentenceTranslator {
    private val models by lazy { RemoteModelManager.getInstance() } // lazy: ML Kit is not initialised in plain JVM tests
    private val clients = HashMap<String, Translator>()

    override val available = true

    private fun tag(language: String): String? = TranslateLanguage.fromLanguageTag(language.substringBefore('-').lowercase())

    override fun supports(language: String) = tag(language) != null

    override fun modelSizeMb(language: String): Int? = if (language.substringBefore('-').equals("en", true)) 0 else MODEL_MB

    override suspend fun downloaded(): Set<String> =
        models.getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language }.toSet() - "en"

    override suspend fun download(language: String): TranslationFailure? {
        val tag = tag(language) ?: return TranslationFailure.Unsupported
        return try {
            // A started ML Kit download cannot be cancelled; cancelling the coroutine only stops waiting for it.
            models.download(TranslateRemoteModel.Builder(tag).build(), DownloadConditions.Builder().build()).await()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mlKitFailure(e)
        }
    }

    override suspend fun delete(language: String) {
        val tag = tag(language) ?: return
        try {
            models.deleteDownloadedModel(TranslateRemoteModel.Builder(tag).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Nothing to delete or it would not go: the list read afterwards tells the person what is left.
        }
        synchronized(clients) { clients.keys.filter { it.startsWith("$tag>") || it.endsWith(">$tag") }.forEach { clients.remove(it)?.close() } }
    }

    override suspend fun translate(text: String, from: String, to: String): TranslationResult {
        val source = tag(from) ?: return TranslationResult.Failure(TranslationFailure.Unsupported)
        val target = tag(to) ?: return TranslationResult.Failure(TranslationFailure.Unsupported)
        if (source == target) return TranslationResult.Text(text)
        val have = downloaded()
        if (modelsFor(source, target).any { it !in have }) return TranslationResult.Failure(TranslationFailure.ModelMissing)
        val client = synchronized(clients) {
            clients.getOrPut("$source>$target") {
                Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build())
            }
        }
        return try {
            TranslationResult.Text(client.translate(text).await())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TranslationResult.Failure(TranslationFailure.Failed)
        }
    }

    // The first translate loads the model into the engine (seconds); a one-character one does that ahead of the first sentence.
    override suspend fun warmUp(from: String, to: String) {
        translate(".", from, to)
    }

    override fun close() = synchronized(clients) {
        clients.values.forEach { it.close() }
        clients.clear()
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }

    private companion object {
        /** ML Kit documents "around 30 MB" per language. */
        const val MODEL_MB = 30
    }
}
