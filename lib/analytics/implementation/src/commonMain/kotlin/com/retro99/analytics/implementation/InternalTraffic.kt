package com.retro99.analytics.implementation

/**
 * Whether Android's build fields describe an emulator. Checked against the fields of Google's
 * emulator images (`sdk_gphone`, `ranchu`, `goldfish`), Genymotion and VirtualBox ones, and the
 * `ro.kernel.qemu` property ([qemu]); real phones' fingerprints, models and hardware match none of them.
 * A bare `generic` fingerprint is no signal: a real phone on a GSI or custom ROM has one.
 */
internal fun looksLikeEmulator(
    fingerprint: String,
    model: String,
    manufacturer: String,
    hardware: String,
    product: String,
    qemu: Boolean = false,
): Boolean {
    val text = listOf(fingerprint, model, manufacturer, hardware, product).joinToString(" ").lowercase()
    return qemu ||
        listOf("sdk_gphone", "emulator", "android sdk built for", "genymotion", "goldfish", "ranchu", "vbox", "google_sdk")
            .any { it in text }
}

/**
 * Firebase Test Lab and Play pre-launch robots run on real devices: they set the setting `firebase.test.lab` to "true".
 * Google documents the System table; the Secure and Global tables are read too, so a robot that sets it there is caught (QA-BUG-3342).
 */
internal fun isTestLabRun(vararg testLabSettings: String?): Boolean = testLabSettings.any { it == "true" }

/** The web app served from this machine (a developer's run), not from parrotapp.dev. */
internal fun isLocalWebHost(hostname: String): Boolean =
    hostname == "localhost" || hostname == "127.0.0.1" || hostname == "[::1]" || hostname.endsWith(".localhost")

/**
 * Whether PostHog records the screen: Android only, on a real phone (owner, 2026-11-18). Not on iPhone (no masks there),
 * not on an emulator, and not on the web: a Compose Web recording is an empty canvas and clicks, and the remote config a
 * recording needs would let the server switch capture on (owner, 2026-11-18, round 3). Debug builds never start PostHog.
 */
internal fun recordsSessions(platform: String, isInternal: Boolean): Boolean =
    !isInternal && platform == "android"

/**
 * What Android session replay captures; [PostHogKmpSdk] maps it onto posthog-kmp's SessionRecordingConfig.
 *
 * Everything is masked (owner, 2026-11-18): in Compose the text switch blanks every Text on every screen (book titles,
 * notes, highlights, search results) and the image switch every node that has a content description (a cover without one
 * is not covered by it: CoilImage and EmberCover carry their own mask); a recording shows layout, taps and menus.
 *
 * Screenshot mode: the SDK's wireframes read only Android Views, so a Compose screen came out as bare rectangles. A screenshot
 * is blanked where a node carries `ph-no-capture` (Modifier.noSessionReplay): posthog-android 3.66.0 reads the semantics tree of
 * the Compose root, lists the bounds of every masked node (an ancestor's mask counts) and paints them over the bitmap itself;
 * a frame whose masks cannot be placed or moved while it was taken is dropped. A
 * dialog or sheet is a window of its own and IS in a recording (Curtains lists its decor view): its text is hidden by the text switch,
 * its images by the image masks, and a sheet or dialog opened from the reader or the audiobook player masks its root (LocalReplayHidesWindows).
 * The text-input and image switches are on: in Compose they blank
 * every Text on every screen and every node with a content description (the covers).
 * The per-surface `noSessionReplay()` masks and the whole-reader mask stay as a second layer.
 */
internal data class ReplayPolicy(
    val screenshot: Boolean = true,
    val maskAllTextInputs: Boolean = true,
    val maskAllImages: Boolean = true,
    val captureLogcat: Boolean = false,
    val captureNetwork: Boolean = false,
)
