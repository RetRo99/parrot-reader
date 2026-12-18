package com.retro99.reader.ui.tts

import android.content.Context
import com.retro99.saved.ui.QuoteAudioClips
import com.retro99.saved.ui.QuoteClipAvailability
import com.retro99.saved.ui.QuoteClipReason
import com.retro99.saved.ui.QuoteClipRequest
import com.retro99.saved.ui.QuoteClipResult
import com.retro99.saved.ui.QuoteNarratorSpan
import com.retro99.saved.ui.QUOTE_CLIP_MAX_MS
import com.retro99.saved.ui.planClip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File

/** The longest clip, shared with the sheet's note. */
internal const val CAP_MS = QUOTE_CLIP_MAX_MS

/**
 * The quote's audio clip on Android. The narrator's own audio for the span when the book has it;
 * otherwise the sentences read by the book's voice, taken from the read-aloud store when
 * prepared (so nothing is synthesized twice) and made otherwise. Sentences join as
 * compressed AAC, whole, up to 60 seconds.
 */
@Single(binds = [QuoteAudioClips::class])
class AndroidQuoteAudioClips(
    @Provided context: Context,
    private val generator: TtsSentenceAudioSource,
    private val synthesizer: TtsSynthesizer,
    private val encoder: TtsPreparedAudioEncoder,
) : QuoteAudioClips {

    private val directory = File(context.filesDir, "quote-clips")

    override suspend fun availability(request: QuoteClipRequest): QuoteClipAvailability {
        if (request.narrators.isNotEmpty()) return QuoteClipAvailability.Available(narrator = true)
        if (request.text.isBlank()) return QuoteClipAvailability.Unavailable(QuoteClipReason.NotHere)
        return if (synthesizer.awaitReady(2_000L)) QuoteClipAvailability.Available(narrator = false)
        else QuoteClipAvailability.Unavailable(QuoteClipReason.NoVoice)
    }

    override fun cleanUp(keepNewerThanMs: Long) {
        deleteStaleClips(directory, System.currentTimeMillis(), keepNewerThanMs)
    }

    override suspend fun render(request: QuoteClipRequest, onProgress: (done: Int, total: Int) -> Unit): QuoteClipResult = withContext(Dispatchers.IO) {
        val temporary = mutableListOf<File>()
        try {
            directory.mkdirs()
            deleteStaleClips(directory, System.currentTimeMillis(), KEEP_CLIP_MS)
            val output = File(directory, clipFileName(request.fileBase))
            val capUs = CAP_MS * 1_000
            val (segments, limited) = if (request.narrators.isNotEmpty()) narratorSegments(request.narrators) else voiceSegments(request, temporary, onProgress)
            if (segments.isEmpty()) return@withContext QuoteClipResult.Failed
            val durationUs = AacSplicer.splice(segments, output, capUs) ?: return@withContext QuoteClipResult.Failed
            QuoteClipResult.Ready(output.absolutePath, durationUs / 1_000, limited)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            QuoteClipResult.Failed
        } finally {
            temporary.forEach { it.delete() }
        }
    }

    private suspend fun voiceSegments(request: QuoteClipRequest, temporary: MutableList<File>, onProgress: (Int, Int) -> Unit): Pair<List<AacSegment>, Boolean> =
        QuoteVoiceClip(generator, encoder, directory).segments(request, temporary, onProgress).let { it.segments to it.limited }
}

/** A clip this young may still be on its way to the app the person chose; older ones are deleted. */
internal const val KEEP_CLIP_MS = 10 * 60_000L

/** Deletes the files in [directory] last changed at least [keepNewerThanMs] before [nowMs]; how many went. */
internal fun deleteStaleClips(directory: File, nowMs: Long, keepNewerThanMs: Long): Int =
    directory.listFiles().orEmpty().count { it.isFile && nowMs - it.lastModified() >= keepNewerThanMs && it.delete() }

/**
 * The narrator's own audio for a passage: one stretch per chapter file, in order (a selection can run across
 * chapters). Nothing at all when any stretch is empty or its file is missing, so a clip never has a gap.
 * Limited when the stretches together run past [capMs].
 */
internal fun narratorSegments(
    spans: List<QuoteNarratorSpan>,
    capMs: Long = CAP_MS,
    exists: (String) -> Boolean = { File(it).isFile },
): Pair<List<AacSegment>, Boolean> {
    if (spans.isEmpty() || spans.any { it.toMs - it.fromMs <= 0 || !exists(it.audioPath) }) return emptyList<AacSegment>() to false
    val segments = spans.map { AacSegment(it.audioPath, it.fromMs * 1_000, it.toMs * 1_000) }
    return segments to (spans.sumOf { it.toMs - it.fromMs } > capMs)
}

/** "Pride and Prejudice quote.m4a": the book's name shows in the share sheet; nothing a file system refuses. */
internal fun clipFileName(base: String?): String =
    (base?.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")?.replace(Regex("\\s+"), " ")
        ?.trim { it == '.' || it.isWhitespace() }?.take(80)?.trim()?.ifBlank { null } ?: "quote") + ".m4a"

internal class QuoteClipSegments(val segments: List<AacSegment>, val limited: Boolean) {
    companion object { val None = QuoteClipSegments(emptyList(), false) }
}

/**
 * Which stretches of audio make up the voice clip: each sentence's prepared or cached audio, made
 * when missing, until the 60 second cap is reached. A sentence after the cap is never made.
 */
internal class QuoteVoiceClip(
    private val source: TtsSentenceAudioSource,
    private val encoder: TtsPreparedAudioEncoder,
    private val workDirectory: File,
    private val capMs: Long = CAP_MS,
) {
    suspend fun segments(request: QuoteClipRequest, temporary: MutableList<File>, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): QuoteClipSegments {
        val sentences = TtsSentenceChunker.chunk(request.text.replace(Regex("\\s+"), " ").trim())
        val files = mutableListOf<File>()
        val durations = mutableListOf<Long>()
        var total = 0L
        for ((index, sentence) in sentences.withIndex()) {
            if (total >= capMs) break
            onProgress(index + 1, sentences.size) // later sentences would be dropped: do not make them
            val made = source.synthesize(sentence, request.voiceId, request.rate, request.pitch, request.language)
            val file = made.file?.takeIf { made.status == TtsSynthesisStatus.SUCCESS } ?: return QuoteClipSegments.None
            val (m4a, ms) = if (file.name.endsWith(".m4a")) {
                file.toFile() to (made.durationMs ?: return QuoteClipSegments.None)
            } else {
                val out = File(workDirectory, "part-${files.size}.m4a").also { temporary.add(it) }
                when (val encoded = encoder.encode(file, out.toOkioPath())) {
                    is PreparedAudioEncoding.Success -> out to encoded.durationMs
                    PreparedAudioEncoding.Failure -> return QuoteClipSegments.None
                }
            }
            files.add(m4a)
            durations.add(ms)
            total += ms
        }
        val plan = planClip(durations, capMs)
        val segments = files.take(plan.sentences).mapIndexed { index, file ->
            if (plan.truncatedFirst && index == 0) AacSegment(file.absolutePath, 0, capMs * 1_000) else AacSegment(file.absolutePath)
        }
        return QuoteClipSegments(segments, plan.droppedSome || plan.truncatedFirst || sentences.size > files.size)
    }
}
