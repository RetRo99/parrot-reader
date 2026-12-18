package com.retro99.reader.ui.tts

/** A file in a book folder listing. */
/** [contentHash] is Dropbox's `content_hash` of the file, when the listing carried it. */
internal data class DropboxListedFile(val path: String, val size: Long, val contentHash: String? = null)

/** What a folder listing came to. Runs 3 and 4 back this with DropboxApi; [Absent] only for a verified not-found. */
internal sealed interface DropboxPreparedFolder {
    data class Found(val files: List<DropboxListedFile>) : DropboxPreparedFolder
    data object Absent : DropboxPreparedFolder
    /** Offline, rate limited, not signed in, or an error that is not clearly "no such folder". */
    data object Unavailable : DropboxPreparedFolder
    /** No Dropbox server is signed in (or it must be signed in again). */
    data object NotConnected : DropboxPreparedFolder
}

/** The two Dropbox reads discovery needs. */
internal interface DropboxPreparedListing {
    suspend fun list(folder: String): DropboxPreparedFolder
    suspend fun readSidecar(path: String): DropboxSidecarRead
}

/** One sidecar read: its bytes, verified gone, or a failure (offline, rate limit, 403) that says nothing about the file. */
internal sealed interface DropboxSidecarRead {
    class Read(val bytes: ByteArray) : DropboxSidecarRead
    data object Absent : DropboxSidecarRead
    data object Unavailable : DropboxSidecarRead
}

/** One chapter of the book on this device: its href and its [dropboxChapterTextHash]. */
internal class LocalChapterText(val chapterHref: String, val textHash: String)

internal class DropboxChapterAudio(
    val chapterHref: String,
    val archivePath: String,
    val sidecar: DropboxPreparedSidecar,
    /** Dropbox's own hash of the archive file as listed; the receiver compares the bytes it fetched to it. */
    val archiveContentHash: String? = null,
)

/** The matching chapters of one voice and speed. */
internal class DropboxVoiceAudio(val settings: PreparedVoiceSettings, val voice: String?, val chapters: List<DropboxChapterAudio>) {
    val totalBytes: Long get() = chapters.sumOf { it.sidecar.size }
}

internal sealed interface DropboxPreparedOffer {
    data object None : DropboxPreparedOffer
    data object Unavailable : DropboxPreparedOffer
    /** [mismatched]: chapters of this book that exist in Dropbox for some voice but with other text. [incomplete]: some sidecars could not be read, so more may be available. */
    class Found(val voices: List<DropboxVoiceAudio>, val mismatched: Int, val incomplete: Boolean = false) : DropboxPreparedOffer
}

/**
 * What Dropbox holds for a book that this copy can play: one folder listing, then the sidecars of
 * the chapters this copy has. A sidecar counts only when it parses, is not newer than understood,
 * its archive is listed with the size it states, and its file name's settings hash is its own.
 */
internal class DropboxPreparedDiscovery(
    private val listing: DropboxPreparedListing,
    private val archive: TtsPreparedChapterArchive,
) {
    suspend fun discover(bookKey: String, chapters: List<LocalChapterText>): DropboxPreparedOffer {
        val files = when (val folder = listing.list(DropboxPreparedLayout.bookFolder(bookKey))) {
            DropboxPreparedFolder.Absent -> return DropboxPreparedOffer.None
            DropboxPreparedFolder.Unavailable, DropboxPreparedFolder.NotConnected -> return DropboxPreparedOffer.Unavailable
            is DropboxPreparedFolder.Found -> folder.files.associateBy { canonical(it.path) }
        }
        var unreadable = false
        val folderPrefix = canonical(DropboxPreparedLayout.bookFolder(bookKey)) + "/"
        val matched = mutableListOf<Pair<DropboxChapterAudio, String>>()
        val mismatched = mutableSetOf<String>()
        for (chapter in chapters) {
            val chapterHash = archive.chapterHash(chapter.chapterHref)
            val textHash = chapter.textHash
            for (path in files.keys.filter { it.substringAfterLast('/').startsWith("$chapterHash-") && it.endsWith(".${DropboxPreparedLayout.SIDECAR_EXTENSION}") }) {
                val settingsHash = path.substringAfterLast('/').removePrefix("$chapterHash-").removeSuffix(".${DropboxPreparedLayout.SIDECAR_EXTENSION}")
                if (!path.startsWith(folderPrefix) || !DropboxPreparedLayout.isFilePath(path)) continue
                val archivePath = DropboxPreparedLayout.archivePath(bookKey, chapterHash, settingsHash)
                if (archivePath !in files) continue
                val bytes = when (val read = listing.readSidecar(files.getValue(path).path)) {
                    is DropboxSidecarRead.Read -> read.bytes
                    DropboxSidecarRead.Absent -> continue
                    DropboxSidecarRead.Unavailable -> { unreadable = true; continue }
                }
                val sidecar = DropboxPreparedSidecar.decode(bytes) ?: continue
                if (files.getValue(archivePath).size != sidecar.size || archive.settingsHash(sidecar.settings) != settingsHash) continue
                if (sidecar.chapterTextHash != textHash) { mismatched += chapter.chapterHref; continue }
                matched += DropboxChapterAudio(chapter.chapterHref, archivePath, sidecar, files.getValue(archivePath).contentHash) to settingsHash
            }
        }
        // A failed read is not "no audio": with nothing matched say so; with a match, offer what was read.
        if (matched.isEmpty()) return if (unreadable) DropboxPreparedOffer.Unavailable else DropboxPreparedOffer.None
        val voices = matched.groupBy({ it.second }, { it.first }).values.map { group ->
            DropboxVoiceAudio(group.first().sidecar.settings, group.first().sidecar.voice, group)
        }
        return DropboxPreparedOffer.Found(voices, (mismatched - matched.map { it.first.chapterHref }.toSet()).size, incomplete = unreadable)
    }

    /** Dropbox paths are case-insensitive and a listing may return any case: the root as written, the rest (hex) lower. */
    private fun canonical(path: String) =
        if (path.startsWith(DropboxPreparedLayout.ROOT, ignoreCase = true)) {
            DropboxPreparedLayout.ROOT + path.substring(DropboxPreparedLayout.ROOT.length).lowercase()
        } else path
}

