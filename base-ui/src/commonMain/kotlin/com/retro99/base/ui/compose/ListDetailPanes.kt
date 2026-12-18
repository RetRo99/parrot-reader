package com.retro99.base.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier

/**
 * [selection]: the list row to draw selected (`ListDetail.selection` in feature/home/ui).
 * The list pane (about a third, 320 to 420 dp) and the page pane. Each pane draws as a window of its
 * own width, so the phone layouts fill panes; the list pane is never the web's wide pointer layout.
 */
@Composable
fun ListDetailPanes(
    list: @Composable () -> Unit,
    page: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selection: String? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val listWidth = listPaneWidthFor(maxWidth)
        val pageWidth = maxWidth - listWidth
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(listWidth).fillMaxHeight()) {
                CompositionLocalProvider(
                    LocalWindowWidthClass provides widthClassFor(listWidth),
                    LocalWebPointerLayout provides false,
                    LocalListPaneSelection provides selection,
                    LocalInListPane provides true,
                    content = list,
                )
            }
            VerticalDivider(thickness = Ember.style.border, color = Ember.colors.line)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                CompositionLocalProvider(LocalWindowWidthClass provides widthClassFor(pageWidth), content = page)
            }
        }
    }
}
