package com.retro99.home.ui.navigation

// As on Android: the browser has a Back button (WebShell.kt), and on another tab's first screen
// it returns to the first tab before it leaves the page.
internal actual fun platformHomeRootBackPolicy(): HomeRootBackPolicy = HomeRootBackPolicy.ReturnToStartTab
