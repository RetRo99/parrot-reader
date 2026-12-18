package com.retro99.parrot

import com.retro99.reader.data.source.IosBackgroundDownloads

/** For the app delegate's handleEventsForBackgroundURLSession (reader data is not exported to Swift). */
object BackgroundDownloadBridge {
    val shared: BackgroundDownloadBridge = this

    /** False when [identifier] is not Parrot's download session: the caller completes it itself. */
    fun handleEvents(identifier: String, completion: () -> Unit): Boolean =
        IosBackgroundDownloads.handleEvents(identifier, completion)
}
