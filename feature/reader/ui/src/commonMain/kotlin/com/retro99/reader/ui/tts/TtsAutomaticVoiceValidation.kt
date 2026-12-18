package com.retro99.reader.ui.tts

internal data class TtsAutomaticVoiceAvailability(
    val hasVoice: Boolean,
    val hasAcceptedTerms: Boolean,
    val systemVoiceMatches: Boolean,
)

internal suspend fun checkAutomaticVoice(
    job: TtsPreparationJob,
    resolveSystemVoice: suspend (String?) -> TtsSystemVoiceIdentity?,
    hasInstalledPack: (TtsPreparationJob) -> Boolean,
    hasAcceptedTerms: () -> Boolean,
): TtsAutomaticVoiceAvailability = when (job.voiceKind) {
    TtsPreparationVoiceKind.SYSTEM -> {
        val matches = job.systemVoiceIdentity?.matches(resolveSystemVoice(job.identity.voiceId)) == true
        TtsAutomaticVoiceAvailability(matches, hasAcceptedTerms = true, systemVoiceMatches = matches)
    }
    TtsPreparationVoiceKind.NEURAL -> {
        val packageId = job.identity.voiceId.neuralVoicePackage()
        TtsAutomaticVoiceAvailability(
            hasVoice = packageId != null && hasInstalledPack(job),
            hasAcceptedTerms = packageId != NeuralVoicePackage.SUPERTONIC || hasAcceptedTerms(),
            systemVoiceMatches = true,
        )
    }
}