/** What the read-aloud card is told about Dropbox's offer for one book; null when Dropbox holds nothing to offer. */
internal fun dropboxBookAudioInputs(
    offer: DropboxBookOffer?,
    chosen: PreparedVoiceSettings,
    isInstalled: (chapterHref: String) -> Boolean,
    freeBytes: Long,
    online: Boolean,
    fetching: Pair<Int, Int>?,
    voiceLabel: (String?) -> String?,
): com.retro99.reader.ui.reader.DropboxBookAudioInputs? {
    val found = offer?.offer as? DropboxPreparedOffer.Found ?: return null
    fun facts(voice: DropboxVoiceAudio) = com.retro99.reader.ui.reader.DropboxVoiceFacts(
        voiceLabel = voiceLabel(dropboxVoiceName(voice)),
        chapters = voice.chapters.size,
        totalBytes = voice.totalBytes,
        remainingBytes = voice.chapters.filterNot { isInstalled(it.chapterHref) }.sumOf { it.sidecar.size },
        installed = voice.chapters.count { isInstalled(it.chapterHref) },
    )
    val mine = found.voices.firstOrNull { it.settings == chosen }
    return com.retro99.reader.ui.reader.DropboxBookAudioInputs(
        chosen = mine?.let(::facts),
        others = found.voices.filter { it !== mine }.map(::facts),
        mismatched = found.mismatched,
        fromCache = offer.fromCache,
        online = online,
        freeBytes = freeBytes,
        fetching = fetching,
    )
}

/** What the book page offers: [voice] is the one to fetch, [chosen] whether it is the reader's chosen voice. */
internal class DropboxAudioPick(val voice: DropboxVoiceAudio, val chosen: Boolean)

/**
 * The voice to fetch for the book page: the reader's chosen voice when Dropbox has it with a chapter missing here,
 * else the first offered voice with one. Chapters are looked up under the book's own [serverId], as the reader does,
 * and chapters the user deleted on this device ([isHeld]) are not missing. Null when there is nothing to get.
 */
internal fun dropboxAudioToGet(
    offer: DropboxBookOffer?,
    bookId: String,
    serverId: String?,
    chosen: PreparedVoiceSettings?,
    isHeld: (PreparedChapterId) -> Boolean,
    isOnDevice: (PreparedChapterId, PreparedVoiceSettings) -> Boolean,
): DropboxAudioPick? {
    val voices = (offer?.offer as? DropboxPreparedOffer.Found)?.voices ?: return null
    fun missing(voice: DropboxVoiceAudio) = voice.chapters.any {
        val id = PreparedChapterId(bookId, serverId, it.chapterHref)
        !isOnDevice(id, voice.settings) && !isHeld(id)
    }
    val mine = chosen?.let { c -> voices.firstOrNull { it.settings.sameVoiceAs(c) && missing(it) } }
    if (mine != null) return DropboxAudioPick(mine, chosen = true)
    return voices.firstOrNull(::missing)?.let { DropboxAudioPick(it, chosen = false) }
}

/** What the book page calls a voice that is not the chosen one: its label, else its name, else its id; never nothing. */
internal fun dropboxOtherVoiceName(voice: DropboxVoiceAudio): String = dropboxVoiceName(voice).orEmpty()

/** The same name, but null (not "") when the voice has none, as with a system voice. */
internal fun dropboxVoiceName(voice: DropboxVoiceAudio): String? =
    listOf(voice.voice, preparationVoiceLabel(voice.settings.voiceId), voice.settings.voiceId).firstOrNull { !it.isNullOrBlank() }

/** The card's rule (full settings), except the model version and language are compared only when [chosen] knows them (the book page cannot look them up). */
private fun PreparedVoiceSettings.sameVoiceAs(chosen: PreparedVoiceSettings) =
    voiceId == chosen.voiceId && rate == chosen.rate && pitch == chosen.pitch &&
        (chosen.modelVersion == null || modelVersion == chosen.modelVersion) &&
        (chosen.language == null || language == chosen.language)
