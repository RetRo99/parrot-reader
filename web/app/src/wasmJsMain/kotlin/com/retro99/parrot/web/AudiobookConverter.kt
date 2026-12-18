@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import com.retro99.base.ownvoice.mergeShortSentences
import com.retro99.base.ownvoice.splitSentences
import com.retro99.epub.implementation.LocalEpubChapters
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.WebKokoroVoice
import com.retro99.reader.ui.tts.WebNeuralVoice
import com.retro99.reader.ui.tts.WebSupertonicTermsStore
import com.retro99.reader.ui.tts.WebSupertonicVoice
import com.retro99.reader.ui.tts.WebVoiceDownload
import com.retro99.reader.ui.tts.closeWebNeuralModel
import kotlin.js.Promise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.promise
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put

internal fun isAudiobookConverter(): Boolean =
    js("document.querySelector('[data-audiobook-converter]') !== null")

private fun publishConverter(
    voices: String,
    openBook: (JsAny) -> Promise<JsString>,
    chapter: (Int) -> Promise<JsString>,
    prepare: (String, (Int) -> Unit) -> Promise<JsString>,
    synthesize: (String, String) -> Promise<JsString>,
    cancel: () -> Promise<JsAny?>,
    needsTerms: (String) -> Boolean,
    acceptTerms: () -> Unit,
): Unit = js("globalThis.parrotAudiobookReady({ voices: JSON.parse(voices), openBook, chapter, prepare, synthesize, cancel, needsTerms, acceptTerms })")

internal fun startAudiobookConverter() {
    installAudiobookRuntime()
    val scope = MainScope()
    val kokoro = WebKokoroVoice()
    val supertonic = WebSupertonicVoice()
    val terms = WebSupertonicTermsStore()
    val voiceModels: Map<String, WebNeuralVoice> =
        kokoro.voices.associate { it.id to kokoro } + supertonic.voices.associate { it.id to supertonic }
    fun needsTerms(voice: String) = voiceModels[voice] === supertonic && !terms.hasAcceptedCurrentTerms()
    var book: LocalEpubChapters? = null
    var voiceJob = SupervisorJob(scope.coroutineContext[Job])
    fun voiceScope() = CoroutineScope(scope.coroutineContext + voiceJob)
    publishConverter(
        voices = buildJsonArray {
            (kokoro.voices + supertonic.voices).forEach { voice -> add(buildJsonObject {
                put("id", voice.id)
                put("name", voice.name)
            }) }
        }.toString(),
        openBook = { file -> scope.promise {
            book = null
            try {
                val chapters = LocalEpubChapters.open(file)
                book = chapters
                buildJsonArray { chapters.labels.forEach { add(it) } }.toString().toJsString()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: LocalEpubChapters.ProtectedEpub) {
                "protected".toJsString()
            } catch (_: Exception) {
                "invalid".toJsString()
            }
        } },
        chapter = { index -> scope.promise {
            val text = book?.read(index).orEmpty()
            val sentences = text.lineSequence().flatMap { splitSentences(it).asSequence() }.toList()
            buildJsonArray {
                mergeShortSentences(sentences).filter { it.any(Char::isLetterOrDigit) }.forEach { sentence ->
                    // Bound each request so one unpunctuated paragraph cannot hold up progress.
                    var from = 0
                    while (sentence.length - from > 280) {
                        val limit = from + 280
                        val end = sentence.lastIndexOf(' ', limit).takeIf { it > from }
                            ?: if (sentence[limit].isLowSurrogate()) limit - 1 else limit
                        add(sentence.substring(from, end))
                        from = end
                        if (sentence[from] == ' ') from++
                    }
                    add(sentence.substring(from))
                }
            }.toString().toJsString()
        } },
        prepare = { voice, progress -> voiceScope().promise {
            val model = voiceModels[voice] ?: return@promise "Choose a voice to continue.".toJsString()
            if (needsTerms(voice)) return@promise "Accept the Supertonic terms to use this voice.".toJsString()
            if (model.isLoaded) return@promise "".toJsString()
            if (model.offer()?.isDownloaded != true) {
                when (model.download { update ->
                    progress((update as? TtsPreparationProgress.Downloading)?.percentage ?: -1)
                }) {
                    WebVoiceDownload.DONE -> Unit
                    WebVoiceDownload.NO_SPACE -> return@promise "Free some browser storage and try again.".toJsString()
                    WebVoiceDownload.FAILED -> return@promise "The voice couldn’t download. Check your connection and try again.".toJsString()
                }
            }
            progress(-1)
            (if (model.load()) "" else "The voice couldn’t start. Try again in a recent browser.").toJsString()
        } },
        synthesize = { words, voice -> voiceScope().promise {
            voiceModels[voice]?.synthesize(words, voice, rate = 1f, language = null).orEmpty().toJsString()
        } },
        needsTerms = ::needsTerms,
        acceptTerms = terms::acceptCurrentTerms,
        cancel = { scope.promise {
            voiceJob.cancelAndJoin()
            closeWebNeuralModel()
            voiceJob = SupervisorJob(scope.coroutineContext[Job])
            null
        } },
    )
}
