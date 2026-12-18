package com.retro99.onboarding.domain

private typealias Downloads = Map<VoiceId, VoiceDownloadState>

/** Pure transitions of the per-voice download states (spec 8). No transfers happen here. */
object VoiceDownloads {
    fun stateOf(downloads: Downloads, voice: VoiceId): VoiceDownloadState = downloads[voice] ?: VoiceDownloadState.Idle

    /** The voice being downloaded now, if any. At most one at a time. */
    fun active(downloads: Downloads): VoiceId? =
        downloads.entries.firstOrNull { it.value is VoiceDownloadState.Downloading }?.key

    /** Starts [voice]: an unfinished download of another voice is cancelled (back to idle), a finished one is kept. */
    fun start(downloads: Downloads, voice: VoiceId): Downloads {
        val cancelled = downloads.mapValues { (v, s) ->
            if (v != voice && s is VoiceDownloadState.Downloading) VoiceDownloadState.Idle else s
        }
        return when (stateOf(cancelled, voice)) {
            VoiceDownloadState.Done, is VoiceDownloadState.Downloading -> cancelled
            else -> cancelled + (voice to VoiceDownloadState.Downloading(0))
        }
    }

    /** Only a running download has progress; a late report for a cancelled one is ignored. */
    fun progress(downloads: Downloads, voice: VoiceId, bytes: Long): Downloads =
        if (stateOf(downloads, voice) is VoiceDownloadState.Downloading) {
            downloads + (voice to VoiceDownloadState.Downloading(bytes.coerceAtLeast(0)))
        } else downloads

    fun complete(downloads: Downloads, voice: VoiceId): Downloads = finish(downloads, voice, VoiceDownloadState.Done)

    fun fail(downloads: Downloads, voice: VoiceId): Downloads = finish(downloads, voice, VoiceDownloadState.Failed)

    /** Whether the live region announces the change: on a change of state, never per percent. */
    fun shouldAnnounce(old: VoiceDownloadState, new: VoiceDownloadState): Boolean =
        old::class != new::class

    private fun finish(downloads: Downloads, voice: VoiceId, to: VoiceDownloadState): Downloads =
        if (stateOf(downloads, voice) is VoiceDownloadState.Downloading) downloads + (voice to to) else downloads
}
