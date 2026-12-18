package com.retro99.reader.ui.reader

/**
 * Counts overlapping keep-screen-on requests for one window: [apply] gets true when the first
 * request starts and false when the last one ends. Each acquire returns its own release, which
 * is harmless to call twice. [alreadyOn] is read when the first request starts: if the screen was
 * already held on by someone else, the last release leaves it on.
 */
class KeepScreenOnCounter(
    private val alreadyOn: () -> Boolean = { false },
    private val apply: (Boolean) -> Unit,
) {
    private var active = 0
    private var wasOn = false

    fun acquire(): () -> Unit {
        if (active++ == 0) {
            wasOn = alreadyOn()
            apply(true)
        }
        var released = false
        return {
            if (!released) {
                released = true
                if (--active == 0 && !wasOn) apply(false)
            }
        }
    }
}
