package com.retro99.reader.ui.tts

import com.retro99.cloudaccount.domain.model.CloudProfileLink
import kotlin.coroutines.cancellation.CancellationException

/**
 * Whether a chapter's prepared audio can be in Parrot Cloud for the active profile: only when the profile is linked to a
 * cloud account. A profile with no link has no session to wait for (the cloud request would be held 7 s and then fail),
 * while a linked profile whose session is still starting keeps its wait. Lookup trouble counts as possible: the old path runs.
 */
internal suspend fun cloudPreparedAudioPossible(
    activeProfileId: () -> String,
    linkFor: suspend (String) -> CloudProfileLink?,
): Boolean = try {
    linkFor(activeProfileId()) != null
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    true
}
