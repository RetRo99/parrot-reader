package com.retro99.base.ui.translate

import com.google.mlkit.common.MlKitException
import java.io.IOException

/** What a failed ML Kit download means to the person; by the error's type and code, never by its message text. */
internal fun mlKitFailure(error: Throwable): TranslationFailure = when {
    error is MlKitException && error.errorCode == MlKitException.NOT_ENOUGH_SPACE -> TranslationFailure.NoSpace
    error is MlKitException && error.errorCode == MlKitException.NETWORK_ISSUE -> TranslationFailure.Offline
    error is IOException -> TranslationFailure.Offline
    else -> TranslationFailure.Failed
}
