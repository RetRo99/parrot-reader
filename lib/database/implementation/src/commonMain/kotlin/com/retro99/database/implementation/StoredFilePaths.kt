package com.retro99.database.implementation

/**
 * The app's home folder when it can move between installs (iPhone: the app container,
 * which changes on every update or reinstall), else null and paths are stored as given.
 */
internal expect val movableAppHome: String?

private val iosContainer = Regex("""/Containers/Data/Application/[0-9A-Fa-f-]{36}/""")

// iPhone server downloads moved out of Caches (which iOS may purge) on 2026-10-16.
private const val OLD_DOWNLOADS = "Library/Caches/ebooks/"
private const val DOWNLOADS = "Library/Application Support/ebooks/"

private fun String.movedDownload(): String =
    if (startsWith(OLD_DOWNLOADS)) DOWNLOADS + removePrefix(OLD_DOWNLOADS) else this

/** A file path as written to the database: relative to [home] when it is inside it. */
internal fun String.toStoredPath(home: String? = movableAppHome): String {
    if (home == null) return this
    val resolved = toResolvedPath(home)
    val prefix = home.trimEnd('/') + "/"
    return if (resolved.startsWith(prefix)) resolved.removePrefix(prefix) else resolved
}

/**
 * A stored path made absolute again. Relative paths join [home]; an absolute path into an
 * earlier app container (stored before paths were relative) is rebased onto [home], and a
 * download stored under Library/Caches/ebooks points at its new Application Support folder.
 */
internal fun String.toResolvedPath(home: String? = movableAppHome): String {
    if (home == null || isEmpty()) return this
    val base = home.trimEnd('/')
    if (!startsWith("/")) return "$base/" + movedDownload()
    val match = iosContainer.find(this) ?: return this
    return "$base/" + substring(match.range.last + 1).movedDownload()
}
