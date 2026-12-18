package com.retro99.onboarding.domain

/** Who sees first-run onboarding. An update must never show it to an install that was used before: only an old install has no saved setup. */
object OnboardingGate {
    /**
     * [savedFinished] is null with no usable saved setup (none, corrupt, or no finished flag). [usedBefore]: stored keys only a used install holds.
     * [openLibrary]: the startup check found books, a server or a skipped login. Either one keeps out an install with no saved setup.
     */
    fun shouldShow(savedFinished: Boolean?, usedBefore: Boolean, openLibrary: Boolean, forced: Boolean): Boolean = when {
        forced -> true
        // Setup really started on this version (a saved finished flag): it resumes, even after a book was added in it.
        savedFinished != null -> !savedFinished
        else -> !usedBefore && !openLibrary
    }
}

/** The debug paywall switch: `paywall` turns it on with a fake purchase that succeeds; `paywall=reject` and `paywall=cancel` make the fake do that. */
enum class DebugPaywall {
    Off, Success, Reject, Cancel;

    companion object {
        fun fromPart(part: String): DebugPaywall? = when (part) {
            "paywall" -> Success
            "paywall=reject" -> Reject
            "paywall=cancel" -> Cancel
            else -> null
        }
    }
}

/** Debug builds only (`force,eink,book=md,speed=0.5,voice=theo,paywall`): force onboarding, simulate a mode, pick the starter book, speed and voice, turn on the paywall. Unknown parts are ignored. */
data class DebugOnboarding(val force: Boolean, val theme: OnboardingTheme?, val variant: Variant?, val speed: Float? = null, val voice: VoiceId? = null, val paywall: DebugPaywall = DebugPaywall.Off) {
    companion object {
        val None = DebugOnboarding(false, null, null)

        /** The override counts only in a debug build; a release build ignores whatever is stored. */
        fun forBuild(isDebug: Boolean, raw: String?): DebugOnboarding = if (isDebug) parse(raw) else None

        fun parse(raw: String?): DebugOnboarding {
            val parts = raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            return DebugOnboarding(
                force = "force" in parts,
                theme = parts.firstNotNullOfOrNull { OnboardingTheme.fromId(it) },
                variant = parts.firstOrNull { it.startsWith("book=") }?.let { Variant.fromId(it.removePrefix("book=")) },
                speed = parts.firstOrNull { it.startsWith("speed=") }?.removePrefix("speed=")?.toFloatOrNull(),
                voice = parts.firstOrNull { it.startsWith("voice=") }?.let { VoiceId.fromId(it.removePrefix("voice=")) },
                paywall = parts.firstNotNullOfOrNull { DebugPaywall.fromPart(it) } ?: DebugPaywall.Off,
            )
        }
    }
}
