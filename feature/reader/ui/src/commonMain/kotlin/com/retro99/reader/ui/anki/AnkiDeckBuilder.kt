package com.retro99.reader.ui.anki

import com.retro99.reader.ui.tts.writeStoredZip
import com.retro99.saved.domain.SavedItemsExport
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/** An audio file for one sentence. [temporary]: made for this run, so the run owns it; else another feature's, which is only copied. */
internal class AnkiClip(val file: Path, val temporary: Boolean)

/** The reader's voice speaking sentences to files. Null for a sentence it could not speak. */
internal fun interface AnkiClipSource {
    suspend fun clip(text: String, language: String?): AnkiClip?
}

/** What the voice is, for the names of the audio files: the same sentence in another voice is another file. */
internal class AnkiVoice(val id: String?, val rate: Float, val pitch: Float) {
    fun key(): String = "$id|$rate|$pitch"
}

internal sealed interface AnkiBuild {
    class Built(
        val file: Path,
        val cards: Int,
        val withAudio: Int,
        val withoutAudio: Int,
        val noSentence: Int,
        val bytes: Long,
    ) : AnkiBuild

    /** The first sentences all failed: the voice cannot speak, so the deck would have no audio. */
    data object VoiceFailed : AnkiBuild
}

/**
 * Builds the .apkg: one sentence at a time is spoken (never two in memory or in flight), each audio
 * file is moved or copied into a work folder, then the package is streamed into a stored zip, one
 * file in memory at a time, so a few thousand words need no more memory than a few. The work
 * folder is deleted whatever happens, and the package is written under a temporary name and moved
 * into place only when whole.
 */
internal class AnkiDeckBuilder(
    private val clips: AnkiClipSource,
    private val collection: AnkiCollectionWriter,
    private val files: FileSystem,
    private val nowMs: () -> Long,
    /** A run whose first sentences all fail is given up after this many. */
    private val giveUpAfter: Int = 3,
    /** The language of a book file on this phone, for a book whose language is not known otherwise. */
    private val fileLanguage: suspend (filePath: String) -> String? = { null },
) {

    /**
     * Speaks [text] and puts the clip at [target]. Prepared audio is copied as soon as it is found; if
     * the store dropped it in between it is asked for again (the voice then makes it). False when no clip came.
     */
    private suspend fun place(text: String, language: String?, target: Path): Boolean {
        repeat(2) {
            val clip = clips.clip(text, language) ?: return false
            try {
                if (clip.temporary) files.atomicMove(clip.file, target) else files.copy(clip.file, target)
                return true
            } catch (error: okio.IOException) {
                if (clip.temporary) files.delete(clip.file, mustExist = false)
                // Gone from its store: try again. Still there: the disk is the problem.
                if (clip.temporary || files.exists(clip.file)) throw error
                files.delete(target, mustExist = false)
            }
        }
        return false
    }

    suspend fun build(
        words: List<SavedItemsExport.AnkiWord>,
        voice: AnkiVoice,
        workFolder: Path,
        destination: Path,
        onProgress: (done: Int, total: Int) -> Unit,
    ): AnkiBuild {
        files.deleteRecursively(workFolder, mustExist = false)
        files.createDirectories(workFolder)
        try {
            // A book file's language is read once: the book's own language when known, else its file's.
            val fileLanguages = HashMap<String, String?>()
            suspend fun languageOf(word: SavedItemsExport.AnkiWord): String? = word.book.language
                ?: word.book.filePath?.let { path ->
            if (path in fileLanguages) fileLanguages[path] else fileLanguage(path).also { found -> fileLanguages[path] = found }
        }

            // One audio file per distinct sentence in one language, however many words share it.
            val sentences = words.filter { word -> word.sentenceText.isNotBlank() }
                .map { word -> word.sentenceText to languageOf(word) }.distinct()
            val names = HashMap<Pair<String, String?>, String>()
            var failed = 0
            onProgress(0, sentences.size)
            for ((index, sentence) in sentences.withIndex()) {
                currentCoroutineContext().ensureActive()
                val name = "parrot-" + "${voice.key()}|${sentence.second}|${sentence.first}".encodeUtf8().sha256().hex().take(16) + ".m4a"
                if (place(sentence.first, sentence.second, workFolder / name)) {
                    names[sentence] = name
                } else {
                    failed++
                    if (names.isEmpty() && failed >= giveUpAfter) return AnkiBuild.VoiceFailed
                }
                onProgress(index + 1, sentences.size)
            }
            if (sentences.isNotEmpty() && names.isEmpty()) return AnkiBuild.VoiceFailed

            // The same word in the same sentence saved twice is one card; a book is its key, not its title.
            val notes = words.distinctBy { word -> "${word.bookId}\n${word.headword}\n${word.sentenceText}" }.map { word ->
                AnkiNote(
                    guidSeed = "${word.bookId}\n${word.headword}\n${word.sentenceText}",
                    deckKey = word.bookId,
                    deck = word.book.title,
                    front = word.front,
                    back = word.back,
                    sentence = word.sentence,
                    book = word.bookTitle,
                    audio = names[word.sentenceText to languageOf(word)]?.takeIf { word.sentenceText.isNotBlank() },
                    sortText = word.headword.trim(),
                )
            }
            val media = notes.mapNotNull { note -> note.audio }.distinct()
            val database = workFolder / "collection.anki2"
            collection.write(database, AnkiCollection.build(notes, nowMs()))
            val mediaJson = media.withIndex().joinToString(",", "{", "}") { (index, name) -> "\"$index\":\"$name\"" }

            destination.parent?.let(files::createDirectories)
            val staging = destination.parent?.div("${destination.name}.part") ?: "${destination.name}.part".toPath()
            try {
                files.write(staging) {
                    writeStoredZip(
                        listOf<Pair<String, () -> ByteArray>>(
                            "collection.anki2" to { files.read(database) { readByteArray() } },
                            "media" to { mediaJson.encodeToByteArray() },
                        ) + media.mapIndexed { index, name ->
                            index.toString() to { files.read(workFolder / name) { readByteArray() } }
                        },
                    )
                }
                files.atomicMove(staging, destination)
            } finally {
                files.delete(staging, mustExist = false)
            }
            val withAudio = notes.count { note -> note.audio != null }
            val noSentence = notes.count { note -> note.sentence.isEmpty() }
            return AnkiBuild.Built(
                file = destination,
                cards = notes.size,
                withAudio = withAudio,
                withoutAudio = notes.size - withAudio - noSentence,
                noSentence = noSentence,
                bytes = files.metadata(destination).size ?: 0L,
            )
        } finally {
            files.deleteRecursively(workFolder, mustExist = false)
        }
    }
}
