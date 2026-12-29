package com.retro99.parrot

import co.touchlab.kermit.Logger
import com.retro99.base.ui.platform.isIosPlatform
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.onboarding.domain.OnboardingGate
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.guide.GuideStore
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey

/**
 * Whether this launch opens first-run onboarding. [openLibrary] is the startup check's word that the app was used
 * (books, a server, a skipped login); the stored keys are a second signal, so an update never shows it to an old install.
 */
fun shouldShowOnboarding(
    preferences: Preferences,
    openLibrary: Boolean,
    debugForce: Boolean,
    platform: FreshKeyPlatform = currentFreshKeyPlatform(),
): Boolean {
    val names = preferences.keyNames()
    val serverLists = names.filter { it.endsWith("RegisteredServers") }.mapNotNull { preferences.getStringOrNull(PreferencesKey.Named(it)) }
    val usedBefore = installLooksUsed(names, serverLists, preferences.getStringOrNull(PreferencesKey.ThemeMode), FreshLaunchKeys.of(platform), platform)
    // Which stored keys made a launch look used: the onboarding gate is decided by them (QA-BUG-NEW-onboarding-skip-1).
    Logger.d(tag = "ParrotOnboarding") {
        val fresh = FreshLaunchKeys.of(platform)
        "gate usedBefore=$usedBefore openLibrary=$openLibrary theme=${preferences.getStringOrNull(PreferencesKey.ThemeMode)} " +
            "unexpected=${names.filter { it !in onboardingKeys && freshKeyName(it, platform) !in fresh }.sorted()} all=${names.sorted()}"
    }
    // The first-time guide decides once, at this version's first launch, whether the install is an upgrade (decision 7).
    GuideStore(preferences).initOnce(installLooksUsed = usedBefore || openLibrary)
    return OnboardingGate.shouldShow(
        savedFinished = OnboardingStore(preferences).peekFinished(),
        usedBefore = usedBefore,
        openLibrary = openLibrary,
        forced = debugForce,
    )
}

/** Onboarding's own keys (the debug switch is its own too; the saved setup is read by the gate itself) and the first-time guide's, which a launch writes before anything was used. */
private val onboardingKeys = setOf("OnboardingState", "DebugOnboarding", "FirstTimeGuide")

enum class FreshKeyPlatform { Android, Web, Ios }

fun currentFreshKeyPlatform(): FreshKeyPlatform = when {
    isWebPlatform() -> FreshKeyPlatform.Web
    isIosPlatform() -> FreshKeyPlatform.Ios
    else -> FreshKeyPlatform.Android
}

/**
 * The keys a fresh launch writes by itself before any user action, per platform (docs/onboarding/r2-plan.md).
 * Android: key dump on emulator-5558, 2026-11-28. Web: localStorage key names of the signed-out web app from empty
 * storage (drive.mjs, port 8766, 2026-11-28); it writes no UsageDataSharing. iPhone: NOT measured, no build or run:
 * it uses the Android list, so a key only iPhone writes makes the install look used and setup is not shown there.
 */
object FreshLaunchKeys {
    /** Names of the default profile's keys: stored as `user_default_<name>`. */
    val profileScoped = setOf("DatabaseSchemaVersion", "RegisteredServers", "ServerCredentials")

    private val webKeys = setOf(
        "ActiveProfileId", "AnalyticsFirstLaunch", "ThemeMode", "UserProfiles", "app_preference_sync_provenance",
        // Not in the Android or web dumps, but analytics writes it on some first-launch paths; InitialThemeModeTest treats it as fresh.
        "InstallationDeviceId",
        // Written a moment after the first launch, once the install's source was handed to analytics with sharing on.
        "InstallAttributionDone",
        // The launch's own sync run stores the day's totals (QA-BUG-3300); on a phone with network it is there before this check (QA-BUG-NEW-onboarding-skip-1).
        "SyncDailyTotals",
    ) + profileScoped

    private val androidKeys = webKeys + "UsageDataSharing"

    fun of(platform: FreshKeyPlatform): Set<String> = when (platform) {
        FreshKeyPlatform.Web -> webKeys
        FreshKeyPlatform.Android, FreshKeyPlatform.Ios -> androidKeys
    }
}

/** `user_default_Name` is the default profile's `Name`, and the web seals two of them under a prefix (web only); another profile's key keeps its full name, so it counts as use. */
private fun freshKeyName(key: String, platform: FreshKeyPlatform): String =
    (if (platform == FreshKeyPlatform.Web) key.removePrefix("parrot.sealed.v1:") else key).removePrefix("user_default_")

/**
 * Inverse of a whitelist of use: the install looks used when ANY stored key is neither onboarding's own nor in [fresh],
 * or the theme is not the fresh "system" seed, or a server was added. When unsure it says used.
 */
fun installLooksUsed(keyNames: Set<String>, serverLists: List<String>, themeMode: String?, fresh: Set<String>, platform: FreshKeyPlatform): Boolean =
    keyNames.any { it !in onboardingKeys && freshKeyName(it, platform) !in fresh } ||
        (themeMode != null && themeMode != "system") ||
        installWasUsed(keyNames, serverLists)
