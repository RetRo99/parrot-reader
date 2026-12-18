package com.retro99.books.data.audio

/** Letters and numbers compared the way a person counts: "2" before "10", "Track 02" before "Track 10", case ignored. */
internal fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            var ie = i
            while (ie < a.length && a[ie].isDigit()) ie++
            var je = j
            while (je < b.length && b[je].isDigit()) je++
            val x = a.substring(i, ie).trimStart('0')
            val y = b.substring(j, je).trimStart('0')
            if (x.length != y.length) return x.length - y.length
            val byDigits = x.compareTo(y)
            if (byDigits != 0) return byDigits
            i = ie
            j = je
        } else {
            val x = a[i].lowercaseChar()
            val y = b[j].lowercaseChar()
            if (x != y) return x.compareTo(y)
            i++
            j++
        }
    }
    return (a.length - i) - (b.length - j)
}

/** A staged or picked track with what is known about it. [name] is its file name, or its path inside the book's folder. */
internal class PlannedTrack<T>(val item: T, val name: String, val tags: AudioTags)

/**
 * The order the tracks play: by disc (missing = 1) then track number when every track carries a track number,
 * else by file name in natural order. Equal keys keep file-name order.
 */
internal fun <T> orderTracks(tracks: List<PlannedTrack<T>>): List<PlannedTrack<T>> {
    val byName = tracks.sortedWith { x, y -> naturalCompare(x.name, y.name) }
    if (tracks.size < 2 || tracks.any { it.tags.track == null }) return byName
    return byName.sortedWith(compareBy<PlannedTrack<T>> { it.tags.disc ?: 1 }.thenBy { it.tags.track })
}

/** One audio file offered for import: where it sits below the picked folder ([folders], outermost first). */
internal class FolderFile<T>(val item: T, val folders: List<String>, val name: String, val size: Long)

/** [folders] is where the book's own folder sits below the picked one. */
internal class FolderBook<T>(val name: String, val folders: List<String>, val files: List<FolderFile<T>>) {
    /** A track's path inside the book, so "CD 1/01.mp3" sorts before "CD 2/01.mp3". */
    fun relativeName(file: FolderFile<T>): String = (file.folders.drop(folders.size) + file.name).joinToString("/")
}

private val DISC_FOLDER = Regex("^(cd|disc|disk)[\\s._-]*\\d+$", RegexOption.IGNORE_CASE)

/**
 * A picked folder's books: every folder holding tracks is one book, named for it. A folder called exactly "CD 2" or
 * "Disc 1" (not "Part 1": parts are volumes of their own, nor "Disc 1 - Name") belongs to the book around it. [rootName] names the tracks lying directly in the picked folder.
 */
internal fun <T> groupFolder(rootName: String, files: List<FolderFile<T>>): List<FolderBook<T>> {
    fun bookFolders(file: FolderFile<T>): List<String> {
        var folders = file.folders
        while (folders.isNotEmpty() && DISC_FOLDER.matches(folders.last().trim())) folders = folders.dropLast(1)
        return folders
    }
    return files.groupBy { bookFolders(it) }
        .map { (folders, group) -> FolderBook(folders.lastOrNull() ?: rootName, folders, group) }
        .sortedWith { x, y -> naturalCompare(x.name, y.name) }
}

/**
 * Files picked together: every M4B is a whole book of its own; all the other audio files together are one book.
 * Each group is in picked order (the tracks are put in play order once their tags are read).
 */
internal fun <T> groupPicked(files: List<Pair<T, String>>): List<List<T>> {
    val (m4bs, rest) = files.partition { (_, name) -> name.substringAfterLast('.', "").lowercase() == "m4b" }
    return m4bs.map { listOf(it.first) } + listOfNotNull(rest.map { it.first }.takeIf { it.isNotEmpty() })
}

/** The file name as a title: no extension, underscores as spaces, one space between words. */
internal fun nameAsTitle(fileName: String): String =
    fileName.substringBeforeLast('.').replace('_', ' ').trim().replace(Regex("\\s+"), " ")

/** What the library book is called and credited with, from the tracks' tags with the file and folder names behind them. */
internal data class DerivedBook(
    val title: String,
    val author: String?,
    val narrator: String?,
    val series: String?,
    val seriesPart: String?,
)

