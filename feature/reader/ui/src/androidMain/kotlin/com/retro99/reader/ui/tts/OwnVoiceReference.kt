package com.retro99.reader.ui.tts

/** The recording as the engine takes it: float samples and their rate, with the hash of the file they came from. */
internal class OwnVoiceReference(val samples: FloatArray, val rate: Int, val sha: String)

/** Keeps the decoded recording between sentences; [clear] drops it when the voice is deleted or the account changes. */
internal class OwnVoiceReferenceCache {
    private var cached: OwnVoiceReference? = null
    val holdsReference: Boolean get() = cached != null

    fun get(sha: String, load: () -> OwnVoiceReference?): OwnVoiceReference? {
        cached?.takeIf { it.sha == sha }?.let { return it }
        return load()?.also { cached = it }
    }

    fun clear() { cached = null }
}
