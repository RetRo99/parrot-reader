package com.retro99.reader.ui.navigator

import com.retro99.base.nowMillis

/**
 * Recognizes two consecutive taps on the same sentence within the configured timeout.
 */
internal class SentenceDoubleTapRecognizer(
    private val currentTimeMillis: () -> Long = ::nowMillis,
) {

    private var lastTapTimeMs: Long = 0L
    private var lastTapFragmentId: String? = null
    private var lastTapResourceHref: String? = null

    fun registerTap(
        fragmentId: String,
        timeoutMs: Int,
        resourceHref: String? = null,
    ): Boolean {
        val currentTimeMs = currentTimeMillis()
        val elapsedMs = currentTimeMs - lastTapTimeMs
        val isDoubleTap = fragmentId.isNotEmpty() &&
                fragmentId == lastTapFragmentId &&
                resourceHref == lastTapResourceHref &&
                elapsedMs >= 0L &&
                elapsedMs < timeoutMs

        if (isDoubleTap || fragmentId.isEmpty()) {
            reset()
        } else {
            lastTapTimeMs = currentTimeMs
            lastTapFragmentId = fragmentId
            lastTapResourceHref = resourceHref
        }

        return isDoubleTap
    }

    fun reset() {
        lastTapTimeMs = 0L
        lastTapFragmentId = null
        lastTapResourceHref = null
    }
}
