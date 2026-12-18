package com.retro99.parrot

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.ProvideWindowWidthClass
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.base.ui.compose.colors
import com.retro99.base.ui.compose.resolveEmberMode
import com.retro99.parrot.navigation.RootNavigation
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.ui.reader.ChapterAudioQueueHost
import com.retro99.reader.ui.reader.LocalReaderBottomSafeAreaColor
import org.koin.compose.koinInject

/**
 * The mode App() opens in: the stored theme, else Night (e-ink on e-ink screens). The web's front
 * page and extras use it too, so going in changes no colours (landing report 2026-10-19, P1 #1).
 */
@Composable
fun appEmberMode(): EmberMode {
    val preferences: Preferences = koinInject()
    remember(preferences) { seedThemeMode(preferences) }
    val storedThemeMode by remember(preferences) {
        preferences.observeStringOrNull(PreferencesKey.ThemeMode)
    }.collectAsState(initial = preferences.getStringOrNull(PreferencesKey.ThemeMode))
    return appEmberMode(storedThemeMode, isSystemInDarkTheme(), getPlatform().isEink)
}

/** Keys only an install that was used before this build holds (user-scoped ones end with the name). */
private val usedInstallKeys = listOf("CatalogueSources", "CurrentlyReading", "ReaderSettings", "SkippedLogin")

/**
 * A fresh install follows the system theme (QA-BUG-2377); an install that was used keeps Night. Every start
 * writes a server list holding only the built-in "Local Files" server, so only another server counts as use.
 */
fun initialThemeMode(keyNames: Set<String>, serverLists: List<String>): ThemeMode =
    if (installWasUsed(keyNames, serverLists)) ThemeMode.Night else ThemeMode.System

/** The signal for "this install was used before"; first-run onboarding uses it too. */
fun installWasUsed(keyNames: Set<String>, serverLists: List<String>): Boolean =
    keyNames.any { key -> usedInstallKeys.any { key.endsWith(it) } } || serverLists.any(::hasAddedServer)

// shortcut: a regex over the stored text instead of a JSON parse (no JSON dependency here); it only has to spot a type.
private val serverType = Regex("\"type\"\\s*:\\s*\"([^\"]*)\"")

private fun hasAddedServer(list: String): Boolean = serverType.findAll(list).any { it.groupValues[1] != "local" }

/** Stores [initialThemeMode] once, when no theme was ever stored, so later sign-ins do not change it. */
fun seedThemeMode(preferences: Preferences) {
    if (preferences.getStringOrNull(PreferencesKey.ThemeMode) == null) {
        val names = preferences.keyNames()
        val lists = names.filter { it.endsWith("RegisteredServers") }
            .mapNotNull { preferences.getStringOrNull(PreferencesKey.Named(it)) }
        preferences.putString(PreferencesKey.ThemeMode, initialThemeMode(names, lists).key)
    }
}

fun appEmberMode(storedThemeMode: String?, isSystemDark: Boolean, isEinkDevice: Boolean): EmberMode =
    resolveEmberMode(ThemeMode.fromKey(storedThemeMode), isSystemDark, isEinkDevice)

@Composable
fun App(
    onRootWelcomeBack: (() -> Unit)? = null,
    // Platform UI that must sit inside the theme, such as Android's open-with import dialog.
    overlay: @Composable () -> Unit = {},
) {
    val emberMode = appEmberMode()
    SetNavigationBarAppearance(
        isLight = emberMode != EmberMode.Night,
        backgroundColor = emberMode.colors().bg,
    )

    // Sync-only mode: off until the server's flag has been read as on (CloudBookStorage).
    val cloudBookStorage: CloudBookStorage = koinInject()
    val bookStorageEnabled by cloudBookStorage.enabled.collectAsState()

    CompositionLocalProvider(LocalCloudBookStorageEnabled provides bookStorageEnabled) {
    ParrotTheme(mode = emberMode) {
        // The width class comes from the whole window, measured outside the navigation bar padding.
        ProvideWindowWidthClass {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                val bottomSafeAreaColor = remember { mutableStateOf<Color?>(null) }
                val setBottomSafeAreaColor = remember {
                    { color: Color? -> bottomSafeAreaColor.value = color }
                }
                Box(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalReaderBottomSafeAreaColor provides setBottomSafeAreaColor) {
                        RootNavigation(
                            onRootWelcomeBack = onRootWelcomeBack,
                            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                        )
                    }
                    bottomSafeAreaColor.value?.let { color ->
                        Spacer(
                            Modifier.align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .windowInsetsBottomHeight(WindowInsets.navigationBars)
                                .background(color),
                        )
                    }
                }
                // The "Chapter audio" sheet, for the two things that ask for it from outside
                // the reader: the Settings row and the notification's "Open queue". Inside the
                // theme and above the navigation, because a notification tap can arrive with
                // no book open.
                ChapterAudioQueueHost()
                overlay()
            }
        }
    }
    }
}
