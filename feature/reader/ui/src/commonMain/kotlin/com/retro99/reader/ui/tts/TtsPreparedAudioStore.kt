package com.retro99.reader.ui.tts

/** Where prepared chapter audio lives on this device, or null where there is none yet. */
expect class TtsPreparedAudioStore {
    internal val files: TtsPreparedAudioFiles?
}
