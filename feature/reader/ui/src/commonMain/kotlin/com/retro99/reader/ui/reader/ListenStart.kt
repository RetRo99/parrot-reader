package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.NarrationController

/**
 * Runs [start], a start of the voice (device voice, narration), on behalf of Home's Listen request [owner] (the hidden reader) or of the user (null), so the
 * engine keeps who asked for the voice it begins. Every start the reader makes goes through here, not only the first Play (round 8).
 */
internal fun <T> startingAs(controller: Any?, owner: Long?, start: () -> T): T =
    if (controller is NarrationController) controller.startingFor(owner, start) else start()
