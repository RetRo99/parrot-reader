package com.retro99.books.data

import android.system.ErrnoException
import java.io.FileNotFoundException

// Linux errnos: EPERM, ENOENT, ENXIO, EACCES, ENODEV, ESTALE.
private val GONE_ERRNOS = setOf(1, 2, 6, 13, 19, 116)

/**
 * The picked file's open failed because it is gone or Parrot may no longer read it (moved, deleted,
 * access taken back): nothing to report, the reader picks it again. Any other errno stays an unexpected error.
 */
internal fun Throwable.isPickedFileGone(errnoOf: (Throwable) -> Int? = { (it as? ErrnoException)?.errno }): Boolean =
    generateSequence(this) { it.cause }.take(5).any { error ->
        error is FileNotFoundException || error is SecurityException || errnoOf(error) in GONE_ERRNOS
    }