internal fun deriveBook(ordered: List<PlannedTrack<*>>, folderName: String?): DerivedBook {
    val tags = ordered.map { it.tags }
    val first = ordered.first()
    val title = if (ordered.size == 1) {
        tags[0].title ?: tags[0].album ?: nameAsTitle(first.name.substringAfterLast('/'))
    } else {
        tags.firstNotNullOfOrNull { it.album }
            ?: folderName?.takeIf { it.isNotBlank() }
            ?: commonNamePrefix(ordered.map { nameAsTitle(it.name.substringAfterLast('/')) })
            ?: tags.firstNotNullOfOrNull { it.title }
            ?: "Audiobook"
    }
    return DerivedBook(
        title = title,
        author = tags.firstNotNullOfOrNull { it.albumArtist ?: it.artist },
        narrator = tags.firstNotNullOfOrNull { it.narratorOrComposer },
        series = tags.firstNotNullOfOrNull { it.series },
        seriesPart = tags.firstNotNullOfOrNull { it.seriesPart },
    )
}

/** "Pocahontas 01", "Pocahontas 02" -> "Pocahontas". Null when the names share fewer than 3 letters. */
internal fun commonNamePrefix(names: List<String>): String? {
    val prefix = names.reduce { acc, name -> acc.commonPrefixWith(name, ignoreCase = true) }
        .trimEnd { !it.isLetter() }.trim()
    return prefix.takeIf { it.count(Char::isLetter) >= 3 }
}

private val COVER_NAMES = listOf("cover", "folder", "front", "albumart", "album")
private val COVER_EXTENSIONS = listOf("jpg", "jpeg", "png")

/** Which file name beside the tracks is the cover: cover.jpg, folder.jpg, front.png... in that order of name. */
internal fun folderCoverName(names: List<String>): String? {
    for (base in COVER_NAMES) for (ext in COVER_EXTENSIONS) {
        names.firstOrNull { it.lowercase() == "$base.$ext" }?.let { return it }
    }
    return null
}

/** The cover of the first track that has art of its own; the folder's image only when none does. */
internal suspend fun pickCover(embedded: List<ByteArray?>, folderImage: suspend () -> ByteArray?): ByteArray? =
    embedded.firstOrNull { it != null && it.isNotEmpty() } ?: folderImage()?.takeIf { it.isNotEmpty() }

internal const val MAX_FOLDER_FILES = 5000
internal const val MAX_FOLDER_DIRS = 2000
internal const val MAX_FOLDER_DEPTH = 6

internal class FolderScan<T>(val files: List<FolderFile<T>>, val covers: Map<List<String>, T>, val leftOut: Boolean)

/**
 * The audio below [root] as [FolderFile]s, and the cover image of each folder. At most [MAX_FOLDER_DIRS] folders,
 * [MAX_FOLDER_FILES] files and [MAX_FOLDER_DEPTH] levels are read; [FolderScan.leftOut] says something was beyond that.
 */
internal fun <T> walkFolder(
    root: T,
    list: (T) -> List<T>,
    isDirectory: (T) -> Boolean,
    nameOf: (T) -> String,
    sizeOf: (T) -> Long,
    isAudio: (String) -> Boolean,
): FolderScan<T> {
    val files = mutableListOf<FolderFile<T>>()
    val covers = mutableMapOf<List<String>, T>()
    var dirs = 0
    var leftOut = false
    fun walk(dir: T, folders: List<String>) {
        dirs++
        val children = list(dir).filterNot { nameOf(it).startsWith(".") }
        folderCoverName(children.filterNot(isDirectory).map(nameOf))?.let { name -> covers[folders] = children.first { nameOf(it) == name } }
        for (child in children) {
            if (isDirectory(child)) {
                if (folders.size >= MAX_FOLDER_DEPTH || dirs >= MAX_FOLDER_DIRS) leftOut = true else walk(child, folders + nameOf(child))
            } else if (isAudio(nameOf(child))) {
                if (files.size >= MAX_FOLDER_FILES) leftOut = true else files += FolderFile(child, folders, nameOf(child), sizeOf(child))
            }
        }
    }
    walk(root, emptyList())
    return FolderScan(files, covers, leftOut)
}
