package com.retro99.reader.ui.reader

import com.retro99.base.ui.compose.WindowWidthClass
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Read aloud report P1 #4: at phone widths the Listen sheet is a bottom sheet, not the web's side panel. */
class ListenSheetPlacementTest {
    @Test fun `a compact web window gets the bottom sheet`() {
        assertFalse(listenSheetIsPanel(sheetsArePanels = true, widthClass = WindowWidthClass.Compact))
    }

    @Test fun `wider web windows keep the panel`() {
        assertTrue(listenSheetIsPanel(sheetsArePanels = true, widthClass = WindowWidthClass.Medium))
        assertTrue(listenSheetIsPanel(sheetsArePanels = true, widthClass = WindowWidthClass.Expanded))
    }

    @Test fun `where sheets are never panels nothing changes`() {
        assertFalse(listenSheetIsPanel(sheetsArePanels = false, widthClass = WindowWidthClass.Expanded))
    }
}
