package com.retro99.parrot.navigation

data class RootNavigationState(
    val backStack: List<RootDestination> = listOf(RootDestination.Splash),
    val homeEntry: RootHomeEntry? = null,
    val failedExistingServerLoginIds: Set<String> = emptySet(),
)

data class RootHomeEntry(
    val id: Long,
    val sourceScreen: String,
    val entryPoint: String,
    val openPhoneFilesOnArrival: Boolean = false,
    /** A server entry to open in Settings > Servers on arrival, with a note that it is already in Parrot. */
    val showServerOnArrival: String? = null,
    /** The library id of the book "Start reading" opens in the reader on arrival. */
    val openBookOnArrival: String? = null,
) {
    /** Home opened by "Open my library" at the end of setup (QA-BUG-2661: it must not run the app-launch rules). */
    val afterSetup: Boolean get() = sourceScreen == "onboarding" && (entryPoint == "open_library" || entryPoint == "start_reading" || entryPoint == "go_to_library")

    internal fun isHomeRouteVisible(homeTabVisible: Boolean): Boolean = entryPoint != "start_reading" || homeTabVisible

    /** "Go to my library" on the last setup step: the Library tab opens (skip still lands on Home with the tips). */
    val openLibraryOnArrival: Boolean get() = sourceScreen == "onboarding" && entryPoint == "go_to_library"
}
