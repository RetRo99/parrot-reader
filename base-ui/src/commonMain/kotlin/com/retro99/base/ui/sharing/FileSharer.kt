package com.retro99.base.ui.sharing

/**
 * Interface for sharing files with platform-specific implementations.
 * Uses expect/actual pattern for Android and iOS.
 */
interface FileSharer {

    /**
     * Shares a file at the given path using the platform's native sharing mechanism.
     *
     * @param filePath The absolute path to the file to share
     * @param mimeType The MIME type of the file (e.g., "text/plain")
     * @param title Optional title for the share dialog
     */
    fun shareFile(filePath: String, mimeType: String, title: String? = null)

    /**
     * Shares a file like [shareFile], calls [onLaunched] once the share sheet is up, then waits
     * for what the person did with it. Never reports which app was chosen or whether anything
     * was delivered. Platforms that cannot tell return [FileShareChoice.Unknown].
     */
    suspend fun shareFileAwaitingChoice(
        filePath: String,
        mimeType: String,
        title: String?,
        onLaunched: () -> Unit,
    ): FileShareChoice {
        shareFile(filePath, mimeType, title)
        onLaunched()
        return FileShareChoice.Unknown
    }

    /** Shares plain text (for example a quote) through the platform's share sheet. */
    fun shareText(text: String, title: String? = null)

    /**
     * Writes [text] to a file named [fileName] in app storage and shares it, so the
     * reader can save it to Files, Drive or another app.
     */
    fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String? = null)

    /**
     * Saves [text] as a file named [fileName] where the reader picks: the system's save dialog
     * on Android, a download on web. Elsewhere the share sheet, whose Save to Files does it.
     */
    fun saveTextAsFile(fileName: String, text: String, mimeType: String, title: String? = null) =
        shareTextAsFile(fileName, text, mimeType, title)

    /**
     * Saves the file at [filePath] as [fileName] where the reader picks, as [saveTextAsFile] does for text:
     * the system's save dialog on Android. Elsewhere the share sheet.
     *
     * [onFinished] is called once the platform no longer needs the file: Android's copy has ended (or the dialog was
     * cancelled, or the copy failed), with whether the file was saved. Where there is no way to tell (a share sheet without a result)
     * it is called at once with false: the caller must not delete the file at that moment on its own.
     * The iPhone calls it when the share sheet closes, with whether an activity completed.
     */
    fun saveFileAs(fileName: String, filePath: String, mimeType: String, title: String? = null, onFinished: (saved: Boolean) -> Unit = {}) {
        shareFile(filePath, mimeType, title)
        onFinished(false)
    }

    /**
     * Saves a PNG where photos go: Pictures/Parrot on Android, Photos on iPhone (add-only
     * permission), a download on web. Throws when it could not be saved.
     */
    suspend fun saveImage(fileName: String, png: ByteArray)

    /** The share sheet with the PNG and [text] together, so a recipient without the image still gets the words. */
    fun shareImage(fileName: String, png: ByteArray, text: String, title: String? = null)

    /** False where no share sheet takes files (most desktop browsers); Save is then the only way out. */
    val canShareFiles: Boolean get() = true
}

/** What the person did with a share sheet, as far as the platform can reliably tell. */
enum class FileShareChoice {
    /** An app (or a share sheet action) was chosen; says nothing about delivery. */
    AppChosen,

    /** The share sheet was closed without choosing anything. */
    ClosedWithoutChoosing,

    /** The platform could not tell, or the wait ran out. */
    Unknown,
}
