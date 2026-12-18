package com.retro99.home.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.analytics.ScreenViewEntry
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.currentWideLayout
import com.retro99.base.ui.platform.isWebPlatform

// These full pages replace their source list. Fading both together makes the list visible through the page.
private val replaceListTransition = NavDisplay.transitionSpec { EnterTransition.None togetherWith ExitTransition.None }

/** Decorator owners stay composed for every tab, even when its display is not selected. */
@Composable
internal fun rememberHomeTabEntries(
    navigationState: HomeNavigationStateHolder,
    entryProvider: (HomeDestination) -> NavEntry<HomeDestination>,
    decorators: @Composable (HomeTab) -> List<NavEntryDecorator<HomeDestination>> = {
        listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        )
    },
): Map<HomeTab, List<NavEntry<HomeDestination>>> {
    val latestProvider = rememberUpdatedState(bottomSheetEntryProvider(entryProvider))
    return HomeTab.entries.associateWith { tab ->
        key(tab) {
            val generation = navigationState.entryStateGeneration
            val stack = navigationState.backStacks.getValue(tab).toList()
            val entries = remember(stack, generation) {
                stack.map { destination ->
                    val baseEntry = latestProvider.value(destination)
                    // Each tab has separate decorator owners. The saveable generation key
                    // invalidates unchanged root entries on profile reset, as well as details.
                    NavEntry(
                        key = destination,
                        contentKey = "$generation:${baseEntry.contentKey}",
                        metadata = baseEntry.metadata + (HOME_DESTINATION_KEY to destination) +
                            when (destination) {
                                HomeDestination.AddBooks, is HomeDestination.SeriesDetail,
                                is HomeDestination.CataloguePublication -> replaceListTransition
                                else -> emptyMap()
                            },
                        // The page under a predictive back gesture or a sheet reports no screen_view.
                        content = {
                            ScreenViewEntry(isCurrent = destination == stack.lastOrNull()) {
                                latestProvider.value(destination).Content()
                            }
                        },
                    )
                }
            }
            rememberDecoratedNavEntries(
                entries = entries,
                entryDecorators = decorators(tab),
            )
        }
    }
}

/** Whether the root Back handler is on: a tab step back, or (QA-BUG-0910) a Listen still loading, which Back cancels. */
internal fun rootBackEnabled(stackSize: Int, hasBackDestination: Boolean, listenLoading: Boolean): Boolean =
    stackSize == 1 && (hasBackDestination || listenLoading)

@Composable
internal fun HomeTabNavDisplay(
    navigationState: HomeNavigationStateHolder,
    onBack: () -> Unit,
    entryProvider: (HomeDestination) -> NavEntry<HomeDestination>,
    modifier: Modifier = Modifier,
    listenLoading: Boolean = false,
) {
    val entriesByTab = rememberHomeTabEntries(navigationState, entryProvider)
    val sheetStrategy = remember { BottomSheetSceneStrategy<HomeDestination>() }
    val twoPane = currentWideLayout().twoPane
    val webPointer = LocalWebPointerLayout.current
    val listDetailStrategy = remember(twoPane, webPointer) { ListDetailSceneStrategy(twoPane, webPointer) }

    // NavDisplay only enables back when it has a previous scene. Android's root-tab back
    // is a selection change, not a pop, and must not invent an iOS swipe destination.
    val rootBackState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = rootBackState,
        isBackEnabled = rootBackEnabled(
            stackSize = navigationState.currentBackStack.size,
            hasBackDestination = navigationState.backDestination != null,
            listenLoading = listenLoading,
        ),
        onBackCompleted = onBack,
    )

    val reader = navigationState.currentDestination as? HomeDestination.Reader
    val separateReaderDisplay = remember(navigationState.currentTab, reader) {
        isWebPlatform() && reader != null &&
            ListDetail.panel(navigationState.currentBackStack.dropLast(1), twoPane = true)?.list == HomeDestination.BooksList
    }
    // A Web reader opened from Library details uses a fresh display so the split can mount on
    // return. It may first become split after resizing. Retain the decorated entries outside
    // the key so the display change preserves their state, as it does across tabs.
    key(navigationState.currentTab, separateReaderDisplay) {
        NavDisplay(
            entries = entriesByTab.getValue(navigationState.currentTab),
            onBack = onBack,
            modifier = modifier,
            sceneStrategies = listOf(sheetStrategy, listDetailStrategy),
        )
    }
}
