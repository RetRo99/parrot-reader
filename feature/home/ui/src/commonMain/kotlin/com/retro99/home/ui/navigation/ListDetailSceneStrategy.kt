package com.retro99.home.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import co.touchlab.kermit.Logger
import com.retro99.base.ui.compose.ListDetailPanes
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope

private val paneLog = Logger.withTag("ListPane")

/** Debug trace of the list pane being composed and disposed, with no ids in it (QA-BUG-3005). */
@Composable
private fun TraceListPane() {
    DisposableEffect(Unit) {
        paneLog.d { "list pane composed" }
        onDispose { paneLog.d { "list pane disposed" } }
    }
}

/** The entry's [HomeDestination], put in its metadata so a scene strategy can read the stack. */
internal const val HOME_DESTINATION_KEY = "homeDestination"

/**
 * Shows a tab's list root beside the page opened from it, but only in a window with two panes
 * ([twoPane], from the app's one layout rule). In one pane it returns no scene, so the default
 * scene of the top page applies, exactly as before A10 (scene keys, transitions, predictive back).
 * [webPointer]: wide web draws Settings' own two panes ([ListDetail.panel]).
 */
internal class ListDetailSceneStrategy(
    private val twoPane: Boolean,
    private val webPointer: Boolean = false,
) : SceneStrategy<HomeDestination> {
    override fun SceneStrategyScope<HomeDestination>.calculateScene(entries: List<NavEntry<HomeDestination>>): Scene<HomeDestination>? {
        if (!twoPane) return null
        val stack = entries.map { it.metadata[HOME_DESTINATION_KEY] as? HomeDestination ?: return null }
        if (ListDetail.panel(stack, twoPane = true, webPointer = webPointer) == null) return null
        paneLog.d { "calculateScene list-detail stack=${stack.map { it::class.simpleName }}" }
        return ListDetailScene(listEntry = entries.first(), pageEntry = entries.last(), previousEntries = entries.dropLast(1))
    }
}

private class ListDetailScene(
    val listEntry: NavEntry<HomeDestination>,
    val pageEntry: NavEntry<HomeDestination>,
    override val previousEntries: List<NavEntry<HomeDestination>>,
) : Scene<HomeDestination> {
    override val key: Any = listEntry.contentKey to pageEntry.contentKey
    override val entries: List<NavEntry<HomeDestination>> = listOf(listEntry, pageEntry)
    override val content: @Composable () -> Unit = {
        ListDetailPanes(
            list = { TraceListPane(); listEntry.Content() },
            page = { pageEntry.Content() },
            selection = ListDetail.selection(pageEntry.metadata[HOME_DESTINATION_KEY] as? HomeDestination),
        )
    }
}
